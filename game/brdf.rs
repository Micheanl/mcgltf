use glam::{Vec2, Vec3};
use png::{BitDepth, ColorType, Encoder};
use std::error::Error;
use std::f32::consts::TAU;
use std::fs::File;
use std::io::BufWriter;

const SIZE: usize = 128;
const SAMPLES: usize = 1024;

fn disk(index: u32) -> Vec2 {
    let radius = ((index as f32 + 0.5) / SAMPLES as f32).sqrt();
    let angle = index.reverse_bits() as f32 * (TAU / 4294967296.);
    let (sin, cos) = angle.sin_cos();
    Vec2::new(cos, sin) * radius
}

fn masking(alpha: f32, cosine: f32) -> f32 {
    let slope = (1. - cosine * cosine).max(0.) / (cosine * cosine);
    ((1. + alpha * alpha * slope).sqrt() - 1.) * 0.5
}

// Sample the GGX distribution of visible normals and separate the two Schlick coefficients.
fn integrate(nv: f32, roughness: f32, samples: &[Vec2]) -> Vec2 {
    let alpha = roughness * roughness;
    let view = Vec3::new((1. - nv * nv).sqrt(), 0., nv);
    let stretched = Vec3::new(view.x * alpha, 0., nv).normalize();
    let across = Vec3::new(-stretched.z, 0., stretched.x);
    let blend = (1. + stretched.z) * 0.5;
    let visibility = 1. + masking(alpha, nv);
    let mut integral = Vec2::ZERO;
    for &point in samples {
        let y = (1. - blend) * (1. - point.x * point.x).sqrt() + blend * point.y;
        let z = (1. - point.x * point.x - y * y).max(0.).sqrt();
        let disk_normal = point.x * Vec3::Y + y * across + z * stretched;
        let half = Vec3::new(
            disk_normal.x * alpha,
            disk_normal.y * alpha,
            disk_normal.z.max(0.),
        )
        .normalize();
        let vh = view.dot(half).clamp(0., 1.);
        let nl = 2. * vh * half.z - nv;
        if nl > 0. {
            let grazing = (1. - vh).powi(5);
            let weight = visibility / (visibility + masking(alpha, nl));
            integral += Vec2::new(1. - grazing, grazing) * weight;
        }
    }
    integral / samples.len() as f32
}

fn main() -> Result<(), Box<dyn Error>> {
    let output = std::env::args_os().nth(1).ok_or("Missing destination")?;
    let samples: Vec<_> = (0..SAMPLES as u32).map(disk).collect();
    let mut pixels = Vec::with_capacity(SIZE * SIZE * 4);
    for y in 0..SIZE {
        let roughness = (y as f32 + 0.5) / SIZE as f32;
        for x in 0..SIZE {
            let nv = (x as f32 + 0.5) / SIZE as f32;
            let coefficients = integrate(nv, roughness, &samples);
            let [a, b] = (coefficients * u16::MAX as f32)
                .round()
                .as_uvec2()
                .to_array();
            pixels.extend([(a >> 8) as u8, (b >> 8) as u8, a as u8, b as u8]);
        }
    }
    let mut encoder = Encoder::new(
        BufWriter::new(File::create(output)?),
        SIZE as u32,
        SIZE as u32,
    );
    encoder.set_color(ColorType::Rgba);
    encoder.set_depth(BitDepth::Eight);
    let mut writer = encoder.write_header()?;
    writer.write_image_data(&pixels)?;
    writer.finish()?;
    Ok(())
}
