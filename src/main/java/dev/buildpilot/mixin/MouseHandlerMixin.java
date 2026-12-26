package dev.buildpilot.mixin;

import dev.buildpilot.Pilot;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public class MouseHandlerMixin {
    /** Runs once per rendered frame, so the head turns smoothly and not in 20 steps a second. */
    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
    private void buildpilot$turnHead(CallbackInfo ci) {
        Pilot.frame();
    }
}
