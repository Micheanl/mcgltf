"Jar mappings"

load("@bazel_skylib//rules:run_binary.bzl", "run_binary")

def _execpaths(files):
    return ["$(execpath %s)" % file for file in files]

def _run_remapper(name, mappings, namespaces, out, jars):
    out = out or name + ".jar"
    run_binary(
        name = name,
        srcs = mappings + jars,
        outs = [out],
        args = _execpaths(mappings) + namespaces + _execpaths([out] + jars),
        tags = [
            "resources:cpu:3",
            "resources:memory:1024",
        ],
        tool = "//game:remap",
        visibility = ["//:__subpackages__"],
    )

def remap(game, name, src, source, destination, out = None, classpath = []):
    repo = "@mc_" + game + "//:"
    mappings = [repo + "mappings.txt", repo + "intermediary.jar"]
    _run_remapper(name, mappings, [source, destination], out, [src] + classpath)
    return ":" + name

def java8_api(name, src):
    _run_remapper(name, [], ["--java8-api"], None, [src])
    return ":" + name

def api_jar(name, src, classes):
    out = name + ".jar"
    run_binary(
        name = name,
        srcs = [src],
        outs = [out],
        args = ["--api"] + _execpaths([out, src]) + classes,
        tool = "//game:remap",
    )
    return ":" + name
