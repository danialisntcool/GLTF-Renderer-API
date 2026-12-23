package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;

import java.util.LinkedHashMap;

public final class ScratchBuffers extends MultiBufferSource.BufferSource {
    public ScratchBuffers(int bytes) {
        super(new ByteBufferBuilder(bytes), new LinkedHashMap<>());
    }

    // discard() alone keeps the vertices of a mesh that was never built.
    static void discard(ByteBufferBuilder bytes) {
        var rest = bytes.build();
        if (rest != null) rest.close();
        bytes.discard();
    }

    public void abort() {
        startedBuilders.clear();
        lastSharedType = null;
        discard(sharedBuffer);
    }
}
