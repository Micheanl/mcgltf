"Supported releases"

load("@distribution//:release.bzl", "VERSION")

MOD_VERSION = VERSION
FABRIC_LOADER = "0.20.1"

def _release(java, resources, fabric_api, neoforge, fml):
    return struct(java = java, resources = resources, fabric_api = fabric_api, neoforge = neoforge, fml = fml)

RELEASES = {
    "1.21.1": _release(21, "location", "0.116.19", "21.1.269", "4.0.46"),
    "1.21.2": _release(21, "location", "0.106.1", "21.2.1-beta", "4.0.29"),
    "1.21.3": _release(21, "location", "0.114.1", "21.3.100", "5.0.8"),
    "1.21.4": _release(21, "location", "0.119.4", "21.4.161", "6.0.18"),
    "1.21.5": _release(21, "location", "0.128.2", "21.5.101", "7.0.13"),
    "1.21.6": _release(21, "location", "0.128.2", "21.6.20-beta", "9.0.2"),
    "1.21.7": _release(21, "location", "0.129.0", "21.7.25-beta", "9.0.14"),
    "1.21.8": _release(21, "location", "0.136.1", "21.8.57", "9.0.18"),
    "1.21.9": _release(21, "location", "0.134.1", "21.9.16-beta", "10.0.14"),
    "1.21.10": _release(21, "location", "0.138.4", "21.10.64", "10.0.32"),
    "1.21.11": _release(21, "identifier", "0.141.7", "21.11.48", "10.0.36"),
    "26.1": _release(25, "identifier", "0.145.1", "26.1.0.19-beta", "11.0.5"),
    "26.1.1": _release(25, "identifier", "0.145.4", "26.1.1.15-beta", "11.0.5"),
    "26.1.2": _release(25, "identifier", "0.155.5", "26.1.2.130", "11.0.15"),
    "26.2": _release(25, "identifier", "0.161.2", "26.2.0.95", "11.0.16"),
    "26.3": _release(25, "identifier", "0.170.0", "26.3.0.119", "12.0.17"),
    "26.4": _release(25, "identifier", "0.169.4", "26.4.0.34-beta", "13.0.0"),
    "26.4.1": _release(25, "identifier", "0.170.1", "26.4.1.7-beta", "13.0.5"),
}

def series(version):
    return [game for game in RELEASES if game == version or game.startswith(version + ".")]

def _layer(name):
    root = "src/" + name + "/java/"
    return {file.removeprefix(root): file for file in native.glob([root + "**/*.java"], allow_empty = True)}

def _versions_through(game):
    versions = RELEASES.keys()
    return versions[:versions.index(game) + 1]

def sources(game, resources, mixins):
    layers = ["main", resources] + _versions_through(game)
    files = {path: file for name in layers for path, file in _layer(name).items()}
    return [
        file
        for path, file in files.items()
        if not path.startswith("compat/") and (not path.startswith("mixin/") or path.removeprefix("mixin/").removesuffix(".java") in mixins)
    ]

def shaders(game):
    stages = {}
    for version in _versions_through(game):
        core = "src/" + version + "/resources/assets/*/shaders/core/**/"
        for path in native.glob([core + "*.vsh", core + "*.fsh"], allow_empty = True):
            stages[path.split("/")[-1]] = path
    return stages.values()
