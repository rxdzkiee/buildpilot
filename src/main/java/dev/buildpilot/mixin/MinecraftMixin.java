package dev.buildpilot.mixin;

import dev.buildpilot.Pilot;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    /** Vanilla ignores a held attack button while the window has no mouse focus; keep mining then. */
    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true)
    private boolean buildpilot$keepDigging(boolean attacking) {
        return attacking || Pilot.isDigging();
    }
}
