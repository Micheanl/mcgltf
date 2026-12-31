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
        first = len(program["samplers"])
        samplers = program["samplers"]
        folder = "mcgltf/shaders/core" if namespaced else "minecraft/shaders/core/mcgltf"
        prefix = "mcgltf:core/" if namespaced else "mcgltf/"
        for name in ["deform", "layered", "transmission"]:
            program["vertex"] = prefix + ("deform" if name == "deform" else "physical")
            program["fragment"] = prefix + name
            count = 6 if name == "deform" else 9
            program["samplers"] = samplers + [{"name": "Sampler" + str(first + index)} for index in range(count)]
            ctx.file("src/main/resources/assets/" + folder + "/" + name + ".json", json.encode(program), executable = False)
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
filegroup(name = "joml", srcs = glob(["lib/joml-*.jar"]))
filegroup(name = "compile_libraries", srcs = glob(["lib/*.jar"], exclude = ["lib/joml-*.jar"]))
filegroup(name = "mixin", srcs = glob(["fabric/sponge-mixin-*.jar"]))
filegroup(name = "asm_tree", srcs = glob(["fabric/asm-tree-*.jar"]))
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

def _lighting_api(ctx):
    version = ctx.attr.version
    ctx.download(ctx.attr.url, "bundle.jar", sha256 = ctx.attr.sha256)
    ctx.extract("bundle.jar", "loader", stripPrefix = "META-INF/jars")
    ctx.extract("loader/lambdynamiclights-" + version + "-neoforge.jar", "api", stripPrefix = "META-INF/jars")
    ctx.symlink("api/lambdynamiclights-api-" + version + "-mojmap.jar", "lighting-api.jar")
    ctx.file("BUILD.bazel", 'exports_files(["lighting-api.jar"])')

_lighting_repository = repository_rule(
    implementation = _lighting_api,
    attrs = {
        "sha256": attr.string(mandatory = True),
        "url": attr.string(mandatory = True),
        "version": attr.string(mandatory = True),
    },
)

def _client_api(ctx):
    ctx.download(ctx.attr.url, "module.jar", sha256 = ctx.attr.sha256)
    jars = ctx.attr.jars
    if any([path != "self" for path in jars]):
        ctx.extract("module.jar", "contents")
    paths = ["module.jar" if path == "self" else "contents/" + path for path in jars]
    ctx.file("BUILD.bazel", 'filegroup(name = "jars", srcs = %s, visibility = ["//visibility:public"])' % repr(paths))

_client_repository = repository_rule(
    implementation = _client_api,
    attrs = {
        "jars": attr.string_list(default = ["self"]),
        "sha256": attr.string(mandatory = True),
        "url": attr.string(mandatory = True),
    },
)

def _avatar_releases(ctx):
    downloads = [
        ctx.download(url, version + ".jar", sha256 = ctx.attr.checksums[version], block = False)
        for version, url in ctx.attr.urls.items()
    ]
    for download in downloads:
        download.wait()
    ctx.file("BUILD.bazel", 'filegroup(name = "releases", srcs = glob(["*.jar"]), visibility = ["//visibility:public"])')

_avatar_repository = repository_rule(
    implementation = _avatar_releases,
    attrs = {
        "urls": attr.string_dict(mandatory = True),
        "checksums": attr.string_dict(mandatory = True),
    },
)

def _minecraft(ctx):
    pins = json.decode(ctx.read(Label("//game:artifacts.lock.json")))
    for name, versions in pins["avatars"].items():
        _avatar_repository(
            name = name,
            urls = {version: spec["url"] for version, spec in versions.items()},
            checksums = {version: spec["sha256"] for version, spec in versions.items()},
        )
    for name, spec in pins["extensions"].items():
        _client_repository(name = name, **spec)

    _lighting_repository(
        name = "lambdynamiclights_api",
        version = "4.8.7+1.21.5",
        url = "https://cdn.modrinth.com/data/yBW8D80W/versions/1DmwErAj/lambdynamiclights-4.8.7%2B1.21.5.jar",
        sha256 = "36e1f02c30e36cfdbb7ad75c56c644df91c828eccf84c64c90b884139eb7fd74",
    )
    http_file(
        name = "fabric_loader",
        downloaded_file_path = "fabric-loader.jar",
        sha256 = "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad",
        url = _FABRIC + "fabric-loader/{0}/fabric-loader-{0}.jar".format(FABRIC_LOADER),
    )
    for version in RELEASES:
        _game_repository(name = "mc_" + version, version = version)

minecraft = module_extension(implementation = _minecraft)
