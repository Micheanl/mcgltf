use crate::animation::Animation;
use crate::document::{Document, Resolver};
use crate::geometry::{Mesh, Primitive};
use crate::json::{Json, JsonValueTrait, Value};
use crate::material::{self, Material, Texture};
use crate::{Error, ImageData, Result};
use glam::{Mat4, Quat, Vec3};
use std::f32::consts::{FRAC_PI_2, FRAC_PI_4};

#[derive(Clone, Copy)]
pub(crate) struct Transform {
    pub translation: Vec3,
    pub rotation: Quat,
    pub scale: Vec3,
}

impl Transform {
    pub fn matrix(self) -> Mat4 {
        Mat4::from_scale_rotation_translation(self.scale, self.rotation, self.translation)
    }
}

pub(crate) fn rotation(value: [f32; 4]) -> Result<Quat> {
    let q = Quat::from_array(value);
    if q.length_squared() < 1e-12 || !q.length_squared().is_finite() {
        return Err(Error::Input);
    }
    Ok(q.normalize())
}

pub struct Node {
    pub name: String,
    pub role: Option<String>,
    pub parent: Option<usize>,
    pub visible: bool,
    pub children: Vec<usize>,
    pub mesh: Option<usize>,
    pub camera: Option<usize>,
    pub light: Option<usize>,
    pub skin: Option<usize>,
    pub matrix: Option<Mat4>,
    pub weights: Vec<f32>,
    pub instances: Vec<Mat4>,
    pub(crate) transform: Transform,
}

pub struct Scene {
    pub name: String,
    pub roots: Vec<usize>,
}

pub struct Camera {
    pub name: String,
    pub perspective: bool,
    pub parameters: [f32; 4],
}

pub struct Light {
    pub name: String,
    pub kind: u32,
    pub parameters: [f32; 8],
}

impl Light {
    pub const DIRECTIONAL: u32 = 0;
    pub const POINT: u32 = 1;
    pub const SPOT: u32 = 2;
}

pub(crate) struct Skin {
    pub joints: Vec<usize>,
    pub bind: Vec<Mat4>,
}

pub struct Model {
    pub scenes: Vec<Scene>,
    pub default_scene: usize,
    pub nodes: Vec<Node>,
    pub primitives: Vec<Primitive>,
    pub materials: Vec<Material>,
    pub textures: Vec<Texture>,
    pub images: Vec<ImageData>,
    pub animations: Vec<Animation>,
    pub variants: Vec<String>,
    pub cameras: Vec<Camera>,
    pub lights: Vec<Light>,
    pub(crate) meshes: Vec<Mesh>,
    pub(crate) skins: Vec<Skin>,
    pub(crate) order: Vec<usize>,
}

fn ids(item: &Value, key: &str, limit: usize) -> Result<Vec<usize>> {
    item.list(key)?
        .iter()
        .map(|v| {
            let id = v.unsigned()? as usize;
            (id < limit).then_some(id).ok_or(Error::Input)
        })
        .collect()
}

fn name(item: &Value) -> String {
    item.text("name").unwrap_or_default().to_owned()
}

fn instances(doc: &Document<'_>, node: &Value) -> Result<Vec<Mat4>> {
    let Some(info) = node.extension("EXT_mesh_gpu_instancing") else {
        return Ok(Vec::new());
    };
    let attrs = info.required("attributes")?;
    let field = |key| attrs.index_of(key)?.map(|id| doc.accessor(id)).transpose();
    let t = field("TRANSLATION")?;
    let r = field("ROTATION")?;
    let s = field("SCALE")?;
    let n = t.or(r).or(s).ok_or(Error::Input)?.layout.count;
    for (v, width) in [(t, 3), (r, 4), (s, 3)] {
        if let Some(v) = v {
            v.checked(n, width..=width)?;
        }
    }
    doc.claim(n as usize * size_of::<Mat4>())?;
    (0..n)
        .map(|i| {
            let transform = Transform {
                translation: t.map_or(Ok(Vec3::ZERO), |v| v.vector(i).map(Vec3::from_array))?,
                rotation: r.map_or(Ok(Quat::IDENTITY), |v| rotation(v.vector(i)?))?,
                scale: s.map_or(Ok(Vec3::ONE), |v| v.vector(i).map(Vec3::from_array))?,
            };
            Ok(transform.matrix())
        })
        .collect()
}

fn skeletons(doc: &Document<'_>, node_count: usize) -> Result<Vec<Skin>> {
    doc.root
        .list("skins")?
        .iter()
        .map(|item| {
            let joints = ids(item, "joints", node_count)?;
            if joints.is_empty() || joints.len() > 65536 {
                return Err(Error::Input);
            }
            let bind = if let Some(id) = item.index_of("inverseBindMatrices")? {
                let view = doc.accessor(id)?;
                if view.width() != 16 || (view.layout.count as usize) < joints.len() {
                    return Err(Error::Layout);
                }
                (0..joints.len())
                    .map(|i| Ok(Mat4::from_cols_array(&view.vector(i as u32)?)))
                    .collect::<Result<_>>()?
            } else {
                vec![Mat4::IDENTITY; joints.len()]
            };
            Ok(Skin { joints, bind })
        })
        .collect()
}

fn hierarchy(nodes: &mut [Node]) -> Result<(Vec<usize>, Vec<usize>)> {
    for parent in 0..nodes.len() {
        for i in 0..nodes[parent].children.len() {
            let child = nodes[parent].children[i];
            if nodes[child].parent.replace(parent).is_some() {
                return Err(Error::Input);
            }
        }
    }
    let roots: Vec<_> = nodes
        .iter()
        .enumerate()
        .filter_map(|(i, n)| n.parent.is_none().then_some(i))
        .collect();
    let mut order = roots.clone();
    let mut i = 0;
    while i < order.len() {
        order.extend_from_slice(&nodes[order[i]].children);
        i += 1;
    }
    if nodes.len() != order.len() {
        return Err(Error::Input);
    }
    Ok((roots, order))
}

fn cameras(root: &Value) -> Result<Vec<Camera>> {
    root.list("cameras")?
        .iter()
        .map(|item| {
            let kind = item.text("type").ok_or(Error::Input)?;
            let lens = item.required(kind)?;
            let near = lens.required("znear")?.number()?;
            let far = lens.float("zfar", f32::INFINITY)?;
            let (a, b) = match kind {
                "perspective" if near > 0. => (
                    lens.required("yfov")?.number()?,
                    lens.float("aspectRatio", 0.)?,
                ),
                "orthographic" if near >= 0. && far.is_finite() => (
                    lens.required("xmag")?.number()?,
                    lens.required("ymag")?.number()?,
                ),
                _ => return Err(Error::Input),
            };
            if far <= near
                || a <= 0.
                || b <= 0. && (kind == "orthographic" || lens.get("aspectRatio").is_some())
            {
                return Err(Error::Input);
            }
            Ok(Camera {
                name: name(item),
                perspective: kind == "perspective",
                parameters: [a, b, near, far],
            })
        })
        .collect()
}

fn lights(root: &Value) -> Result<Vec<Light>> {
    let Some(ext) = root.extension("KHR_lights_punctual") else {
        return Ok(Vec::new());
    };
    ext.list("lights")?
        .iter()
        .map(|item| {
            let kind = match item.text("type") {
                Some("directional") => Light::DIRECTIONAL,
                Some("point") => Light::POINT,
                Some("spot") => Light::SPOT,
                _ => return Err(Error::Input),
            };
            let [r, g, b] = item.vec_or("color", [1.; 3])?;
            let spot = item.get("spot");
            let inner = spot.map_or(Ok(0.), |s| s.float("innerConeAngle", 0.))?;
            let outer = spot.map_or(Ok(FRAC_PI_4), |s| s.float("outerConeAngle", FRAC_PI_4))?;
            let range = item.float("range", f32::INFINITY)?;
            let intensity = item.float("intensity", 1.)?;
            if inner < 0.
                || outer <= inner
                || outer > FRAC_PI_2
                || range <= 0.
                || intensity < 0.
                || ![r, g, b].into_iter().all(|c| (0.0..=1.0).contains(&c))
            {
                return Err(Error::Input);
            }
            Ok(Light {
                name: name(item),
                kind,
                parameters: [r, g, b, intensity, range, inner, outer, 0.],
            })
        })
        .collect()
}

impl Model {
    pub fn decode<'a>(data: &'a [u8], resolve: &'a Resolver<'a>) -> Result<Self> {
        let doc = Document::open(data, resolve)?;
        let root = &doc.root;
        let textures = root
            .list("textures")?
            .iter()
            .map(|v| Texture::load(root, v))
            .collect::<Result<Vec<_>>>()?;
        let mut materials = root
            .list("materials")?
            .iter()
            .map(|m| Material::load(m, &textures))
            .collect::<Result<Vec<_>>>()?;
        materials.push(Material::load(&Value::default(), &textures)?);
        let variants = match root.extension("KHR_materials_variants") {
            Some(ext) => ext.list("variants")?.iter().map(name).collect(),
            None => Vec::new(),
        };
        let mut primitives = Vec::new();
        let meshes = root
            .list("meshes")?
            .iter()
            .map(|m| Mesh::load(&doc, m, &mut primitives, &materials, variants.len()))
            .collect::<Result<Vec<_>>>()?;
        let entries = root.list("nodes")?;
        let skins = skeletons(&doc, entries.len())?;
        let lights = lights(root)?;
        let cameras = cameras(root)?;
        let mut nodes = Vec::with_capacity(entries.len());
        for item in entries {
            let mesh = item.index_of("mesh")?;
            let skin = item.index_of("skin")?;
            let camera = item.index_of("camera")?;
            let light = item
                .extension("KHR_lights_punctual")
                .map(|v| v.id("light"))
                .transpose()?;
            if camera.is_some_and(|id| id >= cameras.len())
                || light.is_some_and(|id| id >= lights.len())
            {
                return Err(Error::Input);
            }
            let mut weights = Vec::new();
            if let Some(id) = mesh {
                let m = meshes.get(id).ok_or(Error::Input)?;
                weights = m.weights.clone();
                if let Some(values) = item.get("weights") {
                    values.read_floats(&mut weights)?;
                }
                if let Some(id) = skin {
                    let skeleton = skins.get(id).ok_or(Error::Input)?;
                    for part in &primitives[m.parts.clone()] {
                        if part.skin.is_empty()
                            || part.skin.iter().flatten().any(|v| {
                                v.joints
                                    .iter()
                                    .zip(v.weights)
                                    .any(|(&j, w)| w != 0. && j as usize >= skeleton.joints.len())
                            })
                        {
                            return Err(Error::Layout);
                        }
                    }
                }
            } else if skin.is_some() {
                return Err(Error::Input);
            }
            let matrix = item
                .get("matrix")
                .map(|v| v.vector().map(|m| Mat4::from_cols_array(&m)))
                .transpose()?;
            if matrix.is_some()
                && ["translation", "rotation", "scale"]
                    .iter()
                    .any(|k| item.get(*k).is_some())
            {
                return Err(Error::Input);
            }
            let transform = Transform {
                translation: Vec3::from_array(item.vec_or("translation", [0.; 3])?),
                rotation: rotation(item.vec_or("rotation", [0., 0., 0., 1.])?)?,
                scale: Vec3::from_array(item.vec_or("scale", [1.; 3])?),
            };
            let visible = item
                .extension("KHR_node_visibility")
                .map_or(Ok(true), |v| v.flag("visible", true))?;
            nodes.push(Node {
                visible,
                name: name(item),
                role: item
                    .get("extras")
                    .and_then(|extras| extras.get("mcgltf"))
                    .and_then(|v| v.as_str().or_else(|| v.text("role")))
                    .filter(|role| !role.is_empty())
                    .map(str::to_owned),
                parent: None,
                children: ids(item, "children", entries.len())?,
                mesh,
                camera,
                light,
                skin,
                weights,
                matrix,
                transform,
                instances: instances(&doc, item)?,
            });
        }
        let (roots, order) = hierarchy(&mut nodes)?;
        let mut scenes = Vec::new();
        for item in root.list("scenes")? {
            let scene_roots = ids(item, "nodes", nodes.len())?;
            if scene_roots.iter().any(|&i| nodes[i].parent.is_some()) {
                return Err(Error::Input);
            }
            scenes.push(Scene {
                name: name(item),
                roots: scene_roots,
            });
        }
        if scenes.is_empty() {
            scenes.push(Scene {
                name: String::new(),
                roots,
            });
        }
        let default_scene = root.uint("scene", 0)? as usize;
        if default_scene >= scenes.len() {
            return Err(Error::Input);
        }
        let mut model = Self {
            scenes,
            default_scene,
            nodes,
            primitives,
            materials,
            textures,
            variants,
            cameras,
            lights,
            animations: Vec::new(),
            images: Vec::new(),
            meshes,
            skins,
            order,
        };
        for (i, item) in root.list("animations")?.iter().enumerate() {
            model
                .animations
                .push(Animation::load(&doc, item, i, &model)?);
        }
        for item in root.list("images")? {
            model.images.push(material::image(&doc, item)?);
        }
        Ok(model)
    }

    pub fn morph_targets(&self, node: usize) -> Option<&[String]> {
        let index = self.nodes.get(node)?.mesh?;
        Some(&self.meshes[index].targets)
    }
}
