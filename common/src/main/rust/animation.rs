use crate::document::Document;
use crate::json::{Json, Value};
use crate::material;
use crate::pose::Pose;
use crate::scene::{Model, rotation};
use crate::{Error, Result};
use glam::Quat;

pub struct Animation {
    pub name: String,
    pub duration: f32,
    tracks: Vec<Track>,
}

#[derive(Clone, Copy, PartialEq, Eq, Hash)]
enum Target {
    Translation(usize),
    Rotation(usize),
    Scale(usize),
    Weights(usize),
    Visibility(usize),
    Material(usize, usize, usize),
    Light(usize, usize, usize),
    Camera(usize, usize),
}

#[derive(Clone, Copy, PartialEq)]
enum Interpolation {
    Linear,
    Step,
    Cubic,
}

#[derive(PartialEq)]
struct Track {
    target: Target,
    method: Interpolation,
    times: Vec<f32>,
    values: Vec<f32>,
    width: usize,
}

impl Target {
    fn node(id: usize, path: &str, model: &Model) -> Result<Self> {
        let node = model.nodes.get(id).ok_or(Error::Input)?;
        match path {
            "translation" if node.matrix.is_none() => Ok(Self::Translation(id)),
            "rotation" if node.matrix.is_none() => Ok(Self::Rotation(id)),
            "scale" if node.matrix.is_none() => Ok(Self::Scale(id)),
            "extensions/KHR_node_visibility/visible" => Ok(Self::Visibility(id)),
            "weights" if !node.weights.is_empty() => Ok(Self::Weights(id)),
            _ => Err(Error::Input),
        }
    }

    fn pointer(path: &str, model: &Model) -> Result<Self> {
        let path = path.strip_prefix('/').ok_or(Error::Input)?;
        let (kind, object) =
            if let Some(rest) = path.strip_prefix("extensions/KHR_lights_punctual/lights/") {
                ("lights", rest)
            } else {
                path.split_once('/').ok_or(Error::Input)?
            };
        let (index, key) = object.split_once('/').ok_or(Error::Input)?;
        let id = index.parse::<usize>().map_err(|_| Error::Input)?;
        match kind {
            "nodes" => Self::node(id, key, model),
            "materials" if id < model.materials.len() - 1 => {
                let (at, width) = material::property(key).ok_or(Error::Unsupported)?;
                Ok(Self::Material(id, at, width))
            }
            "lights" if id < model.lights.len() => {
                let (at, width) = match key {
                    "color" => (0, 3),
                    "intensity" => (3, 1),
                    "range" => (4, 1),
                    "spot/innerConeAngle" => (5, 1),
                    "spot/outerConeAngle" => (6, 1),
                    _ => return Err(Error::Unsupported),
                };
                Ok(Self::Light(id, at, width))
            }
            "cameras" if id < model.cameras.len() => {
                let at = match key {
                    "perspective/yfov" | "orthographic/xmag" => 0,
                    "perspective/aspectRatio" | "orthographic/ymag" => 1,
                    "perspective/znear" | "orthographic/znear" => 2,
                    "perspective/zfar" | "orthographic/zfar" => 3,
                    _ => return Err(Error::Unsupported),
                };
                Ok(Self::Camera(id, at))
            }
            _ => Err(Error::Unsupported),
        }
    }

    fn load(target: &Value, model: &Model) -> Result<Self> {
        if let Some(info) = target.extension("KHR_animation_pointer") {
            return Self::pointer(info.text("pointer").ok_or(Error::Input)?, model);
        }
        Self::node(
            target.id("node")?,
            target.text("path").ok_or(Error::Input)?,
            model,
        )
    }

    fn width(self, model: &Model) -> usize {
        match self {
            Self::Translation(_) | Self::Scale(_) => 3,
            Self::Rotation(_) => 4,
            Self::Weights(id) => model.nodes[id].weights.len(),
            Self::Material(_, _, n) | Self::Light(_, _, n) => n,
            Self::Camera(..) | Self::Visibility(_) => 1,
        }
    }

    fn values(self, pose: &mut Pose) -> &mut [f32] {
        match self {
            Self::Translation(id) => pose.local[id].translation.as_mut(),
            Self::Scale(id) => pose.local[id].scale.as_mut(),
            Self::Rotation(id) => {
                bytemuck::cast_slice_mut(std::slice::from_mut(&mut pose.local[id].rotation))
            }
            Self::Visibility(id) => std::slice::from_mut(&mut pose.visibility[id]),
            Self::Weights(id) => &mut pose.weights[id],
            Self::Material(id, at, width) => &mut bytemuck::cast_slice_mut::<_, f32>(
                std::slice::from_mut(&mut pose.surfaces[id]),
            )[at..at + width],
            Self::Light(id, at, width) => &mut pose.lights[id][at..at + width],
            Self::Camera(id, at) => &mut pose.cameras[id][at..at + 1],
        }
    }
}

impl Track {
    fn load(doc: &Document<'_>, sampler: &Value, target: Target, width: usize) -> Result<Self> {
        let method = match sampler.text("interpolation").unwrap_or("LINEAR") {
            "LINEAR" => Interpolation::Linear,
            "STEP" => Interpolation::Step,
            "CUBICSPLINE" => Interpolation::Cubic,
            _ => return Err(Error::Unsupported),
        };
        let input = doc.accessor(sampler.id("input")?)?;
        let output = doc.accessor(sampler.id("output")?)?;
        let count = input.layout.count;
        if input.width() != 1 || input.layout.kind != crate::accessor::FLOAT {
            return Err(Error::Layout);
        }
        let size = (count as usize)
            .checked_mul(width)
            .and_then(|v| v.checked_mul(if method == Interpolation::Cubic { 3 } else { 1 }))
            .ok_or(Error::Capacity)?;
        if output.layout.count as usize * output.width() as usize != size
            || (output.width() as usize != width && !matches!(target, Target::Weights(_)))
        {
            return Err(Error::Layout);
        }
        doc.claim((count as usize + size) * size_of::<f32>())?;
        let mut times = Vec::with_capacity(count as usize);
        for i in 0..count {
            let [t] = input.vector(i)?;
            if t < 0. || times.last().is_some_and(|&last| last >= t) {
                return Err(Error::Input);
            }
            times.push(t);
        }
        let mut values = Vec::with_capacity(size);
        for i in 0..output.layout.count {
            match output.width() {
                1 => values.extend(output.vector::<1>(i)?),
                2 => values.extend(output.vector::<2>(i)?),
                3 => values.extend(output.vector::<3>(i)?),
                4 => values.extend(output.vector::<4>(i)?),
                _ => return Err(Error::Layout),
            }
        }
        if matches!(target, Target::Visibility(_))
            && (method != Interpolation::Step || values.iter().any(|&v| v != 0. && v != 1.))
        {
            return Err(Error::Input);
        }
        if matches!(target, Target::Rotation(_)) {
            for (i, q) in values.as_chunks_mut::<4>().0.iter_mut().enumerate() {
                if method != Interpolation::Cubic || i % 3 == 1 {
                    *q = rotation(*q)?.to_array();
                }
            }
        }
        Ok(Self {
            target,
            method,
            times,
            values,
            width,
        })
    }

    fn key(&self, index: usize) -> &[f32] {
        let base = if self.method == Interpolation::Cubic {
            3 * index + 1
        } else {
            index
        };
        &self.values[base * self.width..(base + 1) * self.width]
    }

    fn sample(&self, time: f32, pose: &mut Pose) -> Result<()> {
        let dst = self.target.values(pose);
        let right = self.times.partition_point(|&t| t <= time);
        let left = right.saturating_sub(1);
        if right == 0 || right == self.times.len() || self.method == Interpolation::Step {
            dst.copy_from_slice(self.key(left));
            return Ok(());
        }
        let span = self.times[right] - self.times[left];
        let t = (time - self.times[left]) / span;
        let a = self.key(left);
        let b = self.key(right);
        let quaternion = matches!(self.target, Target::Rotation(_));
        if self.method == Interpolation::Cubic {
            let t2 = t * t;
            let t3 = t2 * t;
            let p = (left * 3 + 2) * self.width;
            let q = right * 3 * self.width;
            for i in 0..self.width {
                dst[i] = (2. * t3 - 3. * t2 + 1.) * a[i]
                    + (t3 - 2. * t2 + t) * span * self.values[p + i]
                    + (3. * t2 - 2. * t3) * b[i]
                    + (t3 - t2) * span * self.values[q + i];
            }
            if quaternion {
                let result = rotation([dst[0], dst[1], dst[2], dst[3]])?;
                dst.copy_from_slice(&result.to_array());
            }
        } else if quaternion {
            let result = Quat::from_slice(a).slerp(Quat::from_slice(b), t);
            dst.copy_from_slice(&result.to_array());
        } else {
            for i in 0..self.width {
                dst[i] = a[i] + (b[i] - a[i]) * t;
            }
        }
        if !dst.iter().all(|x| x.is_finite()) {
            return Err(Error::Input);
        }
        Ok(())
    }
}

impl Animation {
    pub(crate) fn load(
        doc: &Document<'_>,
        item: &Value,
        index: usize,
        model: &Model,
    ) -> Result<Self> {
        let mut tracks = Vec::new();
        let mut duration = 0f32;
        let mut targets = std::collections::HashMap::new();
        for channel in item.list("channels")? {
            let target = Target::load(channel.required("target")?, model)?;
            let sampler = item.entry("samplers", channel.id("sampler")?)?;
            let track = Track::load(doc, sampler, target, target.width(model))?;
            if let Some(&existing) = targets.get(&target) {
                if tracks[existing] != track {
                    return Err(Error::Input);
                }
                continue;
            }
            targets.insert(target, tracks.len());
            duration = duration.max(*track.times.last().ok_or(Error::Input)?);
            tracks.push(track);
        }
        let name = item
            .text("name")
            .map(str::to_owned)
            .unwrap_or_else(|| format!("Animation {index}"));
        Ok(Self {
            name,
            duration,
            tracks,
        })
    }

    pub(crate) fn sample(&self, time: f32, pose: &mut Pose) -> Result<()> {
        for track in &self.tracks {
            track.sample(time, pose)?;
        }
        Ok(())
    }
}
