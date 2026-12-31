use crate::document::Document;
use crate::{Error, Result};
use basisu_c_sys::{TranscodeTargetFormat, transcoder};
use image_webp::WebPDecoder;
use ktx2::{Format, Reader};
use png::{BitDepth, Decoder, Transformations};
use std::io::Cursor;
use std::sync::Once;
use zune_core::{bytestream::ZCursor, colorspace::ColorSpace, options::DecoderOptions};
use zune_jpeg::JpegDecoder;

pub(crate) const MAX_BYTES: usize = 256 << 20;
const ETC1S_RRR: u32 = 3;
const ETC1S_GGG: u32 = 4;
const UASTC_RRRG: u32 = 5;

pub struct ImageData {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

impl ImageData {
    fn allocate(doc: &Document<'_>, (width, height): (u32, u32)) -> Result<Self> {
        let count = u64::from(width) * u64::from(height);
        if count == 0 || count > MAX_BYTES as u64 / 4 {
            return Err(Error::Capacity);
        }
        let size = count as usize * 4;
        doc.claim(size)?;
        Ok(Self {
            width,
            height,
            pixels: vec![0; size],
        })
    }

    fn expand(mut self, channels: usize) -> Result<Self> {
        if channels == 4 {
            return Ok(self);
        }
        // Expand backwards so the RGBA destination can share the input allocation.
        for i in (0..self.pixels.len() / 4).rev() {
            let src = &self.pixels[i * channels..];
            let rgba = match channels {
                1 => [src[0], src[0], src[0], 255],
                2 => [src[0], src[0], src[0], src[1]],
                3 => [src[0], src[1], src[2], 255],
                _ => return Err(Error::Unsupported),
            };
            self.pixels[4 * i..4 * i + 4].copy_from_slice(&rgba);
        }
        Ok(self)
    }
}

pub fn load(input: &[u8], doc: &Document<'_>) -> Result<ImageData> {
    if input.len() > MAX_BYTES {
        return Err(Error::Capacity);
    }
    if input.starts_with(b"\x89PNG\r\n\x1a\n") {
        let mut decoder = Decoder::new(Cursor::new(input));
        decoder.set_ignore_text_chunk(true);
        decoder.set_ignore_iccp_chunk(true);
        decoder
            .set_transformations(Transformations::normalize_to_color8() | Transformations::ALPHA);
        let mut reader = decoder.read_info().map_err(|_| Error::Input)?;
        let mut image = ImageData::allocate(doc, reader.info().size())?;
        let frame = reader
            .next_frame(&mut image.pixels)
            .map_err(|_| Error::Input)?;
        if (frame.width, frame.height) != (image.width, image.height)
            || frame.bit_depth != BitDepth::Eight
            || frame.color_type == png::ColorType::Indexed
        {
            return Err(Error::Unsupported);
        }
        return image.expand(frame.color_type.samples());
    }
    if input.starts_with(&[255, 216, 255]) {
        let options = DecoderOptions::default()
            .set_max_width(u16::MAX as usize)
            .set_max_height(u16::MAX as usize)
            .jpeg_set_out_colorspace(ColorSpace::RGBA);
        let mut decoder = JpegDecoder::new_with_options(ZCursor::new(input), options);
        decoder.decode_headers().map_err(|_| Error::Input)?;
        let (w, h) = decoder.dimensions().ok_or(Error::Input)?;
        let mut image = ImageData::allocate(doc, (w as u32, h as u32))?;
        let n = decoder.output_buffer_size().ok_or(Error::Input)?;
        decoder
            .decode_into(image.pixels.get_mut(..n).ok_or(Error::Layout)?)
            .map_err(|_| Error::Input)?;
        let channels = match decoder.output_colorspace() {
            Some(ColorSpace::RGBA) => 4,
            Some(ColorSpace::Luma) => 1,
            _ => return Err(Error::Unsupported),
        };
        if n * 4 != image.pixels.len() * channels {
            return Err(Error::Layout);
        }
        return image.expand(channels);
    }
    if input.starts_with(b"RIFF") && input.get(8..12) == Some(b"WEBP") {
        let mut decoder = WebPDecoder::new(Cursor::new(input)).map_err(|_| Error::Input)?;
        decoder.set_memory_limit(MAX_BYTES);
        let mut image = ImageData::allocate(doc, decoder.dimensions())?;
        let inputs = if decoder.has_alpha() { 4 } else { 3 };
        let bytes = image.pixels.len() / 4 * inputs;
        decoder
            .read_image(&mut image.pixels[..bytes])
            .map_err(|_| Error::Input)?;
        return image.expand(inputs);
    }
    let reader = Reader::new(input).map_err(|_| Error::Input)?;
    let h = reader.header();
    if h.face_count != 1
        || h.pixel_depth != 0
        || h.layer_count != 0
        || reader
            .levels()
            .any(|level| level.uncompressed_byte_length > MAX_BYTES as u64)
    {
        return Err(Error::Unsupported);
    }
    let mut image = ImageData::allocate(doc, (h.pixel_width, h.pixel_height))?;
    match h.format {
        Some(Format::R8G8B8A8_UNORM | Format::R8G8B8A8_SRGB)
            if h.supercompression_scheme.is_none() =>
        {
            let pixels = reader.levels().next().ok_or(Error::Input)?.data;
            if pixels.len() != image.pixels.len() {
                return Err(Error::Layout);
            }
            image.pixels.copy_from_slice(pixels);
        }
        None => transcode(input, image.width, image.height, &mut image.pixels)?,
        _ => return Err(Error::Unsupported),
    }
    Ok(image)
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
