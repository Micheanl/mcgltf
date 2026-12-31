"Build the typed YSM adapters for the releases published on each loader."

load("@bazel_skylib//rules:run_binary.bzl", "run_binary")
load("@rules_java//java:java_import.bzl", "java_import")
load(":remap.bzl", "remap")
load(":versions.bzl", "RELEASES", "series")

PLATFORMS = {
    "fabric": ["1.21.1"],
    "neoforge": ["1.21.1", "26.1.2"],
}

_DEFERRED = series("26.1")

def _name(game, loader):
    return "avatars_" + loader + "_" + game.replace(".", "_")

def adapters(game, loader):
    release = "26.1.2" if game in _DEFERRED else game
    if release not in PLATFORMS.get(loader, []):
        return None
    name = _name(release, loader)
    deps = ["//game:" + name, "//game:mixin_extras"]
    sources = ["//game:" + name + "/adapters.srcjar"]
    if game in _DEFERRED:
        sources.append("//common:avatars")
        deps.extend(["//game:yes_steve_model", "//game:annotations", "//game:" + game + "/asm_tree"])
    return struct(
        sources = sources,
        config = "//game:" + name + "/src/main/resources/mcgltf.avatars.json",
        deps = deps,
    )

def avatar_api(game, loader):
    name = _name(game, loader)
    releases = "@" + name + "//:releases"
    out = [name + "/adapters.srcjar", name + "/api.jar", name + "/src/main/resources/mcgltf.avatars.json"]
    repo = "@mc_" + game + "//:"
    mappings = [repo + "mappings.txt", repo + "intermediary.jar"] if loader == "fabric" else []
    run_binary(
        name = name + "/bindings",
        srcs = [releases] + mappings,
        outs = out,
        args = ["$(execpath %s)" % path for path in out] +
               [str(RELEASES[game].java)] +
               ["$(execpath %s)" % path for path in mappings] +
               ["$(execpaths %s)" % releases],
        tool = "//game:avatar_api",
    )
    api = ":" + out[1]
    if loader == "fabric":
        api = remap(game, name + "/named", api, "intermediary", "named")
    java_import(name = name, jars = [api], neverlink = True)
