package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.api.client.GltfTextureStats;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

final class GltfTextureStreaming implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long DOWNGRADE_DELAY = 750_000_000L;
    private static final long RETRY_DELAY = 5_000_000_000L;

    record Settings(boolean enabled, GltfTextureBudget budget, int maxEdge, long uploadBytes, double distance, long idleNanos) {
        static Settings current() {
            boolean enabled = GltfClientConfig.TEXTURE_STREAMING.get();
            int max = GltfClientConfig.MAX_TEXTURE_RESOLUTION.get();
            var budget = enabled && GltfClientConfig.TEXTURE_BUDGET_MODE.get() == GltfClientConfig.BudgetMode.AUTO
                    ? GltfTextureBudget.automatic(GltfMemoryProbe.detect(), System.nanoTime())
                    : GltfTextureBudget.fixed(GltfClientConfig.MANUAL_TEXTURE_BUDGET.get() * GltfMemoryProbe.MIB);
            return new Settings(enabled, budget,
                    max == 0 ? Integer.MAX_VALUE : max, GltfClientConfig.TEXTURE_UPLOAD_KIB.get() * 1024L,
                    GltfClientConfig.FULL_DETAIL_DISTANCE.get(), GltfClientConfig.TEXTURE_IDLE_SECONDS.get() * 1000000000L);
        }

        int initialEdge(int count) {
            if (!enabled) return maxEdge;
            int fair = (int) Math.sqrt(budget.limit() / (8.0 * Math.max(1, count)));
            return Math.min(maxEdge, Math.max(1, Math.min(128, fair)));
        }
    }

    record Prepared(GltfUploadedTexture texture, GltfTextureLayout layout, int drop,
                    GltfImageData source, GltfSampler sampler, boolean color) {
        Prepared(GltfUploadedTexture texture, GltfTextureLayout layout, int drop, GltfImageData source, GltfSampler sampler) {
            this(texture, layout, drop, source, sampler, false);
        }

        long bytes() { return layout.bytes(drop, sampler); }

        Prepared withoutSource() { return new Prepared(texture, layout, drop, null, sampler, color); }
    }

    private static final class Slot {
        final ResourceLocation id;
        final Prepared preview;
        final int best;
        int current;
        int target;
        int requested = Integer.MAX_VALUE;
        int band;
        long lastSeen;
        long farSince;
        long retryAt;
        long detailBytes;

        Slot(ResourceLocation id, Prepared preview, int best) {
            this.id = id;
            this.preview = preview;
            this.best = best;
            current = target = preview.drop;
        }

        void sample(long now) {
            if (requested == Integer.MAX_VALUE) return;
            lastSeen = now;
            band = requested;
            requested = Integer.MAX_VALUE;
            int wanted = Math.min(preview.drop, best + band);
            if (wanted <= target) {
                target = wanted;
                farSince = 0;
            } else if (farSince == 0) {
                farSince = now;
            } else if (now - farSince >= DOWNGRADE_DELAY) {
                target = wanted;
                farSince = 0;
            }
        }
    }

    private final Settings settings;
    private final GltfTextureDecoder.Limits limits;
    private final Executor workers;
    interface Changed {
        void accept(ResourceLocation id, boolean sharper);
    }

    private final Changed changed;
    private final Map<ResourceLocation, Slot> slots = new HashMap<>();
    private final Set<Slot> active = new LinkedHashSet<>();
    private static final Vector3f ORIGIN = new Vector3f();
    private static final Matrix4f NODE = new Matrix4f(), PLACED = new Matrix4f();
    private static final Vector3f LOW = new Vector3f(), HIGH = new Vector3f(), MINIMUM = new Vector3f(), MAXIMUM = new Vector3f();
    private final Map<ResourceLocation, Prepared> registered = new HashMap<>();
    private int references;
    private int detailed;
    private long previews;
    private long resident;
    private long promotions;
    private long evictions;
    private long failed;
    private long sent;
    private Job pending;
    private CompletableFuture<?> discardedDecode;

    GltfTextureStreaming(Settings settings, GltfTextureDecoder.Limits limits, Executor workers,
                         Changed changed, int references) {
        this.settings = settings;
        this.limits = limits;
        this.workers = workers;
        this.changed = changed;
        this.references = references;
    }

    void register(ResourceLocation id, Prepared prepared) {
        int best = prepared.layout.dropFor(settings.maxEdge);
        boolean streams = settings.enabled && best < prepared.drop;
        registered.put(id, streams ? prepared : prepared.withoutSource());
        previews += prepared.bytes();
        resident += prepared.bytes();
        if (streams) slots.put(id, new Slot(id, prepared, best));
    }

    void unregister(ResourceLocation id) {
        Prepared prepared = registered.remove(id);
        if (prepared == null) return;
        Slot slot = slots.remove(id);
        if (slot != null) {
            active.remove(slot);
            if (pending != null && pending.slot == slot) {
                if (!pending.decode.isDone()) discardedDecode = pending.decode;
                pending.close();
                pending = null;
            }
            if (slot.detailBytes > 0) {
                resident -= slot.detailBytes;
                detailed--;
            }
        }
        previews -= prepared.bytes();
        resident -= prepared.bytes();
    }

    void references(int value) {
        references = value;
    }

    Settings settings() {
        return settings;
    }

    long previewBytes() {
        return previews;
    }

    int textureCount() {
        return registered.size();
    }

    Map<GltfTextureCatalog.Source, ResourceLocation> sources() {
        Map<GltfTextureCatalog.Source, ResourceLocation> result = new HashMap<>();
        slots.forEach((id, slot) -> result.put(new GltfTextureCatalog.Source(slot.preview.source, slot.preview.sampler, slot.preview.color), id));
        return result;
    }

    GltfInspection.TextureUse use(ResourceLocation id) {
        Prepared prepared = registered.get(id);
        if (prepared == null) return null;
        Slot slot = slots.get(id);
        var layout = prepared.layout;
        int current = slot == null ? prepared.drop : slot.current;
        int best = slot == null ? prepared.drop : slot.best;
        long reserved = pending != null && slot != null && pending.slot == slot ? pending.bytes : 0;
        return new GltfInspection.TextureUse(layout.width(0), layout.height(0), layout.width(current), layout.height(current),
                layout.width(best), prepared.bytes(), slot == null ? 0 : slot.detailBytes, reserved);
    }

    String budgetDescription() {
        return settings.enabled ? settings.budget.description() : "OFF";
    }

    GltfTextureStats stats() {
        return new GltfTextureStats(settings.enabled, references, registered.size(), detailed, resident,
                pending == null ? 0 : pending.bytes, settings.enabled ? settings.budget.limit() : 0, sent,
                promotions, evictions, failed);
    }

    boolean hasStreams() {
        return !slots.isEmpty();
    }

    void request(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f view, boolean gui) {
        GltfMaterial material = primitive.material();
        if (material.baseColorTexture() == null && (material.unlit() || material.normalTexture() == null
                && material.metallicRoughnessTexture() == null && material.occlusionTexture() == null
                && material.emissiveTexture() == null && !material.extensions().layered())) return;
        if (gui) {
            request(material, 0);
            return;
        }
        if (streams(material)) request(material, band(distanceSquared(model, state, primitive, view, settings.distance * settings.distance)));
    }

    private boolean streams(GltfMaterial material) {
        if (streams(material.baseColorTexture()) || streams(material.metallicRoughnessTexture()) || streams(material.normalTexture())
                || streams(material.occlusionTexture()) || streams(material.emissiveTexture())) return true;
        if (!material.extensions().layered()) return false;
        for (int slot = 0; slot < GltfMaterialExtensions.TEXTURES; slot++) if (streams(material.extensions().texture(slot))) return true;
        return false;
    }

    private boolean streams(GltfTextureInfo info) {
        return info != null && slots.containsKey(info.texture());
    }

    static double distanceSquared(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f view, double enough) {
        double closest = Double.POSITIVE_INFINITY;
        float[] box = state.primitiveBounds(model, primitive);
        NODE.set(view).mul(GltfModel.place(primitive, state));
        for (Matrix4f instance : primitive.instances()) {
            NODE.mul(instance, PLACED).transformAab(LOW.set(box[0], box[1], box[2]), HIGH.set(box[3], box[4], box[5]), MINIMUM, MAXIMUM);
            closest = Math.min(closest, MINIMUM.max(MAXIMUM.negate()).max(ORIGIN).lengthSquared());
            if (closest <= enough) break;
        }
        return closest;
    }

    int band(double distanceSquared) {
        double range = settings.distance * settings.distance;
        int band = 0;
        while (distanceSquared > range && band < 30) {
            band++;
            range *= 4;
        }
        return band;
    }

    void request(GltfMaterial material, int band) {
        request(material.baseColorTexture(), band);
        if (material.unlit()) return;
        request(material.metallicRoughnessTexture(), band);
        request(material.normalTexture(), band);
        if (material.occlusionStrength() != 0) request(material.occlusionTexture(), band);
        if (material.emissiveRed() != 0 || material.emissiveGreen() != 0 || material.emissiveBlue() != 0)
            request(material.emissiveTexture(), band);
        var extensions = material.extensions();
        if (!extensions.layered()) return;
        for (int slot = 0; slot < GltfMaterialExtensions.TEXTURES; slot++) request(extensions.texture(slot), band);
    }

    private void request(GltfTextureInfo info, int band) {
        if (info == null) return;
        Slot slot = slots.get(info.texture());
        if (slot == null || slot.requested <= band) return;
        slot.requested = band;
        active.add(slot);
    }

    void beginFrame(long now) {
        sent = 0;
        if (active.isEmpty() && pending == null) return;
        var iterator = active.iterator();
        while (iterator.hasNext()) {
            Slot slot = iterator.next();
            slot.sample(now);
            if (now - slot.lastSeen >= settings.idleNanos || slot.target == slot.preview.drop) {
                slot.target = slot.preview.drop;
                evict(slot);
                iterator.remove();
            }
        }

        long staging = pending != null && pending.upload != null ? pending.upload.allocatedBytes() : 0;
        settings.budget.update(now, previews, resident + staging);
        long limit = settings.budget.limit();
        if (pending != null && resident + pending.bytes > limit) {
            if (!pending.decode.isDone()) discardedDecode = pending.decode;
            pending.close();
            pending = null;
        }
        if (resident > limit) trim(limit);

        if (pending != null && pending.decode.isDone()) {
            Job job = pending;
            if (job.slot.target > job.drop || !active.contains(job.slot)) {
                job.close();
                pending = null;
            } else {
                try {
                    if (job.step()) {
                        job.close();
                        pending = null;
                    }
                } catch (IOException | RuntimeException | LinkageError failure) {
                    job.close();
                    pending = null;
                    fail(job.slot, now, failure);
                }
            }
        }
        if (discardedDecode != null) {
            if (!discardedDecode.isDone()) return;
            discardedDecode = null;
        }
        if (pending == null) schedule(now, limit);
    }

    private static final Comparator<Slot> EVICTION_ORDER = Comparator
            .comparingLong((Slot slot) -> slot.lastSeen)
            .thenComparingInt(slot -> -slot.band)
            .thenComparingLong(slot -> -slot.detailBytes);

    private void trim(long limit) {
        var candidates = active.stream().filter(s -> s.detailBytes > 0).sorted(EVICTION_ORDER).toList();
        for (Slot slot : candidates) {
            if (resident <= limit) break;
            evict(slot);
        }
    }

    private void fail(Slot slot, long now, Throwable cause) {
        slot.retryAt = now + RETRY_DELAY;
        failed++;
        LOGGER.warn("Could not stream glTF detail for {}, keeping the last complete texture", slot.id, cause);
    }

    private void evict(Slot slot) {
        if (slot.detailBytes == 0) return;
        slot.preview.texture.setDetail(null);
        resident -= slot.detailBytes;
        slot.detailBytes = 0;
        slot.current = slot.preview.drop;
        detailed--;
        evictions++;
        changed.accept(slot.id, false);
    }

    private static boolean before(Slot a, Slot b, long now) {
        if ((a.lastSeen == now) != (b.lastSeen == now)) return a.lastSeen == now;
        return a.band < b.band || a.band == b.band && a.detailBytes == 0 && b.detailBytes != 0;
    }

    private void schedule(long now, long limit) {
        Slot next = null;
        for (Slot s : active) {
            if (now - s.lastSeen >= settings.idleNanos || s.current == s.target || s.retryAt != 0 && now < s.retryAt) continue;
            if (next == null || before(s, next, now)) next = s;
        }
        if (next == null) return;
        int drop = next.target;
        var preview = next.preview;
        long bytes = preview.layout.bytes(drop, preview.sampler);
        if (next.lastSeen != now && resident + bytes > limit) return;
        if (resident + bytes > limit) {
            long available = limit - resident + next.detailBytes;
            for (Slot s : active) {
                if (s != next && (s.lastSeen != now || s.band > next.band)) available += s.detailBytes;
            }
            while (bytes > available && drop < preview.drop) {
                bytes = preview.layout.bytes(++drop, preview.sampler);
            }
            if (drop >= preview.drop || next.current > next.target && drop >= next.current) {
                next.retryAt = now + DOWNGRADE_DELAY;
                return;
            }
        }
        while (resident + bytes > limit) {
            Slot victim = null;
            for (Slot s : active) {
                if (s == next || s.detailBytes == 0 || s.lastSeen == now && s.band <= next.band) continue;
                if (victim == null || EVICTION_ORDER.compare(s, victim) < 0) victim = s;
            }
            if (victim == null) break;
            evict(victim);
        }
        if (resident + bytes > limit) evict(next);
        try {
            pending = new Job(next, drop, bytes);
        } catch (RuntimeException failure) {
            fail(next, now, failure);
        }
    }

    private final class Job implements AutoCloseable {
        final Slot slot;
        final int drop;
        final long bytes;
        final CompletableFuture<GltfTextureDecoder.Decoded> decode;
        GltfTextureUpload upload;

        Job(Slot slot, int drop, long bytes) {
            this.slot = slot;
            this.drop = drop;
            this.bytes = bytes;
            var source = slot.preview;
            decode = CompletableFuture.supplyAsync(() -> {
                try {
                    return GltfTextureDecoder.decode(source.source, limits, source.layout.edge(drop), source.color);
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            }, workers);
        }

        boolean step() throws IOException {
            if (upload == null) {
                var decoded = decode.join();
                if (decoded.drop() != drop || !slot.preview.layout.equals(decoded.layout())) {
                    throw new IOException("Texture layout changed during streaming");
                }
                upload = new GltfTextureUpload(decoded, slot.preview.sampler);
            }
            sent = upload.step(settings.uploadBytes);
            if (!upload.complete()) return false;
            slot.preview.texture.setDetail(upload.finish());
            if (slot.detailBytes == 0) detailed++;
            resident += bytes - slot.detailBytes;
            slot.detailBytes = bytes;
            boolean sharper = drop < slot.current;
            if (sharper) promotions++;
            else evictions++;
            slot.current = drop;
            slot.retryAt = 0;
            changed.accept(slot.id, sharper);
            return true;
        }

        @Override
        public void close() {
            if (upload != null) upload.close();
            decode.thenAccept(GltfTextureDecoder.Decoded::close);
        }
    }

    @Override
    public void close() {
        if (pending != null) pending.close();
        pending = null;
        discardedDecode = null;
        registered.clear();
        slots.clear();
        active.clear();
    }
}
