package dev.buildpilot.mixin;

import dev.buildpilot.Pilot;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    /** Stops vanilla cancelling the dig because the mouse button is not held. */
    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void buildpilot$keepDigging(boolean attacking, CallbackInfo ci) {
        if (Pilot.isDigging()) ci.cancel();
    }
}
