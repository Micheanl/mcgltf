import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from string import Template
from urllib.request import urlopen
from zipfile import ZipFile, is_zipfile

HOME = Path(
    os.environ.get("MCGLTF_HOME", Path.home() / ".local/share/mcgltf")
).resolve()
LIBRARIES = HOME / "libraries"
ASSETS = HOME / "assets"
SYSTEM = {"Darwin": "osx", "Windows": "windows"}.get(platform.system(), "linux")


def fetch(url: str, target: Path, digest: str) -> Path:
    algorithm = "sha256" if len(digest) == 64 else "sha1"
    if target.is_file():
        with target.open("rb") as cached:
            if hashlib.file_digest(cached, algorithm).hexdigest() == digest:
                return target
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as staging:
        partial = Path(staging) / target.name
        for attempt in range(3):
            try:
                with (
                    urlopen(url, timeout=45) as response,
                    partial.open("w+b") as output,
                ):
                    shutil.copyfileobj(response, output)
                    output.seek(0)
                    if hashlib.file_digest(output, algorithm).hexdigest() != digest:
                        raise OSError(f"Checksum mismatch for {url}")
                break
            except OSError:
                if attempt == 2:
                    raise
                time.sleep(1 << attempt)
        partial.replace(target)
    return target


def assets(index):
    file = fetch(
        index["url"], ASSETS / "indexes" / (index["id"] + ".json"), index["sha1"]
    )
    objects = json.loads(file.read_bytes())["objects"]

    def download(digest):
        path = digest[:2] + "/" + digest
        fetch(
            "https://resources.download.minecraft.net/" + path,
            ASSETS / "objects" / path,
            digest,
        )

    with ThreadPoolExecutor(12) as pool:
        list(pool.map(download, {obj["hash"] for obj in objects.values()}))


def neoforge(java: Path, version: str, checksum: str) -> dict:
    filename = f"neoforge-{version}-installer.jar"
    installer = fetch(
        f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{version}/{filename}",
        HOME / "installers" / filename,
        checksum,
    )
    with ZipFile(installer) as archive:
        profile = json.loads(archive.read("version.json"))
        data = json.loads(archive.read("install_profile.json"))["data"]
    group, module, revision, *classifier = (
        data["PATCHED"]["client"].strip("[]").split(":")
    )
    jar = "-".join([module, revision, *classifier]) + ".jar"
    patched = LIBRARIES / group.replace(".", "/") / module / revision / jar
    marker = patched.with_suffix(".installed")
    if not marker.exists() or marker.read_text() != checksum or not is_zipfile(patched):
        profiles = HOME / "launcher_profiles.json"
        if not profiles.exists():
            profiles.write_text('{"profiles":{}}')
        subprocess.run(
            [
                java,
                "-Djava.awt.headless=true",
                "-jar",
                installer,
                "--install-client",
                HOME,
            ],
            cwd=HOME,
            check=True,
        )
        if not is_zipfile(patched):
            raise OSError(f"NeoForge did not produce {patched}")
        marker.write_text(checksum)
    return profile


def supported(entry):
    allowed = "rules" not in entry
    for rule in entry.get("rules", []):
        system = rule.get("os", {})
        if (
            system.get("name", SYSTEM) == SYSTEM
            and system.get("arch", platform.machine()) == platform.machine()
        ):
            allowed = rule["action"] == "allow" and "features" not in rule
    return allowed


def key(entry):
    group, artifact, _, *classifier = entry["name"].split("@")[0].split(":")
    return group, artifact, *classifier


def arguments(items, values):
    for item in items:
        if isinstance(item, dict):
            if not supported(item):
                continue
            item = item["value"]
        for arg in item if isinstance(item, list) else [item]:
            yield Template(arg).substitute(values)


def executable(name: str) -> str:
    path = shutil.which(name)
    if not path:
        sys.exit(f"{name} is not on PATH")
    return path


def prepare(args, manifest, directory):
    game = manifest["id"]
    pins = json.loads(args.pins.read_bytes())
    repo = args.manifest.parent
    mods = directory / "mods"
    mods.mkdir(parents=True, exist_ok=True)
    base = HOME / "versions" / game
    base.mkdir(parents=True, exist_ok=True)
    source = (repo / "client.jar").resolve().as_uri()
    client = fetch(source, base / (game + ".jar"), pins[game]["client"])
    shutil.copyfile(args.manifest, client.with_suffix(".json"))
    shutil.copyfile(args.mod, mods / "mcgltf.jar")
    print(f"Preparing {game} ({args.loader}) in {directory}", flush=True)
    assets(manifest["assetIndex"])

    libraries = {}
    for entry in manifest["libraries"]:
        if not supported(entry) or entry["name"].startswith("org.ow2.asm:asm:"):
            continue
        artifact = entry["downloads"]["artifact"]
        path = LIBRARIES / artifact["path"]
        cached = repo / "lib" / path.name
        url = cached.resolve().as_uri() if cached.is_file() else artifact["url"]
        libraries[key(entry)] = fetch(url, path, artifact["sha1"])

    profile: dict
    if args.loader == "neoforge":
        profile = neoforge(args.java, args.version, pins[game]["installer"])
        for entry in profile["libraries"]:
            artifact = entry["downloads"]["artifact"]
            libraries[key(entry)] = fetch(
                artifact["url"], LIBRARIES / artifact["path"], artifact["sha1"]
            )
        client = fetch(
            source, client.with_name(profile["id"] + ".jar"), pins[game]["client"]
        )
    else:
        profile = {
            "id": game,
            "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
            "arguments": {},
        }
        shutil.copyfile(repo / "fabric_api.jar", mods / "fabric-api.jar")
        libraries["loader"] = args.fabric_loader.resolve()
        if "client_mappings" in manifest["downloads"]:
            libraries["intermediary"] = (repo / "intermediary.jar").resolve()
        for path in pins["fabric"]:
            libraries[path] = (repo / "fabric" / Path(path).name).resolve()

    return profile, os.pathsep.join(map(str, [*libraries.values(), client]))


def launch_command(args, manifest, directory, extra):
    if args.perf and SYSTEM != "linux":
        sys.exit("perf recording requires Linux")
    if args.tracy and not any(
        lib["name"].startswith("com.mojang:jtracy:") for lib in manifest["libraries"]
    ):
        sys.exit("This Minecraft release does not include Tracy")
    profile, classpath = prepare(args, manifest, directory)
    values = {
        "classpath": classpath,
        "classpath_separator": os.pathsep,
        "library_directory": LIBRARIES,
        "launcher_name": "MCglTF",
        "launcher_version": "1",
        "natives_directory": directory / "natives",
        "version_name": profile["id"],
        "game_directory": directory,
        "assets_root": ASSETS,
        "assets_index_name": manifest["assetIndex"]["id"],
        "auth_player_name": "Developer",
        "auth_uuid": uuid.uuid3(uuid.NAMESPACE_DNS, "mcgltf.local"),
        "auth_access_token": "0",
        "auth_xuid": "0",
        "clientid": "0",
        "user_type": "msa",
        "version_type": "development",
    }
    capture = directory / time.strftime("%Y%m%d-%H%M%S")
    jvm = ["-Xmx2G"]
    if args.debug:
        jvm.append(
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:5005"
        )
    if args.jfr:
        jvm.append(f"-XX:StartFlightRecording=settings=profile,filename={capture}.jfr")
    if args.perf:
        jvm.append("-XX:+PreserveFramePointer")
    program = ["--tracy", "--tracyNoImages"] if args.tracy else []
    for options in [manifest["arguments"], profile["arguments"]]:
        jvm.extend(arguments(options.get("jvm", []), values))
        program.extend(arguments(options.get("game", []), values))
    game = manifest["id"]
    if game.startswith("26.") or int(game.split(".")[-1]) >= 9:
        program.append("--offlineDeveloperMode")
    command = [str(args.java), *jvm, profile["mainClass"], *program, *extra]
    if args.perf:
        command = [
            executable("perf"),
            "record",
            "--call-graph",
            "dwarf",
            "--output",
            f"{capture}.perf.data",
            "--",
            *command,
        ]
    if args.renderdoc:
        command = [
            executable("renderdoccmd"),
            "capture",
            "-w",
            "-c",
            str(capture),
            *command,
        ]
    return command


def main():
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("java", type=Path)
    parser.add_argument("loader", choices=("fabric", "neoforge"))
    parser.add_argument("version")
    parser.add_argument("manifest", type=Path)
    parser.add_argument("mod", type=Path)
    parser.add_argument("pins", type=Path)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--prepare", action="store_true")
    action.add_argument("--perf", action="store_true")
    action.add_argument("--renderdoc", action="store_true")
    action.add_argument("--open-renderdoc", action="store_true")
    parser.add_argument("--debug", action="store_true")
    parser.add_argument("--jfr", action="store_true")
    parser.add_argument("--tracy", action="store_true")
    parser.add_argument("--fabric-loader", type=Path)
    args, extra = parser.parse_known_args()
    args.java = args.java.resolve()
    manifest = json.loads(args.manifest.read_bytes())
    directory = HOME / "runs" / args.loader / manifest["id"]
    if args.open_renderdoc:
        viewer = executable("qrenderdoc")
        recent = max(
            directory.glob("*.rdc"), key=lambda f: f.stat().st_mtime, default=None
        )
        os.execv(viewer, [viewer, str(recent)] if recent else [viewer])
    command = launch_command(args, manifest, directory, extra)
    if not args.prepare:
        os.chdir(directory)
        os.execv(command[0], command)


if __name__ == "__main__":
    main()
