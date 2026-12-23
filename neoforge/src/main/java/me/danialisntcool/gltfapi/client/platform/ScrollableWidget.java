package me.danialisntcool.gltfapi.client.platform;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

public abstract class ScrollableWidget extends AbstractWidget {
    protected ScrollableWidget(int x, int y, int width, int height, Component message) {
        super(x, y, width, height, message);
    }

    protected abstract boolean scroll(double mouseX, double mouseY, double amount);

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double sideways, double amount) {
        return scroll(mouseX, mouseY, amount);
    }
}
