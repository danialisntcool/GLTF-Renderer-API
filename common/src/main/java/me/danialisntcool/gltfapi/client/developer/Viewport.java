package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.client.platform.ScrollableWidget;
import com.mojang.blaze3d.platform.InputConstants;
import me.danialisntcool.gltfapi.client.gltf.GltfPreview;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;

final class Viewport extends ScrollableWidget {
    interface Painter {
        void paint(GuiGraphics graphics, int x, int y, int width, int height);
    }

    private final GltfPreview preview;
    private final Painter painter;
    private final Runnable playPause;
    private boolean dragging;

    Viewport(int x, int y, int width, int height, GltfPreview preview, Painter painter, Runnable playPause) {
        super(x, y, width, height, Theme.text("viewport"));
        this.preview = preview;
        this.painter = painter;
        this.playPause = playPause;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        painter.paint(graphics, getX(), getY(), width, height);
        if (isFocused()) graphics.renderOutline(getX(), getY(), width, height, Theme.ACCENT);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        dragging = isMouseOver(mouseX, mouseY);
        return dragging;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!dragging) return false;
        if (button == 0) preview.orbit(dragX * 0.012, dragY * 0.012);
        else preview.pan(dragX * 0.73 / height, -dragY * 0.73 / height);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean handled = dragging;
        dragging = false;
        return handled;
    }

    @Override
    protected boolean scroll(double mouseX, double mouseY, double amount) {
        if (!isMouseOver(mouseX, mouseY)) return false;
        preview.zoom(amount);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (!isFocused()) return false;
        switch (key) {
            case InputConstants.KEY_LEFT -> preview.orbit(-0.1, 0);
            case InputConstants.KEY_RIGHT -> preview.orbit(0.1, 0);
            case InputConstants.KEY_UP -> preview.orbit(0, -0.1);
            case InputConstants.KEY_DOWN -> preview.orbit(0, 0.1);
            case InputConstants.KEY_EQUALS, InputConstants.KEY_ADD, InputConstants.KEY_PAGEUP -> preview.zoom(1);
            case InputConstants.KEY_MINUS, 333, InputConstants.KEY_PAGEDOWN -> preview.zoom(-1);
            case InputConstants.KEY_HOME -> preview.resetView();
            case InputConstants.KEY_SPACE -> playPause.run();
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
        output.add(net.minecraft.client.gui.narration.NarratedElementType.USAGE, Theme.text("viewport.help"));
    }
}