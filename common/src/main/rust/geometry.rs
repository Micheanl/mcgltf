use crate::accessor::{Attribute, FLOAT, UNSIGNED_BYTE, UNSIGNED_SHORT};
use crate::document::Document;
use crate::json::{Json, JsonValueTrait, Value};
use crate::{Error, Result};
use bytemuck::{Pod, Zeroable};
use glam::{Vec2, Vec3, Vec4};

#[repr(u32)]
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Topology {
    Points = 0,
    Lines = 1,
    Triangles = 4,
}

#[repr(C)]
#[derive(Clone, Copy, Default, Pod, Zeroable)]
pub struct Vertex {
    pub position: Vec3,
    pub normal: Vec3,
    pub uv: Vec2,
    pub tangent: Vec4,
    pub uv1: Vec2,
    pub color: [u8; 4],
    pub padding: u32,
}

pub(crate) struct Morph {
    pub positions: Vec<Vec3>,
    pub normals: Vec<Vec3>,
    pub tangents: Vec<Vec3>,
}

#[derive(Clone, Copy)]
pub(crate) struct Influence {
    pub joints: [u16; 4],
    pub weights: [f32; 4],
}

pub struct Primitive {
    pub topology: Topology,
    pub material: usize,
    pub variants: Vec<(usize, usize)>,
    pub vertices: Vec<Vertex>,
    pub indices: Vec<u32>,
    pub(crate) morphs: Vec<Morph>,
    pub(crate) skin: Vec<Vec<Influence>>,
    pub min: Vec3,
    pub max: Vec3,
}

pub(crate) struct Mesh {
    pub parts: std::ops::Range<usize>,
    pub weights: Vec<f32>,
    pub targets: Vec<String>,
}

pub fn bounds(vertices: &[Vertex]) -> (Vec3, Vec3) {
    vertices.iter().fold((Vec3::MAX, Vec3::MIN), |(lo, hi), v| {
        (lo.min(v.position), hi.max(v.position))
    })
}

fn indices(field: Option<Attribute<'_>>, count: u32, mode: u32) -> Result<(Topology, Vec<u32>)> {
    let n = field.map_or(count, |a| a.layout.count);
    let (topology, size) = match mode {
        0 => (Topology::Points, n),
        1 if n.is_multiple_of(2) => (Topology::Lines, n),
        2 | 3 if n >= 2 => (
            Topology::Lines,
            (n - u32::from(mode == 3))
                .checked_mul(2)
                .ok_or(Error::Capacity)?,
        ),
        4 if n.is_multiple_of(3) => (Topology::Triangles, n),
        5 | 6 if n >= 3 => (
            Topology::Triangles,
            (n - 2).checked_mul(3).ok_or(Error::Capacity)?,
        ),
        _ => return Err(Error::Input),
    };
    if size > 64 << 20 {
        return Err(Error::Capacity);
    }
    let get = |i| {
        let index = field.map_or(Ok(i), |a| a.index(i))?;
        (index < count).then_some(index).ok_or(Error::Input)
    };
    let mut out = Vec::with_capacity(size as usize);
    match mode {
        2 | 3 => {
            let first = get(0)?;
            let mut previous = first;
            for i in 1..n {
                let next = get(i)?;
                out.extend([previous, next]);
                previous = next;
            }
            if mode == 2 {
                out.extend([previous, first]);
            }
        }
        5 | 6 => {
            let mut a = get(0)?;
            let mut b = get(1)?;
            for i in 2..n {
                let c = get(i)?;
                out.extend(if mode == 5 && i % 2 == 1 {
                    [b, a, c]
                } else {
                    [a, b, c]
                });
                if mode == 5 {
                    a = b;
                }
                b = c;
            }
        }
        _ => {
            for i in 0..n {
                out.push(get(i)?);
            }
        }
    }
    Ok((topology, out))
}

fn generate_basis(
    vertices: &mut [Vertex],
    indices: &[u32],
    normals: bool,
    tangents: bool,
    uv1: bool,
) {
    let mut bitangents = if tangents {
        vec![Vec3::ZERO; vertices.len()]
    } else {
        Vec::new()
    };
    for &[i, j, k] in indices.as_chunks::<3>().0 {
        let [a, b, c] = [i, j, k].map(|id| &vertices[id as usize]);
        let e1 = b.position - a.position;
        let e2 = c.position - a.position;
        let normal = e1.cross(e2);
        let uv = |v: &Vertex| if uv1 { v.uv1 } else { v.uv };
        let d1 = uv(b) - uv(a);
        let d2 = uv(c) - uv(a);
        let det = d1.perp_dot(d2);
        let valid = tangents && det.abs() > 1e-12;
        for id in [i, j, k].map(|id| id as usize) {
            if normals {
                vertices[id].normal += normal;
            }
            if valid {
                vertices[id].tangent += ((e1 * d2.y - e2 * d1.y) / det).extend(0.);
                bitangents[id] += (e2 * d1.x - e1 * d2.x) / det;
            }
        }
    }
    for (i, v) in vertices.iter_mut().enumerate() {
        let n = v.normal.normalize_or(Vec3::Y);
        v.normal = n;
        if tangents {
            let t = v.tangent.truncate();
            let t = (t - n * t.dot(n))
                .try_normalize()
                .unwrap_or_else(|| n.any_orthonormal_vector());
            let sign = if n.cross(t).dot(bitangents[i]) < 0. {
                -1.
            } else {
                1.
            };
            v.tangent = t.extend(sign);
        }
    }
}

fn vectors(doc: &Document<'_>, target: &Value, field: &str, count: u32) -> Result<Vec<Vec3>> {
    let Some(id) = target.index_of(field)? else {
        return Ok(Vec::new());
    };
    let values = doc.accessor(id)?.checked(count, 3..=3)?;
    doc.claim(count as usize * size_of::<Vec3>())?;
    (0..count)
        .map(|i| values.vector(i).map(Vec3::from_array))
        .collect()
}

impl Primitive {
    pub(crate) fn load(
        doc: &Document<'_>,
        mesh: usize,
        slot: usize,
        part: &Value,
        materials: &[crate::Material],
        variant_count: usize,
    ) -> Result<Self> {
        let compressed = doc.compressed(mesh, slot, part)?;
        let attributes = part.required("attributes")?;
        let get = |id: usize| {
            compressed
                .and_then(|d| d.field(id))
                .unwrap_or_else(|| doc.accessor(id))
        };
        let positions = get(attributes.id("POSITION")?)?;
        let count = positions.layout.count;
        positions.checked(count, 3..=3)?;
        let field = |name: &str, width| {
            attributes
                .index_of(name)?
                .map(|id| get(id)?.checked(count, width))
                .transpose()
        };
        let normals = field("NORMAL", 3..=3)?;
        let tangents = field("TANGENT", 4..=4)?;
        let colors = field("COLOR_0", 3..=4)?;
        let uv = field("TEXCOORD_0", 2..=2)?;
        let uv1 = field("TEXCOORD_1", 2..=2)?;
        let (index_view, mode) = if let Some(data) = compressed {
            (Some(data.indices()?), 4)
        } else {
            (
                part.index_of("indices")?
                    .map(|id| doc.accessor(id))
                    .transpose()?,
                part.uint("mode", 4)?,
            )
        };
        doc.claim(count as usize * size_of::<Vertex>())?;
        let (topology, indices) = indices(index_view, count, mode)?;
        doc.claim(std::mem::size_of_val(indices.as_slice()))?;
        let material_count = materials.len() - 1;
        let material = match part.index_of("material")? {
            None => material_count,
            Some(id) if id < material_count => id,
            _ => return Err(Error::Input),
        };
        let mut variants = Vec::new();
        if let Some(info) = part.extension("KHR_materials_variants") {
            for mapping in info.list("mappings")? {
                let id = mapping.id("material")?;
                for entry in mapping.list("variants")? {
                    let variant = entry.unsigned()? as usize;
                    if id >= material_count || variant >= variant_count {
                        return Err(Error::Input);
                    }
                    variants.push((variant, id));
                }
            }
        }
        let mut vertices = Vec::with_capacity(count as usize);
        for i in 0..count {
            let color = match colors {
                Some(c) if c.width() == 4 => Vec4::from_array(c.vector(i)?),
                Some(c) => Vec3::from_array(c.vector(i)?).extend(1.),
                None => Vec4::ONE,
            };
            vertices.push(Vertex {
                position: Vec3::from_array(positions.vector(i)?),
                normal: normals.map_or(Ok(Vec3::ZERO), |v| v.vector(i).map(Vec3::from_array))?,
                tangent: tangents.map_or(Ok(Vec4::ZERO), |v| v.vector(i).map(Vec4::from_array))?,
                uv: uv.map_or(Ok(Vec2::ZERO), |v| v.vector(i).map(Vec2::from_array))?,
                uv1: uv1.map_or(Ok(Vec2::ZERO), |v| v.vector(i).map(Vec2::from_array))?,
                color: color.to_array().map(|v| (v * 255.).round() as u8),
                padding: 0,
            });
        }
        let mut skin = Vec::new();
        for set in 0.. {
            let joints = field(&format!("JOINTS_{set}"), 4..=4)?;
            let weights = field(&format!("WEIGHTS_{set}"), 4..=4)?;
            let (joints, weights) = match (joints, weights) {
                (None, None) => break,
                (Some(j), Some(w))
                    if matches!(j.layout.kind, UNSIGNED_BYTE | UNSIGNED_SHORT)
                        && j.layout.normalized == 0
                        && (w.layout.kind == FLOAT || w.layout.normalized == 1) =>
                {
                    (j, w)
                }
                _ => return Err(Error::Layout),
            };
            doc.claim(count as usize * size_of::<Influence>())?;
            let mut influences = Vec::with_capacity(count as usize);
            for i in 0..count {
                let weights = weights.vector(i)?;
                if weights.iter().any(|w| *w < 0.) {
                    return Err(Error::Input);
                }
                influences.push(Influence {
                    joints: joints.vector(i)?.map(|x| x as u16),
                    weights,
                });
            }
            skin.push(influences);
        }
        let mut morphs = Vec::new();
        for target in part.list("targets")? {
            morphs.push(Morph {
                positions: vectors(doc, target, "POSITION", count)?,
                normals: vectors(doc, target, "NORMAL", count)?,
                tangents: vectors(doc, target, "TANGENT", count)?,
            });
        }
        let mut result = Self {
            topology,
            material,
            variants,
            vertices,
            indices,
            morphs,
            skin,
            min: Vec3::ZERO,
            max: Vec3::ZERO,
        };
        if normals.is_none()
            && topology == Topology::Triangles
            && (index_view.is_some() || mode != 4)
        {
            result.split_faces(doc)?;
        }
        if normals.is_none() || tangents.is_none() {
            let triangles = if topology == Topology::Triangles {
                &result.indices[..]
            } else {
                &[]
            };
            generate_basis(
                &mut result.vertices,
                triangles,
                normals.is_none(),
                tangents.is_none(),
                materials[material].surface.maps[2].uv == 1.,
            );
        }
        (result.min, result.max) = bounds(&result.vertices);
        Ok(result)
    }

    fn split_faces(&mut self, doc: &Document<'_>) -> Result<()> {
        fn expand<T: Copy>(data: &mut Vec<T>, ids: &[u32], doc: &Document<'_>) -> Result<()> {
            if !data.is_empty() {
                doc.claim(ids.len() * size_of::<T>())?;
                *data = ids.iter().map(|&id| data[id as usize]).collect();
            }
            Ok(())
        }
        expand(&mut self.vertices, &self.indices, doc)?;
        for set in &mut self.skin {
            expand(set, &self.indices, doc)?;
        }
        for morph in &mut self.morphs {
            expand(&mut morph.positions, &self.indices, doc)?;
            expand(&mut morph.normals, &self.indices, doc)?;
            expand(&mut morph.tangents, &self.indices, doc)?;
        }
        for (i, id) in self.indices.iter_mut().enumerate() {
            *id = i as u32;
        }
        Ok(())
    }
}

impl Mesh {
    pub fn load(
        doc: &Document<'_>,
        id: usize,
        item: &Value,
        parts: &mut Vec<Primitive>,
        materials: &[crate::Material],
        variants: usize,
    ) -> Result<Self> {
        let start = parts.len();
        let mut count = None;
        for (slot, part) in item.list("primitives")?.iter().enumerate() {
            let primitive = Primitive::load(doc, id, slot, part, materials, variants)?;
            if count
                .replace(primitive.morphs.len())
                .is_some_and(|n| n != primitive.morphs.len())
            {
                return Err(Error::Layout);
            }
            parts.push(primitive);
        }
        let count = count.ok_or(Error::Input)?;
        let weights = if let Some(values) = item.get("weights") {
            let values = values.values()?;
            if values.len() != count {
                return Err(Error::Input);
            }
            values.iter().map(Json::number).collect::<Result<_>>()?
        } else {
            vec![0.; count]
        };
        let names = item.get("extras").and_then(|e| e.get("targetNames"));
        let targets = (0..count)
            .map(|i| {
                names
                    .and_then(|v| v.get(i))
                    .and_then(|v| v.as_str())
                    .map(str::to_owned)
                    .unwrap_or_else(|| i.to_string())
            })
            .collect();
        Ok(Self {
            parts: start..parts.len(),
            weights,
            targets,
        })
    }
}
