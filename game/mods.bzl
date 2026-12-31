"Mod packaging and launch targets"

load("@bazel_skylib//rules:expand_template.bzl", "expand_template")
load("@bazel_skylib//rules:write_file.bzl", "write_file")
load("@rules_java//java:java_library.bzl", "java_library")
load("@rules_java//java:java_single_jar.bzl", "java_single_jar")
load("@rules_python//python:py_binary.bzl", "py_binary")
load("//game:versions.bzl", "FABRIC_LOADER", "MOD_VERSION", "RELEASES")
load(":avatars.bzl", "adapters")
load(":remap.bzl", "remap")

def _sources(descriptor):
    template = "src/main/resources/" + descriptor
    return struct(
        template = template,
        java = native.glob(["src/main/java/**/*.java"]),
        resources = native.glob(["src/main/resources/**"], exclude = [template], allow_empty = True),
    )

def mods(name, descriptor, libraries = {}, shared = [], sources_by_version = {}, entries = {}, adapters = {}):
    sources = _sources(descriptor)
    for game, release in RELEASES.items():
        extension = struct(
            srcs = sources_by_version.get(game, []),
            entries = entries.get(game, {}),
            adapters = adapters.get(game, {}),
        )
        _version(game, release, name, sources, shared + libraries.get(game, []), extension)
    native.filegroup(
        name = name,
        srcs = [":" + game for game in RELEASES],
        visibility = ["//visibility:public"],
    )

def _version(game, release, loader, sources, libraries, extension):
    metadata = {}
    if extension.entries:
        metadata['"entrypoints": {'] = '"languageAdapters": %s, "entrypoints": {%s,' % (
            json.encode(extension.adapters),
            json.encode(extension.entries)[1:-1],
        )
    sources_extra = extension.srcs
    resources = sources.resources
    configs = []
    avatars = adapters(game, loader)
    if avatars:
        sources_extra = sources_extra + avatars.sources
        resources = resources + [avatars.config]
        libraries = libraries + avatars.deps
        configs.append("mcgltf.avatars.json")
    hooks = list(native.glob(["src/" + game + "/java/mixin/*.java"], allow_empty = True))
    hooks.extend([src for src in extension.srcs if "/mixin/" in src])
    if hooks:
        filename = "mcgltf." + loader + ".extensions.json"
        write_file(
            name = game + "/mixins",
            out = game + "/src/main/resources/" + filename,
            content = [json.encode({
                "required": True,
                "minVersion": "0.8",
                "package": "github.micheanl.mcgltf." + loader + ".mixin",
                "compatibilityLevel": "JAVA_" + str(release.java),
                "client": [src.split("/")[-1].removesuffix(".java") for src in hooks],
            })],
        )
        resources = resources + [":" + game + "/mixins"]
        configs.append(filename)
    if configs:
        if loader == "neoforge":
            metadata['config = "mcgltf.mixins.json"'] = 'config = "mcgltf.mixins.json"' + "".join([
                '\n\n[[mixins]]\nconfig = "' + name + '"'
                for name in configs
            ])
        else:
            metadata['"mixins": ['] = '"mixins": [' + "".join([
                json.encode({"config": name, "environment": "client"}) + ","
                for name in configs
            ])
    expand_template(
        name = game + "/metadata",
        template = sources.template,
        out = game + "/" + sources.template,
        substitutions = {
            "${version}": MOD_VERSION,
            "${minecraft}": game,
            "${java}": str(release.java),
            "${loader}": FABRIC_LOADER if loader == "fabric" else release.neoforge,
        } | metadata,
    )
    java_library(
        name = game + "/classes",
        srcs = sources.java + sources_extra + native.glob(["src/" + game + "/java/**/*.java"], allow_empty = True),
        resources = resources + [":" + game + "/metadata"],
        javacopts = ["--release " + str(release.java)],
        deps = [
            "//common:" + game,
            "//game:" + game,
            "//game:" + game + "/" + loader,
        ] + libraries,
    )
    out = "mcgltf-{}-{}-{}.jar".format(MOD_VERSION, loader, game)
    intermediary = loader == "fabric" and game.startswith("1.21.")
    code = ":" + game + "/classes"
    if intermediary:
        java_single_jar(
            name = game + "/named",
            deps = [code],
            multi_release = False,
        )
        code = remap(
            game,
            game + "/intermediary",
            ":" + game + "/named",
            "named",
            "intermediary",
            classpath = ["//game:" + game + "/client"] + libraries,
        )
    java_single_jar(
        name = game,
        output = out,
        deps = [code, "//common:natives"],
        multi_release = False,
        visibility = ["//visibility:public"],
    )
    _client(game, release, loader)

def _client(game, release, loader):
    repo = "@mc_" + game + "//:"
    runtime = "@rules_java//toolchains:remotejdk_" + str(release.java)
    inputs = [repo + "version.json", ":" + game, "//game:artifacts.lock.json"]
    data = [repo + "client.jar", repo + "libraries", runtime]
    args = ["$(JAVA_ROOTPATH)", loader, FABRIC_LOADER if loader == "fabric" else release.neoforge]
    args.extend(["$(rootpath %s)" % dep for dep in inputs])
    if loader == "fabric":
        args.extend(["--fabric-loader", "$(rootpath @fabric_loader//file)"])
        data.extend(["@fabric_loader//file", repo + "fabric_api.jar", repo + "fabric_libraries"])
        if game.startswith("1.21."):
            data.append(repo + "intermediary.jar")
    py_binary(
        name = game + "/client",
        srcs = ["//game:client.py"],
        main = "//game:client.py",
        args = args,
        data = inputs + data,
        toolchains = [runtime],
        tags = ["manual"],
    )
