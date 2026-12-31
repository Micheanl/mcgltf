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
    fn sampling(&self) -> f32 {
        let wrap = |mode| match mode {
            33071 => 1u32,
            33648 => 2,
            _ => 0,
        };
        let min_linear = matches!(self.min_filter, 9729 | 9985 | 9987);
        let mag_linear = self.mag_filter == 9729;
        let flags = wrap(self.wrap_s)
            | (wrap(self.wrap_t) << 2)
            | (u32::from(min_linear) << 4)
            | (u32::from(mag_linear) << 5);
        (flags + 1) as f32
    }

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

pub const MAPS: [&str; 23] = [
    "pbrMetallicRoughness/baseColorTexture",
    "pbrMetallicRoughness/metallicRoughnessTexture",
    "normalTexture",
    "occlusionTexture",
    "emissiveTexture",
    "extensions/KHR_materials_clearcoat/clearcoatTexture",
    "extensions/KHR_materials_clearcoat/clearcoatRoughnessTexture",
    "extensions/KHR_materials_clearcoat/clearcoatNormalTexture",
    "extensions/KHR_materials_sheen/sheenColorTexture",
    "extensions/KHR_materials_sheen/sheenRoughnessTexture",
    "extensions/KHR_materials_specular/specularTexture",
    "extensions/KHR_materials_specular/specularColorTexture",
    "extensions/KHR_materials_transmission/transmissionTexture",
    "extensions/KHR_materials_volume/thicknessTexture",
    "extensions/KHR_materials_iridescence/iridescenceTexture",
    "extensions/KHR_materials_iridescence/iridescenceThicknessTexture",
    "extensions/KHR_materials_anisotropy/anisotropyTexture",
    "extensions/KHR_materials_diffuse_transmission/diffuseTransmissionTexture",
    "extensions/KHR_materials_diffuse_transmission/diffuseTransmissionColorTexture",
    "extensions/KHR_materials_pbrSpecularGlossiness/specularGlossinessTexture",
    "extensions/KHR_materials_retroreflection/retroreflectionTexture",
    "extensions/KHR_materials_scatter/scatterStrengthTexture",
    "extensions/KHR_materials_scatter/multiscatterColorTexture",
];

#[derive(Clone, Copy, Pod, Zeroable)]
#[repr(C)]
pub struct TextureMap {
    pub offset: [f32; 2],
    pub scale: [f32; 2],
    pub rotation: f32,
    pub uv: f32,
    pub texture: f32,
    pub sampling: f32,
}

impl Default for TextureMap {
    fn default() -> Self {
        Self {
            offset: [0.; 2],
            scale: [1.; 2],
            rotation: 0.,
            uv: 0.,
            texture: -1.,
            sampling: 0.,
        }
    }
}

impl TextureMap {
    fn load(info: &Value, textures: &[Texture]) -> Result<Self> {
        let id = info.id("index")?;
        let sampler = textures.get(id).ok_or(Error::Input)?;
        let mut uv = info.uint("texCoord", 0)?;
        let mut map = Self {
            texture: id as f32,
            sampling: sampler.sampling(),
            ..Self::default()
        };
        if let Some(transform) = info.extension("KHR_texture_transform") {
            uv = transform.uint("texCoord", uv)?;
            map.offset = transform.vec_or("offset", [0.; 2])?;
            map.scale = transform.vec_or("scale", [1.; 2])?;
            map.rotation = transform.float("rotation", 0.)?;
        }
        if uv > 1 << f32::MANTISSA_DIGITS {
            return Err(Error::Capacity);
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

macro_rules! material_fields {
    ($($slot:literal => $path:literal, $initial:expr;)*) => {
        const PROPERTIES: &[(&str, usize, &[f32])] = &[$(($path, $slot, &$initial)),*];
    };
}

material_fields! {
    0 => "pbrMetallicRoughness/baseColorFactor", [1.; 4];
    4 => "emissiveFactor", [0.; 3];
    7 => "extensions/KHR_materials_emissive_strength/emissiveStrength", [1.];
    8 => "pbrMetallicRoughness/metallicFactor", [1.];
    9 => "pbrMetallicRoughness/roughnessFactor", [1.];
    10 => "normalTexture/scale", [1.];
    11 => "occlusionTexture/strength", [1.];
    12 => "alphaCutoff", [0.5];
    16 => "extensions/KHR_materials_clearcoat/clearcoatFactor", [0.];
    17 => "extensions/KHR_materials_clearcoat/clearcoatRoughnessFactor", [0.];
    18 => "extensions/KHR_materials_clearcoat/clearcoatNormalTexture/scale", [1.];
    19 => "extensions/KHR_materials_ior/ior", [1.5];
    20 => "extensions/KHR_materials_sheen/sheenColorFactor", [0.; 3];
    23 => "extensions/KHR_materials_sheen/sheenRoughnessFactor", [0.];
    24 => "extensions/KHR_materials_specular/specularColorFactor", [1.; 3];
    27 => "extensions/KHR_materials_specular/specularFactor", [1.];
    28 => "extensions/KHR_materials_volume/attenuationColor", [1.; 3];
    31 => "extensions/KHR_materials_volume/attenuationDistance", [f32::MAX];
    32 => "extensions/KHR_materials_transmission/transmissionFactor", [0.];
    33 => "extensions/KHR_materials_volume/thicknessFactor", [0.];
    34 => "extensions/KHR_materials_dispersion/dispersion", [0.];
    35 => "extensions/KHR_materials_retroreflection/retroreflectionFactor", [0.];
    36 => "extensions/KHR_materials_iridescence/iridescenceFactor", [0.];
    37 => "extensions/KHR_materials_iridescence/iridescenceIor", [1.3];
    38 => "extensions/KHR_materials_iridescence/iridescenceThicknessMinimum", [100.];
    39 => "extensions/KHR_materials_iridescence/iridescenceThicknessMaximum", [400.];
    40 => "extensions/KHR_materials_anisotropy/anisotropyStrength", [0.];
    41 => "extensions/KHR_materials_anisotropy/anisotropyRotation", [0.];
    42 => "extensions/KHR_materials_scatter/scatterStrengthFactor", [0.];
    43 => "extensions/KHR_materials_diffuse_transmission/diffuseTransmissionFactor", [0.];
    44 => "extensions/KHR_materials_diffuse_transmission/diffuseTransmissionColorFactor", [1.; 3];
    48 => "extensions/KHR_materials_pbrSpecularGlossiness/specularFactor", [1.; 3];
    51 => "extensions/KHR_materials_pbrSpecularGlossiness/glossinessFactor", [1.];
    52 => "extensions/KHR_materials_scatter/multiscatterColorFactor", [1.; 3];
    55 => "extensions/KHR_materials_scatter/scatterAnisotropy", [0.];
}

fn at<'a>(item: &'a Value, path: &str) -> Option<&'a Value> {
    path.split('/').try_fold(item, |node, key| node.get(key))
}

// Loading and KHR_animation_pointer must agree on the complete property path.
pub(crate) fn property(path: &str) -> Option<(usize, usize)> {
    if let Some((map, field)) = path.split_once("/extensions/KHR_texture_transform/") {
        let index = match map {
            "extensions/KHR_materials_pbrSpecularGlossiness/diffuseTexture" => 0,
            _ => MAPS.iter().position(|&path| path == map)?,
        };
        let start = (std::mem::offset_of!(Surface, maps) + index * size_of::<TextureMap>())
            / size_of::<f32>();
        return match field {
            "offset" => Some((start, 2)),
            "scale" => Some((start + 2, 2)),
            "rotation" => Some((start + 4, 1)),
            _ => None,
        };
    }
    if path == "extensions/KHR_materials_pbrSpecularGlossiness/diffuseFactor" {
        return Some((0, 4));
    }
    if path == "extensions/KHR_materials_scatter/scatterColorFactor" {
        return Some((52, 3));
    }
    PROPERTIES
        .iter()
        .find(|(field, _, _)| path == *field)
        .map(|(_, offset, default)| (*offset, default.len()))
}

impl Material {
    pub(crate) fn load(item: &Value, textures: &[Texture]) -> Result<Self> {
        let mut factors = [0.; 56];
        for &(field, offset, default) in PROPERTIES {
            let value = at(item, field);
            let values = &mut factors[offset..offset + default.len()];
            match value {
                None => values.copy_from_slice(default),
                Some(value) if default.len() == 1 => values[0] = value.number()?,
                Some(value) => value.read_floats(values)?,
            }
        }
        if let Some(scatter) = item.extension("KHR_materials_scatter")
            && scatter.get("multiscatterColorFactor").is_none()
            && let Some(color) = scatter.get("scatterColorFactor")
        {
            color.read_floats(&mut factors[52..55])?;
        }
        factors[13] = match item.text("alphaMode").unwrap_or("OPAQUE") {
            "OPAQUE" => 0.,
            "MASK" => 1.,
            "BLEND" => 2.,
            _ => return Err(Error::Input),
        };
        factors[14] = u8::from(item.flag("doubleSided", false)?) as f32;
        factors[15] = u8::from(item.extension("KHR_materials_unlit").is_some()) as f32;
        let mut maps = [TextureMap::default(); MAPS.len()];
        for (slot, &key) in MAPS.iter().enumerate() {
            if let Some(value) = at(item, key) {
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
