use crate::{Error, Result};
use zune_core::{bytestream::ZCursor, colorspace::ColorSpace, options::DecoderOptions};
use zune_jpeg::JpegDecoder;

pub(super) const SIGNATURE: &[u8] = &[255, 216, 255];

pub(super) struct Image<'a> {
    decoder: JpegDecoder<ZCursor<&'a [u8]>>,
    pub dimensions: (u32, u32),
}

impl<'a> Image<'a> {
    pub fn open(input: &'a [u8]) -> Result<Box<Self>> {
        let options = DecoderOptions::default()
            .set_max_width(u16::MAX as usize)
            .set_max_height(u16::MAX as usize)
            .jpeg_set_out_colorspace(ColorSpace::RGBA);
        let mut decoder = JpegDecoder::new_with_options(ZCursor::new(input), options);
        decoder.decode_headers().map_err(|_| Error::Input)?;
        let (width, height) = decoder.dimensions().ok_or(Error::Input)?;
        Ok(Box::new(Self {
            decoder,
            dimensions: (width as u32, height as u32),
        }))
    }

    pub fn rgba(&mut self, pixels: &mut [u8]) -> Result<()> {
        let count = self.decoder.output_buffer_size().ok_or(Error::Input)?;
        let output = pixels.get_mut(..count).ok_or(Error::Capacity)?;
        self.decoder.decode_into(output).map_err(|_| Error::Input)?;
        match self.decoder.output_colorspace() {
            Some(ColorSpace::RGBA) if count == pixels.len() => (),
            Some(ColorSpace::Luma) if count * 4 == pixels.len() => {
                for i in (0..count).rev() {
                    let y = pixels[i];
                    pixels[i * 4..][..4].copy_from_slice(&[y, y, y, 255]);
                }
            }
            _ => return Err(Error::Unsupported),
        }
        Ok(())
    }
}
