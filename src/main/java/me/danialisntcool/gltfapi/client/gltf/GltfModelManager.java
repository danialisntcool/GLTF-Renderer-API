package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

public final class GltfModelManager implements PreparableReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final GltfModelManager INSTANCE = new GltfModelManager();
    private static final int PARALLEL_TEXTURE_DECODES = 2;

    private final AtomicLong reloadGeneration = new AtomicLong();
    private volatile ReloadData current = new ReloadData(Map.of(), Map.of());
    private Set<ResourceLocation> dynamicTextures = Set.of();

    private GltfModelManager() {
    }

    public static GltfModelManager getInstance() {
        return INSTANCE;
    }

    public Optional<GltfModel> getModel(ResourceLocation location) {
        return Optional.ofNullable(findModel(location));
    }

    public GltfModel findModel(ResourceLocation location) {
        return current.models().get(location);
    }

    public Optional<String> getFailure(ResourceLocation location) {
        return Optional.ofNullable(current.failures().get(location));
    }

    public GltfModel requireModel(ResourceLocation location) {
        ReloadData snapshot = current;
        GltfModel model = snapshot.models().get(location);
        if (model == null) {
            String reason = snapshot.failures().get(location);
            String message = reason == null
                    ? "glTF model is not loaded: " + location
                    : "glTF model failed to load: " + location + " | " + reason;
            if (!message.contains(GltfRendererApi.SUPPORT_URL)) {
                message += " | Support: " + GltfRendererApi.SUPPORT_URL;
            }
            throw new IllegalStateException(message);
        }
        return model;
    }

    @Override
    public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager resources,
                                          ProfilerFiller prepareProfiler, ProfilerFiller applyProfiler,
                                          Executor workers, Executor renderThread) {
        long generation = reloadGeneration.incrementAndGet();
        return CompletableFuture.supplyAsync(() -> prepare(resources), workers)
                .thenCompose(barrier::wait)
                .thenComposeAsync(data -> new ReloadStage(data, generation, workers, renderThread).run(), renderThread);
    }

    private ReloadData prepare(ResourceManager resourceManager) {
        Map<ResourceLocation, GltfModel> loaded = new HashMap<>();
        Map<ResourceLocation, String> failed = new HashMap<>();
        Set<ResourceLocation> resources = resourceManager.listResources("models/gltf", location -> {
            String path = location.getPath().toLowerCase(Locale.ROOT);
            return path.endsWith(".gltf") || path.endsWith(".glb");
        }).keySet();
        LOGGER.info("Discovered {} glTF model resources", resources.size());
        resources.forEach(location -> {
            try {
                loaded.put(location, GltfLoader.load(resourceManager, location));
            } catch (GltfLoadException exception) {
                failed.put(location, exception.getMessage());
                LOGGER.error("Could not load glTF model {}. Support: {}",
                        location, GltfRendererApi.SUPPORT_URL, exception);
            }
        });
        return new ReloadData(Map.copyOf(loaded), Map.copyOf(failed));
    }

    private void publish(Map<ResourceLocation, GltfModel> models, Map<ResourceLocation, String> failures,
                         Map<ResourceLocation, GltfUploadedTexture> textures) {
        TextureManager textureManager = Minecraft.getInstance().getTextureManager();
        ReloadData previous = current;
        ReloadData next = new ReloadData(Map.copyOf(models), Map.copyOf(failures));
        Set<ResourceLocation> previousTextures = dynamicTextures;
        Set<ResourceLocation> nextTextures = Set.copyOf(textures.keySet());
        GltfRenderer.clearStateCaches();
        textureManager.register(GltfEnvironmentTexture.LOCATION, new GltfEnvironmentTexture());
        textures.forEach(textureManager::register);
        dynamicTextures = nextTextures;
        current = next;
        for (ResourceLocation texture : previousTextures) {
            if (!nextTextures.contains(texture)) {
                textureManager.release(texture);
            }
        }
        previous.models().values().forEach(GltfModel::close);
        LOGGER.info("Loaded {} glTF models; {} failed", models.size(), failures.size());
        if (!failures.isEmpty()) {
            LOGGER.warn("Some glTF models failed to load. Support: {}", GltfRendererApi.SUPPORT_URL);
        }
    }

    private final class ReloadStage {
        private final ReloadData data;
        private final long generation;
        private final Executor workers;
        private final Executor renderThread;
        private final GltfTextureDecoder.Limits limits = GltfTextureDecoder.Limits.currentGpu();
        private final Map<ResourceLocation, GltfModel> models = new HashMap<>();
        private final Map<ResourceLocation, GltfUploadedTexture> textures = new HashMap<>();
        private final Map<ResourceLocation, String> failures;

        ReloadStage(ReloadData data, long generation, Executor workers, Executor renderThread) {
            this.data = data;
            this.generation = generation;
            this.workers = workers;
            this.renderThread = renderThread;
            failures = new HashMap<>(data.failures());
        }

        CompletableFuture<Void> run() {
            // Each lane consumes one decoded image before scheduling its next decode.
            var lanes = new ArrayList<CompletableFuture<Void>>(PARALLEL_TEXTURE_DECODES);
            for (int index = 0; index < PARALLEL_TEXTURE_DECODES; index++) {
                lanes.add(CompletableFuture.completedFuture(null));
            }
            int nextModel = 0;
            for (GltfModel model : data.models().values()) {
                int lane = nextModel++ % lanes.size();
                lanes.set(lane, lanes.get(lane).thenComposeAsync(ignored -> stageModel(model), renderThread));
            }
            return CompletableFuture.allOf(lanes.toArray(CompletableFuture<?>[]::new))
                    .whenCompleteAsync((ignored, failure) -> {
                        if (failure == null && generation == reloadGeneration.get()) {
                            publish(models, failures, textures);
                        } else {
                            textures.values().forEach(GltfUploadedTexture::close);
                            models.values().forEach(GltfModel::close);
                        }
                    }, renderThread);
        }

        private CompletableFuture<Void> stageModel(GltfModel model) {
            if (generation != reloadGeneration.get()) {
                model.discardEmbeddedTextureData();
                return CompletableFuture.completedFuture(null);
            }
            Map<ResourceLocation, GltfUploadedTexture> staged = new HashMap<>();
            CompletableFuture<Void> ready = CompletableFuture.completedFuture(null);
            for (var texture : model.embeddedTextures().entrySet()) {
                ready = ready.thenCompose(ignored -> stageTexture(texture.getKey(), texture.getValue())
                        .exceptionallyCompose(failure -> CompletableFuture.failedFuture(
                                new IOException("Could not load texture " + texture.getKey()
                                        + ": " + cause(failure).getMessage(), cause(failure)))))
                        .thenAccept(uploaded -> staged.put(texture.getKey(), uploaded));
            }
            return ready.thenRunAsync(model::upload, renderThread).handleAsync((ignored, failure) -> {
                model.discardEmbeddedTextureData();
                if (failure == null) {
                    models.put(model.location(), model);
                    textures.putAll(staged);
                } else {
                    staged.values().forEach(GltfUploadedTexture::close);
                    model.close();
                    Throwable reason = cause(failure);
                    String message = reason.getMessage();
                    failures.put(model.location(), message != null ? message : reason.getClass().getSimpleName());
                    LOGGER.error("Could not prepare glTF model {}. Support: {}", model.location(),
                            GltfRendererApi.SUPPORT_URL, reason);
                }
                return null;
            }, renderThread);
        }

        private CompletableFuture<GltfUploadedTexture> stageTexture(ResourceLocation location,
                                                                     GltfEmbeddedTexture embedded) {
            var primary = stageTexture(embedded.primary(), embedded.sampler());
            if (embedded.fallback() == null) {
                return primary;
            }
            return primary.exceptionallyCompose(failure -> {
                LOGGER.warn("KTX2 texture {} failed; using its glTF fallback source. Support: {}",
                        location, GltfRendererApi.SUPPORT_URL, cause(failure));
                return stageTexture(embedded.fallback(), embedded.sampler());
            });
        }

        private CompletableFuture<GltfUploadedTexture> stageTexture(GltfImageData source, GltfSampler sampler) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return GltfTextureDecoder.decode(source, limits);
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            }, workers).thenCompose(decoded -> {
                try {
                    return CompletableFuture.supplyAsync(() -> {
                        try (decoded) {
                            return GltfTextureDecoder.upload(decoded, sampler);
                        } catch (IOException failure) {
                            throw new CompletionException(failure);
                        }
                    }, renderThread);
                } catch (RuntimeException failure) {
                    decoded.close();
                    throw failure;
                }
            });
        }
    }

    private static Throwable cause(Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
    }

    private record ReloadData(Map<ResourceLocation, GltfModel> models, Map<ResourceLocation, String> failures) {
    }
}
