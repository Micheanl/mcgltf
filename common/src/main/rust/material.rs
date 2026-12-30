use crate::document::Document;
use crate::json::{Json, JsonValueTrait, Value};
use crate::texture::{self, ImageData};
use crate::{Error, Result};
use bytemuck::{Pod, Zeroable};
use std::borrow::Cow;

pub struct Texture {
    pub image: usize,
    pub wrap_s: u32,
    pub wrap_t: u32,
    pub min_filter: u32,
    pub mag_filter: u32,
}

impl Texture {
    pub(crate) fn load(root: &Value, entry: &Value) -> Result<Self> {
        let source = entry
            .extension("KHR_texture_basisu")
            .or_else(|| entry.extension("EXT_texture_webp"))
            .unwrap_or(entry);
        let image = source.id("source")?;
        root.entry("images", image)?;
        let sampler = entry
            .index_of("sampler")?
            .map(|id| root.entry("samplers", id))
            .transpose()?;
        let field = |key, default| sampler.map_or(Ok(default), |s| s.uint(key, default));
        let texture = Self {
            image,
            wrap_s: field("wrapS", 10497)?,
            wrap_t: field("wrapT", 10497)?,
            min_filter: field("minFilter", 9987)?,
            mag_filter: field("magFilter", 9729)?,
        };
        if ![texture.wrap_s, texture.wrap_t]
            .iter()
            .all(|v| matches!(v, 33071 | 33648 | 10497))
            || !matches!(texture.min_filter, 9728 | 9729 | 9984..=9987)
            || !matches!(texture.mag_filter, 9728 | 9729)
        {
            return Err(Error::Input);
        }
        Ok(texture)
    }
}

pub(crate) fn image(doc: &Document<'_>, entry: &Value) -> Result<ImageData> {
    let bytes = match (entry.text("uri"), entry.index_of("bufferView")?) {
        (Some(uri), None) => doc.resolve(uri)?,
        (None, Some(id)) => Cow::Borrowed(doc.view(id)?),
        _ => return Err(Error::Input),
    };
    texture::load(&bytes, doc)
}

pub const MAPS: [&str; 21] = [
    "baseColorTexture",
    "metallicRoughnessTexture",
    "normalTexture",
    "occlusionTexture",
    "emissiveTexture",
    "clearcoatTexture",
    "clearcoatRoughnessTexture",
    "clearcoatNormalTexture",
    "sheenColorTexture",
    "sheenRoughnessTexture",
    "specularTexture",
    "specularColorTexture",
    "transmissionTexture",
    "thicknessTexture",
    "iridescenceTexture",
    "iridescenceThicknessTexture",
    "anisotropyTexture",
    "diffuseTransmissionTexture",
    "diffuseTransmissionColorTexture",
    "specularGlossinessTexture",
    "retroreflectionTexture",
];

#[derive(Clone, Copy, Pod, Zeroable)]
#[repr(C)]
pub struct TextureMap {
    pub offset: [f32; 2],
    pub scale: [f32; 2],
    pub rotation: f32,
    pub uv: f32,
    pub texture: f32,
    pub padding: f32,
}

impl Default for TextureMap {
    fn default() -> Self {
        Self {
            offset: [0.; 2],
            scale: [1.; 2],
            rotation: 0.,
            uv: 0.,
            texture: -1.,
            padding: 0.,
        }
    }
}

impl TextureMap {
    fn load(info: &Value, textures: usize) -> Result<Self> {
        let id = info.id("index")?;
        if id >= textures {
            return Err(Error::Input);
        }
        let mut uv = info.uint("texCoord", 0)?;
        let mut map = Self {
            texture: id as f32,
            ..Self::default()
        };
        if let Some(transform) = info.extension("KHR_texture_transform") {
            uv = transform.uint("texCoord", uv)?;
            map.offset = transform.vec_or("offset", [0.; 2])?;
            map.scale = transform.vec_or("scale", [1.; 2])?;
            map.rotation = transform.float("rotation", 0.)?;
        }
        if uv > 1 {
            return Err(Error::Unsupported);
        }
        map.uv = uv as f32;
        Ok(map)
    }
}

#[derive(Clone, Copy, Pod, Zeroable)]
#[repr(C)]
pub struct Surface {
    pub factors: [f32; 56],
    pub maps: [TextureMap; MAPS.len()],
}

pub struct Material {
    pub name: String,
    pub surface: Surface,
}

const PROPERTIES: &[(&str, usize, &[f32])] = &[
    ("baseColorFactor", 0, &[1.; 4]),
    ("emissiveFactor", 4, &[0.; 3]),
    ("emissiveStrength", 7, &[1.]),
    ("metallicFactor", 8, &[1.]),
    ("roughnessFactor", 9, &[1.]),
    ("normalTexture/scale", 10, &[1.]),
    ("occlusionTexture/strength", 11, &[1.]),
    ("alphaCutoff", 12, &[0.5]),
    ("clearcoatFactor", 16, &[0.]),
    ("clearcoatRoughnessFactor", 17, &[0.]),
    ("clearcoatNormalTexture/scale", 18, &[1.]),
    ("ior", 19, &[1.5]),
    ("sheenColorFactor", 20, &[0.; 3]),
    ("sheenRoughnessFactor", 23, &[0.]),
    ("specularColorFactor", 24, &[1.; 3]),
    ("specularFactor", 27, &[1.]),
    ("attenuationColor", 28, &[1.; 3]),
    ("attenuationDistance", 31, &[f32::MAX]),
    ("transmissionFactor", 32, &[0.]),
    ("thicknessFactor", 33, &[0.]),
    ("dispersion", 34, &[0.]),
    ("retroreflectionFactor", 35, &[0.]),
    ("iridescenceFactor", 36, &[0.]),
    ("iridescenceIor", 37, &[1.3]),
    ("iridescenceThicknessMinimum", 38, &[100.]),
    ("iridescenceThicknessMaximum", 39, &[400.]),
    ("anisotropyStrength", 40, &[0.]),
    ("anisotropyRotation", 41, &[0.]),
    ("scatterStrengthFactor", 42, &[0.]),
    ("diffuseTransmissionFactor", 43, &[0.]),
    ("diffuseTransmissionColorFactor", 44, &[1.; 3]),
    ("specularFactorRGB", 48, &[1.; 3]),
    ("glossinessFactor", 51, &[1.]),
    ("scatterColorFactor", 52, &[1.; 3]),
];

pub(crate) fn property(path: &str) -> Option<(usize, usize)> {
    if let Some((map_path, property)) = path.split_once("/extensions/KHR_texture_transform/") {
        let name = map_path.rsplit('/').next()?;
        let slot = if name == "diffuseTexture" {
            0
        } else {
            MAPS.iter().position(|&s| s == name)?
        };
        let base = 56 + 8 * slot;
        return match property {
            "offset" => Some((base, 2)),
            "scale" => Some((base + 2, 2)),
            "rotation" => Some((base + 4, 1)),
            _ => None,
        };
    }
    if path.ends_with("pbrSpecularGlossiness/specularFactor") {
        return Some((48, 3));
    }
    if path.ends_with("/diffuseFactor") {
        return Some((0, 4));
    }
    PROPERTIES
        .iter()
        .find(|(field, _, _)| {
            path == *field || path.strip_suffix(*field).is_some_and(|p| p.ends_with('/'))
        })
        .map(|(_, at, default)| (*at, default.len()))
}

fn source<'a>(item: &'a Value, name: &str) -> Option<&'a Value> {
    let extension = match name {
        "baseColorTexture"
        | "baseColorFactor"
        | "metallicRoughnessTexture"
        | "metallicFactor"
        | "roughnessFactor" => return item.get("pbrMetallicRoughness"),
        "emissiveStrength" => "KHR_materials_emissive_strength",
        "ior" => "KHR_materials_ior",
        "attenuationColor" | "attenuationDistance" | "thicknessFactor" | "thicknessTexture" => {
            "KHR_materials_volume"
        }
        "dispersion" => "KHR_materials_dispersion",
        "glossinessFactor" | "specularFactorRGB" | "specularGlossinessTexture" => {
            "KHR_materials_pbrSpecularGlossiness"
        }
        n if n.starts_with("clearcoat") => "KHR_materials_clearcoat",
        n if n.starts_with("sheen") => "KHR_materials_sheen",
        n if n.starts_with("specular") => "KHR_materials_specular",
        n if n.starts_with("transmission") => "KHR_materials_transmission",
        n if n.starts_with("diffuseTransmission") => "KHR_materials_diffuse_transmission",
        n if n.starts_with("iridescence") => "KHR_materials_iridescence",
        n if n.starts_with("anisotropy") => "KHR_materials_anisotropy",
        n if n.starts_with("retroreflection") => "KHR_materials_retroreflection",
        n if n.starts_with("scatter") => "KHR_materials_scatter",
        _ => return Some(item),
    };
    item.extension(extension)
}

impl Material {
    pub(crate) fn load(item: &Value, textures: usize) -> Result<Self> {
        let mut factors = [0.; 56];
        for &(field, offset, default) in PROPERTIES {
            let key = if field == "specularFactorRGB" {
                "specularFactor"
            } else {
                field
            };
            let value = key
                .split('/')
                .fold(source(item, field), |v, key| v.and_then(|v| v.get(key)));
            let values = &mut factors[offset..offset + default.len()];
            match value {
                None => values.copy_from_slice(default),
                Some(value) if default.len() == 1 => values[0] = value.number()?,
                Some(value) => {
                    let components = value.values()?;
                    if components.len() != default.len() {
                        return Err(Error::Input);
                    }
                    for (dst, component) in values.iter_mut().zip(components) {
                        *dst = component.number()?;
                    }
                }
            }
        }
        factors[13] = match item.text("alphaMode").unwrap_or("OPAQUE") {
            "OPAQUE" => 0.,
            "MASK" => 1.,
            "BLEND" => 2.,
            _ => return Err(Error::Input),
        };
        factors[14] = u8::from(
            item.get("doubleSided")
                .and_then(|v| v.as_bool())
                .unwrap_or(false),
        ) as f32;
        factors[15] = u8::from(item.extension("KHR_materials_unlit").is_some()) as f32;
        let mut maps = [TextureMap::default(); MAPS.len()];
        for (slot, &key) in MAPS.iter().enumerate() {
            if let Some(value) = source(item, key).and_then(|v| v.get(key)) {
                maps[slot] = TextureMap::load(value, textures)?;
            }
        }
        if let Some(legacy) = item.extension("KHR_materials_pbrSpecularGlossiness") {
            factors[47] = 1.;
            factors[0..4].copy_from_slice(&legacy.vec_or("diffuseFactor", [1.; 4])?);
            if let Some(map) = legacy.get("diffuseTexture") {
                maps[0] = TextureMap::load(map, textures)?;
            }
        }
        Ok(Self {
            name: item.text("name").unwrap_or_default().to_owned(),
            surface: Surface { factors, maps },
        })
    }
}
