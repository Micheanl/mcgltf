use crate::{Error, Primitive, Result};
use glam::Vec3;

pub(crate) struct Geometry {
    pub groups: usize,
    pub targets: usize,
    pub texels: Vec<[f32; 4]>,
}

impl Geometry {
    pub fn new(part: &Primitive) -> Result<Self> {
        let groups = part.skin.len();
        let targets = part.morphs.len();
        let stride = 1 + groups * 2 + targets * 2;
        let size = stride
            .checked_mul(part.vertices.len())
            .ok_or(Error::Capacity)?;
        if size > (512 << 20) / size_of::<[f32; 4]>() {
            return Err(Error::Capacity);
        }
        let mut texels = Vec::with_capacity(size);
        for (index, vertex) in part.vertices.iter().enumerate() {
            texels.push([vertex.uv.x, vertex.uv.y, vertex.uv1.x, vertex.uv1.y]);
            for set in &part.skin {
                texels.push(set[index].joints.map(f32::from));
                texels.push(set[index].weights);
            }
            for target in &part.morphs {
                for deltas in [&target.positions, &target.normals] {
                    let delta = deltas.get(index).copied().unwrap_or(Vec3::ZERO);
                    texels.push(delta.extend(0.).to_array());
                }
            }
        }
        Ok(Self {
            groups,
            targets,
            texels,
        })
    }
}
