use crate::{Error, Instance, Result, Topology};
use bytemuck::{Pod, Zeroable, cast_slice};
use meshopt::{VertexDataAdapter, build_meshlets, compute_meshlet_bounds};

pub const MAX_VERTICES: usize = 64;
pub const MAX_TRIANGLES: usize = 96;

#[derive(Clone, Copy, Pod, Zeroable)]
#[repr(C)]
pub struct PackedVertex {
    pub position_u: [f32; 4],
    pub normal_v: [f32; 4],
    pub tangent: [f32; 4],
    pub color_uv1: [f32; 4],
}

#[derive(Clone, Copy, Pod, Zeroable)]
#[repr(C)]
pub struct Descriptor {
    pub sphere: [f32; 4],
    pub cone: [f32; 4],
    pub apex: [f32; 4],
    pub layout: [u32; 4],
}

pub struct Meshlets {
    pub ranges: Vec<[u32; 3]>,
    pub vertices: Vec<PackedVertex>,
    pub descriptors: Vec<Descriptor>,
    pub vertex_indices: Vec<u32>,
    pub triangle_indices: Vec<u32>,
}

fn pack_color(color: [u16; 4]) -> u32 {
    let r = ((color[0] as u32 * 255 + 32767) / 65535).min(255);
    let g = ((color[1] as u32 * 255 + 32767) / 65535).min(255);
    let b = ((color[2] as u32 * 255 + 32767) / 65535).min(255);
    let a = ((color[3] as u32 * 255 + 32767) / 65535).min(255);
    r | (g << 8) | (b << 16) | (a << 24)
}

impl Meshlets {
    pub fn build_model(instance: &Instance, color_set: u32) -> Result<Self> {
        let mut ranges = Vec::with_capacity(instance.model.primitives.len());
        let mut vertices = Vec::new();
        let mut descriptors = Vec::new();
        let mut vertex_indices = Vec::new();
        let mut triangle_indices = Vec::new();
        let mut positions = Vec::new();
        for mesh in &instance.model.primitives {
            let first = descriptors.len() as u32;
            let vertex_base = vertices.len() as u32;
            if mesh.topology != Topology::Triangles || mesh.vertices.is_empty() || mesh.indices.is_empty() {
                ranges.push([first, 0, vertex_base]);
                continue;
            }
            let colors = mesh.colors.get(&color_set);
            positions.clear();
            positions.reserve(mesh.vertices.len());
            vertices.reserve(mesh.vertices.len());
            for (i, v) in mesh.vertices.iter().enumerate() {
                let color = colors.map_or(v.color, |values| values[i]);
                let packed_rgba = pack_color(color);
                vertices.push(PackedVertex {
                    position_u: [v.position.x, v.position.y, v.position.z, v.uv.x],
                    normal_v: [v.normal.x, v.normal.y, v.normal.z, v.uv.y],
                    tangent: v.tangent.to_array(),
                    color_uv1: [v.uv1.x, v.uv1.y, f32::from_bits(packed_rgba), 0.0],
                });
                positions.push(v.position.to_array());
            }
            let adapter = VertexDataAdapter::new(cast_slice(&positions), size_of::<[f32; 3]>(), 0)
                .map_err(|_| Error::Layout)?;
            let built = build_meshlets(&mesh.indices, &adapter, MAX_VERTICES, MAX_TRIANGLES, 0.5);
            descriptors.reserve(built.len());
            for item in built.iter() {
                let bounds = compute_meshlet_bounds(item, &adapter);
                let v_offset = vertex_indices.len() as u32;
                let t_offset = triangle_indices.len() as u32;
                let v_count = item.vertices.len() as u32;
                let tris = item.triangles.as_chunks::<3>().0;
                let t_count = tris.len() as u32;
                vertex_indices.extend(item.vertices.iter().map(|&v| vertex_base + v));
                for &[a, b, c] in tris {
                    triangle_indices.push(u32::from_le_bytes([a, b, c, 0]));
                }
                descriptors.push(Descriptor {
                    sphere: [bounds.center[0], bounds.center[1], bounds.center[2], bounds.radius],
                    cone: [
                        bounds.cone_axis[0],
                        bounds.cone_axis[1],
                        bounds.cone_axis[2],
                        bounds.cone_cutoff,
                    ],
                    apex: [bounds.cone_apex[0], bounds.cone_apex[1], bounds.cone_apex[2], 0.0],
                    layout: [v_offset, t_offset, v_count, t_count],
                });
            }
            ranges.push([first, descriptors.len() as u32 - first, vertex_base]);
        }
        if descriptors.is_empty() {
            return Err(Error::Layout);
        }
        Ok(Self {
            ranges,
            vertices,
            descriptors,
            vertex_indices,
            triangle_indices,
        })
    }
}
