use crate::{Error, Result};
use png::{BitDepth, ColorType, Decoder, Transformations};
use std::io::Cursor;

pub(super) const SIGNATURE: &[u8] = b"\x89PNG\r\n\x1a\n";

pub(super) fn rgba(input: &[u8], width: u32, height: u32, pixels: &mut [u8]) -> Result<()> {
    let mut decoder = Decoder::new(Cursor::new(input));
    decoder.set_ignore_text_chunk(true);
    decoder.set_ignore_iccp_chunk(true);
    decoder.set_transformations(Transformations::normalize_to_color8() | Transformations::ALPHA);
    let mut reader = decoder.read_info().map_err(|_| Error::Input)?;
    let required = reader.output_buffer_size().ok_or(Error::Capacity)?;
    if required > pixels.len() {
        return Err(Error::Capacity);
    }
    let frame = reader.next_frame(pixels).map_err(|_| Error::Input)?;
    if frame.width != width || frame.height != height || frame.bit_depth != BitDepth::Eight {
        return Err(Error::Unsupported);
    }
    match frame.color_type {
        ColorType::Rgba => {}
        ColorType::Rgb => {
            for i in (0..pixels.len() / 4).rev() {
                pixels.copy_within(3 * i..3 * i + 3, 4 * i);
                pixels[4 * i + 3] = 255;
            }
        }
        ColorType::GrayscaleAlpha | ColorType::Grayscale => {
            let channels = frame.color_type.samples();
            for i in (0..pixels.len() / 4).rev() {
                let gray = pixels[i * channels];
                let alpha = if channels == 2 {
                    pixels[i * 2 + 1]
                } else {
                    255
                };
                pixels[4 * i..4 * i + 4].copy_from_slice(&[gray, gray, gray, alpha]);
            }
        }
        ColorType::Indexed => return Err(Error::Unsupported),
    }
    Ok(())
}
