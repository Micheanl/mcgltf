use super::accessor::{Attribute, Layout};
use super::draco::Draco;
use crate::json::*;
use crate::{Error, Result};
use std::borrow::Cow;
use std::cell::{Cell, OnceCell};
pub type Resolver<'a> = dyn Fn(&str) -> Result<Cow<'a, [u8]>> + 'a;

struct Chunks<'a> {
    json: &'a [u8],
    bin: Option<&'a [u8]>,
}

fn chunks(data: &[u8]) -> Result<Chunks<'_>> {
    if !data.starts_with(b"glTF") {
        return Ok(Chunks {
            json: data,
            bin: None,
        });
    }
    fn take<'a>(input: &mut &'a [u8], size: usize) -> Result<&'a [u8]> {
        input.split_off(..size).ok_or(Error::Input)
    }
    fn word(input: &mut &[u8]) -> Result<u32> {
        Ok(u32::from_le_bytes(
            take(input, 4)?.try_into().map_err(|_| Error::Input)?,
        ))
    }
    let mut input = &data[4..];
    if word(&mut input)? != 2 || word(&mut input)? as usize != data.len() {
        return Err(Error::Input);
    }
    let mut json = None;
    let mut bin = None;
    while !input.is_empty() {
        let size = word(&mut input)? as usize;
        let kind = word(&mut input)?;
        if !size.is_multiple_of(4) || (json.is_none() && kind != 0x4e4f534a) {
            return Err(Error::Input);
        }
        let chunk = take(&mut input, size)?;
        match kind {
            0x4e4f534a if json.is_none() => json = Some(chunk),
            0x004e4942 if bin.is_none() => bin = Some(chunk),
            0x4e4f534a | 0x004e4942 => return Err(Error::Input),
            _ => {}
        }
    }
    Ok(Chunks {
        json: json.ok_or(Error::Input)?,
        bin,
    })
}

fn path(uri: &str) -> Result<Cow<'_, str>> {
    let raw = uri.split(['#', '?']).next().ok_or(Error::Input)?;
    let mut path = Cow::Borrowed(raw);
    if raw.contains('%') {
        let mut out = Vec::with_capacity(raw.len());
        let mut bytes = raw.bytes();
        while let Some(b) = bytes.next() {
            if b == b'%' {
                let mut digit = || {
                    bytes
                        .next()
                        .and_then(|n| (n as char).to_digit(16))
                        .ok_or(Error::Input)
                };
                out.push((digit()? * 16 + digit()?) as u8);
            } else {
                out.push(b);
            }
        }
        path = Cow::Owned(String::from_utf8(out).map_err(|_| Error::Input)?);
    }
    if path.is_empty()
        || path.starts_with('/')
        || path.contains(['\\', '\0'])
        || path.split('/').next().is_some_and(|s| s.contains(':'))
    {
        return Err(Error::Input);
    }
    Ok(path)
}

pub(super) struct Document<'a> {
    pub root: Value,
    bin: Option<&'a [u8]>,
    resolve: &'a Resolver<'a>,
    buffers: Vec<OnceCell<Cow<'a, [u8]>>>,
    decoded: Vec<OnceCell<Vec<u32>>>,
    sparse: Vec<OnceCell<Vec<u8>>>,
    draco: Vec<OnceCell<Vec<OnceCell<Draco>>>>,
    layouts: Vec<OnceCell<Layout>>,
    allocated: Cell<usize>,
}

fn slots<T>(size: usize) -> Vec<OnceCell<T>> {
    std::iter::repeat_with(OnceCell::new).take(size).collect()
}

pub(super) fn cached<T>(cell: &OnceCell<T>, init: impl FnOnce() -> Result<T>) -> Result<&T> {
    if let Some(value) = cell.get() {
        return Ok(value);
    }
    let result = init()?;
    Ok(cell.get_or_init(|| result))
}

impl<'a> Document<'a> {
    pub fn open(data: &'a [u8], resolve: &'a Resolver<'a>) -> Result<Self> {
        let parts = chunks(data)?;
        let root = parse(parts.json)?;
        if root.required("asset")?.text("version") != Some("2.0") {
            return Err(Error::Input);
        }
        for item in root.list("extensionsRequired")? {
            let name = item.as_str().ok_or(Error::Input)?;
            if !crate::EXTENSIONS.contains(&name) {
                return Err(Error::Extension(name.to_owned()));
            }
        }
        let count = root.list("bufferViews")?.len();
        Ok(Self {
            buffers: slots(root.list("buffers")?.len()),
            sparse: slots(root.list("accessors")?.len()),
            decoded: slots(count),
            draco: slots(root.list("meshes")?.len()),
            layouts: slots(root.list("accessors")?.len()),
            bin: parts.bin,
            root,
            resolve,
            allocated: Cell::new(0),
        })
    }

    pub fn claim(&self, n: usize) -> Result<()> {
        if n > 256 << 20 || self.allocated.get().saturating_add(n) > 1024 << 20 {
            return Err(Error::Capacity);
        }
        self.allocated.set(self.allocated.get() + n);
        Ok(())
    }

    pub fn resolve(&self, uri: &str) -> Result<Cow<'a, [u8]>> {
        if uri.starts_with("data:") {
            self.claim(uri.len() / 4 * 3)?;
            Ok(Cow::Owned(data_url(uri)?))
        } else {
            let data = (self.resolve)(&path(uri)?)?;
            self.claim(data.len())?;
            Ok(data)
        }
    }

    fn raw(&self, info: &Value) -> Result<&[u8]> {
        let id = info.id("buffer")?;
        let cell = self.buffers.get(id).ok_or(Error::Input)?;
        let buf = cached(cell, || {
            let entry = self.root.entry("buffers", id)?;
            let mut data = match entry.text("uri") {
                Some(uri) => self.resolve(uri)?,
                None if id == 0 => Cow::Borrowed(self.bin.ok_or(Error::Input)?),
                None => return Err(Error::Input),
            };
            let length = entry.id("byteLength")?;
            if data.len() < length {
                return Err(Error::Input);
            }
            match &mut data {
                Cow::Borrowed(bytes) => *bytes = &bytes[..length],
                Cow::Owned(bytes) => bytes.truncate(length),
            }
            Ok(data)
        })?;
        let start = info.uint("byteOffset", 0)? as usize;
        let end = start
            .checked_add(info.id("byteLength")?)
            .ok_or(Error::Input)?;
        buf.get(start..end).ok_or(Error::Input)
    }

    pub fn view(&self, id: usize) -> Result<&[u8]> {
        self.view_data(id, self.root.entry("bufferViews", id)?)
    }

    fn view_data(&self, id: usize, info: &Value) -> Result<&[u8]> {
        let Some(header) = info
            .extension("KHR_meshopt_compression")
            .or_else(|| info.extension("EXT_meshopt_compression"))
        else {
            return self.raw(info);
        };
        let length = info.id("byteLength")?;
        let bytes = cached(&self.decoded[id], || {
            let count = header.required("count")?.unsigned()?;
            let stride = header.required("byteStride")?.unsigned()?;
            if count == 0
                || !(2..=256).contains(&stride)
                || count.checked_mul(stride) != Some(length as u32)
                || info.uint("byteStride", stride)? != stride
            {
                return Err(Error::Input);
            }
            let mode = match header.text("mode") {
                Some("ATTRIBUTES") => 0,
                Some("TRIANGLES") => 1,
                Some("INDICES") => 2,
                _ => return Err(Error::Input),
            };
            let filter = match header.text("filter") {
                None | Some("NONE") => 0,
                Some("OCTAHEDRAL") => 1,
                Some("QUATERNION") => 2,
                Some("EXPONENTIAL") => 3,
                Some("COLOR") => 4,
                _ => return Err(Error::Input),
            };
            let data = self.raw(header)?;
            self.claim(length)?;
            let mut out = vec![0u32; length.div_ceil(4)];
            crate::meshopt::decompress(
                data,
                count as usize,
                stride as usize,
                mode,
                filter,
                &mut bytemuck::cast_slice_mut(&mut out)[..length],
            )?;
            Ok(out)
        })?;
        Ok(&bytemuck::cast_slice(bytes)[..length])
    }

    pub fn compressed(
        &self,
        mesh: usize,
        slot: usize,
        primitive: &Value,
    ) -> Result<Option<&Draco>> {
        let Some(ext) = primitive.extension("KHR_draco_mesh_compression") else {
            return Ok(None);
        };
        let bank = self.draco.get(mesh).ok_or(Error::Input)?;
        let primitives = cached(bank, || {
            Ok(slots(
                self.root.entry("meshes", mesh)?.list("primitives")?.len(),
            ))
        })?;
        let cell = primitives.get(slot).ok_or(Error::Input)?;
        cached(cell, || Draco::decode(self, primitive, ext)).map(Some)
    }

    fn segment(&self, info: &Value) -> Result<(&[u8], &Value)> {
        let id = info.id("bufferView")?;
        let view = self.root.entry("bufferViews", id)?;
        let offset = info.uint("byteOffset", 0)? as usize;
        let bytes = self
            .view_data(id, view)?
            .get(offset..)
            .ok_or(Error::Input)?;
        Ok((bytes, view))
    }

    pub fn layout(&self, id: usize) -> Result<Layout> {
        let cell = self.layouts.get(id).ok_or(Error::Input)?;
        cached(cell, || Layout::parse(self.root.entry("accessors", id)?)).copied()
    }

    pub fn accessor(&self, id: usize) -> Result<Attribute<'_>> {
        let info = self.root.entry("accessors", id)?;
        let layout = *cached(&self.layouts[id], || Layout::parse(info))?;
        let width = layout.stride as usize;
        let (source, stride) = if info.get("bufferView").is_some() {
            let (bytes, view) = self.segment(info)?;
            let stride = view.uint("byteStride", layout.stride)?;
            let field = Layout { stride, ..layout }.open(bytes)?;
            if info.get("sparse").is_none() {
                return Ok(field);
            }
            (Some(bytes), stride as usize)
        } else {
            (None, width)
        };
        let data = cached(&self.sparse[id], || {
            let size = layout.size()?;
            self.claim(size)?;
            let mut output = vec![0; size];
            if let Some(source) = source {
                if stride == width {
                    output.copy_from_slice(&source[..size]);
                } else {
                    for (row, dst) in source.chunks(stride).zip(output.chunks_exact_mut(width)) {
                        dst.copy_from_slice(&row[..width]);
                    }
                }
            }
            if let Some(sparse) = info.get("sparse") {
                let count = sparse.required("count")?.unsigned()?;
                if count == 0 || count > layout.count {
                    return Err(Error::Input);
                }
                let indices = sparse.required("indices")?;
                let ids = Layout::indices(indices.required("componentType")?.unsigned()?, count)?
                    .open(self.segment(indices)?.0)?;
                let values = self.segment(sparse.required("values")?)?.0;
                let values = values.get(..count as usize * width).ok_or(Error::Input)?;
                let mut last = None;
                for (i, entry) in values.chunks_exact(width).enumerate() {
                    let index = ids.index(i as u32)?;
                    if last.is_some_and(|old| old >= index) || index >= layout.count {
                        return Err(Error::Input);
                    }
                    last = Some(index);
                    let at = index as usize * width;
                    output[at..at + width].copy_from_slice(entry);
                }
            }
            Ok(output)
        })?;
        layout.open(data)
    }
}
