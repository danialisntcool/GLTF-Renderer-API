package me.danialisntcool.gltfapi.client.developer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class FlatButton extends AbstractButton {
    static final int HEIGHT = 14;
    private final Supplier<Component> label;
    private final Runnable action;
    private final BooleanSupplier pressed;

    FlatButton(int x, int y, int width, Supplier<Component> label, Component tooltip, BooleanSupplier pressed, Runnable action) {
        super(x, y, width, HEIGHT, label.get());
        this.label = label;
        this.action = action;
        this.pressed = pressed;
        if (tooltip != null) setTooltip(Tooltip.create(tooltip));
    }

    @Override
    public void onPress() {
        action.run();
        setMessage(label.get());
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        setMessage(label.get());
        boolean on = pressed.getAsBoolean();
        int x = getX(), y = getY();
        graphics.fill(x, y, x + width, y + height, on ? Theme.SELECTED : active && isHovered() ? Theme.HOVER : Theme.RAISED);
        if (isFocused()) graphics.renderOutline(x, y, width, height, Theme.ACCENT);
        var font = Minecraft.getInstance().font;
        String text = Theme.clip(font, getMessage().getString(), width - 6);
        graphics.drawString(font, text, x + (width - font.width(text)) / 2, y + 3, active ? Theme.TEXT : Theme.MUTED, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
        if (pressed.getAsBoolean()) output.add(net.minecraft.client.gui.narration.NarratedElementType.HINT, Theme.text("narration.on"));
    }
}