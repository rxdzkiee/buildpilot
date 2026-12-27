package dev.buildpilot.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads the currently configured key for vanilla attack/use bindings. */
@Mixin(value = KeyMapping.class, remap = false)
public interface KeyMappingAccessor {
    @Accessor(value = "key", remap = false)
    InputConstants.Key getBuildPilotBoundKey();

}
