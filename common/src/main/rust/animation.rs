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

#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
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
            Self::Weights(id) => &mut pose.channels.weights[id],
            Self::Material(id, at, width) => &mut bytemuck::cast_slice_mut::<_, f32>(
                std::slice::from_mut(&mut pose.channels.surfaces[id]),
            )[at..at + width],
            Self::Light(id, at, width) => &mut pose.channels.lights[id][at..at + width],
            Self::Camera(id, at) => &mut pose.channels.cameras[id][at..at + 1],
        }
    }

    fn rest(self, model: &Model) -> &[f32] {
        match self {
            Self::Translation(id) => model.nodes[id].transform.translation.as_ref(),
            Self::Scale(id) => model.nodes[id].transform.scale.as_ref(),
            Self::Rotation(id) => model.nodes[id].transform.rotation.as_ref(),
            Self::Weights(id) => &model.nodes[id].weights,
            Self::Visibility(id) => {
                if model.nodes[id].visible {
                    &[1.]
                } else {
                    &[0.]
                }
            }
            Self::Material(id, at, width) => {
                &bytemuck::cast_slice::<_, f32>(std::slice::from_ref(&model.materials[id].surface))
                    [at..at + width]
            }
            Self::Light(id, at, width) => &model.lights[id].parameters[at..at + width],
            Self::Camera(id, at) => &model.cameras[id].parameters[at..at + 1],
        }
    }

    fn included(self, mask: &[u32]) -> bool {
        if mask.is_empty() {
            return true;
        }
        match self {
            Self::Translation(id)
            | Self::Rotation(id)
            | Self::Scale(id)
            | Self::Weights(id)
            | Self::Visibility(id) => mask
                .get(id / 32)
                .is_some_and(|bits| bits & (1 << (id % 32)) != 0),
            Self::Light(..) | Self::Camera(..) | Self::Material(..) => false,
        }
    }

    fn mix(
        self,
        dst: &mut [f32],
        src: &[f32],
        weight: f32,
        reference: Option<&[f32]>,
    ) -> Result<()> {
        if weight == 0. {
            return Ok(());
        }
        if weight == 1. && reference.is_none() {
            dst.copy_from_slice(src);
        } else if matches!(self, Self::Rotation(_)) {
            let current = Quat::from_slice(dst);
            let sample = Quat::from_slice(src);
            let next = match reference {
                None => current.slerp(sample, weight),
                Some(rest) => {
                    let delta = Quat::from_slice(rest).conjugate() * sample;
                    current * Quat::IDENTITY.slerp(delta.normalize(), weight)
                }
            };
            dst.copy_from_slice(&rotation(next.to_array())?.to_array());
        } else if matches!(self, Self::Visibility(_)) {
            if weight >= 0.5 && reference != Some(src) {
                dst.copy_from_slice(src);
            }
        } else {
            for (i, (value, &sample)) in dst.iter_mut().zip(src).enumerate() {
                let base = reference.map_or(*value, |v| v[i]);
                if base == sample {
                    continue;
                }
                if !base.is_finite() || !sample.is_finite() {
                    if weight >= 0.5 {
                        *value = sample;
                    }
                    continue;
                }
                *value += (sample - base) * weight;
                if !value.is_finite() {
                    return Err(Error::Input);
                }
            }
        }
        Ok(())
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

    fn sample(&self, time: f32, dst: &mut [f32]) -> Result<()> {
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
        tracks.sort_unstable_by_key(|track| track.target);
        Ok(Self {
            name,
            duration,
            tracks,
        })
    }

    pub(crate) fn sample(&self, time: f32, pose: &mut Pose) -> Result<()> {
        for track in &self.tracks {
            track.sample(time, track.target.values(pose))?;
        }
        Ok(())
    }
}

pub(crate) struct Layer<'a> {
    pub clip: &'a Animation,
    pub time: f32,
    pub weight: f32,
    pub additive: bool,
    pub mask: &'a [u32],
    pub transition: Option<(&'a Animation, f32, f32)>,
}

impl Layer<'_> {
    pub fn apply(&self, model: &Model, pose: &mut Pose, scratch: &mut Vec<f32>) -> Result<()> {
        if self.weight == 0. {
            return Ok(());
        }
        let mut source = self.clip.tracks.iter().peekable();
        let mut destination = self
            .transition
            .map_or(&[][..], |(clip, _, _)| &clip.tracks)
            .iter()
            .peekable();
        while let Some(target) = source
            .peek()
            .map(|track| track.target)
            .into_iter()
            .chain(destination.peek().map(|track| track.target))
            .min()
        {
            let from = source.next_if(|track| track.target == target);
            let to = destination.next_if(|track| track.target == target);
            if !target.included(self.mask) {
                continue;
            }
            let dst = target.values(pose);
            if self.transition.is_none() && self.weight == 1. && !self.additive {
                from.ok_or(Error::Input)?.sample(self.time, dst)?;
                continue;
            }
            let width = dst.len();
            if scratch.len() < 2 * width {
                scratch.resize(2 * width, 0.);
            }
            let (left, right) = scratch[..2 * width].split_at_mut(width);
            let rest = self.additive.then(|| target.rest(model));
            match from {
                Some(track) => track.sample(self.time, left)?,
                None => left.copy_from_slice(rest.unwrap_or(dst)),
            }
            if let Some((_, time, progress)) = self.transition {
                match to {
                    Some(track) => track.sample(time, right)?,
                    None => right.copy_from_slice(rest.unwrap_or(dst)),
                }
                target.mix(left, right, progress, None)?;
            }
            target.mix(dst, left, self.weight, rest)?;
        }
        Ok(())
    }
}
