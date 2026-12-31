use crate::animation::Layer;
use crate::pose::Pose;
use crate::scene::rotation;
use crate::spring::{Collider, Dynamics, Springs};
use crate::{Error, Model, Result};
use glam::{EulerRot, Mat4, Quat, Vec3};
use std::ops::RangeInclusive;

#[derive(Clone, Copy, Default)]
pub(crate) struct Hidden {
    pub mesh: bool,
    pub children: bool,
    pub subtree: bool,
}

pub(crate) struct Frame {
    pub hidden: Vec<Hidden>,
    pub pose: Pose,
    pub world: Vec<Mat4>,
    absolute: Vec<bool>,
    pub materials: Vec<Option<usize>>,
    pub skins: Vec<bool>,
    pub morphs: Vec<bool>,
    scratch: Vec<f32>,
    constraints: Vec<Constraint>,
    colliders: Vec<Collider>,
    subtree: Vec<usize>,
    springs: Springs,
}

impl Frame {
    pub fn new(model: &Model) -> Self {
        Self {
            pose: Pose::new(model),
            hidden: vec![Hidden::default(); model.nodes.len()],
            world: vec![Mat4::IDENTITY; model.nodes.len()],
            absolute: vec![false; model.nodes.len()],
            materials: vec![None; model.nodes.len()],
            skins: vec![false; model.skins.len()],
            morphs: vec![false; model.nodes.len()],
            scratch: Vec::new(),
            constraints: Vec::new(),
            colliders: Vec::new(),
            subtree: Vec::new(),
            springs: Springs::default(),
        }
    }

    pub fn evaluate(
        &mut self,
        model: &Model,
        clip: Option<usize>,
        seconds: f32,
        data: &[u8],
    ) -> Result<()> {
        if !seconds.is_finite() {
            return Err(Error::Input);
        }
        self.pose.reset(model);
        self.materials.fill(None);
        self.hidden.fill(Hidden::default());
        self.absolute.fill(false);
        self.constraints.clear();
        self.colliders.clear();
        if let Some(index) = clip {
            model
                .animations
                .get(index)
                .ok_or(Error::Input)?
                .sample(seconds, &mut self.pose)?;
        }
        let mut input = Input(data);
        while !input.0.is_empty() {
            self.apply(model, &mut input)?;
        }
        for &id in &model.order {
            if self.absolute[id] {
                continue;
            }
            let node = &model.nodes[id];
            let local = self.pose.local[id].matrix();
            let local = node.matrix.map_or(local, |base| base * local);
            let transform = node
                .parent
                .map_or(local, |parent| self.world[parent] * local);
            if !transform.is_finite() {
                return Err(Error::Input);
            }
            self.world[id] = transform;
        }
        self.springs.begin();
        for secondary in [false, true] {
            for constraint in &self.constraints {
                if matches!(constraint, Constraint::Spring { .. }) == secondary {
                    constraint.solve(
                        model,
                        &mut self.world,
                        &mut self.subtree,
                        &mut self.springs,
                        &self.colliders,
                    )?;
                }
            }
        }
        self.springs.commit();
        Ok(())
    }

    fn apply(&mut self, model: &Model, input: &mut Input<'_>) -> Result<()> {
        let op = input.word()?;
        let id = input.index()?;
        match &op {
            b"clip" | b"fade" | b"plus" | b"meld" => {
                let clip = model.animations.get(id).ok_or(Error::Input)?;
                let time = input.seconds()?;
                let weight = input.bounded(0.0..=1.0)?;
                let transition = if matches!(&op, b"fade" | b"meld") {
                    let next = model.animations.get(input.index()?).ok_or(Error::Input)?;
                    Some((next, input.seconds()?, input.bounded(0.0..=1.0)?))
                } else {
                    None
                };
                let count = input.index()?;
                if count > model.nodes.len().div_ceil(32) {
                    return Err(Error::Input);
                }
                let mask =
                    bytemuck::try_cast_slice(input.take(count * 4)?).map_err(|_| Error::Layout)?;
                Layer {
                    clip,
                    time,
                    weight,
                    transition,
                    additive: matches!(&op, b"plus" | b"meld"),
                    mask,
                }
                .apply(model, &mut self.pose, &mut self.scratch)?;
            }
            b"lamp" => {
                let light = self.pose.channels.lights.get_mut(id).ok_or(Error::Input)?;
                light[3] = input.bounded(0.0..=f32::MAX)?;
            }
            b"prop" => {
                let component = input.index()?;
                if !matches!(
                    component,
                    8 | 9 | 11 | 12 | 16 | 17 | 27 | 32 | 36 | 40 | 42 | 43
                ) {
                    return Err(Error::Input);
                }
                let surface = self
                    .pose
                    .channels
                    .surfaces
                    .get_mut(id)
                    .ok_or(Error::Input)?;
                surface.factors[component] = input.bounded(0.0..=1.0)?;
            }
            b"glow" | b"tint" => {
                let surface = self
                    .pose
                    .channels
                    .surfaces
                    .get_mut(id)
                    .ok_or(Error::Input)?;
                let color = input.vector()?;
                let strength = input.bounded(0.0..=f32::MAX)?;
                if color.min_element() < 0.
                    || color.max_element() > 1.
                    || (&op == b"tint" && strength > 1.)
                {
                    return Err(Error::Input);
                }
                let first = if &op == b"glow" { 4 } else { 0 };
                surface.factors[first..first + 4]
                    .copy_from_slice(&color.extend(strength).to_array());
            }
            _ => {
                let node = model.nodes.get(id).ok_or(Error::Input)?;
                let local = &mut self.pose.local[id];
                match &op {
                    b"bone" => {
                        let rest = input.euler()?;
                        let current = input.euler()?;
                        local.rotation =
                            (local.rotation * (rest.conjugate() * current)).normalize();
                        local.translation += input.vector()?;
                        local.scale *= input.vector()?;
                        let flags = input.index()?;
                        if flags > 3 {
                            return Err(Error::Input);
                        }
                        self.hidden[id].mesh = flags & 1 != 0;
                        self.hidden[id].children = flags & 2 != 0;
                    }
                    b"move" => local.translation += input.vector()?,
                    b"turn" => local.rotation = (local.rotation * input.rotation()?).normalize(),
                    b"grow" => local.scale *= input.vector()?,
                    b"posn" if node.matrix.is_none() => local.translation = input.vector()?,
                    b"quat" if node.matrix.is_none() => local.rotation = input.rotation()?,
                    b"size" if node.matrix.is_none() => local.scale = input.vector()?,
                    b"show" => {
                        self.pose.visibility[id] = match input.index()? {
                            0 => 0.,
                            1 => 1.,
                            _ => return Err(Error::Input),
                        };
                        self.hidden[id].subtree = self.pose.visibility[id] == 0.;
                    }
                    b"wgts" => {
                        for value in &mut self.pose.channels.weights[id] {
                            *value = input.number()?;
                        }
                    }
                    b"morf" => {
                        let weight = self.pose.channels.weights[id]
                            .get_mut(input.index()?)
                            .ok_or(Error::Input)?;
                        *weight = input.number()?;
                    }
                    b"skin" if node.mesh.is_some() => {
                        let material = input.index()?;
                        model.materials.get(material).ok_or(Error::Input)?;
                        self.materials[id] = Some(material);
                    }
                    b"bind" | b"wrld" => {
                        let target =
                            bytemuck::pod_read_unaligned::<Mat4>(input.take(size_of::<Mat4>())?);
                        if !target.is_finite() || target.row(3) != glam::Vec4::W {
                            return Err(Error::Input);
                        }
                        if &op == b"wrld" {
                            self.world[id] = target;
                            self.absolute[id] = true;
                        } else {
                            self.constraints
                                .push(Constraint::Follow { node: id, target });
                        }
                    }
                    b"sprg" | b"flex" => {
                        let tip = input.vector()?;
                        let seconds = f64::from_le_bytes(
                            input.take(8)?.try_into().map_err(|_| Error::Layout)?,
                        );
                        let frequency = input.number()?;
                        if !seconds.is_finite() || frequency <= 0. || tip == Vec3::ZERO {
                            return Err(Error::Input);
                        }
                        let weight = input.bounded(0.0..=1.0)?;
                        let dynamics = if &op == b"flex" {
                            let radius = input.bounded(0.0..=f32::MAX)?;
                            let acceleration = input.vector()?;
                            let count = input.index()?;
                            let first = self.colliders.len();
                            for _ in 0..count {
                                let node = input.index()?;
                                model.nodes.get(node).ok_or(Error::Input)?;
                                self.colliders.push(Collider {
                                    node,
                                    start: input.vector()?,
                                    end: input.vector()?,
                                    radius: input.bounded(0.0..=f32::MAX)?,
                                });
                            }
                            Some(Dynamics {
                                radius,
                                acceleration,
                                first,
                                count,
                            })
                        } else {
                            None
                        };
                        self.constraints.push(Constraint::Spring {
                            node: id,
                            tip,
                            seconds,
                            frequency,
                            weight,
                            dynamics,
                        });
                    }
                    b"look" | b"face" => {
                        self.constraints.push(Constraint::Aim {
                            node: id,
                            axis: input.vector()?.try_normalize().ok_or(Error::Input)?,
                            target: input.target(model, &op == b"face")?,
                            weight: input.bounded(0.0..=1.0)?,
                        });
                    }
                    b"limb" | b"grip" => {
                        let middle = node.parent.ok_or(Error::Input)?;
                        let root = model.nodes[middle].parent.ok_or(Error::Input)?;
                        self.constraints.push(Constraint::Reach {
                            root,
                            middle,
                            end: id,
                            target: input.target(model, &op == b"grip")?,
                            pole: input.vector()?,
                            weight: input.bounded(0.0..=1.0)?,
                        });
                    }
                    _ => return Err(Error::Input),
                }
            }
        }
        Ok(())
    }
}

struct Input<'a>(&'a [u8]);

impl<'a> Input<'a> {
    fn take(&mut self, count: usize) -> Result<&'a [u8]> {
        let (value, tail) = self.0.split_at_checked(count).ok_or(Error::Layout)?;
        self.0 = tail;
        Ok(value)
    }

    fn word(&mut self) -> Result<[u8; 4]> {
        self.take(4)?.try_into().map_err(|_| Error::Layout)
    }

    fn index(&mut self) -> Result<usize> {
        Ok(u32::from_le_bytes(self.word()?) as usize)
    }

    fn number(&mut self) -> Result<f32> {
        let value = f32::from_le_bytes(self.word()?);
        value.is_finite().then_some(value).ok_or(Error::Input)
    }

    fn bounded(&mut self, range: RangeInclusive<f32>) -> Result<f32> {
        let value = self.number()?;
        range.contains(&value).then_some(value).ok_or(Error::Input)
    }

    fn seconds(&mut self) -> Result<f32> {
        self.bounded(0.0..=f32::MAX)
    }

    fn vector(&mut self) -> Result<Vec3> {
        Ok(Vec3::new(self.number()?, self.number()?, self.number()?))
    }

    fn target(&mut self, model: &Model, relative: bool) -> Result<Target> {
        if !relative {
            return Ok(Target::Point(self.vector()?));
        }
        let node = self.index()?;
        model.nodes.get(node).ok_or(Error::Input)?;
        Ok(Target::Node(node, self.vector()?))
    }

    fn euler(&mut self) -> Result<Quat> {
        let angles = self.vector()?;
        Ok(Quat::from_euler(
            EulerRot::ZYX,
            angles.z,
            angles.y,
            angles.x,
        ))
    }

    fn rotation(&mut self) -> Result<Quat> {
        rotation([
            self.number()?,
            self.number()?,
            self.number()?,
            self.number()?,
        ])
    }
}

#[derive(Clone, Copy)]
enum Target {
    Point(Vec3),
    Node(usize, Vec3),
}

impl Target {
    fn resolve(self, world: &[Mat4]) -> Result<Vec3> {
        let target = match self {
            Self::Point(position) => position,
            Self::Node(node, offset) => world[node].transform_point3(offset),
        };
        target.is_finite().then_some(target).ok_or(Error::Input)
    }
}

enum Constraint {
    Spring {
        node: usize,
        tip: Vec3,
        seconds: f64,
        frequency: f32,
        weight: f32,
        dynamics: Option<Dynamics>,
    },
    Follow {
        node: usize,
        target: Mat4,
    },
    Aim {
        node: usize,
        axis: Vec3,
        target: Target,
        weight: f32,
    },
    Reach {
        root: usize,
        middle: usize,
        end: usize,
        target: Target,
        pole: Vec3,
        weight: f32,
    },
}

impl Constraint {
    fn solve(
        &self,
        model: &Model,
        world: &mut [Mat4],
        stack: &mut Vec<usize>,
        springs: &mut Springs,
        colliders: &[Collider],
    ) -> Result<()> {
        match *self {
            Self::Spring {
                node,
                tip,
                seconds,
                frequency,
                weight,
                dynamics,
            } => {
                let pivot = world[node].w_axis.truncate();
                let target = world[node].transform_point3(tip);
                let sampled = springs.sample(node, seconds, target, frequency)?;
                let delayed = match dynamics {
                    Some(settings) => {
                        springs.constrain(node, target, frequency, settings, colliders, world)?
                    }
                    None => sampled,
                };
                swing(
                    model,
                    world,
                    stack,
                    node,
                    target - pivot,
                    delayed - pivot,
                    weight,
                )
            }
            Self::Follow { node, target } => {
                let base = world[node];
                if base.determinant() == 0. {
                    return Err(Error::Input);
                }
                let delta = target * base.inverse();
                propagate(model, world, stack, node, delta)?;
                world[node] = target;
                Ok(())
            }
            Self::Aim {
                node,
                axis,
                target,
                weight,
            } => {
                let from = world[node].transform_vector3(axis);
                let to = target.resolve(world)? - world[node].w_axis.truncate();
                swing(model, world, stack, node, from, to, weight)
            }
            Self::Reach {
                root,
                middle,
                end,
                target,
                pole,
                weight,
            } => {
                let target = target.resolve(world)?;
                let a = world[root].w_axis.truncate();
                let b = world[middle].w_axis.truncate();
                let c = world[end].w_axis.truncate();
                let first = a.distance(b);
                let second = b.distance(c);
                if first <= f32::EPSILON || second <= f32::EPSILON {
                    return Ok(());
                }
                let axis = (target - a)
                    .try_normalize()
                    .or_else(|| (c - a).try_normalize())
                    .unwrap_or_else(|| (b - a).normalize());
                let distance = target
                    .distance(a)
                    .clamp((first - second).abs(), first + second);
                let bend = (pole - a)
                    .reject_from_normalized(axis)
                    .try_normalize()
                    .or_else(|| (b - a).reject_from_normalized(axis).try_normalize())
                    .unwrap_or_else(|| axis.any_orthonormal_vector());
                let along = if distance > 0. {
                    (first * first - second * second + distance * distance) / (2. * distance)
                } else {
                    0.
                };
                let height = (first * first - along * along).max(0.).sqrt();
                let elbow = axis * along + bend * height;
                swing(model, world, stack, root, b - a, elbow, weight)?;
                let joint = world[middle].w_axis.truncate();
                let arm = world[end].w_axis.truncate() - joint;
                swing(
                    model,
                    world,
                    stack,
                    middle,
                    arm,
                    a + axis * distance - joint,
                    weight,
                )
            }
        }
    }
}

fn swing(
    model: &Model,
    world: &mut [Mat4],
    stack: &mut Vec<usize>,
    node: usize,
    from: Vec3,
    to: Vec3,
    weight: f32,
) -> Result<()> {
    let (Some(from), Some(to)) = (from.try_normalize(), to.try_normalize()) else {
        return Ok(());
    };
    let turn = Quat::IDENTITY
        .slerp(Quat::from_rotation_arc(from, to), weight)
        .normalize();
    let pivot = world[node].w_axis.truncate();
    let transform = Mat4::from_rotation_translation(turn, pivot - turn * pivot);
    propagate(model, world, stack, node, transform)
}

fn propagate(
    model: &Model,
    world: &mut [Mat4],
    stack: &mut Vec<usize>,
    node: usize,
    transform: Mat4,
) -> Result<()> {
    stack.clear();
    stack.push(node);
    while let Some(index) = stack.pop() {
        world[index] = transform * world[index];
        if !world[index].is_finite() {
            return Err(Error::Input);
        }
        stack.extend_from_slice(&model.nodes[index].children);
    }
    Ok(())
}
