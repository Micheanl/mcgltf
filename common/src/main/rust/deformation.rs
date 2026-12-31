use crate::{Error, Primitive, Result, Topology};
use glam::Vec3;

impl Primitive {
    pub(crate) fn write_picking(
        &self,
        joints: &[usize],
        node: usize,
        output: &mut [u32],
    ) -> Result<()> {
        let width = match self.topology {
            Topology::Points => 1,
            Topology::Lines => 2,
            Topology::Triangles => 3,
        };
        let fallback = joints.len();
        let mut scores = vec![0_f64; joints.len()];
        let mut counts = vec![0_usize; joints.len() + 1];
        let mut touched = Vec::new();
        let mut owners = Vec::with_capacity(self.indices.len() / width);
        // Each corner contributes equally, even if its weights were not normalized by the exporter.
        for face in self.indices.chunks_exact(width) {
            for &vertex in face {
                let influences = self.skin.iter().map(|set| &set[vertex as usize]);
                let total: f64 = influences
                    .clone()
                    .flat_map(|v| v.weights)
                    .map(f64::from)
                    .sum();
                if total == 0. {
                    continue;
                }
                for influence in influences {
                    for (joint, weight) in influence.joints.into_iter().zip(influence.weights) {
                        if weight == 0. {
                            continue;
                        }
                        let index = joint as usize;
                        if scores[index] == 0. {
                            touched.push(index);
                        }
                        scores[index] += f64::from(weight) / total;
                    }
                }
            }
            let mut owner = fallback;
            let mut best = 0.;
            for joint in touched.drain(..) {
                let score = std::mem::take(&mut scores[joint]);
                if score > best || (score == best && joint < owner) {
                    owner = joint;
                    best = score;
                }
            }
            counts[owner] += width;
            owners.push(owner);
        }
        let groups = counts.iter().filter(|&&count| count != 0).count();
        if output.len() < 1 + groups * 2 + self.indices.len() {
            return Err(Error::Capacity);
        }
        output[0] = groups as u32;
        let mut cursor = 1;
        for (index, entry) in counts.iter_mut().enumerate() {
            if *entry == 0 {
                continue;
            }
            let count = *entry;
            output[cursor] = joints.get(index).copied().unwrap_or(node) as u32;
            output[cursor + 1] = count as u32;
            *entry = cursor + 2;
            cursor += 2 + count;
        }
        for (face, owner) in self.indices.chunks_exact(width).zip(owners) {
            let offset = &mut counts[owner];
            output[*offset..*offset + width].copy_from_slice(face);
            *offset += width;
        }
        Ok(())
    }

    fn stride(&self, tangents: bool) -> usize {
        1 + usize::from(self.topology == Topology::Lines)
            + self.coordinates.len().div_ceil(2)
            + 2 * (self.skin.len() + self.morphs.len())
            + usize::from(tangents) * (1 + self.morphs.len())
    }

    pub(crate) fn storage(&self, tangents: bool) -> Option<usize> {
        let count = if self.topology == Topology::Lines {
            self.indices.len()
        } else {
            self.vertices.len()
        };
        let bytes = self
            .stride(tangents)
            .checked_mul(count)?
            .checked_mul(size_of::<[f32; 4]>())?;
        (bytes <= 512 << 20).then_some(bytes)
    }

    pub(crate) fn write_geometry(&self, destination: &mut [u8], tangents: bool) -> Result<()> {
        let texels: &mut [[f32; 4]] =
            bytemuck::try_cast_slice_mut(destination).map_err(|_| Error::Layout)?;
        let lines = self.topology == Topology::Lines;
        for (i, row) in texels.chunks_exact_mut(self.stride(tangents)).enumerate() {
            let index = if lines { self.indices[i] as usize } else { i };
            let vertex = &self.vertices[index];
            let mut at = 0;
            let mut emit = |value| {
                row[at] = value;
                at += 1;
            };
            emit([vertex.uv.x, vertex.uv.y, vertex.uv1.x, vertex.uv1.y]);
            if lines {
                emit(vertex.position.extend(1.).to_array());
            }
            for set in &self.skin {
                emit(set[index].joints.map(f32::from));
                emit(set[index].weights);
            }
            for target in &self.morphs {
                for deltas in [&target.positions, &target.normals] {
                    emit(
                        deltas
                            .get(index)
                            .copied()
                            .unwrap_or(Vec3::ZERO)
                            .extend(0.)
                            .to_array(),
                    );
                }
            }
            if tangents {
                emit(vertex.tangent.to_array());
                for target in &self.morphs {
                    let delta = target.tangents.get(index).copied().unwrap_or(Vec3::ZERO);
                    emit(delta.extend(0.).to_array());
                }
            }
            let mut sets = self.coordinates.values();
            while let Some(first) = sets.next() {
                let a = first[index];
                let b = sets.next().map(|second| second[index]).unwrap_or_default();
                emit([a.x, a.y, b.x, b.y]);
            }
        }
        Ok(())
    }
}
