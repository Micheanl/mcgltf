use crate::accessor::{Attribute, Layout, UNSIGNED_BYTE, UNSIGNED_INT, UNSIGNED_SHORT};
use crate::document::Document;
use crate::json::*;
use crate::{Error, Result};
use draco_core::{DataType, DecoderBuffer, Mesh, MeshDecoder, PointIndex};
use std::collections::HashMap;

pub(super) struct Draco {
    mesh: Mesh,
    attributes: HashMap<usize, (Layout, u32)>,
    max_index: u32,
}

impl Draco {
    pub fn decode(doc: &Document<'_>, primitive: &Value, ext: &Value) -> Result<Self> {
        let attrs = primitive.required("attributes")?;
        let points = doc.layout(attrs.id("POSITION")?)?.count;
        let mode = primitive.uint("mode", 4)?;
        let (corners, max_index) = if let Some(id) = primitive.index_of("indices")? {
            let indices = doc.layout(id)?;
            let max = match indices.kind {
                UNSIGNED_BYTE => u8::MAX as u32,
                UNSIGNED_SHORT => u16::MAX as u32,
                UNSIGNED_INT => u32::MAX,
                _ => return Err(Error::Layout),
            };
            if indices.normalized || indices.width != 1 {
                return Err(Error::Layout);
            }
            (indices.count, max)
        } else {
            (points, u32::MAX)
        };
        let max_corners = match mode {
            4 if corners.is_multiple_of(3) => corners,
            5 if corners >= 3 => (corners - 2).checked_mul(3).ok_or(Error::Capacity)?,
            _ => return Err(Error::Layout),
        };
        let fields = ext
            .required("attributes")?
            .as_object()
            .ok_or(Error::Input)?;
        let bytes = doc.view(ext.id("bufferView")?)?;
        if fields.is_empty() || !bytes.starts_with(b"DRACO") || bytes.len() > 256 << 20 {
            return Err(Error::Input);
        }
        let mut attributes = HashMap::with_capacity(fields.len());
        let mut size = max_corners as usize * size_of::<u32>();
        for (name, key) in fields {
            let id = attrs.id(name)?;
            let layout = doc.layout(id)?;
            if layout.count != points
                || layout.width > 4
                || attributes.insert(id, (layout, key.unsigned()?)).is_some()
            {
                return Err(Error::Layout);
            }
            size = size.checked_add(layout.size()?).ok_or(Error::Capacity)?;
        }
        doc.claim(size)?;
        let mut mesh = Mesh::new();
        MeshDecoder::new()
            .decode(&mut DecoderBuffer::new(bytes), &mut mesh)
            .map_err(|_| Error::Input)?;
        let count = mesh.faces().as_flattened().len();
        if mesh.num_points() != points as usize
            || count == 0
            || count > max_corners as usize
            || mode == 4 && count != corners as usize
        {
            return Err(Error::Layout);
        }
        for &(layout, key) in attributes.values() {
            let source = mesh.attribute_by_unique_id(key).ok_or(Error::Input)?;
            let kind = match layout.kind {
                5120 => DataType::Int8,
                5121 => DataType::Uint8,
                5122 => DataType::Int16,
                5123 => DataType::Uint16,
                5125 => DataType::Uint32,
                5126 => DataType::Float32,
                _ => return Err(Error::Layout),
            };
            if u32::from(source.num_components()) != layout.width || source.data_type() != kind {
                return Err(Error::Layout);
            }
        }
        Ok(Self {
            mesh,
            attributes,
            max_index,
        })
    }

    pub fn field(&self, id: usize) -> Option<Result<Attribute<'_>>> {
        self.attributes.get(&id).map(|&(layout, key)| {
            Attribute::mapped(
                layout,
                self.mesh.attribute_by_unique_id(key).ok_or(Error::Input)?,
            )
        })
    }

    pub fn indices(&self) -> Result<Vec<u32>> {
        self.mesh
            .faces()
            .as_flattened()
            .iter()
            .map(|&PointIndex(id)| {
                (id <= self.max_index && (id as usize) < self.mesh.num_points())
                    .then_some(id)
                    .ok_or(Error::Layout)
            })
            .collect()
    }
}
