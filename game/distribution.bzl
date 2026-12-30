"Release metadata and platform libraries"

_LIBRARIES = {
    "linux": "libmcgltf.so",
    "macos": "libmcgltf.dylib",
    "windows": "libmcgltf.dll",
}
_ARCHES = ["x86_64", "aarch64"]

def _version(ctx):
    for line in ctx.read(ctx.attr.manifest).splitlines():
        if line.startswith("version = "):
            return json.decode(line.partition("=")[2].strip())
    fail("Missing package version")

def _distribution(ctx):
    root = ctx.getenv("MCGLTF_NATIVES")
    files = {}
    if root:
        directory = ctx.path(root)
        ctx.watch_tree(directory)
        for system, library in _LIBRARIES.items():
            for arch in _ARCHES:
                platform = system + "-" + arch
                path = platform + "/" + library
                file = directory.get_child(platform).get_child(library)
                if not file.exists or file.is_dir:
                    fail("Missing native library " + path)
                ctx.symlink(file, path)
                files[platform] = "@distribution//:" + path
    ctx.file("BUILD.bazel", 'exports_files(glob(["*/*"], allow_empty = True))')
    ctx.file("release.bzl", "VERSION = " + repr(_version(ctx)))
    ctx.file("libraries.bzl", "LIBRARIES = " + repr(files))

distribution = repository_rule(
    implementation = _distribution,
    attrs = {"manifest": attr.label(mandatory = True)},
)
