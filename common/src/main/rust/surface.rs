use crate::material::{MAPS, Surface, TextureMap};
use crate::{Error, ImageData, Instance, Model, Primitive, Result, Texture, Topology};
use glam::{Mat2, Vec2, Vec3, Vec4};
use png::{BitDepth, ColorType, Compression, Encoder};

#[derive(Clone, Copy, PartialEq)]
pub enum Format {
    LabPbr,
    OldPbr,
}

pub struct Maps {
    pub color: Vec<u8>,
    pub normal: Vec<u8>,
    pub specular: Vec<u8>,
    pub channels: Vec<(usize, Vec<u8>)>,
}

#[derive(Clone, Copy, PartialEq)]
struct Transform {
    basis: Mat2,
    offset: Vec2,
    uv: usize,
}

impl Transform {
    fn new(map: TextureMap) -> Self {
        let rotation = Mat2::from_angle(map.rotation);
        Self {
            basis: rotation * Mat2::from_diagonal(Vec2::from(map.scale)),
            offset: Vec2::from(map.offset),
            uv: map.uv as usize,
        }
    }

    fn apply(self, uv: Vec2) -> Vec2 {
        self.basis * uv + self.offset
    }

    fn inverse(self) -> Self {
        let basis = if self.basis.determinant().abs() > 1e-12 {
            self.basis.inverse()
        } else {
            Mat2::IDENTITY
        };
        Self {
            basis,
            offset: -(basis * self.offset),
            uv: self.uv,
        }
    }
}

struct Layer<'a> {
    direct: bool,
    transform: Option<Transform>,
    texture: &'a Texture,
    image: &'a ImageData,
}

fn wrap(i: i32, n: i32, mode: u32) -> usize {
    match mode {
        33071 => i.clamp(0, n - 1) as usize,
        33648 => {
            let t = i.rem_euclid(n * 2);
            t.min(n * 2 - 1 - t) as usize
        }
        _ => i.rem_euclid(n) as usize,
    }
}

impl Layer<'_> {
    fn pixel(&self, x: i32, y: i32) -> Vec4 {
        let x = wrap(x, self.image.width as i32, self.texture.wrap_s);
        let y = wrap(y, self.image.height as i32, self.texture.wrap_t);
        let i = (y * self.image.width as usize + x) * 4;
        self.read(i)
    }

    fn read(&self, i: usize) -> Vec4 {
        let rgba = &self.image.pixels[i..i + 4];
        Vec4::new(
            rgba[0] as f32,
            rgba[1] as f32,
            rgba[2] as f32,
            rgba[3] as f32,
        ) / 255.
    }

    fn sample(&self, texel: Vec2, uv: Coordinates<'_>, offset: usize) -> Vec4 {
        if self.direct {
            return self.read(offset);
        }
        self.texel(self.transform.map_or(texel, |t| t.apply(uv.get(t.uv))))
    }

    fn texel(&self, coordinates: Vec2) -> Vec4 {
        let p = coordinates * Vec2::new(self.image.width as f32, self.image.height as f32);
        if self.texture.mag_filter == 9728 {
            return self.pixel(p.x.floor() as i32, p.y.floor() as i32);
        }
        let p = p - Vec2::splat(0.5);
        let x = p.x.floor() as i32;
        let y = p.y.floor() as i32;
        let f = p - p.floor();
        let right = x.saturating_add(1);
        let down = y.saturating_add(1);
        let a = self.pixel(x, y).lerp(self.pixel(right, y), f.x);
        let b = self.pixel(x, down).lerp(self.pixel(right, down), f.x);
        a.lerp(b, f.y)
    }
}

#[derive(Clone, Copy)]
struct Projection {
    first: u32,
    weights: Vec2,
}

#[derive(Clone, Copy)]
struct Coordinates<'a> {
    part: &'a Primitive,
    base: usize,
    point: Vec2,
    projection: Option<Projection>,
}

impl Coordinates<'_> {
    fn get(self, set: usize) -> Vec2 {
        let Some(hit) = self
            .projection
            .filter(|p| p.first != u32::MAX && set != self.base)
        else {
            return self.point;
        };
        let start = hit.first as usize;
        let point = |i| self.part.coordinate(set, self.part.indices[start + i]);
        let a = point(0);
        a + (point(1) - a) * hit.weights.x + (point(2) - a) * hit.weights.y
    }
}

fn reproject(part: &Primitive, base: Transform, size: Vec2) -> Result<Vec<Projection>> {
    let width = size.x as usize;
    let height = size.y as usize;
    let mut result = vec![
        Projection {
            first: u32::MAX,
            weights: Vec2::ZERO
        };
        width * height
    ];
    if part.topology != Topology::Triangles {
        return Ok(result);
    }
    let mut remaining = (width * height * 32).max(1 << 20);
    for (face, tri) in part.indices.as_chunks::<3>().0.iter().enumerate() {
        let [a, b, c] = tri.map(|i| base.apply(part.coordinate(base.uv, i)) * size);
        let edges = Mat2::from_cols(b - a, c - a);
        if edges.determinant().abs() < 1e-10 {
            continue;
        }
        let to_weights = edges.inverse();
        let low = a.min(b).min(c).floor().clamp(Vec2::ZERO, size).as_uvec2();
        let high = a.max(b).max(c).ceil().clamp(Vec2::ZERO, size).as_uvec2();
        let area = (high.x - low.x) as usize * (high.y - low.y) as usize;
        remaining = remaining.checked_sub(area).ok_or(Error::Capacity)?;
        for y in low.y..high.y {
            for x in low.x..high.x {
                let weights = to_weights * (Vec2::new(x as f32 + 0.5, y as f32 + 0.5) - a);
                if weights.min_element() >= -1e-5 && weights.x + weights.y <= 1.00001 {
                    result[y as usize * width + x as usize] = Projection {
                        first: (face * 3) as u32,
                        weights,
                    };
                }
            }
        }
    }
    Ok(result)
}

fn rgba(color: Vec4) -> [u8; 4] {
    color.to_array().map(|c| (c * 255.).round() as u8)
}

fn normal(map: Vec4, scale: f32) -> Vec3 {
    let v = 2. * map.truncate() - Vec3::ONE;
    Vec3::new(v.x * scale, v.y * scale, v.z).normalize_or(Vec3::Z)
}

fn linear(x: f32) -> f32 {
    if x == 1. {
        return 1.;
    }
    if x < 0.04045 {
        x / 12.92
    } else {
        ((x + 0.055) / 1.055).powf(2.4)
    }
}

fn encoded(x: f32) -> f32 {
    if x <= 0.0031308 {
        x * 12.92
    } else {
        1.055 * x.powf(1. / 2.4) - 0.055
    }
}

fn film_reflectance(base: f32, film: f32, thickness: f32) -> f32 {
    if thickness <= 0. || film < 1. {
        return base;
    }
    let root = base.clamp(0., 1. - f32::EPSILON).sqrt();
    let substrate = (1. + root) / (1. - root);
    let first = (1. - film) / (1. + film);
    let second = (film - substrate) / (film + substrate);
    let interference = |wavelength: f32| {
        let phase = 2. * std::f32::consts::TAU * film * thickness / wavelength;
        let cross = 2. * first * second * phase.cos();
        (first * first + second * second + cross) / (1. + (first * second).powi(2) + cross)
    };
    0.2126 * interference(650.) + 0.7152 * interference(550.) + 0.0722 * interference(450.)
}

fn encode(width: u32, height: u32, pixels: &[u8]) -> Result<Vec<u8>> {
    let mut bytes = Vec::new();
    let mut encoder = Encoder::new(&mut bytes, width, height);
    encoder.set_color(ColorType::Rgba);
    encoder.set_depth(BitDepth::Eight);
    encoder.set_compression(Compression::Fast);
    let mut writer = encoder.write_header().map_err(|_| Error::Layout)?;
    writer.write_image_data(pixels).map_err(|_| Error::Layout)?;
    writer.finish().map_err(|_| Error::Layout)?;
    Ok(bytes)
}

struct Baker<'a> {
    base: Transform,
    surface: &'a Surface,
    layers: [Option<Layer<'a>>; MAPS.len()],
}

impl<'a> Baker<'a> {
    fn new(model: &'a Model, surface: &'a Surface) -> Self {
        let base = Transform::new(surface.maps[0]);
        let layers = surface.maps.map(|map| {
            if map.texture < 0. {
                return None;
            }
            let texture = &model.textures[map.texture as usize];
            let transform = Transform::new(map);
            Some(Layer {
                direct: false,
                texture,
                image: &model.images[texture.image],
                // Shared texture space needs no inverse, even for a singular transform.
                transform: (transform != base).then_some(transform),
            })
        });
        Self {
            base,
            surface,
            layers,
        }
    }

    fn opacity(&self, alpha: f32, transmission: f32) -> f32 {
        let f = &self.surface.factors;
        let coverage = match f[13] {
            0. => 1.,
            1. => u8::from(alpha * f[3] >= f[12]) as f32,
            _ => alpha,
        };
        let reflectance = ((f[19] - 1.) / (f[19] + 1.)).powi(2) * f[27];
        coverage * (1. - transmission * (1. - reflectance.clamp(0., 1.)))
    }

    fn channels(
        &self,
        texel: Vec2,
        uv: Coordinates<'_>,
        format: Format,
        offset: usize,
    ) -> [[u8; 4]; 3] {
        let read = |i: usize| {
            self.layers[i]
                .as_ref()
                .map_or(Vec4::ONE, |layer| layer.sample(texel, uv, offset))
        };
        let f = &self.surface.factors;
        let mut base = read(0);
        let properties = read(1);
        let mut metallic = f[8] * properties.z;
        let mut roughness = f[9] * properties.y;
        let mut n = self.layers[2].as_ref().map_or(Vec3::Z, |layer| {
            normal(layer.sample(texel, uv, offset), f[10])
        });
        let ao = 1. + (read(3).x - 1.) * f[11];
        let emission = read(4);
        let glow = (0..3)
            .map(|i| f[4 + i] * linear(emission[i]) * f[7])
            .fold(0., f32::max)
            .clamp(0., 1.);
        let mut f0 = ((f[19] - 1.) / (f[19] + 1.)).powi(2) * f[27] * read(10).w;
        let specular = read(11);
        f0 *= (0..3)
            .map(|i| f[24 + i] * linear(specular[i]))
            .fold(0., f32::max);
        if f[47] > 0. {
            let sg = read(19);
            f0 = (0..3).map(|i| f[48 + i] * linear(sg[i])).fold(0., f32::max);
            metallic = ((f0 - 0.04) / 0.96).clamp(0., 1.);
            roughness = 1. - f[51] * sg.w;
        }
        if f[40] > 0. {
            let strength = (f[40] * read(16).z).clamp(0., 1.);
            let minor = roughness * roughness;
            let major = minor + (1. - minor) * strength * strength;
            roughness = (minor * major).sqrt().sqrt();
        }
        if f[36] > 0. {
            let amount = (f[36] * read(14).x).clamp(0., 1.);
            let thickness = f[38] + (f[39] - f[38]) * read(15).y;
            f0 += amount * (film_reflectance(f0, f[37], thickness) - f0);
        }
        if f[20..23].iter().any(|&value| value > 0.) {
            let sheen = read(8);
            let strength = (0..3)
                .map(|i| f[20 + i] * linear(sheen[i]))
                .fold(0., f32::max)
                .clamp(0., 1.);
            roughness += (f[23] * read(9).w - roughness) * strength;
        }
        let coat = (f[16] * read(5).x).clamp(0., 1.);
        if coat > 0. {
            let gloss = f[17] * read(6).y;
            roughness += (roughness.min(gloss) - roughness) * coat;
            f0 += (f0.max(0.04) - f0) * coat;
            if let Some(layer) = &self.layers[7] {
                n = n
                    .lerp(normal(layer.sample(texel, uv, offset), f[18]), coat)
                    .normalize_or(Vec3::Z);
            }
        }
        let diffuse = f[43] * read(17).w;
        let scatter = (f[42] * read(21).w)
            .max(diffuse * (1. - metallic))
            .clamp(0., 1.);
        let transmission = (f[32] * read(12).x).clamp(0., 1.);
        if transmission > 0. && f[33] > 0. && f[31] > 0. && f[31] < f32::MAX {
            let distance = f[33] * read(13).y / f[31];
            for i in 0..3 {
                let attenuation = f[28 + i].clamp(0., 1.).powf(distance);
                base[i] = encoded(linear(base[i]) * (1. + (attenuation - 1.) * transmission));
            }
        }
        base.w = self.opacity(base.w, transmission);
        let (normal, specular) = match format {
            Format::LabPbr => {
                let reflectance = if metallic >= 0.5 {
                    1.
                } else {
                    f0.min(229. / 255.)
                };
                let subsurface = if scatter > 0. {
                    (65. + scatter * 190.) / 255.
                } else {
                    0.
                };
                (
                    Vec4::new(n.x * 0.5 + 0.5, n.y * 0.5 + 0.5, ao, 1.),
                    Vec4::new(
                        1. - roughness,
                        reflectance,
                        subsurface,
                        glow * (254. / 255.),
                    ),
                )
            }
            Format::OldPbr => (
                (n * 0.5 + Vec3::splat(0.5)).extend(1.),
                Vec4::new(1. - roughness, metallic, glow, 1.),
            ),
        };
        [rgba(base), rgba(normal), rgba(specular)]
    }

    fn bake(mut self, part: &Primitive, format: Format, requested: u32) -> Result<Maps> {
        let mut width = 1;
        let mut height = 1;
        for layer in self.layers.iter().flatten() {
            width = width.max(layer.image.width);
            height = height.max(layer.image.height);
        }
        let count = width as usize * height as usize;
        if count > 16 << 20 {
            return Err(Error::Capacity);
        }
        let size = Vec2::new(width as f32, height as f32);
        let factors = &self.surface.factors;
        let absorption = factors[32] > 0. && factors[33] > 0. && factors[31] < f32::MAX;
        if requested == 0 && !absorption && self.layers[1..].iter().all(Option::is_none) {
            let [white, normal, specular] = self.channels(
                Vec2::ZERO,
                Coordinates {
                    part,
                    base: self.base.uv,
                    point: Vec2::ZERO,
                    projection: None,
                },
                format,
                0,
            );
            let mut color = self.layers[0]
                .as_ref()
                .map_or_else(|| white.to_vec(), |layer| layer.image.pixels.clone());
            if self.layers[0].is_some() {
                let transmission = self.surface.factors[32].clamp(0., 1.);
                for pixel in color.as_chunks_mut::<4>().0 {
                    pixel[3] =
                        (self.opacity(pixel[3] as f32 / 255., transmission) * 255.).round() as u8;
                }
            }
            return Ok(Maps {
                color: encode(width, height, &color)?,
                normal: encode(width, height, &normal.repeat(count))?,
                specular: encode(width, height, &specular.repeat(count))?,
                channels: Vec::new(),
            });
        }

        let base = self.base;
        for layer in self.layers.iter_mut().flatten() {
            layer.direct = layer.transform.is_none()
                && layer.image.width == width
                && layer.image.height == height;
        }
        let inverse = base.inverse();
        let other = if self
            .layers
            .iter()
            .flatten()
            .any(|l| l.transform.is_some_and(|t| t.uv != base.uv))
        {
            reproject(part, base, size)?
        } else {
            Vec::new()
        };
        let stride = width as usize;
        let mut color = vec![[0_u8; 4]; count];
        let mut normal = vec![[0_u8; 4]; count];
        let mut specular = vec![[0_u8; 4]; count];
        let render = |first: usize,
                      colors: &mut [[u8; 4]],
                      normals: &mut [[u8; 4]],
                      properties: &mut [[u8; 4]]| {
            for (i, ((color, normal), specular)) in
                colors.iter_mut().zip(normals).zip(properties).enumerate()
            {
                let index = first + i;
                let texel =
                    Vec2::new((index % stride) as f32 + 0.5, (index / stride) as f32 + 0.5) / size;
                let uv = Coordinates {
                    part,
                    base: base.uv,
                    point: inverse.apply(texel),
                    projection: other.get(index).copied(),
                };
                [*color, *normal, *specular] = self.channels(texel, uv, format, index * 4);
            }
        };
        let workers = count.div_ceil(32768).min(8);
        if workers == 1 {
            render(0, &mut color, &mut normal, &mut specular);
        } else {
            let span = count.div_ceil(workers);
            std::thread::scope(|scope| {
                let ranges = color
                    .chunks_mut(span)
                    .zip(normal.chunks_mut(span))
                    .zip(specular.chunks_mut(span));
                for (chunk, ((c, n), s)) in ranges.enumerate() {
                    scope.spawn(move || render(chunk * span, c, n, s));
                }
            });
        }
        let mut channels = Vec::new();
        let mut scratch = Vec::new();
        let mut budget = 256_usize << 20;
        for (id, layer) in self.layers.iter().enumerate() {
            let Some(layer) = layer else { continue };
            if requested & (1 << id) == 0 {
                continue;
            }
            let pixels = if layer.direct {
                &layer.image.pixels
            } else {
                scratch.resize(count * 4, 0);
                for (index, out) in scratch.as_chunks_mut::<4>().0.iter_mut().enumerate() {
                    let point =
                        Vec2::new((index % stride) as f32 + 0.5, (index / stride) as f32 + 0.5)
                            / size;
                    let uv = Coordinates {
                        part,
                        base: base.uv,
                        point: inverse.apply(point),
                        projection: other.get(index).copied(),
                    };
                    out.copy_from_slice(&rgba(layer.sample(point, uv, index * 4)));
                }
                &scratch
            };
            let image = encode(width, height, pixels)?;
            budget = budget.checked_sub(image.len()).ok_or(Error::Capacity)?;
            channels.push((id, image));
        }
        Ok(Maps {
            color: encode(width, height, color.as_flattened())?,
            normal: encode(width, height, normal.as_flattened())?,
            specular: encode(width, height, specular.as_flattened())?,
            channels,
        })
    }
}

impl Instance {
    pub fn bake(&self, batch: usize, format: Format) -> Result<Maps> {
        self.bake_material(batch, format, 0)
    }

    pub(crate) fn bake_material(
        &self,
        batch: usize,
        format: Format,
        channels: u32,
    ) -> Result<Maps> {
        let batch = self.batches.get(batch).ok_or(Error::Input)?;
        let part = &self.model.primitives[batch.primitive];
        Baker::new(&self.model, &self.pose.surfaces[batch.material]).bake(part, format, channels)
    }
}
