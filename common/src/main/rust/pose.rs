use crate::geometry::{self, Primitive, Vertex};
use crate::material::Surface;
use crate::scene::Transform;
use crate::{Error, Model, Result};
use glam::{Mat3, Mat4, Vec3};
use std::sync::Arc;

pub(crate) struct Pose {
    pub local: Vec<Transform>,
    pub visibility: Vec<f32>,
    pub weights: Vec<Vec<f32>>,
    pub surfaces: Vec<Surface>,
    pub lights: Vec<[f32; 8]>,
    pub cameras: Vec<[f32; 4]>,
}

impl Pose {
    fn new(model: &Model) -> Self {
        Self {
            visibility: model
                .nodes
                .iter()
                .map(|n| u8::from(n.visible) as f32)
                .collect(),
            local: model.nodes.iter().map(|n| n.transform).collect(),
            weights: model.nodes.iter().map(|n| n.weights.clone()).collect(),
            surfaces: model.materials.iter().map(|m| m.surface).collect(),
            lights: model.lights.iter().map(|l| l.parameters).collect(),
            cameras: model.cameras.iter().map(|c| c.parameters).collect(),
        }
    }

    fn reset(&mut self, model: &Model) {
        for (i, node) in model.nodes.iter().enumerate() {
            self.local[i] = node.transform;
            self.visibility[i] = u8::from(node.visible) as f32;
            self.weights[i].copy_from_slice(&node.weights);
        }
        for (dst, m) in self.surfaces.iter_mut().zip(&model.materials) {
            *dst = m.surface;
        }
        for (dst, l) in self.lights.iter_mut().zip(&model.lights) {
            *dst = l.parameters;
        }
        for (dst, c) in self.cameras.iter_mut().zip(&model.cameras) {
            *dst = c.parameters;
        }
    }
}

pub struct Batch {
    pub node: usize,
    pub primitive: usize,
    pub material: usize,
    pub transforms: Vec<Mat4>,
    pub vertices: Vec<Vertex>,
    pub min: Vec3,
    pub max: Vec3,
}

pub struct Instance {
    pub model: Arc<Model>,
    pub scene: usize,
    pub world: Vec<Mat4>,
    pub batches: Vec<Batch>,
    pub visible: Vec<u8>,
    in_scene: Vec<bool>,
    pub(crate) pose: Pose,
    pub(crate) palettes: Vec<Vec<Mat4>>,
    overrides: Vec<(usize, usize, f32)>,
    variant: Option<usize>,
}

impl Instance {
    pub fn new(model: Arc<Model>, scene: usize) -> Result<Self> {
        let roots = &model.scenes.get(scene).ok_or(Error::Input)?.roots;
        let mut visible = vec![false; model.nodes.len()];
        for &id in roots {
            visible[id] = true;
        }
        let mut batches = Vec::new();
        let mut size = 0usize;
        for &id in &model.order {
            let node = &model.nodes[id];
            if let Some(parent) = node.parent {
                visible[id] = visible[parent];
            }
            if !visible[id] {
                continue;
            }
            let Some(mesh) = node.mesh else { continue };
            for primitive in model.meshes[mesh].parts.clone() {
                let part = &model.primitives[primitive];
                let dynamic = node.skin.is_some() || !part.morphs.is_empty();
                let count = if dynamic { part.vertices.len() } else { 0 };
                let copies = node.instances.len().max(1);
                size = size.saturating_add(
                    count * size_of::<Vertex>() + copies * size_of::<Mat4>() + size_of::<Batch>(),
                );
                if size > 1024 << 20 {
                    return Err(Error::Capacity);
                }
                batches.push(Batch {
                    node: id,
                    primitive,
                    material: part.material,
                    transforms: vec![Mat4::IDENTITY; copies],
                    vertices: vec![Vertex::default(); count],
                    min: part.min,
                    max: part.max,
                });
            }
        }
        let mut instance = Self {
            pose: Pose::new(&model),
            world: vec![Mat4::IDENTITY; model.nodes.len()],
            palettes: model
                .skins
                .iter()
                .map(|s| vec![Mat4::IDENTITY; s.joints.len()])
                .collect(),
            visible: vec![0; visible.len()],
            model,
            scene,
            in_scene: visible,
            batches,
            overrides: Vec::new(),
            variant: None,
        };
        instance.update()?;
        instance.deform()?;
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
            let part = &self.model.primitives[batch.primitive];
            batch.material = variant
                .and_then(|id| part.variants.iter().find(|p| p.0 == id))
                .map_or(part.material, |p| p.1);
        }
        self.variant = variant;
        Ok(())
    }

    pub fn variant(&self) -> Option<usize> {
        self.variant
    }

    pub fn set_weight(&mut self, node: usize, target: usize, value: Option<f32>) -> Result<()> {
        if self
            .pose
            .weights
            .get(node)
            .and_then(|w| w.get(target))
            .is_none()
            || value.is_some_and(|x| !x.is_finite())
        {
            return Err(Error::Input);
        }
        self.overrides.retain(|&(n, t, _)| n != node || t != target);
        if let Some(weight) = value {
            self.overrides.push((node, target, weight));
        }
        Ok(())
    }

    pub fn sample(&mut self, clip: Option<usize>, seconds: f32) -> Result<()> {
        self.sample_pose(clip, seconds)?;
        self.deform()
    }

    pub(crate) fn sample_pose(&mut self, clip: Option<usize>, seconds: f32) -> Result<()> {
        if !seconds.is_finite() {
            return Err(Error::Input);
        }
        let animation = clip
            .map(|i| self.model.animations.get(i).ok_or(Error::Input))
            .transpose()?;
        self.pose.reset(&self.model);
        if let Some(animation) = animation {
            animation.sample(seconds, &mut self.pose)?;
        }
        for &(node, target, value) in &self.overrides {
            self.pose.weights[node][target] = value;
        }
        self.update()
    }

    fn update(&mut self) -> Result<()> {
        // A solid base color has no UV of its own. Use the first mapped layer
        // for both the emitted coordinates and the shader pack's texture space.
        for surface in &mut self.pose.surfaces {
            let [color, layers @ ..] = &mut surface.maps;
            if color.texture < 0.
                && let Some(layer) = layers.iter().find(|m| m.texture >= 0.)
            {
                *color = crate::material::TextureMap {
                    texture: -1.,
                    ..*layer
                };
            }
        }
        for &id in &self.model.order {
            let node = &self.model.nodes[id];
            self.visible[id] = u8::from(
                self.in_scene[id]
                    && self.pose.visibility[id] != 0.
                    && node.parent.is_none_or(|parent| self.visible[parent] != 0),
            );
            let local = node.matrix.unwrap_or_else(|| self.pose.local[id].matrix());
            let transform = node
                .parent
                .map_or(local, |parent| self.world[parent] * local);
            if !transform.is_finite() {
                return Err(Error::Input);
            }
            self.world[id] = transform;
        }
        for (palette, skin) in self.palettes.iter_mut().zip(&self.model.skins) {
            for (i, matrix) in palette.iter_mut().enumerate() {
                *matrix = self.world[skin.joints[i]] * skin.bind[i];
            }
        }
        for batch in &mut self.batches {
            let node = &self.model.nodes[batch.node];
            let world = if node.skin.is_some() {
                Mat4::IDENTITY
            } else {
                self.world[batch.node]
            };
            if node.instances.is_empty() {
                batch.transforms[0] = world;
            } else {
                for (dst, local) in batch.transforms.iter_mut().zip(&node.instances) {
                    *dst = world * *local;
                }
            }
        }
        Ok(())
    }

    pub(crate) fn deform(&mut self) -> Result<()> {
        for batch in &mut self.batches {
            if !batch.vertices.is_empty() {
                let palette = self.model.nodes[batch.node]
                    .skin
                    .map(|i| self.palettes[i].as_slice());
                let part = &self.model.primitives[batch.primitive];
                deform(
                    part,
                    &self.pose.weights[batch.node],
                    palette,
                    &mut batch.vertices,
                )?;
                (batch.min, batch.max) = geometry::bounds(&batch.vertices);
            }
        }
        Ok(())
    }
}

fn deform(
    part: &Primitive,
    weights: &[f32],
    palette: Option<&[Mat4]>,
    output: &mut [Vertex],
) -> Result<()> {
    output.copy_from_slice(&part.vertices);
    for (morph, &weight) in part.morphs.iter().zip(weights) {
        if weight == 0. {
            continue;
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
    for (index, v) in output.iter_mut().enumerate() {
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
        v.normal = v.normal.normalize_or(Vec3::Y);
        tangent = (tangent - v.normal * v.normal.dot(tangent))
            .try_normalize()
            .unwrap_or_else(|| v.normal.any_orthonormal_vector());
        v.tangent = tangent.extend(sign);
    }
    Ok(())
}
