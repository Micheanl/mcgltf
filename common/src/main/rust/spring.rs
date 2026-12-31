use crate::{Error, Result};
use glam::{DVec3, Vec3};
use std::collections::HashMap;
use std::f64::consts::TAU;

#[derive(Default)]
pub(crate) struct Springs {
    current: HashMap<usize, State>,
    pending: HashMap<usize, State>,
}

#[derive(Clone, Copy)]
struct State {
    seconds: f64,
    position: DVec3,
    velocity: DVec3,
}

impl State {
    fn at(seconds: f64, position: DVec3) -> Self {
        Self {
            seconds,
            position,
            velocity: DVec3::ZERO,
        }
    }

    fn advance(self, seconds: f64, target: DVec3, frequency: f32) -> Self {
        let elapsed = seconds - self.seconds;
        if elapsed == 0. {
            return self;
        }
        let omega = TAU * f64::from(frequency);
        let decay = (-omega * elapsed).exp();
        if elapsed < 0. || decay == 0. {
            return Self::at(seconds, target);
        }
        let error = self.position - target;
        let rate = self.velocity + omega * error;
        Self {
            seconds,
            position: target + (error + rate * elapsed) * decay,
            velocity: (self.velocity - rate * (omega * elapsed)) * decay,
        }
    }
}

impl Springs {
    pub fn begin(&mut self) {
        self.pending.clear();
    }

    pub fn sample(
        &mut self,
        node: usize,
        seconds: f64,
        target: Vec3,
        frequency: f32,
    ) -> Result<Vec3> {
        let target = target.as_dvec3();
        let next = self.current.get(&node).map_or_else(
            || State::at(seconds, target),
            |state| state.advance(seconds, target, frequency),
        );
        let position = next.position.as_vec3();
        if !position.is_finite()
            || !next.velocity.is_finite()
            || self.pending.insert(node, next).is_some()
        {
            return Err(Error::Input);
        }
        Ok(position)
    }

    pub fn commit(&mut self) {
        std::mem::swap(&mut self.current, &mut self.pending);
    }
}

#[derive(Clone, Copy)]
pub(crate) struct Collider {
    pub node: usize,
    pub start: Vec3,
    pub end: Vec3,
    pub radius: f32,
}

#[derive(Clone, Copy)]
pub(crate) struct Dynamics {
    pub acceleration: Vec3,
    pub radius: f32,
    pub first: usize,
    pub count: usize,
}

impl Springs {
    pub fn constrain(
        &mut self,
        node: usize,
        tip: Vec3,
        frequency: f32,
        dynamics: Dynamics,
        colliders: &[Collider],
        world: &[glam::Mat4],
    ) -> Result<Vec3> {
        let state = self.pending.get_mut(&node).ok_or(Error::Input)?;
        let matrix = world[node];
        let pivot = matrix.w_axis.truncate().as_dvec3();
        let rest = tip.as_dvec3() - pivot;
        let length = rest.length();
        if length <= f64::EPSILON {
            return Ok(tip);
        }
        let force = dynamics.acceleration.as_dvec3() / (TAU * f64::from(frequency)).powi(2);
        let axis = rest / length;
        let mut direction = (state.position + force - pivot).normalize_or(axis);
        let radius = f64::from(dynamics.radius) * scale(matrix);
        let contacts = &colliders[dynamics.first..dynamics.first + dynamics.count];
        const CONTACT_PASSES: usize = 4;
        for _ in 0..CONTACT_PASSES {
            let mut changed = false;
            for collider in contacts {
                let basis = world[collider.node];
                let a = basis.transform_point3(collider.start).as_dvec3();
                let b = basis.transform_point3(collider.end).as_dvec3();
                let line = b - a;
                let point = pivot + direction * length;
                let t = if line.length_squared() == 0. {
                    0.
                } else {
                    ((point - a).dot(line) / line.length_squared()).clamp(0., 1.)
                };
                let center = a + t * line;
                let limit = radius + f64::from(collider.radius) * scale(basis);
                if point.distance_squared(center) >= limit * limit {
                    continue;
                }
                let toward = center - pivot;
                let distance = toward.length();
                if distance <= f64::EPSILON {
                    continue;
                }
                let pole = toward / distance;
                let cosine = ((length * length + distance * distance - limit * limit)
                    / (2. * length * distance))
                    .clamp(-1., 1.);
                let side = direction
                    .reject_from_normalized(pole)
                    .try_normalize()
                    .or_else(|| axis.reject_from_normalized(pole).try_normalize())
                    .unwrap_or_else(|| pole.any_orthonormal_vector());
                direction = pole * cosine + side * (1. - cosine * cosine).sqrt();
                let normal = (pivot + direction * length - center).normalize_or(-pole);
                state.velocity -= normal * state.velocity.dot(normal).min(0.);
                changed = true;
            }
            if !changed {
                break;
            }
        }
        let position = pivot + direction * length;
        state.position = position - force;
        state.velocity = state.velocity.reject_from_normalized(direction);
        let result = position.as_vec3();
        if !result.is_finite() || !state.velocity.is_finite() || !state.position.is_finite() {
            return Err(Error::Input);
        }
        Ok(result)
    }
}

fn scale(transform: glam::Mat4) -> f64 {
    [transform.x_axis, transform.y_axis, transform.z_axis]
        .into_iter()
        .map(|column| column.truncate().as_dvec3().length_squared())
        .fold(0., f64::max)
        .sqrt()
}
