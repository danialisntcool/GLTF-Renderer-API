package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;

public abstract class DrawType extends RenderType {
    protected DrawType(String name, VertexFormat format, VertexFormat.Mode mode, int size, boolean crumbling, Runnable setup, Runnable clear) {
        super(name, format, mode, size, crumbling, false, setup, clear);
    }

    protected abstract void submit(Runnable draw);

    @Override
    public void draw(MeshData mesh) {
        submit(() -> BufferUploader.drawWithShader(mesh));
    }
}
