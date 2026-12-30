use crate::{Error, Result};
use meshopt::ffi;

pub fn decompress(
    input: &[u8],
    count: usize,
    stride: usize,
    mode: u32,
    filter: u32,
    output: &mut [u8],
) -> Result<()> {
    if input.is_empty()
        || count == 0
        || count.checked_mul(stride) != Some(output.len())
        || output.len() > 256 * 1024 * 1024
        || !output.as_ptr().cast::<u32>().is_aligned()
    {
        return Err(Error::Input);
    }
    let decoder = match mode {
        0 if (4..=256).contains(&stride) && stride.is_multiple_of(4) => {
            ffi::meshopt_decodeVertexBuffer
        }
        1 if matches!(stride, 2 | 4) && count.is_multiple_of(3) && filter == 0 => {
            ffi::meshopt_decodeIndexBuffer
        }
        2 if matches!(stride, 2 | 4) && filter == 0 => ffi::meshopt_decodeIndexSequence,
        _ => return Err(Error::Input),
    };
    let destination = output.as_mut_ptr().cast();
    let result = unsafe { decoder(destination, count, stride, input.as_ptr(), input.len()) };
    if result != 0 {
        return Err(Error::Input);
    }
    match filter {
        0 => {}
        1 if matches!(stride, 4 | 8) => unsafe {
            ffi::meshopt_decodeFilterOct(destination, count, stride)
        },
        2 if stride == 8 => unsafe { ffi::meshopt_decodeFilterQuat(destination, count, stride) },
        3 if stride.is_multiple_of(4) => unsafe {
            ffi::meshopt_decodeFilterExp(destination, count, stride)
        },
        4 if matches!(stride, 4 | 8) => unsafe {
            ffi::meshopt_decodeFilterColor(destination, count, stride)
        },
        _ => return Err(Error::Input),
    }
    Ok(())
}
