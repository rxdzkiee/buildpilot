package dev.buildpilot;

import com.mojang.blaze3d.platform.InputConstants;
import dev.buildpilot.mixin.KeyboardInvoker;
import dev.buildpilot.mixin.MouseInvoker;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.sdl.SDLKeyboard;
import java.util.ArrayList;
import java.util.List;

/** Presses the player's own bound keys and mouse buttons, so the game itself does the clicking. */
final class Input {
    private static final List<KeyMapping> tapped = new ArrayList<>();

    static void hold(KeyMapping key) {
        if (key.isDown()) return;
        KeyMapping.set(KeyMappingHelper.getBoundKeyOf(key), true);
        KeyMapping.click(KeyMappingHelper.getBoundKeyOf(key));
    }

    static void release(KeyMapping key) {
        KeyMapping.set(KeyMappingHelper.getBoundKeyOf(key), false);
    }

    /** One short press, let go on the next tick. */
    static void tap(KeyMapping key) {
        hold(key);
        tapped.add(key);
    }

    static void endTaps() {
        tapped.forEach(Input::release);
        tapped.clear();
    }

    /** Presses and lets go of a bound key inside an open screen, through the game's own input handlers. */
    static void screenPress(KeyMapping mapping) {
        Minecraft mc = Minecraft.getInstance();
        InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(mapping);
        long window = mc.getWindow().handle();
        for (int action : new int[]{InputConstants.PRESS, InputConstants.RELEASE}) {
            if (key.getType() == InputConstants.Type.MOUSE) {
                ((MouseInvoker) mc.mouseHandler).buildpilot$button(window, new MouseButtonInfo(key.getValue(), 0), action);
            } else {
                int symbol = SDLKeyboard.SDL_GetKeyFromScancode(key.getValue(), (short) 0, false);
                ((KeyboardInvoker) mc.keyboardHandler).buildpilot$key(window, action, new KeyEvent(key.getValue(), symbol, 0));
            }
        }
    }

    /** A left click where the cursor is. */
    static void click() {
        Minecraft mc = Minecraft.getInstance();
        for (int action : new int[]{InputConstants.PRESS, InputConstants.RELEASE}) {
            ((MouseInvoker) mc.mouseHandler).buildpilot$button(mc.getWindow().handle(),
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0), action);
        }
    }

    static void moveMouse(double x, double y) {
        Minecraft mc = Minecraft.getInstance();
        ((MouseInvoker) mc.mouseHandler).buildpilot$move(mc.getWindow().handle(), x, y,
                x - mc.mouseHandler.xpos(), y - mc.mouseHandler.ypos());
    }
}
