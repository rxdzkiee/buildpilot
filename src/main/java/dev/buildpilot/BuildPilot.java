package dev.buildpilot;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;
import java.util.function.IntConsumer;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class BuildPilot implements ClientModInitializer {
    private boolean openScreen;

    @Override
    public void onInitializeClient() {
        KeyMapping gui = key("key.buildpilot.gui", GLFW.GLFW_KEY_O);
        KeyMapping toggle = key("key.buildpilot.toggle", GLFW.GLFW_KEY_UNKNOWN);

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (gui.consumeClick()) openScreen = true;
            while (toggle.consumeClick()) {
                if (Pilot.isRunning()) Pilot.stop("stopped by you");
                else Pilot.start();
            }
            // Opened a tick later, so closing the chat does not close the menu.
            if (openScreen) {
                openScreen = false;
                mc.setScreen(new PilotScreen());
            }
            Pilot.tick(mc);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("buildpilot")
                        .then(literal("start").executes(c -> { Pilot.start(); return 1; }))
                        .then(literal("stop").executes(c -> { Pilot.stop("stopped by you"); return 1; }))
                        .then(literal("status").executes(c -> { Pilot.say(Pilot.status); return 1; }))
                        .then(literal("gui").executes(c -> { openScreen = true; return 1; }))
                        .then(number("food", v -> Pilot.CONFIG.minFood = v))
                        .then(number("health", v -> Pilot.CONFIG.minHealth = v))
                        .then(number("reserve", v -> Pilot.CONFIG.toolReserve = v))
                        .then(literal("place").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.build = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))
                        .then(literal("break").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.breaking = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))));
    }

    private static KeyMapping key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(
                new KeyMapping(name, InputConstants.Type.KEYSYM, code, "category.buildpilot"));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> number(String name, IntConsumer setter) {
        return literal(name).then(argument("value", IntegerArgumentType.integer(0, 100)).executes(c -> {
            setter.accept(IntegerArgumentType.getInteger(c, "value"));
            Pilot.CONFIG.save();
            Pilot.say(name + " set to " + IntegerArgumentType.getInteger(c, "value"));
            return 1;
        }));
    }
}
