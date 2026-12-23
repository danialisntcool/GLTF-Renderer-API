package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;

final class GltfTextureStreamingSmoke {
    private static final int TARGET = GL11.GL_TEXTURE_2D;
    private static final int CHUNK = 65536;
    private static final GltfSampler SAMPLER = GltfSampler.DEFAULT;

    private GltfTextureStreamingSmoke() {}

    static void compare(GltfTextureDecoder.Decoded data, GltfUploadedTexture reference) throws Exception {
        int block = data.layout().blockBytes(data.drop());
        int width = data.layout().width(data.drop());
        int budget = block == 0 ? width * 4 : (width + 3) / 4 * block;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int pbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
        try (var upload = new GltfTextureUpload(data, SAMPLER)) {
            while (!upload.complete()) {
                long bytes = upload.step(budget);
                check(bytes > 0 && bytes <= budget, "Chunk outside budget");
                check(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D) == binding, "Binding changed");
                check(GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING) == pbo, "PBO changed");
                check(GL11.glGetError() == 0, "Chunk upload failed");
            }
            try (var chunked = upload.finish()) {
                for (int level = 0; level < data.layout().levelCount(data.drop(), SAMPLER); level++) {
                    int size = data.layout().width(data.drop() + level) * data.layout().height(data.drop() + level) * 4;
                    var expected = MemoryUtil.memAlloc(size);
                    var actual = MemoryUtil.memAlloc(size);
                    try {
                        reference.bind();
                        GL11.glGetTexImage(TARGET, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, expected);
                        chunked.bind();
                        GL11.glGetTexImage(TARGET, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
                        check(GL11.glGetError() == 0 && expected.equals(actual), "Mip mismatch at " + level);
                    } finally {
                        MemoryUtil.memFree(expected);
                        MemoryUtil.memFree(actual);
                    }
                }
            }
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL15.glDeleteBuffers(pbo);
        }
    }

    static void run(GltfTextureDecoder.Limits limits) throws Exception {
        var detected = GltfTextureBudget.automatic(GltfMemoryProbe.detect(), System.nanoTime());
        check(detected.limit() > 0 && GL11.glGetError() == 0, "GPU budget detection failed");
        System.out.println(detected.description() + " selected " + detected.limit() / GltfMemoryProbe.MIB + " MiB");
        BufferedImage image = new BufferedImage(512, 256, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 256; y++) {
            for (int x = 0; x < 512; x++) image.setRGB(x, y, 0xff000000 | x << 8 | y);
        }
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        var source = new GltfImageData(output.toByteArray(), false);
        try (var full = GltfTextureDecoder.decode(source, limits);
             var texture = GltfTextureDecoder.upload(full, SAMPLER)) {
            compare(full, texture);
        }
        try (var preview = GltfTextureDecoder.decode(source, limits, 128);
             var texture = GltfTextureDecoder.upload(preview, SAMPLER)) {
            var first = preview.pixels()[0];
            check(first.remaining() == 128 * 64 * 4 && first.get(0) == 0 && first.get(1) == 2
                    && first.get(2) == 2 && first.get(3) == -1, "Preview did not average the first 4x4 tile");
            var prepared = new GltfTextureStreaming.Prepared(texture, preview.layout(), preview.drop(), source, SAMPLER);
            var id = ResourceLocation.fromNamespaceAndPath("test", "stream");
            var material = material(id);
            var events = new ArrayList<ResourceLocation>();
            var config = new GltfTextureStreaming.Settings(true, GltfTextureBudget.fixed(1 << 20), 512, CHUNK, 16, 2_000_000_000L);
            try (var stream = new GltfTextureStreaming(config, limits, Runnable::run, (changed, sharper) -> events.add(changed), 2)) {
                stream.register(id, prepared);
                int low = texture.getId();
                long now = 1;
                stream.request(material, 0);
                stream.request(material, 2);
                stream.beginFrame(now++);
                check(stream.stats().pendingBytes() == preview.layout().bytes(0, SAMPLER), "Incorrect reservation");
                for (int i = 0; i < 8; i++) {
                    check(texture.getId() == low && width(texture) == 128, "Partial upload exposed");
                    stream.request(material, 0);
                    stream.beginFrame(now++);
                    var stats = stream.stats();
                    check(stats.lastFrameUploadBytes() == CHUNK, "Incorrect chunk bytes");
                    check(stats.residentBytes() + stats.pendingBytes() <= stats.budgetBytes(), "Over budget");
                }
                int high = texture.getId();
                check(high != low && width(texture) == 512 && events.size() == 1, "Missing full detail");
                stream.request(material, stream.band(32 * 32));
                stream.beginFrame(now);
                check(texture.getId() == high && stream.stats().pendingBytes() == 0, "Unstable distance threshold");
                now += 800_000_000;
                for (int i = 0; i < 3; i++) {
                    stream.request(material, 1);
                    stream.beginFrame(now++);
                }
                check(width(texture) == 256 && !GL11.glIsTexture(high), "Missing downgrade");
                int medium = texture.getId();
                stream.beginFrame(now + 2_000_000_000L);
                check(texture.getId() == low && !GL11.glIsTexture(medium), "Idle image not released");
                check(events.size() == 3 && stream.stats().residentBytes() == prepared.bytes(), "Wrong idle cost");
            }
            var queue = new ArrayDeque<Runnable>();
            var tight = new GltfTextureStreaming.Settings(true, GltfTextureBudget.fixed(prepared.bytes() + preview.layout().bytes(1, SAMPLER)),
                    512, CHUNK, 16, 2_000_000_000L);
            try (var stream = new GltfTextureStreaming(tight, limits, queue::add, (changed, sharper) -> events.add(changed), 1)) {
                stream.register(id, prepared);
                stream.request(material, 0);
                stream.beginFrame(1);
                check(stream.stats().pendingBytes() == preview.layout().bytes(1, SAMPLER), "Missing affordable mip");
                stream.beginFrame(3_000_000_000L);
                queue.remove().run();
                stream.beginFrame(3_000_000_001L);
                check(stream.stats().pendingBytes() == 0 && width(texture) == 128, "Obsolete upload published");
                stream.request(material, 0);
                stream.beginFrame(3_000_000_002L);
                queue.remove().run();
                stream.beginFrame(3_000_000_003L);
                check(stream.stats().lastFrameUploadBytes() == CHUNK, "Did not restart after cancellation");
            }
            check(width(texture) == 128 && GL11.glGetError() == 0, "Incomplete upload leaked");
            verifyPressure(limits, preview, prepared, material);
            verifyAutomaticBudget(limits, prepared, material);
            var capped = new GltfTextureStreaming.Settings(true, GltfTextureBudget.fixed(1 << 20), 256, CHUNK, 16, 2_000_000_000L);
            try (var stream = new GltfTextureStreaming(capped, limits, Runnable::run, (changed, sharper) -> events.add(changed), 1)) {
                stream.register(id, prepared);
                for (long frame = 1; frame <= 6; frame++) {
                    stream.request(material, 0);
                    stream.beginFrame(frame);
                }
                check(width(texture) == 256 && stream.stats().pendingBytes() == 0, "Exceeded resolution cap");
            }
        }
        System.out.println("Texture streaming passed: pixels, reservations, swaps, distance, idle and cancellation");
    }

    private static void verifyAutomaticBudget(GltfTextureDecoder.Limits limits,
                                              GltfTextureStreaming.Prepared preview, GltfMaterial material) {
        long poll = 2_000_000_000L;
        long ample = 2048 * GltfMemoryProbe.MIB;
        var free = new java.util.concurrent.atomic.AtomicLong(ample);
        var sensor = GltfMemoryProbe.dedicated(2 * ample, free::get);
        var budget = GltfTextureBudget.automatic(sensor, 0);
        var config = new GltfTextureStreaming.Settings(true, budget, 512, CHUNK, 16, poll * 20);
        int low = preview.texture().getId();
        try (var stream = new GltfTextureStreaming(config, limits, Runnable::run, (changed, sharper) -> {}, 1)) {
            stream.register(material.baseColorTexture().texture(), preview);
            requestFrame(stream, material, 1);
            requestFrame(stream, material, 2);
            check(stream.stats().pendingBytes() > 0 && stream.stats().lastFrameUploadBytes() == CHUNK,
                    "Expected partially uploaded texture");
            free.set(0);
            requestFrame(stream, material, poll);
            check(stream.stats().budgetBytes() == preview.bytes() && stream.stats().pendingBytes() == 0
                    && stream.stats().lastFrameUploadBytes() == 0 && preview.texture().getId() == low,
                    "Pressure did not cancel partial upload");
            free.set(ample);
            requestFrame(stream, material, poll * 2);
            requestFrame(stream, material, poll * 3);
            check(stream.stats().pendingBytes() == 0, "Transient recovery triggered new uploads");
            for (long i = 0; i <= 8; i++) requestFrame(stream, material, poll * 4 + i);
            int high = preview.texture().getId();
            check(width(preview.texture()) == 512 && high != low, "Detail did not recover");
            free.set(0);
            requestFrame(stream, material, poll * 5);
            check(preview.texture().getId() == low && !GL11.glIsTexture(high)
                    && stream.stats().evictions() == 1 && stream.stats().residentBytes() == preview.bytes(),
                    "Budget reduction did not release existing detail");
        }
        System.out.println("Adaptive GPU budget passed: cancellation, delayed recovery, eviction and preview retention");
    }

    private static void requestFrame(GltfTextureStreaming stream, GltfMaterial material, long now) {
        stream.request(material, 0);
        stream.beginFrame(now);
        var stats = stream.stats();
        check(stats.residentBytes() + stats.pendingBytes() <= stats.budgetBytes(), "Adaptive budget exceeded");
    }

    private static void verifyPressure(GltfTextureDecoder.Limits limits, GltfTextureDecoder.Decoded preview,
                                       GltfTextureStreaming.Prepared first, GltfMaterial far) throws Exception {
        var id = ResourceLocation.fromNamespaceAndPath("test", "near");
        var near = material(id);
        long budget = 2 * first.bytes() + preview.layout().bytes(0, SAMPLER);
        var config = new GltfTextureStreaming.Settings(true, GltfTextureBudget.fixed(budget), 512, CHUNK, 16, 2_000_000_000L);
        try (var second = GltfTextureDecoder.upload(preview, SAMPLER);
             var stream = new GltfTextureStreaming(config, limits, Runnable::run, (changed, sharper) -> {}, 2)) {
            stream.register(far.baseColorTexture().texture(), first);
            stream.register(id, new GltfTextureStreaming.Prepared(second, preview.layout(), preview.drop(), first.source(), SAMPLER));
            for (long frame = 1; frame <= 3; frame++) {
                stream.request(far, 1);
                stream.beginFrame(frame);
            }
            check(width(first.texture()) == 256, "First detail missing");
            for (long frame = 4; frame <= 14; frame++) {
                stream.request(far, 1);
                stream.request(near, 0);
                stream.beginFrame(frame);
                check(stream.stats().residentBytes() + stream.stats().pendingBytes() <= budget, "Reservation over budget");
            }
            check(width(first.texture()) == 128 && width(second) == 512 && stream.stats().evictions() == 1,
                    "Near model did not take priority under pressure");
        }
    }

    private static GltfMaterial material(ResourceLocation id) {
        var info = new GltfTextureInfo(id, 0, 0, 0, 1, 1, 0, SAMPLER);
        return new GltfMaterial(info, null, null, null, null, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false);
    }

    private static int width(GltfUploadedTexture texture) {
        texture.bind();
        return GL11.glGetTexLevelParameteri(TARGET, 0, GL11.GL_TEXTURE_WIDTH);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
