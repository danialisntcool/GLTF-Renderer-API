package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.api.client.GltfReloadResult;
import me.danialisntcool.gltfapi.api.client.GltfTextureStats;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport;
import me.danialisntcool.gltfapi.client.gltf.GltfTextureStreaming.Prepared;
import net.minecraft.Util;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

public final class GltfModelManager implements PreparableReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final GltfModelManager INSTANCE = new GltfModelManager();
    private static final int PARALLEL_TEXTURE_DECODES = 2;
    private static final int MODEL_LANES = 4;
    private static final GltfSampler BLOCKY = new GltfSampler(9728, 9728, 10497, 10497);

    private record ModelReload(ResourceManager resources, Executor workers, Executor renderThread,
                               CompletableFuture<GltfReloadResult> result) {
    }

    private final AtomicLong reloadGeneration = new AtomicLong();
    private final AtomicLong settledGeneration = new AtomicLong();
    private final Map<ResourceLocation, ModelReload> waitingModels = new LinkedHashMap<>();
    private ResourceLocation reloadingModel;
    private int version;
    private volatile ReloadData current = new ReloadData(Map.of(), Map.of());
    private volatile Map<ResourceLocation, String> uploadFailures = Map.of();
    private volatile GltfTextureDecoder.Limits textureLimits = new GltfTextureDecoder.Limits(16384, org.lwjgl.util.ktx.KTX.KTX_TTF_RGBA32);
    private Set<ResourceLocation> dynamicTextures = Set.of();
    private GltfTextureStreaming streaming;
    private volatile GltfTextureStats textureStats = GltfTextureStats.EMPTY;

    public GltfTextureStats textureStats() {
        return textureStats;
    }

    GltfTextureStreaming streaming() {
        return streaming != null && streaming.hasStreams() ? streaming : null;
    }

    public void beginTextureFrame() {
        if (streaming() == null) return;
        streaming.beginFrame(System.nanoTime());
        textureStats = streaming.stats();
    }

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
        return CompletableFuture.supplyAsync(() -> prepare(resources, workers), workers)
                .thenCompose(prepared -> prepared)
                .thenCompose(barrier::wait)
                .thenComposeAsync(data -> new ReloadStage(data, generation, workers, renderThread).run(), renderThread)
                .whenComplete((ignored, failure) -> settledGeneration.accumulateAndGet(generation, Math::max));
    }

    public CompletableFuture<GltfReloadResult> reloadModel(ResourceLocation location) {
        Minecraft minecraft = Minecraft.getInstance();
        return reloadModel(location, minecraft.getResourceManager(), Util.backgroundExecutor(), minecraft);
    }

    CompletableFuture<GltfReloadResult> reloadModel(ResourceLocation location, ResourceManager resources,
                                                    Executor workers, Executor renderThread) {
        var result = new CompletableFuture<GltfReloadResult>();
        renderThread.execute(() -> {
            // A request that has not started yet will read the newest files anyway.
            ModelReload waiting = waitingModels.computeIfAbsent(location,
                    ignored -> new ModelReload(resources, workers, renderThread, new CompletableFuture<>()));
            waiting.result().thenAccept(result::complete);
            startModelReload();
        });
        return result;
    }

    public CompletableFuture<GltfValidationReport> validate(ResourceLocation location) {
        ResourceManager resources = Minecraft.getInstance().getResourceManager();
        String failure = uploadFailures.get(location);
        var limits = textureLimits;
        return CompletableFuture.supplyAsync(() -> GltfValidator.validate(resources, location, failure, limits), Util.backgroundExecutor());
    }

    public boolean isLoading() {
        return settledGeneration.get() != reloadGeneration.get();
    }

    public boolean isReloading(ResourceLocation location) {
        return location.equals(reloadingModel) || waitingModels.containsKey(location);
    }

    // Changes whenever the set of loaded models changes.
    public int version() {
        return version;
    }

    Map<ResourceLocation, GltfModel> models() {
        return current.models();
    }

    Map<ResourceLocation, String> failures() {
        return current.failures();
    }

    GltfInspection.TextureUse textureUse(ResourceLocation id) {
        return streaming == null ? null : streaming.use(id);
    }

    private void startModelReload() {
        if (reloadingModel != null || waitingModels.isEmpty()) return;
        ResourceLocation location = waitingModels.keySet().iterator().next();
        ModelReload request = waitingModels.remove(location);
        reloadingModel = location;
        CompletableFuture<GltfReloadResult> work;
        try {
            work = prepareModel(location, request);
        } catch (RuntimeException failure) {
            work = CompletableFuture.failedFuture(failure);
        }
        work.handleAsync((result, failure) -> {
            reloadingModel = null;
            version++;
            request.result().complete(failure == null ? result
                    : failed(location, cause(failure), request.resources().getResource(location).isPresent()));
            startModelReload();
            return null;
        }, request.renderThread());
    }

    private CompletableFuture<GltfReloadResult> prepareModel(ResourceLocation location, ModelReload request) {
        if (streaming == null || isLoading()) {
            return CompletableFuture.completedFuture(new GltfReloadResult(location, false,
                    "A resource reload is running. Try again when it finishes."));
        }
        long generation = reloadGeneration.get();
        Set<ResourceLocation> occupied = new HashSet<>();
        current.models().forEach((id, model) -> {
            if (!id.equals(location)) occupied.addAll(model.textures());
        });
        var catalog = new GltfTextureCatalog(streaming.sources(), occupied);
        return CompletableFuture.supplyAsync(() -> GltfLoader.load(request.resources(), location, catalog), request.workers())
                .thenComposeAsync(model -> {
                    var stage = new ReloadStage(model, generation, catalog.reused(), request.workers(), request.renderThread());
                    return stage.stageModel(model).thenApplyAsync(ignored -> stage.finishModel(model), request.renderThread());
                }, request.renderThread());
    }

    private static GltfReloadResult superseded(ResourceLocation location) {
        return new GltfReloadResult(location, false, "A full resource reload replaced this request.");
    }

    private GltfReloadResult failed(ResourceLocation location, Throwable reason, boolean exists) {
        String message = reason.getMessage() == null ? reason.getClass().getSimpleName() : reason.getMessage();
        if (exists && !current.models().containsKey(location)) {
            var failures = new HashMap<>(current.failures());
            failures.put(location, message);
            current = new ReloadData(current.models(), Map.copyOf(failures));
        }
        LOGGER.warn("Could not reload glTF model {}: {}", location, message);
        return new GltfReloadResult(location, false, GltfLoadException.reason(message));
    }

    private void replace(GltfModel model, Map<ResourceLocation, Prepared> textures) {
        TextureManager textureManager = Minecraft.getInstance().getTextureManager();
        GltfModel previous = current.models().get(model.location());
        GltfRenderer.clearStateCaches();
        Set<ResourceLocation> owned = new HashSet<>(dynamicTextures);
        textures.forEach((id, prepared) -> {
            streaming.unregister(id);
            textureManager.register(id, prepared.texture());
            streaming.register(id, prepared);
            owned.add(id);
        });
        var models = new HashMap<>(current.models());
        models.put(model.location(), model);
        var failures = new HashMap<>(current.failures());
        failures.remove(model.location());
        if (previous != null) {
            for (ResourceLocation id : previous.textures()) {
                if (models.values().stream().anyMatch(user -> user.usesTexture(id))) continue;
                streaming.unregister(id);
                textureManager.release(id);
                owned.remove(id);
            }
        }
        dynamicTextures = Set.copyOf(owned);
        current = new ReloadData(Map.copyOf(models), Map.copyOf(failures));
        recordUpload(model.location(), null);
        streaming.references(models.values().stream().mapToInt(user -> user.textures().size()).sum());
        textureStats = streaming.stats();
        if (previous != null) previous.close();
        prepareShaders(java.util.List.of(model));
        LOGGER.info("Reloaded glTF model {}", model.location());
    }

    private static void prepareShaders(java.util.Collection<GltfModel> models) {
        boolean surface = false, layered = false;
        for (GltfModel model : models) for (GltfPrimitive primitive : model.primitives()) {
            surface |= primitive.extended() && !primitive.layered();
            layered |= primitive.layered();
        }
        me.danialisntcool.gltfapi.client.render.GltfShaders.prepare(surface, layered, GltfFrame.fades(),
                me.danialisntcool.gltfapi.client.GltfClientConfig.IMPOSTORS.get());
    }

    private void recordUpload(ResourceLocation location, String failure) {
        if (failure == null && !uploadFailures.containsKey(location)) return;
        var next = new HashMap<>(uploadFailures);
        if (failure == null) next.remove(location); else next.put(location, failure);
        uploadFailures = Map.copyOf(next);
    }

    private static CompletableFuture<ReloadData> prepare(ResourceManager resourceManager, Executor workers) {
        Map<ResourceLocation, GltfModel> loaded = new ConcurrentHashMap<>();
        Map<ResourceLocation, String> failed = new ConcurrentHashMap<>();
        var waiting = new ConcurrentLinkedQueue<>(resourceManager.listResources("models/gltf", location -> {
            String path = location.getPath().toLowerCase(Locale.ROOT);
            return path.endsWith(".gltf") || path.endsWith(".glb");
        }).keySet());
        LOGGER.info("Discovered {} glTF model resources", waiting.size());
        GltfTextureCatalog catalog = new GltfTextureCatalog();
        int lanes = Math.max(1, Math.min(MODEL_LANES, Math.min(waiting.size(), Runtime.getRuntime().availableProcessors() - 1)));
        var running = new CompletableFuture<?>[lanes];
        for (int lane = 0; lane < lanes; lane++) {
            running[lane] = CompletableFuture.runAsync(() -> {
                for (ResourceLocation location = waiting.poll(); location != null; location = waiting.poll()) {
                    try {
                        loaded.put(location, GltfLoader.load(resourceManager, location, catalog));
                    } catch (GltfLoadException exception) {
                        failed.put(location, exception.getMessage());
                        LOGGER.error("Could not load glTF model {}. Support: {}",
                                location, GltfRendererApi.SUPPORT_URL, exception);
                    }
                }
            }, workers);
        }
        return CompletableFuture.allOf(running).thenApply(ignored -> new ReloadData(Map.copyOf(loaded), Map.copyOf(failed)));
    }

    private void publish(Map<ResourceLocation, GltfModel> models, Map<ResourceLocation, String> failures,
                         Map<ResourceLocation, Prepared> textures, GltfTextureStreaming nextStreaming) {
        TextureManager textureManager = Minecraft.getInstance().getTextureManager();
        ReloadData previous = current;
        ReloadData next = new ReloadData(Map.copyOf(models), Map.copyOf(failures));
        Set<ResourceLocation> previousTextures = dynamicTextures;
        Set<ResourceLocation> nextTextures = Set.copyOf(textures.keySet());
        if (streaming != null) streaming.close();
        GltfRenderer.clearStateCaches();
        textureManager.register(GltfEnvironmentTexture.LOCATION, new GltfEnvironmentTexture());
        textures.forEach((id, prepared) -> {
            textureManager.register(id, prepared.texture());
            nextStreaming.register(id, prepared);
        });
        streaming = nextStreaming;
        textureStats = streaming.stats();
        LOGGER.info("glTF textures: {} model references, {} unique, {} bytes initially resident",
                textureStats.modelReferences(), textureStats.uniqueTextures(), textureStats.residentBytes());
        LOGGER.info("glTF texture budget: {} at {} MiB", streaming.budgetDescription(),
                textureStats.budgetBytes() / GltfMemoryProbe.MIB);
        dynamicTextures = nextTextures;
        current = next;
        version++;
        prepareShaders(models.values());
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
        private final GltfTextureStreaming.Settings settings;
        private final Set<ResourceLocation> reused;
        private final Map<ResourceLocation, CompletableFuture<Void>> shared = new HashMap<>();
        private final Map<ResourceLocation, Prepared> textures = new HashMap<>();
        private final Set<ResourceLocation> accepted = new HashSet<>();
        private final int initialEdge;
        private int references;
        private long stagedBytes;
        private final Map<ResourceLocation, String> failures;
        private final Map<ResourceLocation, String> rejected = new HashMap<>();
        private final Map<ResourceLocation, String> lostTextures = new HashMap<>();

        ReloadStage(ReloadData data, long generation, Executor workers, Executor renderThread) {
            textureLimits = limits;
            this.data = data;
            this.generation = generation;
            this.workers = workers;
            this.renderThread = renderThread;
            failures = new HashMap<>(data.failures());
            settings = GltfTextureStreaming.Settings.current();
            reused = Set.of();
            Set<ResourceLocation> unique = new HashSet<>();
            data.models().values().forEach(model -> unique.addAll(model.embeddedTextures().keySet()));
            initialEdge = settings.initialEdge(unique.size());
        }

        ReloadStage(GltfModel model, long generation, Set<ResourceLocation> reused, Executor workers, Executor renderThread) {
            data = new ReloadData(Map.of(model.location(), model), Map.of());
            this.generation = generation;
            this.reused = reused;
            this.workers = workers;
            this.renderThread = renderThread;
            failures = new HashMap<>();
            settings = streaming.settings();
            stagedBytes = streaming.previewBytes();
            initialEdge = settings.initialEdge(streaming.textureCount() + model.textures().size());
        }

        GltfReloadResult finishModel(GltfModel model) {
            GltfModel previous = current.models().get(model.location());
            boolean ready = models.containsKey(model.location());
            // An image that is still being saved must not replace a good one.
            if (ready && previous != null && model.lostImages().size() > previous.lostImages().size()) {
                failures.put(model.location(), model.lostImages().get(model.lostImages().size() - 1));
                ready = false;
            }
            if (generation == reloadGeneration.get() && ready) {
                replace(model, textures);
                var statistics = model.statistics();
                int lost = model.lostImages().size();
                return new GltfReloadResult(model.location(), true, "Reloaded: " + statistics.vertices() + " vertices, "
                        + statistics.triangles() + " triangles" + (lost == 0 ? "" : ", " + lost + (lost == 1 ? " image" : " images") + " missing"));
            }
            textures.values().forEach(prepared -> prepared.texture().close());
            models.values().forEach(GltfModel::close);
            if (generation != reloadGeneration.get()) return superseded(model.location());
            recordUpload(model.location(), rejected.get(model.location()));
            return failed(model.location(), new GltfLoadException(failures.get(model.location())), true);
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
                            textures.entrySet().removeIf(entry -> {
                                if (accepted.contains(entry.getKey())) return false;
                                entry.getValue().texture().close();
                                return true;
                            });
                            var next = new GltfTextureStreaming(settings, limits, Util.backgroundExecutor(),
                                    GltfRenderer::textureChanged, references);
                            publish(models, failures, textures, next);
                            uploadFailures = Map.copyOf(rejected);
                        } else {
                            textures.values().forEach(prepared -> prepared.texture().close());
                            models.values().forEach(GltfModel::close);
                        }
                    }, renderThread);
        }

        private CompletableFuture<Void> stageModel(GltfModel model) {
            if (generation != reloadGeneration.get()) {
                model.discardEmbeddedTextureData();
                return CompletableFuture.completedFuture(null);
            }
            var required = model.embeddedTextures();
            CompletableFuture<Void> ready = CompletableFuture.completedFuture(null);
            for (var texture : required.entrySet()) {
                if (reused.contains(texture.getKey())) continue;
                ready = ready.thenComposeAsync(ignored -> shared.computeIfAbsent(texture.getKey(), id ->
                        stageTexture(id, texture.getValue()).handleAsync((prepared, failure) -> {
                            textures.put(id, failure == null ? prepared : substitute(model, id, texture.getValue(), cause(failure)));
                            return null;
                        }, renderThread)), renderThread);
            }
            return ready.thenRunAsync(model::upload, renderThread).handleAsync((ignored, failure) -> {
                model.discardEmbeddedTextureData();
                if (failure == null) {
                    for (ResourceLocation id : required.keySet()) if (lostTextures.containsKey(id)) model.lostImages().add(lostTextures.get(id));
                    models.put(model.location(), model);
                    accepted.addAll(required.keySet());
                    references += required.size();
                } else {
                    model.close();
                    Throwable reason = cause(failure);
                    String message = reason.getMessage();
                    failures.put(model.location(), message != null ? message : reason.getClass().getSimpleName());
                    rejected.put(model.location(), failures.get(model.location()));
                    LOGGER.error("Could not prepare glTF model {}. Support: {}", model.location(),
                            GltfRendererApi.SUPPORT_URL, reason);
                }
                return null;
            }, renderThread);
        }

        private Prepared substitute(GltfModel model, ResourceLocation id, GltfEmbeddedTexture embedded, Throwable reason) {
            lostTextures.put(id, "Texture " + id + " cannot be used: " + reason.getMessage());
            LOGGER.warn("Drawing {} without texture {}: {}. Support: {}", model.location(), id, reason.getMessage(), GltfRendererApi.SUPPORT_URL);
            // Models can share one broken image for different purposes. The visible checkerboard wins.
            boolean visible = data.models().values().stream().anyMatch(user -> user.usesTexture(id) && user.neutralTexel(id) == null);
            Integer texel = visible ? null : model.neutralTexel(id);
            try (var decoded = texel == null ? GltfTextureDecoder.pixels(2, 0xffff00ff, 0xff000000, 0xff000000, 0xffff00ff)
                    : GltfTextureDecoder.pixel(texel)) {
                var sampler = texel == null ? BLOCKY : embedded.sampler();
                var texture = GltfTextureDecoder.upload(decoded, sampler);
                stagedBytes += decoded.layout().bytes(0, sampler);
                return new Prepared(texture, decoded.layout(), 0, null, sampler, embedded.color());
            } catch (IOException failure) {
                throw new CompletionException(failure);
            }
        }

        private CompletableFuture<Prepared> stageTexture(ResourceLocation location,
                                                          GltfEmbeddedTexture embedded) {
            var primary = stageTexture(embedded.primary(), embedded.sampler(), embedded.color());
            if (embedded.fallback() == null) {
                return primary;
            }
            return primary.exceptionallyCompose(failure -> {
                LOGGER.warn("KTX2 texture {} failed; using its glTF fallback source. Support: {}",
                        location, GltfRendererApi.SUPPORT_URL, cause(failure));
                return stageTexture(embedded.fallback(), embedded.sampler(), embedded.color());
            });
        }

        private CompletableFuture<Prepared> stageTexture(GltfImageData source, GltfSampler sampler, boolean color) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return GltfTextureDecoder.decode(source, limits, initialEdge, color);
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            }, workers).thenCompose(decoded -> {
                try {
                    return CompletableFuture.supplyAsync(() -> {
                        try (decoded) {
                            var layout = decoded.layout();
                            if (layout.edge(decoded.drop()) > settings.maxEdge()) {
                                throw new IOException("Native texture has no mip within the configured resolution limit");
                            }
                            long bytes = layout.bytes(decoded.drop(), sampler);
                            if (settings.enabled() && stagedBytes + bytes > settings.budget().limit()) {
                                throw new IOException("Initial images exceed the glTF texture budget");
                            }
                            var uploaded = GltfTextureDecoder.upload(decoded, sampler);
                            stagedBytes += bytes;
                            return new Prepared(uploaded, layout, decoded.drop(), source, sampler, color);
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
