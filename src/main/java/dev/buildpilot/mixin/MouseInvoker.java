package dev.buildpilot.mixin;

import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MouseHandler.class)
public interface MouseInvoker {
    @Invoker("onMove")
    void buildpilot$move(long window, double x, double y, double deltaX, double deltaY);

    @Invoker("onButton")
    void buildpilot$button(long window, MouseButtonInfo button, int action);
}
