"""Start the packaged mod in an isolated Forge or NeoForge client and check that it loads test models."""
import argparse
import base64
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
import time
import zipfile
import zlib


# A 4x4 checkerboard authored for this test, encoded as Basis ETC1S using libktx.
BASIS_TEXTURE = base64.b64decode(
    "q0tUWCAyMLsNChoKAAAAAAEAAAAEAAAABAAAAAAAAAAAAAAAAQAAAAEAAAABAAAAaAAAACwAAACUAAAAQAAAANgAAAAAAAAA"
    "gwAAAAAAAABbAQAAAAAAAAEAAAAAAAAAAAAAAAAAAAAsAAAAAAAAAAIAKACjAQIAAwMAAAAAAAAAAAAAAAA/AAAAAAAAAAAA"
    "/////zwAAABLVFh3cml0ZXIAVW5pZGVudGlmaWVkIGFwcCAvIGxpYmt0eCB2NC4xLjAtcmMzLTIzLWc5ZTlkMjZmOAAAAAAA"
    "AQABACsAAAAFAAAAKwAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAHABAAAAAAAAOIDmBIAAAAAAIK6C0wEABMAAAAAAAAI"
    "AmAGAAAAAAAACTjsvuu+AwDBRAAAAAAAAPJfLQCYAAAAAAAAQAgAEwACAAAAAIgBwAQAAAAAAAACCAAA"
)
MESHOPT_POSITIONS = base64.b64decode(
    "oAAAATAAAAD/ATAAAAB9AAABPAAAAP//ATwAAAB+fQAAAQwAAAD/AQwAAAB+"
    "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAIA/AAAAAAAAAAA="
)
# Minecraft version, loader version, Java version
LOADERS = {"forge": ("1.20.1", "47.4.23", 17), "neoforge": ("1.21.1", "21.1.268", 21)}
NAMESPACE = "gltf_smoke"
PACK_NAME = "gltf-smoke"
LOGGER = "GltfModelManager/"
OVERSIZED_MODELS = {"oversized_ktx.gltf", "oversized_png.gltf"}


def write_json(path, data):
    path.write_text(json.dumps(data), encoding="utf-8")


def data_buffer(data):
    return {"uri": "data:application/octet-stream;base64," + base64.b64encode(data).decode("ascii"),
            "byteLength": len(data)}


def textured_triangle(textures, images, required=False):
    data = struct.pack("<15f", 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 1)
    model = {
        "asset": {"version": "2.0"},
        "buffers": [data_buffer(data)],
        "bufferViews": [{"buffer": 0, "byteLength": 36}, {"buffer": 0, "byteOffset": 36, "byteLength": 24}],
        "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3", "min": [0, 0, 0], "max": [1, 1, 0]},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC2"},
        ],
        "materials": [{"pbrMetallicRoughness": {"baseColorTexture": {"index": 0}}}],
        "images": images,
        "textures": textures,
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0, "TEXCOORD_0": 1}, "material": 0}]}],
        "nodes": [{"mesh": 0}],
        "scenes": [{"nodes": [0]}],
        "scene": 0,
    }
    if "extensions" in textures[0]:
        model["extensionsUsed"] = ["KHR_texture_basisu"]
        if required:
            model["extensionsRequired"] = model["extensionsUsed"]
    return model


def png(width, height, rgba_scanlines):
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    return (bytes.fromhex("89504e470d0a1a0a") +
            chunk(b"IHDR", struct.pack(">II5B", width, height, 8, 6, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(rgba_scanlines)) + chunk(b"IEND", b""))


def write_pack(game):
    pack = game / "resourcepacks" / PACK_NAME
    models = pack / "assets" / NAMESPACE / "models/gltf"
    models.mkdir(parents=True)
    write_json(pack / "pack.mcmeta", {"pack": {"pack_format": 15, "supported_formats": [15, 34], "description": "glTF packaging test"}})

    basis = {"extensions": {"KHR_texture_basisu": {"source": 0}}}
    for name, image in (("basis", BASIS_TEXTURE), ("oversized_ktx", BASIS_TEXTURE)):
        if name == "oversized_ktx":
            image = bytearray(image)
            struct.pack_into("<II", image, 20, 12000, 12000)
        (models / f"{name}.ktx2").write_bytes(image)
        write_json(models / f"{name}.gltf", textured_triangle(
            [basis], [{"uri": f"{name}.ktx2", "mimeType": "image/ktx2"}], required=True))

    rgba = bytes((0, 255, 80, 220, 255))
    (models / "fallback.png").write_bytes(png(1, 1, rgba))
    (models / "broken.ktx2").write_bytes(b"Invalid KTX2 test data")
    write_json(models / "fallback.gltf", textured_triangle(
        [dict(basis, source=1)], [{"uri": "broken.ktx2", "mimeType": "image/ktx2"}, {"uri": "fallback.png"}]))

    variant = textured_triangle([{"source": 0}], [{"uri": "fallback.png"}])
    extension = "KHR_materials_variants"
    variant["extensionsUsed"] = [extension]
    variant["extensionsRequired"] = [extension]
    variant["extensions"] = {extension: {"variants": [{"name": "Paint"}]}}
    variant["materials"].insert(0, {"name": "Base"})
    variant["meshes"][0]["primitives"][0]["extensions"] = {
        extension: {"mappings": [{"material": 1, "variants": [0]}]}}
    write_json(models / "variants.gltf", variant)

    row = bytes([0]) + bytes([56, 110, 255, 255, 75, 210, 20, 255]) * 512
    (models / "shared.png").write_bytes(png(1024, 1024, row * 1024))
    for name in ("shared_a", "shared_b"):
        write_json(models / f"{name}.gltf", textured_triangle([{"source": 0}], [{"uri": "shared.png"}]))

    (models / "oversized.png").write_bytes(png(12000, 12000, rgba))
    write_json(models / "oversized_png.gltf", textured_triangle([{"source": 0}], [{"uri": "oversized.png"}]))

    write_json(models / "meshopt.gltf", {
        "asset": {"version": "2.0"},
        "extensionsUsed": ["EXT_meshopt_compression"],
        "extensionsRequired": ["EXT_meshopt_compression"],
        "buffers": [data_buffer(MESHOPT_POSITIONS), {"byteLength": 36}],
        "bufferViews": [{"buffer": 1, "byteLength": 36, "byteStride": 12, "extensions": {
            "EXT_meshopt_compression": {"buffer": 0, "byteLength": len(MESHOPT_POSITIONS),
                                        "byteStride": 12, "count": 3, "mode": "ATTRIBUTES"}}}],
        "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3",
                       "min": [0, 0, 0], "max": [1, 1, 1]}],
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0}}]}],
        "nodes": [{"mesh": 0}],
    })
    (game / "options.txt").write_text(f'resourcePacks:["vanilla","mod_resources","file/{PACK_NAME}"]\n',
                                     encoding="utf-8")


def check_log(log):
    entries = [line for line in log.splitlines() if LOGGER in line]
    result = next((re.search(r"Loaded (\d+) glTF models; (\d+) failed", line)
                   for line in reversed(entries) if " glTF models; " in line), None)
    if result is None:
        return False
    discovered = next((re.search(r"Discovered (\d+) glTF model resources", line)
                       for line in reversed(entries) if " glTF model resources" in line), None)
    failed = set(re.findall(r"Could not prepare glTF model " + NAMESPACE + r":models/gltf/([a-z_]+\.gltf)\.", log))
    fallback = any(f"{NAMESPACE}/models/gltf/fallback.gltf/" in line and "using its glTF fallback" in line
                   for line in entries)
    guards = set(re.findall(r"Drawing " + NAMESPACE + r":models/gltf/(oversized_[a-z]+\.gltf) without texture \S+: "
                            r"(?:glTF texture exceeds the decoded image size limit|Invalid glTF texture dimensions)", log))
    storage = next((re.search(r"glTF textures: (\d+) model references, (\d+) unique, (\d+) bytes", line)
                    for line in reversed(entries) if "glTF textures: " in line), None)
    if storage is None or int(storage[1]) <= int(storage[2]):
        raise RuntimeError("The two models using shared.png did not share a texture")
    print(storage[0])
    loaded, failures = map(int, result.groups())
    if (discovered is None or loaded < 4 or loaded + failures != int(discovered[1]) or
            failed or failures or not fallback or guards != OVERSIZED_MODELS):
        raise RuntimeError(f"Expected both texture guards and fallback, found {loaded} loaded, "
                           f"{failures} failed, fixture failures {sorted(failed)}, "
                           f"{len(guards)} texture guards and fallback={fallback}")
    print(f"The game loaded {loaded} models and replaced both oversized textures.")
    return True


def run_game(command, game, timeout):
    # The full classpath can exceed the Windows process command-line limit.
    file = game / "java.args"

    def quote(arg):
        return '"' + arg.replace("\\", "\\\\").replace('"', '\\"') + '"'

    file.write_text("\n".join(quote(arg) for arg in command[1:]) + "\n", encoding="utf-8")
    console = game / "console.log"
    latest = game / "logs/latest.log"
    with console.open("wb") as output:
        process = subprocess.Popen([command[0], f"@{file}"], cwd=game, stdout=output, stderr=subprocess.STDOUT)
        deadline = time.monotonic() + timeout
        try:
            while time.monotonic() < deadline:
                if latest.is_file() and check_log(latest.read_text(encoding="utf-8", errors="replace")):
                    return
                exit_code = process.poll()
                if exit_code is not None:
                    raise RuntimeError(f"The game exited before model loading finished (exit {exit_code})")
                time.sleep(0.5)
            raise TimeoutError("Time limit reached waiting for the game to load the fixture pack")
        except (RuntimeError, TimeoutError):
            for log in (latest, console, *game.glob("hs_err_pid*.log")):
                if not log.is_file():
                    continue
                lines = log.read_text(encoding="utf-8", errors="replace").splitlines()
                excerpt = lines[:35] if log.name.startswith("hs_err_pid") else lines[-100:]
                print(log.name, "\n".join(excerpt), sep="\n")
            raise
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", required=True, type=Path, help="Release JAR, or the full JAR of one loader")
    parser.add_argument("--loader", choices=LOADERS, default="forge")
    parser.add_argument("--runtime", type=Path, default=Path("build/packaged-smoke/runtime"),
                        help="Directory for the isolated Minecraft installation")
    parser.add_argument("--loader-version", help="Defaults to the version this mod is built against")
    parser.add_argument("--java", default=os.environ.get("JAVA_HOME"))
    parser.add_argument("--installed", action="store_true", help="Reuse the installation in --runtime")
    parser.add_argument("--timeout", type=int, default=240)
    parser.add_argument("--beside", type=Path, action="append", default=[], help="Another JAR for the mods folder")
    args = parser.parse_args()
    minecraft, default_version, java_version = LOADERS[args.loader]
    loader_version = args.loader_version or default_version
    with zipfile.ZipFile(args.jar) as jar:
        if not any(name.endswith("META-INF/jarjar/metadata.json") for name in jar.namelist()):
            parser.error("--jar must contain the bundled libraries")
    java = shutil.which("java")
    if args.java:
        java_path = Path(args.java)
        java = str(java_path / "bin" / ("java.exe" if os.name == "nt" else "java")) if java_path.is_dir() else args.java
    if not java:
        parser.error(f"Java {java_version} is required")

    from minecraft_launcher_lib.command import get_minecraft_command
    from minecraft_launcher_lib.mod_loader import get_mod_loader

    runtime = args.runtime.resolve()
    runtime.mkdir(parents=True, exist_ok=True)
    loader = get_mod_loader(args.loader)
    if args.installed:
        version = loader.get_installed_version(minecraft, loader_version)
    else:
        version = loader.install(minecraft, runtime, loader_version=loader_version, java=java)
    game = Path(tempfile.mkdtemp(prefix="client-", dir=runtime.parent))
    (game / "mods").mkdir()
    for mod in (args.jar, *args.beside):
        shutil.copyfile(mod, game / "mods" / mod.name)
    write_pack(game)
    options = {
        "username": "GltfSmoke", "uuid": "00000000-0000-0000-0000-000000000001", "token": "0",
        "gameDirectory": str(game), "executablePath": java,
        "jvmArguments": ["-Xmx2G"], "customResolution": True, "resolutionWidth": "320", "resolutionHeight": "240",
    }
    print(f"Log: {game / 'console.log'}", flush=True)
    run_game(get_minecraft_command(version, runtime, options), game, args.timeout)


if __name__ == "__main__":
    main()
