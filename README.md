<img src="docs/logo.svg" width="88" height="88" alt="glTF Renderer API logo">

# glTF Renderer API

A glTF 2.0 renderer for Minecraft mods, by Uncool Labs. Load animated entities, baked blocks, items, armor, particles and GUI previews from `.gltf` or `.glb` resources.

| Minecraft | Loader | Java |
| --- | --- | --- |
| 1.20.1 | Forge 47.3.19 or newer | 17 |
| 1.21.1 | NeoForge 21.1.1 or newer | 21 |

[Developer documentation](https://danialisntcool.github.io/GLTF-Renderer-API/) · [Migrate from 1.x](https://danialisntcool.github.io/GLTF-Renderer-API/migration.html) · [GitHub releases](https://github.com/danialisntcool/GLTF-Renderer-API/releases) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/gltf-renderer-api) · [Report an issue](https://github.com/danialisntcool/GLTF-Renderer-API/issues)

## Files

- `GLTFRA-ML-V2.1.0R.jar` is the mod. The same file works on both versions. Install it in `mods/` and remove the old file.
- `GLTFRA-FORGE-1.20.1-V2.1.0R.jar` and `GLTFRA-NEOFORGE-1.21.1-V2.1.0R.jar` are for compiling mods against the library.

If a server uses the library, every player needs it. Clients with the library can also join servers without it. The two sides need the same Minecraft version and loader, but their library versions can differ.

Embeddium, Oculus, Sodium and Iris are supported. The [documentation](https://danialisntcool.github.io/GLTF-Renderer-API/#pipeline) lists the versions that were tested. The mod also contains a demo mob, its spawn egg and a block.

## Quick start for developers

Download the developer JAR for your version from the [2.1.0 release](https://github.com/danialisntcool/GLTF-Renderer-API/releases/tag/v2.1.0) into your project's `libs/` directory.

**Forge 1.20.1**

```gradle
repositories {
    flatDir { dirs "libs" }
}

dependencies {
    implementation fg.deobf("local:GLTFRA-FORGE-1.20.1:V2.1.0R")
}
```

**NeoForge 1.21.1**

```gradle
dependencies {
    implementation files("libs/GLTFRA-NEOFORGE-1.21.1-V2.1.0R.jar")
}
```

Place assets in `src/main/resources/assets/<namespace>/models/gltf/`. Resolve them with `GltfApi.model(id)`, where the ID looks like `yourmod:models/gltf/robot.glb`, and call `GltfApi.render(handle, context)` from a client render callback. Declare the `gltf_renderer_api` dependency in your mod metadata.

The public package is `me.danialisntcool.gltfapi.api.client`. The [developer documentation](https://danialisntcool.github.io/GLTF-Renderer-API/) covers setup, animation, materials, level of detail, shader packs and troubleshooting.

[Common and client code](https://danialisntcool.github.io/GLTF-Renderer-API/#sides) explains which operations are safe on a dedicated server. Keep model queries and rendering in client code.

## Project layout

- `common/` has the renderer, the API, the assets and the shared tests. Both versions compile these sources.
- `forge/` and `neoforge/` have the code that differs between the versions.
- `native_bundle/` packs the native KTX and meshoptimizer libraries.
- `universal/` builds the release JAR and has the small locators that start the right version.

## Build and test

Install JDK 17 and JDK 21. Run the included Gradle 8.8 wrapper with Java 17. On Windows use `.\gradlew.bat`.

```sh
./gradlew build
```

This compiles both versions and runs their unit tests. The release JAR is written to `build/release/`, the developer JARs to `forge/build/libs/` and `neoforge/build/libs/`.

The GPU tests open a hidden window and need OpenGL 3.2. Add `-Pgltf_compute=true` to exercise the OpenGL 4.3 path.

```sh
./gradlew :forge:gltfShaderCompileSmoke :neoforge:gltfShaderCompileSmoke
```

The packaged test starts the real game with the release JAR. It needs Python 3.12 and `minecraft-launcher-lib==8.0`, and it installs Minecraft under `build/packaged-smoke`. On Linux, run it through `xvfb-run -a` with Mesa.

```sh
python scripts/packaged-smoke.py --loader forge --jar build/release/GLTFRA-ML-V2.1.0R.jar
python scripts/packaged-smoke.py --loader neoforge --jar build/release/GLTFRA-ML-V2.1.0R.jar
```

Project code and documentation are licensed under the [MIT License](LICENSE.txt). The JAR files contain libraries under other licenses, listed in the [third-party notices](THIRD_PARTY_NOTICES.txt).

[Discord](https://discord.gg/2bfE2Ku3He) · [Release notes](docs/releases/2.1.0.md)

<sub>Made with the help of OpenAI.</sub>
