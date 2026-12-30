use crate::json::*;
use crate::{Error, Result};
use draco_core::{PointAttribute, PointIndex};
use std::ops::RangeInclusive;

const BYTE: u32 = 5120;
pub(super) const UNSIGNED_BYTE: u32 = 5121;
const SHORT: u32 = 5122;
pub(super) const UNSIGNED_SHORT: u32 = 5123;
pub(super) const UNSIGNED_INT: u32 = 5125;
pub(super) const FLOAT: u32 = 5126;

#[derive(Clone, Copy)]
pub(super) struct Layout {
    pub kind: u32,
    pub stride: u32,
    pub count: u32,
    pub width: u32,
    pub normalized: bool,
}

#[derive(Clone, Copy)]
pub(super) struct Attribute<'a> {
    pub layout: Layout,
    data: Source<'a>,
}

#[derive(Clone, Copy)]
enum Source<'a> {
    Bytes(&'a [u8]),
    Mapped(&'a PointAttribute),
}

impl Layout {
    pub fn parse(info: &Value) -> Result<Self> {
        let kind = info.required("componentType")?.unsigned()?;
        let width = match info.text("type") {
            Some("SCALAR") => 1,
            Some("VEC2") => 2,
            Some("VEC3") => 3,
            Some("VEC4") => 4,
            Some("MAT4") if kind == FLOAT => 16,
            _ => return Err(Error::Input),
        };
        let count = info.required("count")?.unsigned()?;
        if count == 0 {
            return Err(Error::Input);
        }
        let normalized = info.flag("normalized", false)?;
        if normalized && matches!(kind, FLOAT | UNSIGNED_INT) {
            return Err(Error::Layout);
        }
        Ok(Self {
            kind,
            stride: width * Self::bytes(kind)?,
            count,
            width,
            normalized,
        })
    }

    pub fn indices(kind: u32, count: u32) -> Result<Self> {
        if !matches!(kind, UNSIGNED_BYTE | UNSIGNED_SHORT | UNSIGNED_INT) {
            return Err(Error::Input);
        }
        Ok(Self {
            kind,
            stride: Self::bytes(kind)?,
            count,
            width: 1,
            normalized: false,
        })
    }

    pub fn size(self) -> Result<usize> {
        self.stride
            .checked_mul(self.count)
            .map(|n| n as usize)
            .ok_or(Error::Capacity)
    }

    fn bytes(kind: u32) -> Result<u32> {
        match kind {
            BYTE | UNSIGNED_BYTE => Ok(1),
            SHORT | UNSIGNED_SHORT => Ok(2),
            UNSIGNED_INT | FLOAT => Ok(4),
            _ => Err(Error::Input),
        }
    }

    pub fn open(self, data: &[u8]) -> Result<Attribute<'_>> {
        let bytes = Self::bytes(self.kind)?;
        if self.count == 0 || !matches!(self.width, 1..=4 | 16) {
            return Err(Error::Input);
        }
        let element = bytes * self.width;
        let end = (self.count - 1) as u64 * self.stride as u64 + element as u64;
        if self.stride < element || end > data.len() as u64 {
            return Err(Error::Layout);
        }
        Ok(Attribute {
            layout: self,
            data: Source::Bytes(data),
        })
    }
}

impl<'a> Attribute<'a> {
    pub fn mapped(layout: Layout, source: &'a PointAttribute) -> Result<Self> {
        if source.is_mapping_identity()
            && source.byte_stride() == layout.stride as i64
            && source.byte_offset() == 0
        {
            return layout.open(source.buffer().data());
        }
        Ok(Self {
            layout,
            data: Source::Mapped(source),
        })
    }

    pub fn checked(self, count: u32, width: RangeInclusive<u32>) -> Result<Self> {
        if !width.contains(&self.layout.width)
            || count != self.layout.count
            || self.layout.kind == UNSIGNED_INT
        {
            return Err(Error::Input);
        }
        Ok(self)
    }

    pub fn width(&self) -> u32 {
        self.layout.width
    }

    fn row(&self, id: u32) -> Result<&[u8]> {
        if id >= self.layout.count {
            return Err(Error::Input);
        }
        match self.data {
            Source::Bytes(data) => Ok(&data[id as usize * self.layout.stride as usize..]),
            Source::Mapped(source) => source.value_bytes(PointIndex(id)).ok_or(Error::Layout),
        }
    }

    pub fn index(&self, i: u32) -> Result<u32> {
        if self.layout.normalized || self.layout.width != 1 {
            return Err(Error::Layout);
        }
        let row = self.row(i)?;
        match self.layout.kind {
            UNSIGNED_BYTE => Ok(row[0].into()),
            UNSIGNED_SHORT => Ok(u16::from_le_bytes([row[0], row[1]]).into()),
            UNSIGNED_INT => Ok(u32::from_le_bytes([row[0], row[1], row[2], row[3]])),
            _ => Err(Error::Input),
        }
    }

    pub fn vector<const N: usize>(&self, id: u32) -> Result<[f32; N]> {
        if N > self.layout.width as usize {
            return Err(Error::Input);
        }
        let row = self.row(id)?;
        let normalized = self.layout.normalized;
        let result = match self.layout.kind {
            FLOAT => {
                let words = row.as_chunks::<4>().0;
                std::array::from_fn(|i| f32::from_le_bytes(words[i]))
            }
            BYTE => std::array::from_fn(|i| {
                let x = row[i] as i8 as f32;
                if normalized { (x / 127.0).max(-1.0) } else { x }
            }),
            UNSIGNED_BYTE => {
                let divisor = if normalized { 255.0 } else { 1.0 };
                std::array::from_fn(|i| row[i] as f32 / divisor)
            }
            SHORT => {
                let words = row.as_chunks::<2>().0;
                std::array::from_fn(|i| {
                    let x = i16::from_le_bytes(words[i]) as f32;
                    if normalized {
                        (x / 32767.0).max(-1.0)
                    } else {
                        x
                    }
                })
            }
            UNSIGNED_SHORT => {
                let words = row.as_chunks::<2>().0;
                let divisor = if normalized { 65535.0 } else { 1.0 };
                std::array::from_fn(|i| u16::from_le_bytes(words[i]) as f32 / divisor)
            }
            _ => return Err(Error::Input),
        };
        if result.iter().all(|v| v.is_finite()) {
            Ok(result)
        } else {
            Err(Error::Input)
        }
    }
}
