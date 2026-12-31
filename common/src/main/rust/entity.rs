use crate::{Error, Instance, Result, Topology};
use bytemuck::{Pod, Zeroable, bytes_of};
use glam::{Vec2, Vec3};

#[derive(Clone, Copy, Pod, Zeroable)]
#[repr(C)]
struct Format {
    stride: u32,
    position: u32,
    color: u32,
    uv: u32,
    overlay: u32,
    light: u32,
    normal: u32,
    entity: u32,
    midpoint: u32,
    tangent: u32,
}

impl Format {
    fn read(bytes: &[u8]) -> Result<Self> {
        let f: Self = bytemuck::try_pod_read_unaligned(bytes).map_err(|_| Error::Layout)?;
        let fields = [
            (f.position, 12),
            (f.color, 4),
            (f.uv, 8),
            (f.overlay, 4),
            (f.light, 4),
            (f.normal, 3),
            (f.entity, 6),
            (f.midpoint, 8),
            (f.tangent, 4),
        ];
        for (i, &(offset, width)) in fields.iter().enumerate() {
            if offset > f.stride.saturating_sub(width) {
                return Err(Error::Layout);
            }
            for &(other, other_width) in &fields[i + 1..] {
                if offset < other + other_width && other < offset + width {
                    return Err(Error::Layout);
                }
            }
        }
        Ok(f)
    }
}

fn signed(value: f32) -> i8 {
    (value.clamp(-1., 1.) * 127. + 0.5).floor() as i8
}

fn display(channel: f32) -> u8 {
    let linear = channel.clamp(0., 1.);
    let s = if linear <= 0.0031308 {
        12.92 * linear
    } else {
        1.055 * linear.powf(1. / 2.4) - 0.055
    };
    (s * 255.).round() as u8
}

fn write<T: Pod>(row: &mut [u8], at: u32, value: T) {
    let offset = at as usize;
    row[offset..offset + size_of::<T>()].copy_from_slice(bytes_of(&value));
}

pub(crate) struct Entity {
    pub batch: usize,
    pub colors: u32,
    pub ids: u64,
    pub light: u32,
    pub overlay: u32,
}

impl Entity {
    pub fn pack(&self, instance: &Instance, layout: &[u8], output: &mut [u8]) -> Result<()> {
        let format = Format::read(layout)?;
        let batch = instance.batches.get(self.batch).ok_or(Error::Input)?;
        let mesh = &instance.model.primitives[batch.primitive];
        let count = mesh.vertices.len();
        if mesh.topology != Topology::Triangles
            || batch.vertex_bytes != 0
            || count.checked_mul(format.stride as usize) != Some(output.len())
        {
            return Err(Error::Layout);
        }
        let surface = instance.material(batch.material).ok_or(Error::Input)?;
        let map = surface.maps[0];
        let set = map.uv as u32;
        let secondary = mesh.coordinates.get(&set);
        let colors = mesh.colors.get(&self.colors);
        let (sin, cos) = map.rotation.sin_cos();
        let scale = Vec2::from_array(map.scale);
        let offset = Vec2::from_array(map.offset);
        let tint = Vec3::from_slice(&surface.factors);
        let plain = tint.to_array().map(display);
        let blended = surface.factors[13] == 2.;
        let alpha_factor = if blended {
            surface.factors[3].clamp(0., 1.)
        } else {
            1.
        };
        let ids = [
            self.ids as u16,
            (self.ids >> 16) as u16,
            (self.ids >> 32) as u16,
        ];
        let flip = scale.x.is_sign_negative() != scale.y.is_sign_negative();
        for (index, (vertex, row)) in mesh
            .vertices
            .iter()
            .zip(output.chunks_exact_mut(format.stride as usize))
            .enumerate()
        {
            let color = colors.map_or(vertex.color, |values| values[index]);
            let [r, g, b] = if color[..3] == [u16::MAX; 3] {
                plain
            } else {
                let rgb = Vec3::new(color[0] as f32, color[1] as f32, color[2] as f32);
                (rgb * (tint / 65535.)).to_array().map(display)
            };
            let a = if blended {
                (alpha_factor * (color[3] as f32 / 257.)).round().clamp(0., 255.) as u8
            } else {
                255
            };
            let uv = match set {
                0 => vertex.uv,
                1 => vertex.uv1,
                _ => secondary.map_or(Vec2::ZERO, |values| values[index]),
            } * scale;
            let uv = offset + Vec2::new(cos * uv.x - sin * uv.y, sin * uv.x + cos * uv.y);
            let n = vertex.normal;
            let t = vertex.tangent;
            let axis = t.truncate();
            let tangent = (axis * (cos * scale.x.signum())
                - n.cross(axis) * (sin * t.w * scale.y.signum()))
            .normalize_or(axis);
            let handedness = if flip { t.w } else { -t.w };
            write(row, format.position, vertex.position.to_array());
            write(row, format.color, [r, g, b, a]);
            write(row, format.uv, uv.to_array());
            write(row, format.overlay, self.overlay);
            write(row, format.light, self.light);
            write(row, format.normal, n.to_array().map(signed));
            write(row, format.entity, ids);
            write(row, format.midpoint, (uv + 0.5).to_array());
            write(
                row,
                format.tangent,
                tangent.extend(handedness).to_array().map(signed),
            );
        }
        Ok(())
    }
}
