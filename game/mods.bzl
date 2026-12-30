"Mod packaging and launch targets"

load("@bazel_skylib//rules:expand_template.bzl", "expand_template")
load("@rules_java//java:java_library.bzl", "java_library")
load("@rules_java//java:java_single_jar.bzl", "java_single_jar")
load("@rules_python//python:py_binary.bzl", "py_binary")
load("//game:versions.bzl", "FABRIC_LOADER", "MOD_VERSION", "RELEASES")
load(":remap.bzl", "remap")

def _sources(descriptor):
    template = "src/main/resources/" + descriptor
    return struct(
        template = template,
        java = native.glob(["src/main/java/**/*.java"]),
        resources = native.glob(["src/main/resources/**"], exclude = [template], allow_empty = True),
    )

def mods(name, descriptor):
    sources = _sources(descriptor)
    for game, release in RELEASES.items():
        _version(game, release, name, sources)
    native.filegroup(
        name = name,
        srcs = [":" + game for game in RELEASES],
        visibility = ["//visibility:public"],
    )

def _version(game, release, loader, sources):
    expand_template(
        name = game + "/metadata",
        template = sources.template,
        out = game + "/" + sources.template,
        substitutions = {
            "${version}": MOD_VERSION,
            "${minecraft}": game,
            "${java}": str(release.java),
            "${loader}": FABRIC_LOADER if loader == "fabric" else release.neoforge,
        },
    )
    java_library(
        name = game + "/classes",
        srcs = sources.java + native.glob(["src/" + game + "/java/**/*.java"], allow_empty = True),
        resources = sources.resources + [":" + game + "/metadata"],
        javacopts = ["--release " + str(release.java)],
        deps = [
            "//common:" + game,
            "//game:" + game,
            "//game:" + game + "/" + loader,
        ],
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
        code = remap(game, game + "/intermediary", ":" + game + "/named", "named", "intermediary", classpath = "//game:" + game + "/client")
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
