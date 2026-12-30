"Game dependencies"

load("@bazel_tools//tools/build_defs/repo:http.bzl", "http_file")
load(":versions.bzl", "FABRIC_LOADER", "RELEASES")

_FABRIC = "https://maven.fabricmc.net/net/fabricmc/"
_NEO = "https://maven.neoforged.net/releases/net/neoforged/"

def _shader_metadata(ctx):
    # Older clients describe uniforms and samplers in JSON, newer clients use RenderPipeline.
    ctx.extract("client.jar", "shader_interface", stripPrefix = "assets/minecraft/shaders/core")
    path = ctx.path("shader_interface/rendertype_entity_cutout.json")
    if path.exists:
        program = json.decode(ctx.read(path))
        namespaced = ":" in program["vertex"]
        program["vertex"] = "mcgltf:core/deform" if namespaced else "mcgltf/deform"
        program["samplers"].extend([{"name": name} for name in ["Sampler3", "Sampler4"]])
        folder = "mcgltf/shaders/core" if namespaced else "minecraft/shaders/core/mcgltf"
        ctx.file("src/main/resources/assets/" + folder + "/deform.json", json.encode(program), executable = False)
    ctx.delete("shader_interface")

def _game(ctx):
    version = ctx.attr.version
    release = RELEASES[version]
    lock = json.decode(ctx.read(ctx.attr.lock))
    pins = lock[version]
    ctx.download(pins["manifest"], "version.json", sha256 = pins["sha256"])
    manifest = json.decode(ctx.read("version.json"))
    if manifest["id"] != version or manifest["javaVersion"]["majorVersion"] != release.java:
        fail("Minecraft version or Java release mismatch for " + version)

    api = release.fabric_api + "+" + version
    files = {
        "client.jar": manifest["downloads"]["client"]["url"],
        "fabric_api.jar": _FABRIC + "fabric-api/fabric-api/{0}/fabric-api-{0}.jar".format(api),
        "neoforge.jar": _NEO + "neoforge/{0}/neoforge-{0}-universal.jar".format(release.neoforge),
        "fml.jar": _NEO + "fancymodloader/loader/{0}/loader-{0}.jar".format(release.fml),
    }
    if "client_mappings" in manifest["downloads"]:
        files["mappings.txt"] = manifest["downloads"]["client_mappings"]["url"]
        files["intermediary.jar"] = _FABRIC + "intermediary/{0}/intermediary-{0}-v2.jar".format(version)

    downloads = [
        ctx.download(url, name, sha256 = pins[name.split(".")[0]], block = False)
        for name, url in files.items()
    ]
    for path, sha256 in lock["fabric"].items():
        downloads.append(ctx.download("https://maven.fabricmc.net/" + path, "fabric/" + path.split("/")[-1], sha256 = sha256, block = False))
    for path in pins["neoforge_libraries"]:
        filename = path.split("/")[-1]
        downloads.append(ctx.download("https://maven.neoforged.net/releases/" + path, "neoforge/" + filename, sha256 = lock["libraries"][filename], block = False))
    for library in manifest["libraries"]:
        if "rules" in library or (len(library["name"].split(":")) > 3 and not library["name"].endswith(":unsafe")) or library["name"].startswith("org.ow2.asm:asm:"):
            continue
        url = library["downloads"]["artifact"]["url"]
        name = url.split("/")[-1]
        downloads.append(ctx.download(url, "lib/" + name, sha256 = lock["libraries"][name], block = False))
    for task in downloads:
        task.wait()

    _shader_metadata(ctx)
    ctx.extract("fabric_api.jar", "api", stripPrefix = "META-INF/jars")
    ctx.file("BUILD.bazel", """
package(default_visibility = ["//visibility:public"])

exports_files(["version.json"] + glob(["*.jar", "*.txt"], allow_empty = True))
filegroup(name = "shader_metadata", srcs = glob(["src/main/resources/**"], allow_empty = True))
filegroup(name = "libraries", srcs = glob(["lib/*.jar"]))
filegroup(name = "compile_libraries", srcs = glob(["lib/*.jar"], exclude = ["lib/joml-*.jar"]))
filegroup(name = "mixin", srcs = glob(["fabric/sponge-mixin-*.jar"]))
filegroup(name = "fabric_libraries", srcs = glob(["fabric/*.jar"]))
filegroup(name = "neoforge_libraries", srcs = glob(["neoforge/*.jar"]))
filegroup(name = "fabric_api", srcs = glob(["api/*.jar"]))
""")

_game_repository = repository_rule(
    implementation = _game,
    attrs = {
        "lock": attr.label(default = "//game:artifacts.lock.json"),
        "version": attr.string(mandatory = True),
    },
)

def _minecraft(_ctx):
    http_file(
        name = "fabric_loader",
        downloaded_file_path = "fabric-loader.jar",
        sha256 = "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad",
        url = _FABRIC + "fabric-loader/{0}/fabric-loader-{0}.jar".format(FABRIC_LOADER),
    )
    for version in RELEASES:
        _game_repository(name = "mc_" + version, version = version)

minecraft = module_extension(implementation = _minecraft)
