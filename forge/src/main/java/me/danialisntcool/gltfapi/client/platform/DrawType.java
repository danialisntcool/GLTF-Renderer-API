package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.RenderType;

public abstract class DrawType extends RenderType {
    protected DrawType(String name, VertexFormat format, VertexFormat.Mode mode, int size, boolean crumbling, Runnable setup, Runnable clear) {
        super(name, format, mode, size, crumbling, false, setup, clear);
    }

    protected abstract void submit(Runnable draw);

    @Override
    public void end(BufferBuilder builder, VertexSorting sorting) {
        if (!builder.building()) return;
        var rendered = builder.end();
        submit(() -> BufferUploader.drawWithShader(rendered));
    }
}
