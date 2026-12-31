use crate::bounds::Bounds;
use crate::geometry::{Primitive, Vertex};
use crate::lighting::{Lights, Record};
use crate::material::Surface;
use crate::rig::Frame;
use crate::scene::Transform;
use crate::{Error, Model, Result};
use glam::{Mat3, Mat4, Vec3};
use std::sync::Arc;

#[derive(Clone)]
pub(crate) struct Channels {
    pub weights: Vec<Vec<f32>>,
    pub surfaces: Vec<Surface>,
    pub lights: Vec<[f32; 8]>,
    pub cameras: Vec<[f32; 4]>,
}

impl Channels {
    fn new(model: &Model) -> Self {
        Self {
            weights: model.nodes.iter().map(|n| n.weights.clone()).collect(),
            surfaces: model.materials.iter().map(|m| m.surface).collect(),
            lights: model.lights.iter().map(|l| l.parameters).collect(),
            cameras: model.cameras.iter().map(|c| c.parameters).collect(),
        }
    }
}

pub(crate) struct Pose {
    pub local: Vec<Transform>,
    pub visibility: Vec<f32>,
    pub channels: Channels,
}

impl Pose {
    pub fn new(model: &Model) -> Self {
        Self {
            visibility: model
                .nodes
                .iter()
                .map(|n| u8::from(n.visible) as f32)
                .collect(),
            local: model.nodes.iter().map(|n| n.transform).collect(),
            channels: Channels::new(model),
        }
    }

    pub fn reset(&mut self, model: &Model) {
        for (i, node) in model.nodes.iter().enumerate() {
            self.local[i] = node.transform;
            self.visibility[i] = u8::from(node.visible) as f32;
            self.channels.weights[i].copy_from_slice(&node.weights);
        }
        for (dst, m) in self.channels.surfaces.iter_mut().zip(&model.materials) {
            *dst = m.surface;
        }
        for (dst, l) in self.channels.lights.iter_mut().zip(&model.lights) {
            *dst = l.parameters;
        }
        for (dst, c) in self.channels.cameras.iter_mut().zip(&model.cameras) {
            *dst = c.parameters;
        }
    }
}

pub struct Batch {
    pub node: usize,
    pub primitive: usize,
    pub material: usize,
    material_override: Option<usize>,
    pub(crate) revision: u64,
    dirty: bool,
    measured: bool,
    pub transforms: Vec<Mat4>,
    pub vertices: Vec<Vertex>,
    pub(crate) vertex_bytes: usize,
    pub min: Vec3,
    pub max: Vec3,
}

impl Batch {
    fn invalidate_vertices(&mut self) {
        self.dirty = true;
        self.measured = false;
        self.revision = self.revision.wrapping_add(1);
    }

    fn select_material(&mut self, model: &Model, variant: Option<usize>) {
        let part = &model.primitives[self.primitive];
        self.material = self.material_override.unwrap_or_else(|| {
            variant
                .and_then(|id| part.variants.iter().find(|entry| entry.0 == id))
                .map_or(part.material, |entry| entry.1)
        });
    }
}

struct Weight {
    node: usize,
    target: usize,
    sampled: f32,
    value: f32,
}

pub struct Instance {
    pub model: Arc<Model>,
    pub scene: usize,
    pub world: Vec<Mat4>,
    pub batches: Vec<Batch>,
    pub visible: Vec<u8>,
    pub(crate) masked_parts: Vec<u8>,
    pub(crate) masked_skins: Vec<u8>,
    in_scene: Vec<bool>,
    pub(crate) placements: Box<[Mat4]>,
    light_nodes: Vec<(usize, usize)>,
    pub(crate) pose: Channels,
    pub(crate) palettes: Vec<Vec<Mat4>>,
    pub(crate) lighting: Lights,
    overrides: Vec<Weight>,
    variant: Option<usize>,
    frame: Frame,
}

pub(crate) struct Snapshot {
    pub model: Arc<Model>,
    scene: usize,
    world: Vec<Mat4>,
    visible: Vec<u8>,
    masked: Vec<u8>,
    placements: Box<[Mat4]>,
    channels: Channels,
    materials: Vec<Option<usize>>,
    variant: Option<usize>,
}

impl Instance {
    pub(crate) fn snapshot_bytes(&self) -> usize {
        size_of::<Snapshot>()
            + self.world.len() * (size_of::<Mat4>() + 2 + size_of::<Vec<f32>>())
            + self.placements.len() * size_of::<Mat4>()
            + self
                .pose
                .weights
                .iter()
                .map(|weights| size_of_val(weights.as_slice()))
                .sum::<usize>()
            + size_of_val(self.pose.surfaces.as_slice())
            + size_of_val(self.pose.lights.as_slice())
            + size_of_val(self.pose.cameras.as_slice())
            + self.batches.len() * size_of::<Option<usize>>()
    }

    pub(crate) fn snapshot(&self) -> Snapshot {
        Snapshot {
            model: self.model.clone(),
            scene: self.scene,
            world: self.world.clone(),
            visible: self.visible.clone(),
            masked: self.masked_parts.clone(),
            placements: self.placements.clone(),
            channels: self.pose.clone(),
            materials: self
                .batches
                .iter()
                .map(|batch| batch.material_override)
                .collect(),
            variant: self.variant,
        }
    }

    pub(crate) fn restore(&mut self, saved: &Snapshot) -> Result<()> {
        if !Arc::ptr_eq(&self.model, &saved.model)
            || self.scene != saved.scene
            || self.placements.len() != saved.placements.len()
        {
            return Err(Error::Layout);
        }
        self.world.copy_from_slice(&saved.world);
        self.visible.copy_from_slice(&saved.visible);
        self.masked_parts.copy_from_slice(&saved.masked);
        self.placements.copy_from_slice(&saved.placements);
        self.pose.surfaces.copy_from_slice(&saved.channels.surfaces);
        self.pose.lights.copy_from_slice(&saved.channels.lights);
        self.pose.cameras.copy_from_slice(&saved.channels.cameras);
        self.overrides.clear();
        for (id, weights) in saved.channels.weights.iter().enumerate() {
            self.frame.morphs[id] = self.pose.weights[id] != *weights;
            if self.frame.morphs[id] {
                self.pose.weights[id].copy_from_slice(weights);
            }
        }
        self.variant = saved.variant;
        for (batch, &material) in self.batches.iter_mut().zip(&saved.materials) {
            batch.material_override = material;
            batch.select_material(&self.model, self.variant);
            self.frame.materials[batch.node] = material;
        }
        self.refresh();
        Ok(())
    }

    pub fn new(model: Arc<Model>, scene: usize) -> Result<Self> {
        Self::repeated(model, scene, 1)
    }

    pub fn repeated(model: Arc<Model>, scene: usize, count: usize) -> Result<Self> {
        let mut instance = Self::prepare(model, scene, count)?;
        instance.deform()?;
        Ok(instance)
    }

    pub(crate) fn prepare(model: Arc<Model>, scene: usize, count: usize) -> Result<Self> {
        let limit = 1024 << 20;
        if count == 0 || count > limit / size_of::<Mat4>() {
            return Err(Error::Capacity);
        }
        let roots = &model.scenes.get(scene).ok_or(Error::Input)?.roots;
        let mut visible = vec![false; model.nodes.len()];
        for &id in roots {
            visible[id] = true;
        }
        let mut batches = Vec::new();
        let mut size = count * size_of::<Mat4>();
        let mut light_nodes = Vec::new();
        for &id in &model.order {
            let node = &model.nodes[id];
            if let Some(parent) = node.parent {
                visible[id] = visible[parent];
            }
            if !visible[id] {
                continue;
            }
            if let Some(light) = node.light {
                light_nodes.push((id, light));
            }
            let Some(mesh) = node.mesh else { continue };
            for primitive in model.meshes[mesh].parts.clone() {
                let part = &model.primitives[primitive];
                let dynamic = node.skin.is_some() || !part.morphs.is_empty();
                let vertices = if dynamic { part.vertices.len() } else { 0 };
                let copies = node
                    .instances
                    .len()
                    .max(1)
                    .checked_mul(count)
                    .ok_or(Error::Capacity)?;
                size = size.saturating_add(
                    vertices * size_of::<Vertex>()
                        + copies * size_of::<Mat4>()
                        + size_of::<Batch>(),
                );
                if size > limit {
                    return Err(Error::Capacity);
                }
                batches.push(Batch {
                    node: id,
                    primitive,
                    material: part.material,
                    material_override: None,
                    revision: 0,
                    dirty: dynamic,
                    measured: !dynamic,
                    transforms: vec![Mat4::IDENTITY; copies],
                    vertices: Vec::new(),
                    vertex_bytes: vertices * size_of::<Vertex>(),
                    min: part.min,
                    max: part.max,
                });
            }
        }
        let mut instance = Self {
            pose: Channels::new(&model),
            frame: Frame::new(&model),
            world: vec![Mat4::IDENTITY; model.nodes.len()],
            palettes: model
                .skins
                .iter()
                .map(|s| vec![Mat4::IDENTITY; s.joints.len()])
                .collect(),
            visible: vec![0; visible.len()],
            masked_parts: vec![0; visible.len()],
            masked_skins: vec![0; model.skins.len()],
            lighting: Lights::new(
                light_nodes
                    .len()
                    .checked_mul(count)
                    .ok_or(Error::Capacity)?,
                limit - size,
            )?,
            light_nodes,
            placements: vec![Mat4::IDENTITY; count].into_boxed_slice(),
            model,
            scene,
            in_scene: visible,
            batches,
            overrides: Vec::new(),
            variant: None,
        };
        instance.sample_pose(None, 0.)?;
        Ok(instance)
    }

    pub fn material(&self, index: usize) -> Option<&Surface> {
        self.pose.surfaces.get(index)
    }

    pub fn vertices(&self, index: usize) -> Option<&[Vertex]> {
        let batch = self.batches.get(index)?;
        if batch.vertices.is_empty() {
            Some(&self.model.primitives[batch.primitive].vertices)
        } else {
            Some(&batch.vertices)
        }
    }

    pub fn set_variant(&mut self, variant: Option<usize>) -> Result<()> {
        if variant.is_some_and(|id| id >= self.model.variants.len()) {
            return Err(Error::Input);
        }
        for batch in &mut self.batches {
            batch.select_material(&self.model, variant);
        }
        self.variant = variant;
        Ok(())
    }

    pub fn variant(&self) -> Option<usize> {
        self.variant
    }

    pub fn set_weight(&mut self, node: usize, target: usize, value: Option<f32>) -> Result<()> {
        self.override_weight(node, target, value)?;
        self.deform()
    }

    pub(crate) fn override_weight(
        &mut self,
        node: usize,
        target: usize,
        value: Option<f32>,
    ) -> Result<bool> {
        let current = self
            .pose
            .weights
            .get_mut(node)
            .and_then(|weights| weights.get_mut(target))
            .ok_or(Error::Input)?;
        let index = self
            .overrides
            .iter()
            .position(|entry| entry.node == node && entry.target == target);
        let next = match (index, value) {
            (_, Some(weight)) if !weight.is_finite() => return Err(Error::Input),
            (None, None) => return Ok(false),
            (Some(i), None) => self.overrides.swap_remove(i).sampled,
            (Some(i), Some(weight)) => {
                self.overrides[i].value = weight;
                weight
            }
            (None, Some(weight)) => {
                self.overrides.push(Weight {
                    node,
                    target,
                    sampled: *current,
                    value: weight,
                });
                weight
            }
        };
        if next == *current {
            return Ok(false);
        }
        *current = next;
        for batch in &mut self.batches {
            if batch.node == node {
                batch.invalidate_vertices();
            }
        }
        Ok(true)
    }

    pub fn sample(&mut self, clip: Option<usize>, seconds: f32) -> Result<()> {
        self.sample_pose(clip, seconds)?;
        self.deform()
    }

    pub(crate) fn sample_pose(&mut self, clip: Option<usize>, seconds: f32) -> Result<()> {
        self.compose(clip, seconds, &[])
    }

    pub(crate) fn compose(&mut self, clip: Option<usize>, seconds: f32, data: &[u8]) -> Result<()> {
        let model = &self.model;
        let frame = &mut self.frame;
        frame.evaluate(model, clip, seconds, data)?;
        for entry in &mut self.overrides {
            let sampled = &mut frame.pose.channels.weights[entry.node][entry.target];
            entry.sampled = *sampled;
            *sampled = entry.value;
        }
        self.pose
            .surfaces
            .copy_from_slice(&frame.pose.channels.surfaces);
        self.pose
            .lights
            .copy_from_slice(&frame.pose.channels.lights);
        self.pose
            .cameras
            .copy_from_slice(&frame.pose.channels.cameras);
        self.world.copy_from_slice(&frame.world);
        // A solid base color has no UV of its own. Use the first mapped layer
        // for both the emitted coordinates and the shader pack's texture space.
        for surface in &mut self.pose.surfaces {
            let [color, layers @ ..] = &mut surface.maps;
            if color.texture < 0.
                && let Some(layer) = layers.iter().find(|m| m.texture >= 0.)
            {
                *color = crate::material::TextureMap {
                    texture: -1.,
                    sampling: 0.,
                    ..*layer
                };
            }
        }
        for &id in &self.model.order {
            let node = &self.model.nodes[id];
            // Only explicit part masks remove weighted faces. A glTF visibility channel
            // on a joint still leaves meshes that reference its skin intact.
            let hidden = &frame.hidden[id];
            let inherited = node
                .parent
                .is_some_and(|parent| self.masked_parts[parent] & 2 != 0);
            self.masked_parts[id] = if inherited || hidden.subtree {
                3
            } else {
                u8::from(hidden.mesh) | (u8::from(hidden.children) << 1)
            };
            let active = self.in_scene[id]
                && frame.pose.visibility[id] != 0.
                && node.parent.is_none_or(|parent| {
                    self.visible[parent] != 0 && !frame.hidden[parent].children
                });
            self.visible[id] = match (active, frame.hidden[id].mesh) {
                (false, _) => 0,
                (true, false) => 1,
                (true, true) => 2,
            };
            let next = &frame.pose.channels.weights[id];
            frame.morphs[id] = self.pose.weights[id] != *next;
            if frame.morphs[id] {
                self.pose.weights[id].copy_from_slice(next);
            }
        }
        self.refresh();
        Ok(())
    }

    fn refresh(&mut self) {
        let model = &self.model;
        let frame = &mut self.frame;
        for (id, skin) in model.skins.iter().enumerate() {
            let palette = &mut self.palettes[id];
            frame.skins[id] = false;
            self.masked_skins[id] = 0;
            for (i, matrix) in palette.iter_mut().enumerate() {
                let joint = skin.joints[i];
                self.masked_skins[id] |= self.masked_parts[joint] & 1;
                let next = self.world[joint] * skin.bind[i];
                frame.skins[id] |= *matrix != next;
                *matrix = next;
            }
        }
        for batch in &mut self.batches {
            let node = batch.node;
            if batch.material_override != frame.materials[node] {
                batch.material_override = frame.materials[node];
                batch.select_material(model, self.variant);
            }
            if frame.morphs[node] || model.nodes[node].skin.is_some_and(|id| frame.skins[id]) {
                batch.invalidate_vertices();
            }
        }
        self.place(0, self.placements.len());
    }

    pub(crate) fn set_placements(&mut self, first: usize, data: &[u8]) -> Result<bool> {
        let (rows, tail) = data.as_chunks::<{ size_of::<Mat4>() }>();
        if rows.is_empty() || !tail.is_empty() {
            return Err(Error::Input);
        }
        let end = first.checked_add(rows.len()).ok_or(Error::Input)?;
        let target = self.placements.get_mut(first..end).ok_or(Error::Input)?;
        let mut begin = rows.len();
        let mut limit = 0;
        // Validate the entire edit before touching any matrix shared with Java.
        for (index, (row, previous)) in rows.iter().zip(target.iter()).enumerate() {
            let matrix = bytemuck::pod_read_unaligned::<Mat4>(row);
            if !matrix.is_finite() || matrix.row(3) != glam::Vec4::W {
                return Err(Error::Input);
            }
            if matrix != *previous {
                begin = begin.min(index);
                limit = index + 1;
            }
        }
        if begin >= limit {
            return Ok(false);
        }
        bytemuck::cast_slice_mut::<Mat4, u8>(&mut target[begin..limit])
            .copy_from_slice(rows[begin..limit].as_flattened());
        self.place(first + begin, first + limit);
        Ok(true)
    }

    fn place(&mut self, first: usize, end: usize) {
        let mut lights = 0;
        let count = self.placements.len();
        for &(node, id) in &self.light_nodes {
            if self.visible[node] == 0 || self.pose.lights[id][3] <= 0. {
                continue;
            }
            let source = Record::new(self.model.lights[id].kind, self.pose.lights[id]);
            for index in first..end {
                let transform = self.placements[index] * self.world[node];
                self.lighting.set(lights + index, source.placed(transform));
            }
            lights += count;
        }
        self.lighting.finish(lights);
        for batch in &mut self.batches {
            let node = &self.model.nodes[batch.node];
            let world = if node.skin.is_some() {
                Mat4::IDENTITY
            } else {
                self.world[batch.node]
            };
            let width = node.instances.len().max(1);
            for index in first..end {
                let base = self.placements[index] * world;
                let offset = index * width;
                if node.instances.is_empty() {
                    batch.transforms[offset] = base;
                } else {
                    for (dst, local) in batch.transforms[offset..offset + width]
                        .iter_mut()
                        .zip(&node.instances)
                    {
                        *dst = base * *local;
                    }
                }
            }
        }
    }

    pub(crate) fn measure(&mut self) -> Result<()> {
        for batch in &mut self.batches {
            if batch.measured || self.visible[batch.node] != 1 {
                continue;
            }
            let palette = self.model.nodes[batch.node]
                .skin
                .map(|id| self.palettes[id].as_slice());
            let part = &self.model.primitives[batch.primitive];
            (batch.min, batch.max) = part.posed_bounds(palette, &self.pose.weights[batch.node])?;
            batch.measured = true;
        }
        Ok(())
    }

    pub(crate) fn deform(&mut self) -> Result<()> {
        for index in 0..self.batches.len() {
            self.deform_batch(index)?;
        }
        Ok(())
    }

    pub(crate) fn deform_batch(&mut self, index: usize) -> Result<()> {
        let batch = self.batches.get_mut(index).ok_or(Error::Input)?;
        if batch.dirty {
            let palette = self.model.nodes[batch.node]
                .skin
                .map(|i| self.palettes[i].as_slice());
            let part = &self.model.primitives[batch.primitive];
            if batch.vertices.is_empty() {
                batch
                    .vertices
                    .try_reserve_exact(part.vertices.len())
                    .map_err(|_| Error::Capacity)?;
                batch
                    .vertices
                    .resize(part.vertices.len(), Vertex::default());
            }
            (batch.min, batch.max) = deform(
                part,
                &self.pose.weights[batch.node],
                palette,
                &mut batch.vertices,
            )?;
            batch.dirty = false;
            batch.measured = true;
        }
        Ok(())
    }
}

fn deform(
    part: &Primitive,
    weights: &[f32],
    palette: Option<&[Mat4]>,
    output: &mut [Vertex],
) -> Result<(Vec3, Vec3)> {
    let mut morphed = false;
    for (morph, &weight) in part.morphs.iter().zip(weights) {
        if weight == 0. {
            continue;
        }
        if !morphed {
            output.copy_from_slice(&part.vertices);
            morphed = true;
        }
        for (v, delta) in output.iter_mut().zip(&morph.positions) {
            v.position += *delta * weight;
        }
        for (v, delta) in output.iter_mut().zip(&morph.normals) {
            v.normal += *delta * weight;
        }
        for (v, delta) in output.iter_mut().zip(&morph.tangents) {
            v.tangent += delta.extend(0.) * weight;
        }
    }
    let mut bounds = Bounds::default();
    for (index, v) in output.iter_mut().enumerate() {
        if !morphed {
            *v = part.vertices[index];
        }
        let mut tangent = v.tangent.truncate();
        let mut sign = v.tangent.w;
        if let Some(joints) = palette {
            let mut total = 0.;
            let mut matrix = Mat4::ZERO;
            for group in &part.skin {
                let influence = group[index];
                for (joint, weight) in influence.joints.into_iter().zip(influence.weights) {
                    if weight != 0. {
                        matrix += joints[joint as usize] * weight;
                        total += weight;
                    }
                }
            }
            if total > 0. {
                matrix *= total.recip();
                v.position = matrix.transform_point3(v.position);
                let basis = Mat3::from_mat4(matrix);
                let det = basis.determinant();
                if det.abs() > 1e-12 {
                    v.normal = basis.inverse().transpose() * v.normal;
                }
                tangent = basis * tangent;
                if det < 0. {
                    sign = -sign;
                }
            }
        }
        if !v.position.is_finite() {
            return Err(Error::Input);
        }
        bounds.include(v.position);
        v.normal = v.normal.normalize_or(Vec3::Y);
        tangent = (tangent - v.normal * v.normal.dot(tangent))
            .try_normalize()
            .unwrap_or_else(|| v.normal.any_orthonormal_vector());
        v.tangent = tangent.extend(sign);
    }
    Ok(bounds.limits())
}
