use crate::{Error, Result};
use basisu_c_sys::{TranscodeTargetFormat, transcoder};
use image_webp::WebPDecoder;
use ktx2::{Format, Reader};
use std::io::Cursor;
use std::sync::Once;

mod jpeg;
mod raster;

const MAX_BYTES: usize = 256 << 20;
const ETC1S_RRR: u32 = 3;
const ETC1S_GGG: u32 = 4;
const UASTC_RRRG: u32 = 5;

enum Image<'a> {
    Png(u32, u32),
    Jpeg(Box<jpeg::Image<'a>>),
    WebP(WebPDecoder<Cursor<&'a [u8]>>),
    Ktx(Reader<&'a [u8]>),
}

impl<'a> Image<'a> {
    fn open(input: &'a [u8]) -> Result<Self> {
        if input.len() > MAX_BYTES {
            return Err(Error::Input);
        }
        if input.starts_with(jpeg::SIGNATURE) {
            return jpeg::Image::open(input).map(Self::Jpeg);
        }
        if input.starts_with(raster::SIGNATURE) {
            let mut decoder = png::Decoder::new(Cursor::new(input));
            let info = decoder.read_header_info().map_err(|_| Error::Input)?;
            return Ok(Self::Png(info.width, info.height));
        }
        if input.starts_with(b"RIFF") && input.get(8..12) == Some(b"WEBP") {
            let mut decoder = WebPDecoder::new(Cursor::new(input)).map_err(|_| Error::Input)?;
            decoder.set_memory_limit(MAX_BYTES);
            return Ok(Self::WebP(decoder));
        }
        let reader = Reader::new(input).map_err(|_| Error::Input)?;
        let header = reader.header();
        if header.face_count != 1
            || header.pixel_depth != 0
            || header.layer_count != 0
            || reader
                .levels()
                .any(|mip| mip.uncompressed_byte_length > MAX_BYTES as u64)
        {
            return Err(Error::Unsupported);
        }
        Ok(Self::Ktx(reader))
    }

    fn dimensions(&self) -> Result<(u32, u32)> {
        let (width, height) = match self {
            Self::Png(width, height) => (*width, *height),
            Self::Jpeg(image) => image.dimensions,
            Self::WebP(decoder) => decoder.dimensions(),
            Self::Ktx(reader) => (reader.header().pixel_width, reader.header().pixel_height),
        };
        if width == 0 || height == 0 || u64::from(width) * u64::from(height) > MAX_BYTES as u64 / 4
        {
            return Err(Error::Input);
        }
        Ok((width, height))
    }

    fn rgba(self, input: &[u8], pixels: &mut [u8]) -> Result<()> {
        let (width, height) = self.dimensions()?;
        if pixels.len() != (width * height) as usize * 4 {
            return Err(Error::Capacity);
        }
        match self {
            Self::Png(..) => raster::rgba(input, width, height, pixels)?,
            Self::Jpeg(mut image) => image.rgba(pixels)?,
            Self::WebP(mut decoder) => {
                let size = decoder.output_buffer_size().ok_or(Error::Input)?;
                decoder
                    .read_image(pixels.get_mut(..size).ok_or(Error::Capacity)?)
                    .map_err(|_| Error::Input)?;
                if !decoder.has_alpha() {
                    for i in (0..(width * height) as usize).rev() {
                        pixels.copy_within(i * 3..i * 3 + 3, i * 4);
                        pixels[i * 4 + 3] = 255;
                    }
                }
            }
            Self::Ktx(reader) => match reader.header().format {
                Some(Format::R8G8B8A8_UNORM | Format::R8G8B8A8_SRGB)
                    if reader.header().supercompression_scheme.is_none() =>
                {
                    let first = reader.levels().next().ok_or(Error::Input)?.data;
                    if first.len() != pixels.len() {
                        return Err(Error::Input);
                    }
                    pixels.copy_from_slice(first);
                }
                None => transcode(input, width, height, pixels)?,
                _ => return Err(Error::Unsupported),
            },
        }
        Ok(())
    }
}

struct Transcoder(u64);

impl Drop for Transcoder {
    fn drop(&mut self) {
        unsafe { transcoder::bt_ktx2_close(self.0) }
    }
}

impl Transcoder {
    fn green_in_alpha(&self) -> bool {
        unsafe {
            let first = transcoder::bt_ktx2_get_dfd_channel_id0(self.0);
            (transcoder::bt_ktx2_is_etc1s(self.0).is_ok()
                && first == ETC1S_RRR
                && transcoder::bt_ktx2_get_dfd_channel_id1(self.0) == ETC1S_GGG)
                || (transcoder::bt_ktx2_is_uastc_ldr_4x4(self.0).is_ok() && first == UASTC_RRRG)
        }
    }
}

fn transcode(input: &[u8], width: u32, height: u32, pixels: &mut [u8]) -> Result<()> {
    static INIT: Once = Once::new();
    INIT.call_once(|| unsafe { transcoder::bt_init() });
    let id = unsafe { transcoder::bt_ktx2_open(input.as_ptr().addr() as u64, input.len() as u32) };
    if id == 0 {
        return Err(Error::Input);
    }
    let handle = Transcoder(id);
    let ok = unsafe {
        transcoder::bt_ktx2_get_width(handle.0) == width
            && transcoder::bt_ktx2_get_height(handle.0) == height
            && transcoder::bt_ktx2_start_transcoding(handle.0).is_ok()
            && transcoder::bt_ktx2_transcode_image_level(
                handle.0,
                0,
                0,
                0,
                pixels.as_mut_ptr().addr() as u64,
                width * height,
                TranscodeTargetFormat::RGBA32 as u32,
                0,
                0,
                0,
                -1,
                -1,
                0,
            )
            .is_ok()
    };
    if !ok {
        return Err(Error::Input);
    }
    if handle.green_in_alpha() {
        for pixel in pixels.as_chunks_mut::<4>().0 {
            pixel[1] = pixel[3];
            pixel[3] = 255;
        }
    }
    Ok(())
}

pub struct ImageData {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

pub fn load(bytes: &[u8], document: &crate::document::Document<'_>) -> Result<ImageData> {
    let image = Image::open(bytes)?;
    let (width, height) = image.dimensions()?;
    let size = (width * height * 4) as usize;
    document.claim(size)?;
    let mut pixels = vec![0; size];
    image.rgba(bytes, &mut pixels)?;
    Ok(ImageData {
        width,
        height,
        pixels,
    })
}
