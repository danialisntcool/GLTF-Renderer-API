package me.danialisntcool.gltfapi.client.platform;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

// Draws its own background.
public abstract class PlainScreen extends Screen {
    protected PlainScreen(Component title) {
        super(title);
    }
}
