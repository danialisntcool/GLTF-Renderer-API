package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;

import java.util.Map;
import java.util.Optional;

public final class ScratchBuffers extends MultiBufferSource.BufferSource {
    public ScratchBuffers(int bytes) {
        super(new BufferBuilder(bytes), Map.of());
    }

    public void abort() {
        if (builder.building()) builder.end().release();
        builder.discard();
        lastState = Optional.empty();
        startedBuffers.clear();
    }
}
