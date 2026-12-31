use crate::{Error, Light, Result};
use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3, Vec4};

#[derive(Clone, Copy, Default, PartialEq, Pod, Zeroable)]
#[repr(C)]
pub(crate) struct Record {
    source: Vec4,
    axis: Vec4,
    color: Vec4,
    cone: Vec4,
}

impl Record {
    pub fn new(kind: u32, values: [f32; 8]) -> Self {
        let [r, g, b, intensity, range, inner, outer, _] = values;
        Self {
            source: Vec3::ZERO.extend(kind as f32),
            axis: Vec3::ZERO.extend(if range > 0. { range.recip() } else { 0. }),
            color: Vec4::new(r, g, b, intensity),
            cone: Vec4::new(inner.cos(), outer.cos(), 0., 0.),
        }
    }

    pub fn placed(mut self, transform: Mat4) -> Self {
        if self.source.w != Light::DIRECTIONAL as f32 {
            self.source = transform.w_axis.truncate().extend(self.source.w);
        }
        if self.source.w != Light::POINT as f32 {
            let direction = -transform.z_axis.truncate().normalize_or_zero();
            self.axis = direction.extend(self.axis.w);
        }
        self
    }

    fn maximum(&self) -> Vec3 {
        if self.source.w < 0. {
            self.axis.truncate()
        } else {
            self.source.truncate()
        }
    }

    fn branch(left: &Self, right: &Self, end: usize) -> Self {
        let min = left.source.truncate().min(right.source.truncate());
        let max = left.maximum().max(right.maximum());
        Self {
            source: min.extend(-(end as f32)),
            axis: max.extend(left.axis.w.min(right.axis.w)),
            ..Self::default()
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Change {
    None,
    Values,
    Bounds { first: usize, last: usize },
    Layout,
}

pub(crate) struct Lights {
    pub header: [u32; 2],
    pub records: Box<[Record]>,
    sources: Vec<Record>,
    order: Vec<usize>,
    slots: Box<[u32]>,
    change: Change,
}

impl Lights {
    pub fn new(count: usize, budget: usize) -> Result<Self> {
        let capacity = count.saturating_mul(2).saturating_sub(1);
        let per_source = size_of::<Record>() + size_of::<usize>() + size_of::<u32>();
        let bytes = capacity
            .saturating_mul(size_of::<Record>())
            .saturating_add(count.saturating_mul(per_source));
        if capacity > 1 << f32::MANTISSA_DIGITS || bytes > budget {
            return Err(Error::Capacity);
        }
        Ok(Self {
            header: [0; 2],
            records: vec![Record::default(); capacity].into_boxed_slice(),
            sources: Vec::with_capacity(count),
            order: Vec::with_capacity(count),
            slots: vec![0; count].into_boxed_slice(),
            change: Change::None,
        })
    }

    pub fn set(&mut self, index: usize, record: Record) {
        if index == self.sources.len() {
            self.sources.push(record);
            self.change = Change::Layout;
            return;
        }
        let previous = self.sources[index];
        if previous == record {
            return;
        }
        self.sources[index] = record;
        if self.change == Change::Layout || previous.source.w != record.source.w {
            self.change = Change::Layout;
            return;
        }
        let slot = self.slots[index] as usize;
        self.records[slot] = record;
        if previous.source != record.source || previous.axis.w != record.axis.w {
            if let Change::Bounds { first, last } = &mut self.change {
                *first = slot.min(*first);
                *last = slot.max(*last);
            } else {
                self.change = Change::Bounds {
                    first: slot,
                    last: slot,
                };
            }
        } else if self.change == Change::None {
            self.change = Change::Values;
        }
    }

    pub fn finish(&mut self, count: usize) {
        if self.sources.len() != count {
            self.sources.truncate(count);
            self.change = Change::Layout;
        }
        match self.change {
            Change::None => return,
            Change::Values => {}
            Change::Bounds { first, last } => {
                let root = self.sources.len() - self.order.len();
                refit(&mut self.records, root, first, last);
            }
            Change::Layout => self.rebuild(),
        }
        self.header[1] = self.header[1].wrapping_add(1);
        self.change = Change::None;
    }

    fn rebuild(&mut self) {
        self.order.clear();
        let mut first = 0;
        for (i, &source) in self.sources.iter().enumerate() {
            if source.source.w == Light::DIRECTIONAL as f32 {
                self.slots[i] = first as u32;
                self.records[first] = source;
                first += 1;
            } else {
                self.order.push(i);
            }
        }
        self.header[0] = build(
            &self.sources,
            &mut self.order,
            &mut self.slots,
            &mut self.records,
            first,
        ) as u32;
    }
}

// A branch's negative tag points just past its subtree, including in the GPU traversal.
fn refit(out: &mut [Record], index: usize, first: usize, last: usize) {
    if index > last || out[index].source.w >= 0. {
        return;
    }
    let end = (-out[index].source.w) as usize;
    if end <= first {
        return;
    }
    let left = index + 1;
    let right = if out[left].source.w < 0. {
        (-out[left].source.w) as usize
    } else {
        left + 1
    };
    refit(out, left, first, last);
    refit(out, right, first, last);
    out[index] = Record::branch(&out[left], &out[right], end);
}

fn build(
    sources: &[Record],
    order: &mut [usize],
    slots: &mut [u32],
    out: &mut [Record],
    start: usize,
) -> usize {
    if order.is_empty() {
        return start;
    }
    if order.len() == 1 {
        slots[order[0]] = start as u32;
        out[start] = sources[order[0]];
        return start + 1;
    }
    let mut min = Vec3::MAX;
    let mut max = Vec3::MIN;
    for &id in order.iter() {
        let point = sources[id].source.truncate();
        min = min.min(point);
        max = max.max(point);
    }
    let axis = (max - min).max_position();
    let mid = order.len() / 2;
    order.select_nth_unstable_by(mid, |&a, &b| {
        sources[a].source[axis].total_cmp(&sources[b].source[axis])
    });
    let (left, right) = order.split_at_mut(mid);
    let next = build(sources, left, slots, out, start + 1);
    let end = build(sources, right, slots, out, next);
    out[start] = Record::branch(&out[start + 1], &out[next], end);
    end
}
