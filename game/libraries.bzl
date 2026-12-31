"Game classpaths"

load("@rules_java//java:java_import.bzl", "java_import")
load("@rules_java//java:java_single_jar.bzl", "java_single_jar")
load("//game:remap.bzl", "java8_api", "remap")
load(":versions.bzl", "RELEASES")

_VERSIONS = RELEASES.keys()

def _range(first, last):
    return _VERSIONS[_VERSIONS.index(first):_VERSIONS.index(last) + 1]

def _except(versions, *excluded):
    return [v for v in versions if v not in excluded]

def _api(versions, *files):
    return struct(
        games = versions,
        srcs = ["src/" + file.replace("/", "/java/compat/") + ".java" for file in files],
    )

BBS = {
    "1.21.1": "bbs",
    "1.21.11": "bbs_1_21_11",
}

CLIENT_APIS = {
    "accessories": _api(["1.21.1"], "main/Accessories"),
    "accessories_1_21_3": _api(_range("1.21.3", "1.21.4"), "1.21.3/Accessories"),
    "accessories_1_21_5": _api(["1.21.5", "1.21.8"], "1.21.5/Accessories"),
    "accessories_1_21_10": _api(["1.21.10"], "1.21.10/Accessories"),
    "automobility": _api(["1.21.1"], "main/Automobility"),
    "coloredlight": _api(_VERSIONS),
    "distant_horizons": _api(_except(_VERSIONS, "1.21.2", "1.21.7"), "main/DistantHorizons", "main/TerrainCache"),
    "distant_horizons_1_21_7": _api(["1.21.7"], "main/DistantHorizons", "1.21.7/TerrainCache"),
    "entity_model_features": _api(_VERSIONS, "main/EntityModels"),
    "entity_texture_features": _api(_VERSIONS, "main/EntityTextures"),
    "entityculling": _api(_VERSIONS),
    "figura": _api(_range("1.21.1", "1.21.4"), "main/Figura"),
    "flywheel": _api(["1.21.1"], "main/Flywheel"),
    "geckolib": _api(_except(_range("1.21.1", "1.21.10"), "1.21.2", "1.21.9"), "main/GeckoLib"),
    "geckolib_1_21_11": _api(["1.21.11"], "1.21.11/GeckoLib"),
    "geckolib_26_1": _api(_except(_range("26.1", "26.4.1"), "26.1.1"), "26.1/GeckoLib"),
    "immediatelyfast": _api(_VERSIONS),
    "j2objc_annotations": _api(_range("26.1", "26.4")),
    "moreculling": _api(["1.21.1"], "main/MoreCulling"),
    "moreculling_1_21_2": _api(_VERSIONS[1:], "1.21.2/MoreCulling"),
    "obsidianui": _api(_VERSIONS),
    "player_animations": _api(["1.21.1"] + _range("1.21.7", "1.21.11"), "main/PlayerAnimations"),
    "player_animations_26_1": _api(_range("26.1", "26.4"), "26.1/PlayerAnimations"),
    "player_animator": _api(["1.21.1"], "main/PlayerAnimator", "main/PlayerPose"),
    "player_animator_1_21_3": _api(_range("1.21.3", "1.21.7"), "1.21.3/PlayerAnimator", "main/PlayerPose"),
    "ryoamiclights": _api(_VERSIONS, "main/MovingLight", "main/RyoamicLight"),
    "sable": _api(["1.21.1"], "main/Sable"),
    "sodium": _api(_range("1.21.1", "26.2")),
    "sodium_26_3": _api(["26.3"]),
    "sodium_26_4": _api(_range("26.4", "26.4.1")),
    "sodium_dynamic_lights": _api(_except(_VERSIONS, "1.21.4", "1.21.5"), "main/SodiumLight", "main/SodiumSource"),
    "sodium_dynamic_lights_1_21_4": _api(_range("1.21.4", "1.21.5"), "main/SodiumLight", "1.21.4/SodiumSource"),
    "spark": _api(_VERSIONS, "main/SparkSample"),
    "veil": _api(["1.21.1"], "main/VeilLights"),
    "voicechat": _api(_VERSIONS, "main/VoiceChat"),
    "wick": _api(_VERSIONS),
    "yes_steve_model": _api(["1.21.1"], "main/PlayerItems", "main/Avatars", "main/AvatarBindings"),
}

def integrations(game):
    selected = {name: api for name, api in CLIENT_APIS.items() if game in api.games}
    deps = ["//game:" + name for name in selected]
    if "sodium_dynamic_lights_1_21_4" in selected or "yes_steve_model" in selected:
        deps.append("//game:" + game + "/neoforge")
    srcs = [file for api in selected.values() for file in api.srcs]
    if game in BBS or "yes_steve_model" in selected:
        deps.append("//game:" + game + "/fabric")
    if game in BBS:
        deps.extend(["//game:" + BBS[game], "//game:bbs_legacy"])
        srcs.extend(native.glob(["src/main/java/compat/bbs/*.java", "src/" + game + "/java/compat/bbs/*.java"]))
    if game in _range("1.21.11", "26.1.2"):
        srcs.append("src/1.21.11/java/compat/BufferedLayers.java")
    return struct(deps = deps, srcs = srcs)

def _jars(name, repo):
    client = repo + "client.jar"
    api = repo + "fabric_api"
    if name.startswith("1.21."):
        client = remap(name, name + "/client", client, "official", "named")
        java_single_jar(
            name = name + "/modules",
            deps = [api],
            multi_release = False,
        )
        api = remap(name, name + "/api", ":" + name + "/modules", "intermediary", "named")
    libraries = [repo + "libraries"]
    if name in _range("26.3", "26.4.1"):
        libraries = [repo + "compile_libraries", java8_api(name + "/joml", repo + "joml")]
    return {
        name: [client, repo + "mixin"] + libraries,
        name + "/asm_tree": [repo + "asm_tree"],
        name + "/fabric": [api, repo + "fabric_libraries", "@fabric_loader//file"],
        name + "/neoforge": [repo + "neoforge.jar", repo + "fml.jar", repo + "neoforge_libraries", "@maven_artifact//:jars"],
    }

def minecraft(name):
    for library, jars in _jars(name, "@mc_" + name + "//:").items():
        java_import(
            name = library,
            jars = jars,
            neverlink = True,
        )
