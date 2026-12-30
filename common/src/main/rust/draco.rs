use super::accessor::{Attribute, Layout, UNSIGNED_INT, UNSIGNED_SHORT};
use super::document::Document;
use crate::json::*;
use crate::{Error, Result};
use draco_core::{DataType, DecoderBuffer, Mesh, MeshDecoder, PointIndex};
use std::collections::HashMap;

const SIZE_LIMIT: usize = 256 << 20;

fn scalar(component: u32) -> Result<DataType> {
    match component {
        5120 => Ok(DataType::Int8),
        5121 => Ok(DataType::Uint8),
        5122 => Ok(DataType::Int16),
        5123 => Ok(DataType::Uint16),
        5125 => Ok(DataType::Uint32),
        5126 => Ok(DataType::Float32),
        _ => Err(Error::Layout),
    }
}

fn attribute(mesh: &Mesh, field: &[u32; 3], output: &mut [u8]) -> Result<usize> {
    let &[id, component, width] = field;
    let source = mesh.attribute_by_unique_id(id).ok_or(Error::Input)?;
    let kind = scalar(component)?;
    if !(1..=4).contains(&width)
        || u32::from(source.num_components()) != width
        || source.data_type() != kind
    {
        return Err(Error::Input);
    }
    let stride = width as usize * kind.byte_length();
    let length = stride * mesh.num_points();
    let target = output.get_mut(..length).ok_or(Error::Capacity)?;
    if source.is_mapping_identity()
        && source.byte_stride() == stride as i64
        && source.byte_offset() == 0
    {
        target.copy_from_slice(source.buffer().data().get(..length).ok_or(Error::Input)?);
    } else {
        for (i, dst) in target.chunks_mut(stride).enumerate() {
            dst.copy_from_slice(
                source
                    .value_bytes(PointIndex(i as u32))
                    .ok_or(Error::Input)?,
            );
        }
    }
    Ok(length)
}

fn decode(input: &[u8], header: &[u32], output: &mut [u8]) -> Result<usize> {
    let &[points, corners, mode, component, ref attributes @ ..] = header else {
        return Err(Error::Layout);
    };
    let (fields, extra) = attributes.as_chunks::<3>();
    if !input.starts_with(b"DRACO")
        || input.len() > SIZE_LIMIT
        || output.len() > SIZE_LIMIT
        || points == 0
        || corners < 3
        || !matches!(mode, 4 | 5)
        || (mode == 4 && !corners.is_multiple_of(3))
        || fields.is_empty()
        || !extra.is_empty()
    {
        return Err(Error::Input);
    }
    let mut mesh = Mesh::new();
    MeshDecoder::new()
        .decode(&mut DecoderBuffer::new(input), &mut mesh)
        .map_err(|_| Error::Input)?;
    let indices = mesh.faces().as_flattened();
    if mesh.num_points() != points as usize
        || indices.is_empty()
        || (mode == 4 && indices.len() != corners as usize)
        || (mode == 5 && mesh.num_faces() > corners as usize - 2)
    {
        return Err(Error::Input);
    }
    let mut start = 0;
    for field in fields {
        start += attribute(&mesh, field, &mut output[start..])?;
    }
    let (size, max) = match component {
        5121 => (1, u8::MAX as u32),
        5123 => (2, u16::MAX as u32),
        5125 => (4, u32::MAX),
        _ => return Err(Error::Layout),
    };
    let end = start + indices.len() * size;
    let target = output.get_mut(start..end).ok_or(Error::Capacity)?;
    for (&PointIndex(id), out) in indices.iter().zip(target.chunks_mut(size)) {
        if id >= points || id > max {
            return Err(Error::Input);
        }
        out.copy_from_slice(&id.to_le_bytes()[..size]);
    }
    Ok(end)
}

pub(super) struct Draco {
    data: Vec<u8>,
    attributes: HashMap<usize, (Layout, usize)>,
    indices: Layout,
    offset: usize,
}

impl Draco {
    pub fn decode(doc: &Document<'_>, primitive: &Value, ext: &Value) -> Result<Self> {
        let mode = primitive.uint("mode", 4)?;
        let input = primitive.required("attributes")?;
        let points = doc.layout(input.id("POSITION")?)?.count;
        let mut indices = match primitive.index_of("indices")? {
            Some(id) => doc.layout(id)?,
            None => Layout::indices(
                if points <= 65536 {
                    UNSIGNED_SHORT
                } else {
                    UNSIGNED_INT
                },
                points,
            )?,
        };
        if indices.count < 3 || indices.width != 1 || !matches!(mode, 4 | 5) {
            return Err(Error::Input);
        }
        let mut header = vec![points, indices.count, mode, indices.kind];
        let mut attributes = HashMap::new();
        let mut offset = 0usize;
        for (name, key) in ext
            .required("attributes")?
            .as_object()
            .ok_or(Error::Input)?
        {
            let id = input.id(name)?;
            let field = doc.layout(id)?;
            if field.count != points
                || field.width > 4
                || attributes.insert(id, (field, offset)).is_some()
            {
                return Err(Error::Input);
            }
            offset = offset.checked_add(field.size()?).ok_or(Error::Capacity)?;
            header.extend([key.unsigned()?, field.kind, field.width]);
        }
        let mut largest = indices;
        if mode == 5 {
            largest.count = (indices.count - 2).checked_mul(3).ok_or(Error::Capacity)?;
        }
        let size = offset.checked_add(largest.size()?).ok_or(Error::Capacity)?;
        let data = doc.view(ext.id("bufferView")?)?;
        doc.claim(size)?;
        let mut bytes = vec![0; size];
        let end = decode(data, &header, &mut bytes)?;
        bytes.truncate(end);
        indices.count = ((end - offset) / indices.stride as usize) as u32;
        Ok(Self {
            data: bytes,
            attributes,
            indices,
            offset,
        })
    }
    pub fn field(&self, id: usize) -> Option<Result<Attribute<'_>>> {
        self.attributes
            .get(&id)
            .map(|&(layout, offset)| layout.open(&self.data[offset..]))
    }
    pub fn indices(&self) -> Result<Attribute<'_>> {
        self.indices.open(&self.data[self.offset..])
    }
}
