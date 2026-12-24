package dev.resizer.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.sdl.SDLScancode;

public class ResizerClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        KeyMapping shrink = key("key.resizer.shrink", SDLScancode.SDL_SCANCODE_LEFTBRACKET);
        KeyMapping grow = key("key.resizer.grow", SDLScancode.SDL_SCANCODE_RIGHTBRACKET);

        KeyMapping rotate = key("key.resizer.rotate", SDLScancode.SDL_SCANCODE_R);

        KeyMapping undo = key("key.resizer.undo", SDLScancode.SDL_SCANCODE_Z);
        KeyMapping menu = key("key.resizer.menu", SDLScancode.SDL_SCANCODE_M);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (shrink.consumeClick()) {
                if (client.player != null) client.player.connection.sendCommand("resizer shrink");
            }
            while (grow.consumeClick()) {
                if (client.player != null) client.player.connection.sendCommand("resizer grow");
            }
            while (undo.consumeClick()) {
                if (client.player != null) client.player.connection.sendCommand("resizer undo");
            }
            while (menu.consumeClick()) {
                if (client.player != null) client.player.connection.sendCommand("resizer menu");
            }
            while (rotate.consumeClick()) {
                if (client.player != null) client.player.connection.sendCommand("resizer rotate");
            }
        });
    }

    private static KeyMapping key(String name, int scancode) {
        return KeyMappingHelper.registerKeyMapping(
                new KeyMapping(name, InputConstants.Type.KEYBOARD, scancode, KeyMapping.Category.MISC));
    }
}
