<img src="docs/logo.svg" width="88" height="88" alt="glTF Renderer API logo">

# glTF Renderer API

A client-side glTF 2.0 renderer for Minecraft 1.20.1 and Forge 47, by Uncool Labs. Load animated entities, baked blocks, items, armor, particles and GUI previews from `.gltf` or `.glb` resources.

[Developer documentation](https://danialisntcool.github.io/GLTF-Renderer-API/) · [Install on CurseForge](https://www.curseforge.com/minecraft/mc-mods/gltf-renderer-api) · [Source releases](https://github.com/danialisntcool/GLTF-Renderer-API/releases) · [Report an issue](https://github.com/danialisntcool/GLTF-Renderer-API/issues)

## Quick start

Use Java 17 and add the published runtime as a ForgeGradle dependency from CurseMaven.

```gradle
repositories {
    maven {
        url = "https://cursemaven.com"
        content { includeGroup("curse.maven") }
    }
}

dependencies {
    implementation fg.deobf("curse.maven:gltf-renderer-api-1672223:9119214")
}
```

Place assets in `src/main/resources/assets/<namespace>/models/gltf/`. Resolve them with `GltfApi.model(new ResourceLocation("yourmod", "models/gltf/robot.glb"))` and call `GltfApi.render(handle, context)` from a client render callback. Declare the `gltf_renderer_api` dependency in your mod metadata when your mod requires it.

The public rendering package is `me.danialisntcool.gltfapi.api.client`. The [developer documentation](https://danialisntcool.github.io/GLTF-Renderer-API/) covers model setup, render callbacks, animation, shader compatibility and troubleshooting.

## Build and test

Use Java 17 and Gradle 8.8. Run `gradle build` for the local build and test suite. The main local build output is `build/libs/gltf_renderer_api-<version>.jar`.

Project code and documentation are licensed under the [MIT License](LICENSE.txt). See the [third-party notices](THIRD_PARTY_NOTICES.txt) for dependency and asset attribution.

<img src="docs/openai.png" width="152" height="82" alt="">

Made with help from OpenAI.
