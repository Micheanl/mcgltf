use crate::{Error, Primitive, Result};
use glam::{Mat4, Vec3};
use std::collections::BTreeMap;

#[derive(Clone, Copy)]
pub(crate) struct Bounds {
    min: Vec3,
    max: Vec3,
}

impl Default for Bounds {
    fn default() -> Self {
        Self {
            min: Vec3::MAX,
            max: Vec3::MIN,
        }
    }
}

impl Bounds {
    pub fn include(&mut self, point: Vec3) {
        self.min = self.min.min(point);
        self.max = self.max.max(point);
    }

    pub fn limits(self) -> (Vec3, Vec3) {
        (self.min, self.max)
    }

    fn add(self, other: Self) -> Self {
        Self {
            min: self.min + other.min,
            max: self.max + other.max,
        }
    }

    fn scaled(self, weight: f32) -> Self {
        let a = self.min * weight;
        let b = self.max * weight;
        Self {
            min: a.min(b),
            max: a.max(b),
        }
    }

    fn transformed(self, matrix: Mat4) -> Self {
        let origin = matrix.w_axis.truncate();
        let mut result = Self {
            min: origin,
            max: origin,
        };
        for (axis, column) in [matrix.x_axis, matrix.y_axis, matrix.z_axis]
            .iter()
            .enumerate()
        {
            let a = column.truncate() * self.min[axis];
            let b = column.truncate() * self.max[axis];
            result.min += a.min(b);
            result.max += a.max(b);
        }
        result
    }
}

pub(crate) struct Envelope {
    joints: Vec<(u16, Bounds)>,
    unweighted: Option<Bounds>,
    deltas: Vec<Bounds>,
}

impl Envelope {
    fn new(part: &Primitive) -> Self {
        let mut joints = BTreeMap::<u16, Bounds>::new();
        let mut unweighted = None;
        if !part.skin.is_empty() {
            for (i, vertex) in part.vertices.iter().enumerate() {
                let mut weighted = false;
                for group in &part.skin {
                    let influence = group[i];
                    for (joint, weight) in influence.joints.into_iter().zip(influence.weights) {
                        if weight > 0. {
                            joints.entry(joint).or_default().include(vertex.position);
                            weighted = true;
                        }
                    }
                }
                if !weighted {
                    unweighted
                        .get_or_insert_with(Bounds::default)
                        .include(vertex.position);
                }
            }
        }
        let deltas = part
            .morphs
            .iter()
            .map(|target| {
                let mut range = Bounds {
                    min: Vec3::ZERO,
                    max: Vec3::ZERO,
                };
                for &delta in &target.positions {
                    range.include(delta);
                }
                range
            })
            .collect();
        Self {
            joints: joints.into_iter().collect(),
            unweighted,
            deltas,
        }
    }
}

impl Primitive {
    pub(crate) fn posed_bounds(
        &self,
        palette: Option<&[Mat4]>,
        weights: &[f32],
    ) -> Result<(Vec3, Vec3)> {
        let envelope = self.envelope.get_or_init(|| Envelope::new(self));
        let mut offset = Bounds {
            min: Vec3::ZERO,
            max: Vec3::ZERO,
        };
        for (&range, &weight) in envelope.deltas.iter().zip(weights) {
            offset = offset.add(range.scaled(weight));
        }
        let bounds = match palette {
            None => Bounds {
                min: self.min,
                max: self.max,
            }
            .add(offset),
            Some(matrices) => {
                // Normalized skin weights keep each point inside the union's convex hull.
                let mut combined = envelope
                    .unweighted
                    .map(|b| b.add(offset))
                    .unwrap_or_default();
                for &(joint, range) in &envelope.joints {
                    let b = range.add(offset).transformed(matrices[joint as usize]);
                    combined.include(b.min);
                    combined.include(b.max);
                }
                combined
            }
        };
        if !bounds.min.is_finite() || !bounds.max.is_finite() {
            return Err(Error::Input);
        }
        Ok(bounds.limits())
    }
}
