"Native resources"

load("@distribution//:libraries.bzl", "LIBRARIES")
load("@rules_pkg//pkg:mappings.bzl", "pkg_files")
load("@rules_pkg//pkg:zip.bzl", "pkg_zip")

def _local():
    prefixes = {}
    for system in ["linux", "macos", "windows"]:
        for arch in ["aarch64", "x86_64"]:
            platform = system + "-" + arch
            native.config_setting(
                name = platform,
                constraint_values = ["@platforms//os:" + system, "@platforms//cpu:" + arch],
            )
            prefixes[":" + platform] = "META-INF/natives/" + platform
    pkg_files(
        name = "local",
        srcs = ["//common/src/main/rust:mcgltf"],
        prefix = select(prefixes),
    )
    return [":local"]

def _bundled():
    for platform, library in LIBRARIES.items():
        pkg_files(
            name = platform,
            srcs = [library],
            prefix = "META-INF/natives/" + platform,
        )
    return [":" + platform for platform in LIBRARIES]

def natives(name):
    files = _bundled() if LIBRARIES else _local()
    pkg_zip(
        name = name,
        srcs = files,
        out = name + ".jar",
        package_dir = "",
    )
