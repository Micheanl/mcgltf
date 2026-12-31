use crate::atlas::Atlas;
use crate::meshlet::Meshlets;
use crate::pose::Snapshot;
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
        for (&index, node) in model.order.iter().zip(&model.nodes) {
            out.number(index);
            out.text(node.role.as_deref().unwrap_or_default());
            let local = node.matrix.unwrap_or_else(|| node.transform.matrix());
            out.0.extend_from_slice(bytemuck::bytes_of(&local));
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
            out.number(p.storage(false).unwrap_or_default());
            out.number(p.storage(true).unwrap_or_default());
            out.number(p.skin.len());
            out.number(p.morphs.len());
            out.number(p.coordinates.len());
            for (&set, coordinates) in &p.coordinates {
                out.number(set as usize);
                out.view(coordinates);
            }
            out.number(p.colors.len());
            for (&set, colors) in &p.colors {
                out.number(set as usize);
                out.view(colors);
            }
        }
        out
    }

    // These views stay live until releaseInstance. Pose updates must keep each backing allocation in place.
    fn instance(instance: &Instance) -> Self {
        let mut out = Self::default();
        out.view(&instance.world);
        out.view(&instance.visible);
        out.view(&instance.masked_parts);
        out.view(&instance.masked_skins);
        out.view(&instance.pose.surfaces);
        out.view(&instance.pose.lights);
        out.view(&instance.pose.cameras);
        out.number(instance.batches.len());
        for batch in &instance.batches {
            out.number(batch.node);
            out.number(batch.primitive);
            out.view(&batch.transforms);
            out.number(batch.vertex_bytes);
            out.view(std::slice::from_ref(&batch.material));
            out.view(std::slice::from_ref(&batch.min));
            out.view(std::slice::from_ref(&batch.max));
            let node = &instance.model.nodes[batch.node];
            out.view(node.skin.map_or(&[][..], |i| &instance.palettes[i]));
            out.view(&instance.pose.weights[batch.node]);
            out.view(std::slice::from_ref(&batch.revision));
        }
        out.view(&instance.lighting.header);
        out.view(&instance.lighting.records);
        out.view(&instance.placements);
        out
    }
}

struct Handle<T> {
    directory: Directory,
    value: T,
}

fn create<T>(
    output: *mut u8,
    build: impl FnOnce() -> Result<T>,
    describe: impl FnOnce(&T) -> Directory,
) -> *mut Handle<T> {
    if output.is_null() {
        return ptr::null_mut();
    }
    let bytes = unsafe { std::slice::from_raw_parts_mut(output, ERROR_BYTES) };
    // Inline fields and slice storage must both be at their final addresses before exporting views.
    let allocate = || -> Result<Box<Handle<T>>> {
        let mut handle = Box::new(Handle {
            directory: Directory::default(),
            value: build()?,
        });
        handle.directory = describe(&handle.value);
        Ok(handle)
    };
    let error = match catch_unwind(AssertUnwindSafe(allocate)) {
        Ok(Ok(handle)) => {
            let data = &handle.directory.0;
            bytes[..8].copy_from_slice(&(data.as_ptr().expose_provenance() as u64).to_le_bytes());
            bytes[8..16].copy_from_slice(&(data.len() as u64).to_le_bytes());
            return Box::into_raw(handle);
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
    13
}

#[unsafe(export_name = "snapshotBytes")]
extern "C" fn snapshot_bytes(instance: *const Handle<Instance>) -> i64 {
    unsafe { instance.as_ref() }.map_or(0, |state| state.value.snapshot_bytes() as i64)
}

#[unsafe(export_name = "captureFrame")]
extern "C" fn capture_frame(instance: *const Handle<Instance>) -> *mut Snapshot {
    let Some(state) = (unsafe { instance.as_ref() }) else {
        return ptr::null_mut();
    };
    catch_unwind(AssertUnwindSafe(|| {
        Box::into_raw(Box::new(state.value.snapshot()))
    }))
    .unwrap_or(ptr::null_mut())
}

#[unsafe(export_name = "restoreFrame")]
extern "C" fn restore_frame(instance: *mut Handle<Instance>, frame: *const Snapshot) -> i32 {
    edit(instance, |state| {
        state.restore(unsafe { frame.as_ref() }.ok_or(Error::Input)?)
    })
}

#[unsafe(export_name = "retainModel")]
extern "C" fn retain_model(frame: *const Snapshot, output: *mut u8) -> *mut Handle<Arc<Model>> {
    create(
        output,
        || {
            let snapshot = unsafe { frame.as_ref() }.ok_or(Error::Input)?;
            Ok(snapshot.model.clone())
        },
        |model| Directory::model(model),
    )
}

#[unsafe(export_name = "releaseFrame")]
extern "C" fn release_frame(frame: *mut Snapshot) {
    if !frame.is_null() {
        unsafe {
            drop(Box::from_raw(frame));
        }
    }
}

#[unsafe(no_mangle)]
extern "C" fn decode(
    data: *const u8,
    size: i64,
    read: ReadResource,
    output: *mut u8,
) -> *mut Handle<Arc<Model>> {
    create(
        output,
        || {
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
            Model::decode(data, &resolve).map(Arc::new)
        },
        |model| Directory::model(model),
    )
}

#[unsafe(no_mangle)]
extern "C" fn instantiate(
    model: *const Handle<Arc<Model>>,
    scene: i32,
    output: *mut u8,
) -> *mut Handle<Instance> {
    instantiate_many(model, scene, 1, output)
}

#[unsafe(export_name = "instantiateMany")]
extern "C" fn instantiate_many(
    model: *const Handle<Arc<Model>>,
    scene: i32,
    count: i32,
    output: *mut u8,
) -> *mut Handle<Instance> {
    create(
        output,
        || {
            let model = unsafe { model.as_ref() }.ok_or(Error::Input)?;
            Instance::prepare(model.value.clone(), scene as usize, count as usize)
        },
        Directory::instance,
    )
}

#[unsafe(export_name = "setPlacements")]
extern "C" fn set_placements(
    instance: *mut Handle<Instance>,
    first: i32,
    data: *const u8,
    bytes: i32,
) -> i32 {
    change(instance, |state| {
        if data.is_null() || first < 0 || bytes <= 0 {
            return Err(Error::Input);
        }
        let matrices = unsafe { std::slice::from_raw_parts(data, bytes as usize) };
        state.set_placements(first as usize, matrices)
    })
}

fn edit(handle: *mut Handle<Instance>, f: impl FnOnce(&mut Instance) -> Result<()>) -> i32 {
    change(handle, |state| f(state).map(|()| false))
}

fn change(handle: *mut Handle<Instance>, f: impl FnOnce(&mut Instance) -> Result<bool>) -> i32 {
    let Some(state) = (unsafe { handle.as_mut() }) else {
        return -1;
    };
    match catch_unwind(AssertUnwindSafe(|| f(&mut state.value))) {
        Ok(Ok(changed)) => i32::from(changed),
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
    change(instance, |v| {
        v.override_weight(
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

#[unsafe(export_name = "materialAtlas")]
extern "C" fn material_atlas(
    instance: *const Handle<Instance>,
    material: i32,
    limit: i32,
    output: *mut u8,
) -> *mut Handle<Option<Atlas>> {
    create(
        output,
        || {
            let owner = &unsafe { instance.as_ref() }.ok_or(Error::Input)?.value;
            let surface = owner
                .pose
                .surfaces
                .get(material as usize)
                .ok_or(Error::Input)?;
            Atlas::build(
                &owner.model,
                surface,
                limit.try_into().map_err(|_| Error::Input)?,
            )
        },
        |atlas| {
            let mut directory = Directory::default();
            if let Some(atlas) = atlas {
                directory.number(atlas.image.width as usize);
                directory.number(atlas.image.height as usize);
                directory.view(&atlas.image.pixels);
                directory.view(&atlas.regions);
            } else {
                directory.number(0);
            }
            directory
        },
    )
}

#[unsafe(export_name = "releaseAtlas")]
extern "C" fn release_atlas(atlas: *mut Handle<Option<Atlas>>) {
    if !atlas.is_null() {
        unsafe { drop(Box::from_raw(atlas)) }
    }
}

#[unsafe(export_name = "buildMeshlets")]
extern "C" fn build_meshlets(
    instance: *const Handle<Instance>,
    colors: u32,
    output: *mut u8,
) -> *mut Handle<Meshlets> {
    create(
        output,
        || {
            let instance = unsafe { instance.as_ref() }.ok_or(Error::Input)?;
            Meshlets::build_model(&instance.value, colors)
        },
        |value| {
            let mut directory = Directory::default();
            directory.number(value.ranges.len());
            directory.view(&value.ranges);
            directory.view(&value.vertices);
            directory.view(&value.descriptors);
            directory.view(&value.vertex_indices);
            directory.view(&value.triangle_indices);
            directory
        },
    )
}

#[unsafe(export_name = "releaseMeshlets")]
extern "C" fn release_meshlets(meshlets: *mut Handle<Meshlets>) {
    if !meshlets.is_null() {
        unsafe { drop(Box::from_raw(meshlets)) }
    }
}

#[unsafe(no_mangle)]
extern "C" fn bake(
    instance: *const Handle<Instance>,
    batch: i32,
    format: i32,
    output: *mut u8,
) -> *mut Handle<crate::Maps> {
    bake_material(instance, batch, format, 0, output)
}

#[unsafe(export_name = "bakeMaterial")]
extern "C" fn bake_material(
    instance: *const Handle<Instance>,
    batch: i32,
    format: i32,
    channels: u32,
    output: *mut u8,
) -> *mut Handle<crate::Maps> {
    create(
        output,
        || {
            let instance = unsafe { instance.as_ref() }.ok_or(Error::Input)?;
            let format = match format {
                0 => crate::Format::LabPbr,
                1 => crate::Format::OldPbr,
                _ => return Err(Error::Input),
            };
            instance
                .value
                .bake_material(batch as usize, format, channels)
        },
        |value| {
            let mut directory = Directory::default();
            directory.view(&value.color);
            directory.view(&value.normal);
            directory.view(&value.specular);
            if channels != 0 {
                directory.number(value.channels.len());
                for (id, data) in &value.channels {
                    directory.number(*id);
                    directory.view(data);
                }
            }
            directory
        },
    )
}

#[unsafe(export_name = "releaseMaps")]
extern "C" fn release_maps(maps: *mut Handle<crate::Maps>) {
    if !maps.is_null() {
        unsafe {
            drop(Box::from_raw(maps));
        }
    }
}

#[unsafe(no_mangle)]
extern "C" fn compose(
    instance: *mut Handle<Instance>,
    clip: i32,
    seconds: f32,
    data: *const u8,
    bytes: i32,
) -> i32 {
    edit(instance, |state| {
        let commands = match bytes {
            0 => &[],
            1.. if !data.is_null() => unsafe { std::slice::from_raw_parts(data, bytes as usize) },
            _ => return Err(Error::Input),
        };
        state.compose((clip != -1).then_some(clip as usize), seconds, commands)
    })
}

#[unsafe(no_mangle)]
extern "C" fn measure(instance: *mut Handle<Instance>) -> i32 {
    edit(instance, Instance::measure)
}

#[unsafe(no_mangle)]
extern "C" fn deform(instance: *mut Handle<Instance>, batch: i32) -> u64 {
    let mut address = 0;
    let status = edit(instance, |state| {
        let index = batch as usize;
        state.deform_batch(index)?;
        let batch = &state.batches[index];
        if batch.vertex_bytes == 0 || size_of_val(batch.vertices.as_slice()) != batch.vertex_bytes {
            return Err(Error::Layout);
        }
        address = batch.vertices.as_ptr().expose_provenance() as u64;
        Ok(())
    });
    if status == 0 { address } else { 0 }
}

#[unsafe(export_name = "writeEntity")]
extern "C" fn write_entity(
    instance: *const Handle<Instance>,
    batch: i32,
    colors: u32,
    ids: u64,
    light: u32,
    overlay: u32,
    layout: *const u8,
    layout_bytes: i32,
    target: *mut u8,
    length: i32,
) -> i32 {
    if layout.is_null() || target.is_null() || layout_bytes <= 0 || length <= 0 {
        return -1;
    }
    let encode = || {
        let owner = unsafe { instance.as_ref() }.ok_or(Error::Input)?;
        let entity = crate::entity::Entity {
            batch: batch as usize,
            colors,
            ids,
            light,
            overlay,
        };
        let format = unsafe { std::slice::from_raw_parts(layout, layout_bytes as usize) };
        let vertices = unsafe { std::slice::from_raw_parts_mut(target, length as usize) };
        entity.pack(&owner.value, format, vertices)
    };
    if matches!(catch_unwind(AssertUnwindSafe(encode)), Ok(Ok(()))) {
        0
    } else {
        -1
    }
}

#[unsafe(export_name = "writeGeometry")]
extern "C" fn write_geometry(
    instance: *mut Handle<Instance>,
    primitive: i32,
    tangents: i32,
    data: *mut u8,
    length: i32,
) -> i32 {
    edit(instance, |instance| {
        let part = instance
            .model
            .primitives
            .get(primitive as usize)
            .ok_or(Error::Input)?;
        let size = part.storage(tangents != 0).ok_or(Error::Capacity)?;
        if data.is_null() || length < 0 || size > length as usize {
            return Err(Error::Capacity);
        }
        // The caller owns the direct buffer and keeps it alive throughout this synchronous write.
        part.write_geometry(
            unsafe { std::slice::from_raw_parts_mut(data, size) },
            tangents != 0,
        )
    })
}

#[unsafe(export_name = "writePicking")]
extern "C" fn write_picking(
    instance: *mut Handle<Instance>,
    batch: i32,
    data: *mut u8,
    length: i32,
) -> i32 {
    edit(instance, |instance| {
        let batch = instance.batches.get(batch as usize).ok_or(Error::Input)?;
        let model = &instance.model;
        let skin = model.nodes[batch.node].skin.ok_or(Error::Input)?;
        if data.is_null() || length <= 0 {
            return Err(Error::Capacity);
        }
        let bytes = unsafe { std::slice::from_raw_parts_mut(data, length as usize) };
        let output = bytemuck::try_cast_slice_mut(bytes).map_err(|_| Error::Layout)?;
        model.primitives[batch.primitive].write_picking(
            &model.skins[skin].joints,
            batch.node,
            output,
        )
    })
}

#[unsafe(export_name = "analyzeVoice")]
extern "C" fn analyze_voice(input: *const i16, length: i32, rate: i32, output: *mut f32) -> i32 {
    if input.is_null() || output.is_null() || length <= 0 || rate <= 0 || length > rate {
        return -1;
    }
    let samples = unsafe { std::slice::from_raw_parts(input, length as usize) };
    let result = crate::voice::analyze(samples, rate as u32);
    unsafe { ptr::copy_nonoverlapping(result.as_ptr(), output, result.len()) };
    0
}
