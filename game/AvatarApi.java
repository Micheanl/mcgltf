package github.micheanl.mcgltf.game;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import net.fabricmc.mappingio.tree.MemoryMappingTree;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class AvatarApi {
    private enum View {
        BODY("Body"), ARM("Arm"), FIRST_PERSON("FirstPerson");

        final String type;

        View(String type) { this.type = type; }
    }

    private enum Injection { WRAP, CONDITION }

    private static final String PACKAGE = "github.micheanl.mcgltf.avatar";
    private static final String YSM = "com/elfmcys/yesstevemodel/";
    private static final Pattern REFERENCE = Pattern.compile("L(" + YSM + "[^;<]+)");
    private static final String BONE = "(Ljava/lang/String;ZZZFFFFFF)V";
    private static final String LIST = "()Ljava/util/List;";
    private static final String NAME = "()Ljava/lang/String;";
    private static final String SUBMIT = "net/minecraft/client/renderer/SubmitNodeCollector";
    private static final LocalDateTime EPOCH = LocalDateTime.of(2010, 1, 1, 0, 0);

    private final Map<String, ClassNode> classes = new LinkedHashMap<>();
    private final Map<String, byte[]> binaries = new HashMap<>();
    private final Map<String, byte[]> api;
    private final Map<String, byte[]> sources;
    private final List<String> mixins;
    private final EnumSet<View> remaining = EnumSet.allOf(View.class);
    private final String build;
    private final UnaryOperator<String> mapped;
    private final ClassNode bone;
    private final ClassNode model;
    private final MethodNode bones;
    private final MethodNode name;
    private final String rest;

    private AvatarApi(Path path, UnaryOperator<String> mapped, Map<String, byte[]> api, Map<String, byte[]> sources, List<String> mixins)
            throws IOException {
        this.mapped = mapped;
        this.api = api;
        this.sources = sources;
        this.mixins = mixins;
        var file = path.getFileName().toString();
        build = file.substring(0, file.lastIndexOf('.')).replace('.', '_').replace('-', '_');
        try (var jar = new ZipFile(path.toFile())) {
            for (var entry : jar.stream().filter(e -> e.getName().startsWith(YSM) && e.getName().endsWith(".class")).toList()) {
                try (var input = jar.getInputStream(entry)) {
                    var bytes = input.readAllBytes();
                    var type = new ClassNode();
                    new ClassReader(bytes).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    if ((type.access & Opcodes.ACC_PUBLIC) == 0) continue;
                    classes.put(type.name, type);
                    binaries.put(type.name, bytes);
                }
            }
        }
        bone = type("bone", c -> c.methods.stream().anyMatch(m -> m.name.equals("<init>") && m.desc.equals(BONE)));
        model = type("skeleton", c -> c.methods.stream().anyMatch(m -> m.name.equals("<init>")
                && m.desc.startsWith("([L" + bone.name + ";")));
        name = member(bone, NAME);
        bones = member(model, LIST);
        if (bones.signature == null || !bones.signature.contains("<L" + bone.name + ";>")) {
            throw new IllegalArgumentException("Unexpected skeleton element type");
        }
        rest = restRotation();
        include(bone);
        include(model);
    }

    private ClassNode type(String role, Predicate<ClassNode> match) {
        return one(classes.values().stream().filter(match).toList(), role);
    }

    private static <T> T one(List<T> matches, String role) {
        if (matches.size() != 1) throw new IllegalArgumentException("Expected one " + role + ", found " + matches.size());
        return matches.getFirst();
    }

    private static boolean instance(int access) {
        return (access & (Opcodes.ACC_STATIC | Opcodes.ACC_PUBLIC)) == Opcodes.ACC_PUBLIC;
    }

    private static MethodNode member(ClassNode type, String descriptor) {
        return one(type.methods.stream().filter(m -> instance(m.access) && m.desc.equals(descriptor)).toList(),
                "public method " + descriptor);
    }

    private static String qualified(ClassNode type) {
        return type.name.replace('/', '.');
    }

    private void include(ClassNode type) {
        var path = type.name + ".class";
        var bytes = binaries.get(type.name);
        var previous = api.putIfAbsent(path, bytes);
        if (previous != null) {
            if (!Arrays.equals(previous, bytes)) throw new IllegalArgumentException("Conflicting " + path);
            return;
        }
        references(type.signature);
        if (classes.containsKey(type.superName)) include(classes.get(type.superName));
        for (var field : type.fields) {
            if (field.visibleTypeAnnotations != null || field.invisibleTypeAnnotations != null) {
                references(field.desc);
                references(field.signature);
            }
        }
        for (var method : type.methods) {
            if (method.visibleTypeAnnotations != null || method.invisibleTypeAnnotations != null) {
                references(method.desc);
                references(method.signature);
            }
        }
    }

    private void references(String signature) {
        if (signature == null) return;
        var matcher = REFERENCE.matcher(signature);
        while (matcher.find()) {
            var type = classes.get(matcher.group(1));
            if (type != null) include(type);
        }
    }

    private String restRotation() {
        var constructor = member(bone, BONE);
        var fields = new TreeMap<Integer, String>();
        for (var instruction : constructor.instructions) {
            if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD
                    && field.desc.equals("F") && field.getPrevious() instanceof VarInsnNode argument
                    && argument.getOpcode() == Opcodes.FLOAD) fields.put(argument.var, field.name);
        }
        if (fields.size() != 6) throw new IllegalArgumentException("Missing bone pivot or rotation");
        var getters = new HashMap<String, String>();
        for (var method : bone.methods) {
            if (!instance(method.access) || !method.desc.equals("()F")) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD) {
                    getters.put(field.name, method.name);
                }
            }
        }
        return fields.values().stream().skip(3).map(field -> {
            var getter = getters.get(field);
            if (getter == null) throw new IllegalArgumentException("Missing rest rotation getter");
            return "joint." + getter + "()";
        }).collect(Collectors.joining(", "));
    }

    private static List<MethodInsnNode> calls(MethodNode method, Predicate<MethodInsnNode> match) {
        var result = new ArrayList<MethodInsnNode>();
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && match.test(call)) result.add(call);
        }
        return result;
    }

    private static boolean contains(MethodNode method, String type) {
        return method.desc.contains("L" + type + ";");
    }

    private static String declared(ClassNode type) {
        if (type.signature == null || !type.signature.startsWith("<")) return qualified(type);
        var parameters = new ArrayList<String>();
        new SignatureReader(type.signature).accept(new SignatureVisitor(Opcodes.ASM9) {
            @Override
            public void visitFormalTypeParameter(String parameter) {
                parameters.add("?");
            }
        });
        return qualified(type) + "<" + String.join(", ", parameters) + ">";
    }

    private ClassNode modelHolder(ClassNode owner) {
        if (owner.methods.stream().anyMatch(m -> instance(m.access) && m.desc.equals(NAME))) return owner;
        var holder = type("model holder", c -> owner.name.equals(c.superName)
                && (c.access & Opcodes.ACC_ABSTRACT) != 0
                && c.methods.stream().anyMatch(m -> instance(m.access) && m.desc.equals(NAME)));
        include(holder);
        return holder;
    }

    private String modelId(ClassNode owner, ClassNode holder, String instance) {
        String getter = member(holder, NAME).name;
        if (owner == holder) return instance + "." + getter + "()";
        return instance + " instanceof " + declared(holder) + " selectedModel ? selectedModel." + getter + "() : null";
    }

    private String playerArgument(MethodNode method, ClassNode holder) {
        for (var arg : Type.getArgumentTypes(method.desc)) {
            if (arg.getSort() != Type.OBJECT) continue;
            var type = classes.get(arg.getInternalName());
            for (var parent = type; parent != null; parent = classes.get(parent.superName)) {
                if (parent == holder) {
                    include(type);
                    return ", @Local(argsOnly = true) " + declared(type) + " avatar";
                }
            }
        }
        throw new IllegalArgumentException("Missing first-person player");
    }

    private String actor(ClassNode type) {
        include(type);
        String entityType = "()L" + mapped.apply("net/minecraft/world/entity/Entity") + ";";
        var entity = type.methods.stream().filter(m -> instance(m.access) && m.desc.equals(entityType)).toList();
        if (entity.size() == 1) return "owner." + entity.getFirst().name + "()";
        for (var getter : type.methods) {
            if (!instance(getter.access) || !getter.desc.startsWith("()L" + YSM)) continue;
            var holder = classes.get(Type.getReturnType(getter.desc).getInternalName());
            if (holder == null || (holder.access & Opcodes.ACC_INTERFACE) == 0) continue;
            var candidates = holder.methods.stream().filter(m -> instance(m.access)
                    && m.desc.equals(entityType)).toList();
            if (candidates.size() == 1) {
                include(holder);
                return "owner." + getter.name + "()." + candidates.getFirst().name + "()";
            }
        }
        throw new IllegalArgumentException("Missing player on the animated instance");
    }

    private void legacy() {
        String tail = "L" + model.name + ";[F[FIIIIFFFF)V";
        var renderer = type("body submission interface", t -> (t.access & Opcodes.ACC_INTERFACE) != 0
                && t.methods.stream().anyMatch(m -> !calls(m, c -> c.desc.endsWith(tail)).isEmpty()));
        var submission = one(renderer.methods.stream().filter(m -> !calls(m, c -> c.desc.endsWith(tail)).isEmpty())
                .toList(), "body submission");
        var owner = classes.get(Type.getArgumentTypes(submission.desc)[1].getInternalName());
        var holder = modelHolder(owner);
        for (var type : classes.values()) {
            for (var method : type.methods) {
                var targets = calls(method, call -> call.getOpcode() == Opcodes.INVOKESTATIC
                        && call.desc.endsWith(tail) && Type.getArgumentTypes(call.desc).length == 13);
                if (targets.isEmpty()) continue;
                var target = targets.getFirst();
                if (targets.stream().anyMatch(call -> !call.owner.equals(target.owner) || !call.name.equals(target.name))) {
                    throw new IllegalArgumentException("Multiple geometry submitters");
                }
                String locals;
                String entity;
                String poses = "poses";
                String buffers = "buffers";
                String view;
                View site;
                String stack = "@Local(argsOnly = true) PoseStack poses, @Local(argsOnly = true) net.minecraft.client.renderer.MultiBufferSource buffers";
                if ((type.access & Opcodes.ACC_INTERFACE) != 0) {
                    entity = actor(owner);
                    locals = stack + ", @Local(argsOnly = true) " + declared(owner) + " owner";
                    view = "Avatars.View.BODY";
                    site = View.BODY;
                } else if (contains(method, "net/neoforged/neoforge/client/event/RenderArmEvent")) {
                    locals = "@Local(argsOnly = true) net.neoforged.neoforge.client.event.RenderArmEvent event";
                    poses = "event.getPoseStack()";
                    buffers = "event.getMultiBufferSource()";
                    entity = "event.getPlayer()";
                    view = "Avatars.arm(event.getArm())";
                    site = View.ARM;
                } else if (contains(method, "net/neoforged/neoforge/client/event/RenderHandEvent")) {
                    locals = "@Local(argsOnly = true) net.neoforged.neoforge.client.event.RenderHandEvent event";
                    poses = "event.getPoseStack()";
                    buffers = "event.getMultiBufferSource()";
                    entity = "Minecraft.getInstance().player";
                    view = "Avatars.View.FIRST_PERSON";
                    site = View.FIRST_PERSON;
                } else if (contains(method, mapped.apply("com/mojang/blaze3d/vertex/PoseStack"))) {
                    boolean arm = contains(method, mapped.apply("net/minecraft/world/entity/HumanoidArm"));
                    locals = stack + (arm ? ", @Local(argsOnly = true) net.minecraft.world.entity.HumanoidArm arm" : "");
                    entity = "Minecraft.getInstance().player";
                    view = arm ? "Avatars.arm(arm)" : "Avatars.View.FIRST_PERSON";
                    site = arm ? View.ARM : View.FIRST_PERSON;
                } else {
                    throw new IllegalArgumentException("Unknown avatar geometry site");
                }
                String source;
                if (renderer == type) {
                    source = modelId(owner, holder, "owner");
                } else {
                    locals += playerArgument(method, holder);
                    source = "avatar." + member(holder, NAME).name + "()";
                }
                String signature = "com.mojang.blaze3d.vertex.VertexConsumer consumer, PoseStack.Pose matrix, " + qualified(model)
                        + " model, float[] bones, float[] pivots, int texture, int part, int light, int overlay,"
                        + " float red, float green, float blue, float alpha, Operation<Void> original, " + locals;
                String call = """
                        var selected = alpha != 1 || bones == null ? null : Avatars.prepare(%s, %s, %s, model.%s(),
                                joint -> new Avatars.Bone(joint.%s(), %s), java.nio.FloatBuffer.wrap(bones),
                                Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false),
                                new RenderContext(%s, %s, light, overlay));
                        if (selected == null || !selected.replaces() || pivots != null && selected.needsPivots()) {
                            var geometry = selected != null && selected.replaces() ? Avatars.hiddenGeometry(bones) : bones;
                            original.call(consumer, matrix, model, geometry, pivots, texture, part, light, overlay,
                                    red, green, blue, alpha);
                        }
                        if (selected != null) selected.submit();
                        """.formatted(entity, view, source, bones.name, name.name, rest, poses, buffers);
                hook(site, Injection.WRAP, type, method, target, signature, call);
            }
        }
    }

    private static String field(ClassNode data, String descriptor) {
        return one(data.fields.stream().filter(f -> instance(f.access) && f.desc.equals(descriptor)).toList(),
                "render data field " + descriptor).name;
    }

    private void deferred() {
        var data = type("render data", c -> c.fields.stream().anyMatch(f -> instance(f.access) && f.desc.equals("L" + model.name + ";"))
                && c.fields.stream().anyMatch(f -> instance(f.access) && f.desc.equals("Ljava/nio/ByteBuffer;"))
                && c.fields.stream().anyMatch(f -> instance(f.access) && f.desc.equals("Lorg/joml/Vector4f;")));
        include(data);
        String modelField = "data." + field(data, "L" + model.name + ";");
        String buffer = "data." + field(data, "Ljava/nio/ByteBuffer;");
        String color = "data." + field(data, "Lorg/joml/Vector4f;");
        var renderer = type("living renderer", c -> "net/minecraft/client/renderer/entity/LivingEntityRenderer".equals(c.superName));
        String type = "net.minecraft.client.renderer.rendertype.RenderType";
        String output = "net.minecraft.client.renderer.SubmitNodeCollector";
        String normal = output + " collector, PoseStack poses, " + type + " layer, " + output + ".CustomGeometryRenderer geometry";
        String part = qualified(data) + " data";
        var passes = classes.values().stream().filter(c -> (c.access & Opcodes.ACC_INTERFACE) != 0)
                .filter(c -> c.methods.stream().anyMatch(m -> contains(m, data.name) && contains(m, SUBMIT)
                        && m.desc.contains("Lnet/minecraft/client/renderer/rendertype/RenderType;"))).toList();
        var pass = one(passes, "avatar layer");
        var draw = one(pass.methods.stream().filter(m -> contains(m, data.name) && contains(m, SUBMIT)
                && m.desc.contains("Lnet/minecraft/client/renderer/rendertype/RenderType;")).toList(), "avatar submission");
        var integers = new ArrayList<String>();
        for (var lambda : pass.methods) {
            if (calls(lambda, c -> c.desc.contains("L" + model.name + ";Ljava/nio/ByteBuffer;[FIIIIFFFFZ)V")).isEmpty()) continue;
            for (var instruction : lambda.instructions) {
                if (instruction instanceof FieldInsnNode f && f.owner.equals(data.name) && f.desc.equals("I")) integers.add(f.name);
            }
        }
        if (integers.size() < 3) throw new IllegalArgumentException("Missing light or overlay");
        String light = "data." + integers.get(integers.size() - 2);
        String overlay = "data." + integers.getLast();
        var entry = one(renderer.methods.stream().filter(m -> !calls(m,
                c -> c.name.equals(draw.name) && c.desc.equals(draw.desc)).isEmpty()).toList(), "entity submission");
        var context = classes.get(Type.getArgumentTypes(entry.desc)[1].getInternalName());
        var animated = one(context.methods.stream().filter(m -> instance(m.access) && "()TT;".equals(m.signature))
                .toList(), "animated entity getter");
        include(context);
        var owner = classes.get(Type.getReturnType(animated.desc).getInternalName());
        var holder = modelHolder(owner);
        String ownerCall = "frame." + animated.name + "()";
        String entityCall = ownerCall + "." + member(owner, "()Lnet/minecraft/world/entity/Entity;").name + "()";
        String nameCall = modelId(owner, holder, ownerCall);
        String armName = "avatar." + member(holder, NAME).name + "()";
        for (var target : classes.values()) {
            for (var method : target.methods) {
                if (target == renderer && method.desc.contains("Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;")) {
                    for (var invoke : calls(method, c -> c.name.equals(draw.name) && c.desc.equals(draw.desc))) {
                        String coerce = "@org.spongepowered.asm.mixin.injection.Coerce Object ";
                        String args = coerce + "renderer, " + part + ", " + coerce + "options, PoseStack poses, "
                                + output + " collector, " + type + " layer, Operation<Void> original, @Local(argsOnly = true) "
                                + declared(context) + " frame";
                        var fields = new StringBuilder();
                        for (var field : data.fields) {
                            if (!instance(field.access) || (field.access & Opcodes.ACC_FINAL) != 0) {
                                throw new IllegalArgumentException("Expected public avatar render state fields");
                            }
                            if (field.desc.startsWith("L" + YSM)) include(classes.get(Type.getType(field.desc).getInternalName()));
                            String value = field.desc.equals("Ljava/nio/ByteBuffer;") ? "Avatars.hiddenGeometry(" + buffer + ")" : "data." + field.name;
                            fields.append("copy.").append(field.name).append(" = ").append(value).append(";\n");
                        }
                        String call = """
                                var selected = %s.w != 1 || layer.isOutline() || %s == null ? null
                                        : Avatars.prepare(%s, Avatars.View.BODY, %s, %s.%s(),
                                        joint -> new Avatars.Bone(joint.%s(), %s), %s, Minecraft.getInstance()
                                                .getDeltaTracker().getGameTimeDeltaPartialTick(false),
                                        new RenderContext(poses, collector, %s, %s));
                                if (selected == null || !selected.replaces()) {
                                    original.call(renderer, data, options, poses, collector, layer);
                                } else if (data.%s != null && selected.needsPivots()) {
                                    var copy = new %s();
                                    %s
                                    original.call(renderer, copy, options, poses, collector, layer);
                                } else {
                                    github.micheanl.mcgltf.neoforge.compat.AvatarLayers.submit(selected,
                                            target -> original.call(renderer, data, options, poses, target, layer));
                                    return;
                                }
                                if (selected != null) selected.submit();
                                """.formatted(color, ownerCall, entityCall, nameCall, modelField, bones.name, name.name,
                                rest, buffer, light, overlay, field(data, "[F"), qualified(data), fields);
                        hook(View.BODY, Injection.WRAP, target, method, invoke, args, call);
                    }
                }
                if (!contains(method, "net/minecraft/world/entity/HumanoidArm")
                        && !contains(method, "net/neoforged/neoforge/client/event/RenderHandEvent")) continue;
                for (var invoke : calls(method, c -> c.owner.equals(SUBMIT) && c.name.equals("submitCustomGeometry"))) {
                    if (contains(method, "net/minecraft/world/entity/HumanoidArm") && contains(method, "net/minecraft/client/player/LocalPlayer")) {
                        String args = normal + ", @Local " + part + ", @Local(argsOnly = true) net.minecraft.world.entity.HumanoidArm arm";
                        hook(View.ARM, Injection.CONDITION, target, method, invoke, args + playerArgument(method, holder),
                                "return !" + submit("Minecraft.getInstance().player",
                                "Avatars.arm(arm)", armName, modelField, buffer, "poses", "collector", light, overlay));
                    } else if (contains(method, "net/neoforged/neoforge/client/event/RenderHandEvent")) {
                        String args = normal + ", @Local " + qualified(model) + " model, "
                                + "@Local(argsOnly = true) net.neoforged.neoforge.client.event.RenderHandEvent event";
                        String values = "model." + member(model, "()Ljava/nio/ByteBuffer;").name + "()";
                        hook(View.FIRST_PERSON, Injection.CONDITION, target, method, invoke, args + playerArgument(method, holder),
                                "return !" + submit("Minecraft.getInstance().player",
                                "Avatars.View.FIRST_PERSON", armName, "model", values, "poses", "collector",
                                "event.getPackedLight()", "net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY"));
                    }
                }
            }
        }
    }

    private String submit(String player, String view, String source, String geometry, String attributes, String poses,
                          String buffers, String light, String overlay) {
        return "Avatars.render(" + player + ", " + view + ", " + source + ", " + geometry + "." + bones.name + "(), "
                + "joint -> new Avatars.Bone(joint." + name.name + "(), " + rest + "), "
                + attributes + ", Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false), "
                + "new RenderContext(" + poses + ", " + buffers + ", " + light + ", " + overlay + "));";
    }

    private void hook(View view, Injection injection, ClassNode owner, MethodNode method, MethodInsnNode target,
                      String params, String call) {
        if (!remaining.remove(view)) throw new IllegalArgumentException("Multiple render methods for " + view);
        String release = "v" + build;
        String namespace = PACKAGE + "." + release;
        String kind = (owner.access & Opcodes.ACC_INTERFACE) != 0 ? "interface" : "abstract class";
        String modifier = (method.access & Opcodes.ACC_STATIC) != 0 ? "static " : "";
        boolean wrapping = injection == Injection.WRAP;
        String imports = wrapping ? """
                import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
                import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;"""
                : "import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;";
        String source = """
                package %s;

                %s
                import com.llamalad7.mixinextras.sugar.Local;
                import com.mojang.blaze3d.vertex.PoseStack;
                import github.micheanl.mcgltf.RenderContext;
                import github.micheanl.mcgltf.compat.Avatars;
                import net.minecraft.client.Minecraft;
                import org.spongepowered.asm.mixin.Mixin;
                import org.spongepowered.asm.mixin.Pseudo;
                import org.spongepowered.asm.mixin.injection.At;

                @Pseudo
                @Mixin(targets = "%s", remap = false)
                %s %s {
                    @%s(method = "%s", at = @At(value = "INVOKE", target = "%s"), require = 0, remap = false)
                    private %s%s submit(%s) {
                        %s
                    }
                }
                """.formatted(namespace, imports, qualified(owner), kind, view.type, wrapping ? "WrapOperation" : "WrapWithCondition",
                method.name + method.desc, "L" + target.owner + ";" + target.name + target.desc,
                modifier, wrapping ? "void" : "boolean", params, call);
        sources.put(namespace.replace('.', '/') + "/" + view.type + ".java", source.getBytes(StandardCharsets.UTF_8));
        mixins.add("\"" + release + "." + view.type + "\"");
    }

    private static void write(String filename, Map<String, byte[]> files) throws IOException {
        try (var stream = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(filename))))) {
            for (var entry : files.entrySet()) {
                var item = new ZipEntry(entry.getKey());
                item.setTimeLocal(EPOCH);
                stream.putNextEntry(item);
                stream.write(entry.getValue());
                stream.closeEntry();
            }
        }
    }

    static void main(String[] args) throws IOException {
        var api = new TreeMap<String, byte[]>();
        var sources = new TreeMap<String, byte[]>();
        var mixins = new ArrayList<String>();
        int java = Integer.parseInt(args[3]);
        int first = 4;
        UnaryOperator<String> mapped = UnaryOperator.identity();
        if (args[first].endsWith(".txt")) {
            var mappings = new MemoryMappingTree();
            JarRemapper.readMappings(mappings, Path.of(args[first++]), Path.of(args[first++]));
            int named = mappings.getNamespaceId("named");
            int intermediary = mappings.getNamespaceId("intermediary");
            mapped = name -> mappings.mapClassName(name, named, intermediary);
        }
        var inputs = Arrays.stream(args, first, args.length).flatMap(paths -> Arrays.stream(paths.split(" "))).sorted().toList();
        for (var path : inputs) {
            try {
                var release = new AvatarApi(Path.of(path), mapped, api, sources, mixins);
                if (release.model.fields.stream().anyMatch(f -> f.desc.equals("Ljava/nio/ByteBuffer;"))) release.deferred();
                else release.legacy();
                if (!release.remaining.isEmpty()) throw new IllegalArgumentException("Missing render methods " + release.remaining);
            } catch (RuntimeException e) {
                throw new IOException("Cannot bind " + path, e);
            }
        }
        write(args[0], sources);
        write(args[1], api);
        Files.writeString(Path.of(args[2]), """
                {"required":false,"minVersion":"0.8","plugin":"github.micheanl.mcgltf.compat.AvatarBindings","package":"%s","compatibilityLevel":"JAVA_%d","client":[%s]}
                """.formatted(PACKAGE, java, String.join(",", mixins)));
    }
}
