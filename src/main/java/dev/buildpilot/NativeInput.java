package dev.buildpilot;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Routes actions through the player's configured vanilla mouse/keyboard bindings. */
final class NativeInput {
    private NativeInput() {}

    static void holdAttack(Minecraft mc) {
        if (!mc.options.keyAttack.isDown()) {
            KeyMapping.click(mc.options.keyAttack.getKey());
        }
        mc.options.keyAttack.setDown(true);
    }

    static void releaseAttack(Minecraft mc) {
        mc.options.keyAttack.setDown(false);
    }

    static void clickAttack(Minecraft mc) {
        KeyMapping.click(mc.options.keyAttack.getKey());
    }

    static void clickUse(Minecraft mc) {
        KeyMapping.click(mc.options.keyUse.getKey());
    }

    static void holdUse(Minecraft mc) {
        if (!mc.options.keyUse.isDown()) {
            KeyMapping.click(mc.options.keyUse.getKey());
        }
        mc.options.keyUse.setDown(true);
    }

    static void releaseUse(Minecraft mc) {
        mc.options.keyUse.setDown(false);
    }
}
