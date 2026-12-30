use crate::{Error, Instance, Model, Result};
use bytemuck::Pod;
use std::borrow::Cow;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::ptr;
use std::sync::Arc;

const ERROR_BYTES: usize = 1024;

type ReadResource = extern "C" fn(*const u8, i32, *mut i64) -> *const u8;

#[derive(Default)]
struct Directory(Vec<u8>);

impl Directory {
    fn number(&mut self, value: usize) {
        self.0.extend((value as u32).to_le_bytes());
    }

    fn index(&mut self, value: Option<usize>) {
        self.number(value.unwrap_or(usize::MAX));
    }

    fn text(&mut self, text: &str) {
        self.number(text.len());
        self.0.extend_from_slice(text.as_bytes());
    }

    fn strings(&mut self, names: &[String]) {
        self.number(names.len());
        for name in names {
            self.text(name);
        }
    }

    fn view<T: Pod>(&mut self, data: &[T]) {
        self.0
            .extend((data.as_ptr().expose_provenance() as u64).to_le_bytes());
        self.number(size_of_val(data));
    }

    fn model(model: &Model) -> Self {
        let mut out = Self::default();
        out.number(model.default_scene);
        out.number(model.scenes.len());
        for scene in &model.scenes {
            out.text(&scene.name);
            out.number(scene.roots.len());
            for &id in &scene.roots {
                out.number(id);
            }
        }
        out.number(model.nodes.len());
        for (id, node) in model.nodes.iter().enumerate() {
            out.text(&node.name);
            out.index(node.parent);
            out.index(node.mesh);
            out.index(node.skin);
            out.index(node.camera);
            out.index(node.light);
            out.strings(model.morph_targets(id).unwrap_or_default());
        }
        out.number(model.animations.len());
        for clip in &model.animations {
            out.text(&clip.name);
            out.0.extend(clip.duration.to_le_bytes());
        }
        out.strings(&model.variants);
        out.number(model.cameras.len());
        for camera in &model.cameras {
            out.text(&camera.name);
            out.number(usize::from(camera.perspective));
        }
        out.number(model.lights.len());
        for light in &model.lights {
            out.text(&light.name);
            out.number(light.kind as usize);
        }
        out.number(model.materials.len());
        for m in &model.materials {
            out.text(&m.name);
        }
        out.number(model.images.len());
        for image in &model.images {
            out.number(image.width as usize);
            out.number(image.height as usize);
            out.view(&image.pixels);
        }
        out.number(model.textures.len());
        for t in &model.textures {
            out.number(t.image);
            for parameter in [t.wrap_s, t.wrap_t, t.min_filter, t.mag_filter] {
                out.number(parameter as usize);
            }
        }
        out.number(model.primitives.len());
        for p in &model.primitives {
            out.number(p.topology as usize);
            out.number(p.material);
            out.view(&p.vertices);
            out.view(&p.indices);
        }
        out
    }

    // These views stay live until releaseInstance. Pose updates must keep each backing allocation in place.
    fn instance(instance: &Instance) -> Self {
        let mut out = Self::default();
        out.view(&instance.world);
        out.view(&instance.visible);
        out.view(&instance.pose.surfaces);
        out.view(&instance.pose.lights);
        out.view(&instance.pose.cameras);
        out.number(instance.batches.len());
        for batch in &instance.batches {
            out.number(batch.node);
            out.number(batch.primitive);
            out.view(&batch.transforms);
            out.view(&batch.vertices);
            out.view(std::slice::from_ref(&batch.material));
            out.view(std::slice::from_ref(&batch.min));
            out.view(std::slice::from_ref(&batch.max));
            let node = &instance.model.nodes[batch.node];
            out.view(node.skin.map_or(&[][..], |i| &instance.palettes[i]));
            out.view(&instance.pose.weights[batch.node]);
        }
        out
    }
}

struct Handle<T> {
    directory: Directory,
    value: T,
}

fn create<T>(output: *mut u8, build: impl FnOnce() -> Result<Handle<T>>) -> *mut Handle<T> {
    if output.is_null() {
        return ptr::null_mut();
    }
    let bytes = unsafe { std::slice::from_raw_parts_mut(output, ERROR_BYTES) };
    let error = match catch_unwind(AssertUnwindSafe(build)) {
        Ok(Ok(handle)) => {
            let data = &handle.directory.0;
            bytes[..8].copy_from_slice(&(data.as_ptr().expose_provenance() as u64).to_le_bytes());
            bytes[8..16].copy_from_slice(&(data.len() as u64).to_le_bytes());
            return Box::into_raw(Box::new(handle));
        }
        Ok(Err(e)) => e.to_string(),
        Err(_) => "Failed to construct glTF data".to_owned(),
    };
    let count = error.len().min(ERROR_BYTES - 1);
    bytes[..count].copy_from_slice(&error.as_bytes()[..count]);
    bytes[count] = 0;
    ptr::null_mut()
}

#[unsafe(no_mangle)]
extern "C" fn abi() -> i32 {
    3
}

#[unsafe(no_mangle)]
extern "C" fn decode(
    data: *const u8,
    size: i64,
    read: ReadResource,
    output: *mut u8,
) -> *mut Handle<Arc<Model>> {
    create(output, || {
        if data.is_null() || !(1..=512 << 20).contains(&size) {
            return Err(Error::Input);
        }
        let data = unsafe { std::slice::from_raw_parts(data, size as usize) };
        let resolve = |name: &str| {
            let mut size = 0;
            let ptr = read(name.as_ptr(), name.len() as i32, &mut size);
            if ptr.is_null() || !(0..=256 << 20).contains(&size) {
                return Err(Error::Resource(name.to_owned()));
            }
            Ok(Cow::Borrowed(unsafe {
                std::slice::from_raw_parts(ptr, size as usize)
            }))
        };
        let model = Arc::new(Model::decode(data, &resolve)?);
        Ok(Handle {
            directory: Directory::model(&model),
            value: model,
        })
    })
}

#[unsafe(no_mangle)]
extern "C" fn instantiate(
    model: *const Handle<Arc<Model>>,
    scene: i32,
    output: *mut u8,
) -> *mut Handle<Instance> {
    create(output, || {
        let model = unsafe { model.as_ref() }.ok_or(Error::Input)?;
        let value = Instance::new(model.value.clone(), scene as usize)?;
        Ok(Handle {
            directory: Directory::instance(&value),
            value,
        })
    })
}

fn edit(handle: *mut Handle<Instance>, f: impl FnOnce(&mut Instance) -> Result<()>) -> i32 {
    let Some(state) = (unsafe { handle.as_mut() }) else {
        return -1;
    };
    match catch_unwind(AssertUnwindSafe(|| f(&mut state.value))) {
        Ok(Ok(())) => 0,
        Ok(Err(_)) => -1,
        Err(_) => -2,
    }
}

#[unsafe(no_mangle)]
extern "C" fn sample(instance: *mut Handle<Instance>, clip: i32, seconds: f32) -> i32 {
    edit(instance, |v| {
        v.sample((clip != -1).then_some(clip as usize), seconds)
    })
}

#[unsafe(no_mangle)]
extern "C" fn variant(instance: *mut Handle<Instance>, index: i32) -> i32 {
    edit(instance, |v| {
        v.set_variant((index != -1).then_some(index as usize))
    })
}

#[unsafe(no_mangle)]
extern "C" fn weight(
    instance: *mut Handle<Instance>,
    node: i32,
    target: i32,
    value: f32,
    enabled: i32,
) -> i32 {
    edit(instance, |v| {
        v.set_weight(
            node as usize,
            target as usize,
            (enabled != 0).then_some(value),
        )
    })
}

#[unsafe(export_name = "releaseInstance")]
extern "C" fn release_instance(instance: *mut Handle<Instance>) {
    if !instance.is_null() {
        unsafe {
            drop(Box::from_raw(instance));
        }
    }
}

#[unsafe(export_name = "releaseModel")]
extern "C" fn release_model(model: *mut Handle<Arc<Model>>) {
    if !model.is_null() {
        unsafe {
            drop(Box::from_raw(model));
        }
    }
}

#[unsafe(no_mangle)]
extern "C" fn bake(
    instance: *const Handle<Instance>,
    batch: i32,
    format: i32,
    output: *mut u8,
) -> *mut Handle<crate::Maps> {
    create(output, || {
        let instance = unsafe { instance.as_ref() }.ok_or(Error::Input)?;
        let format = match format {
            0 => crate::Format::LabPbr,
            1 => crate::Format::OldPbr,
            _ => return Err(Error::Input),
        };
        let value = instance.value.bake(batch as usize, format)?;
        let mut directory = Directory::default();
        directory.view(&value.color);
        directory.view(&value.normal);
        directory.view(&value.specular);
        Ok(Handle { directory, value })
    })
}

#[unsafe(export_name = "releaseMaps")]
extern "C" fn release_maps(maps: *mut Handle<crate::Maps>) {
    if !maps.is_null() {
        unsafe {
            drop(Box::from_raw(maps));
        }
    }
}

#[unsafe(export_name = "samplePose")]
extern "C" fn sample_pose(instance: *mut Handle<Instance>, clip: i32, seconds: f32) -> i32 {
    edit(instance, |v| {
        v.sample_pose((clip != -1).then_some(clip as usize), seconds)
    })
}

#[unsafe(no_mangle)]
extern "C" fn deform(instance: *mut Handle<Instance>) -> i32 {
    edit(instance, Instance::deform)
}

#[unsafe(no_mangle)]
extern "C" fn geometry(
    instance: *const Handle<Instance>,
    primitive: i32,
    output: *mut u8,
) -> *mut Handle<crate::deformation::Geometry> {
    create(output, || {
        let instance = unsafe { instance.as_ref() }.ok_or(Error::Input)?;
        let part = instance
            .value
            .model
            .primitives
            .get(primitive as usize)
            .ok_or(Error::Input)?;
        let value = crate::deformation::Geometry::new(part)?;
        let mut directory = Directory::default();
        directory.number(value.groups);
        directory.number(value.targets);
        directory.view(&value.texels);
        Ok(Handle { directory, value })
    })
}

#[unsafe(export_name = "releaseGeometry")]
extern "C" fn release_geometry(data: *mut Handle<crate::deformation::Geometry>) {
    if !data.is_null() {
        unsafe {
            drop(Box::from_raw(data));
        }
    }
}
