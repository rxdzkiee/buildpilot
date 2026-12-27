package dev.buildpilot;

import dev.buildpilot.mixin.KeyMappingAccessor;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Routes actions through the player's configured vanilla mouse/keyboard bindings. */
final class NativeInput {
    private NativeInput() {}

    static void holdAttack(Minecraft mc) {
        if (!mc.options.keyAttack.isDown()) {
            KeyMapping.click(((KeyMappingAccessor) (Object) mc.options.keyAttack).getBuildPilotBoundKey());
        }
        mc.options.keyAttack.setDown(true);
    }

    static void releaseAttack(Minecraft mc) {
        mc.options.keyAttack.setDown(false);
    }

    static void clickAttack(Minecraft mc) {
        KeyMapping.click(((KeyMappingAccessor) (Object) mc.options.keyAttack).getBuildPilotBoundKey());
    }

    static void clickUse(Minecraft mc) {
        KeyMapping.click(((KeyMappingAccessor) (Object) mc.options.keyUse).getBuildPilotBoundKey());
    }

    static void holdUse(Minecraft mc) {
        if (!mc.options.keyUse.isDown()) {
            KeyMapping.click(((KeyMappingAccessor) (Object) mc.options.keyUse).getBuildPilotBoundKey());
        }
        mc.options.keyUse.setDown(true);
    }

    static void releaseUse(Minecraft mc) {
        mc.options.keyUse.setDown(false);
    }

    /** Queues the player's configured inventory key through vanilla key mapping. */
    static void clickInventory(Minecraft mc) {
        KeyMapping.click(((KeyMappingAccessor) (Object) mc.options.keyInventory).getBuildPilotBoundKey());
    }
}
