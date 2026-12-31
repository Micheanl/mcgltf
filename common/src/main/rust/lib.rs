#![deny(unsafe_op_in_unsafe_fn)]

use thiserror::Error;

#[derive(Debug, Error)]
pub enum Error {
    #[error("Invalid glTF data")]
    Input,
    #[error("Invalid buffer layout")]
    Layout,
    #[error("Model exceeds resource limits")]
    Capacity,
    #[error("Unsupported glTF encoding")]
    Unsupported,
    #[error("Unsupported required extension {0}")]
    Extension(String),
    #[error("Missing external resource {0}")]
    Resource(String),
}

pub type Result<T> = std::result::Result<T, Error>;

mod accessor;
mod animation;
mod atlas;
mod bounds;
mod deformation;
mod document;
mod draco;
mod entity;
mod ffi;
mod geometry;
mod json;
mod lighting;
mod material;
mod meshlet;
mod meshopt;
mod pose;
mod rig;
mod scene;
mod spring;
mod surface;
mod texture;
mod voice;

pub use animation::Animation;
pub use document::Resolver;
pub use geometry::{Primitive, Topology, Vertex};
pub use material::{Material, Texture};
pub use pose::Instance;
pub use scene::{Camera, Light, Model, Node, Scene};
pub use surface::{Format, Maps};
pub use texture::ImageData;

pub const EXTENSIONS: &[&str] = &[
    "EXT_mesh_gpu_instancing",
    "EXT_meshopt_compression",
    "EXT_texture_webp",
    "KHR_animation_pointer",
    "KHR_draco_mesh_compression",
    "KHR_lights_punctual",
    "KHR_materials_anisotropy",
    "KHR_materials_clearcoat",
    "KHR_materials_diffuse_transmission",
    "KHR_materials_dispersion",
    "KHR_materials_emissive_strength",
    "KHR_materials_ior",
    "KHR_materials_iridescence",
    "KHR_materials_pbrSpecularGlossiness",
    "KHR_materials_retroreflection",
    "KHR_materials_scatter",
    "KHR_materials_sheen",
    "KHR_materials_specular",
    "KHR_materials_transmission",
    "KHR_materials_unlit",
    "KHR_materials_variants",
    "KHR_materials_volume",
    "KHR_mesh_quantization",
    "KHR_node_visibility",
    "KHR_meshopt_compression",
    "KHR_texture_basisu",
    "KHR_texture_transform",
];
