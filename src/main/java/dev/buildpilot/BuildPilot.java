package dev.buildpilot;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import java.util.function.IntConsumer;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public class BuildPilot implements ClientModInitializer {
    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("buildpilot", "main"));
    private boolean openScreen;

    @Override
    public void onInitializeClient() {
        KeyMapping gui = key("key.buildpilot.gui", InputConstants.KEY_O);
        KeyMapping toggle = key("key.buildpilot.toggle", InputConstants.UNKNOWN.getValue());

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (gui.consumeClick()) openScreen = true;
            while (toggle.consumeClick()) {
                if (Pilot.isRunning()) Pilot.stop("stopped by you");
                else Pilot.start();
            }
            // Opened a tick later, so closing the chat does not close the menu.
            if (openScreen) {
                openScreen = false;
                mc.gui.setScreen(new PilotScreen());
            }
            Pilot.tick(mc);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("buildpilot")
                        .then(literal("start").executes(c -> { Pilot.start(); return 1; }))
                        .then(literal("stop").executes(c -> { Pilot.stop("stopped by you"); return 1; }))
                        .then(literal("status").executes(c -> { Pilot.report(); return 1; }))
                        .then(literal("gui").executes(c -> { openScreen = true; return 1; }))
                        .then(number("food", v -> Pilot.CONFIG.minFood = v))
                        .then(number("health", v -> Pilot.CONFIG.minHealth = v))
                        .then(number("reserve", v -> Pilot.CONFIG.toolReserve = v))
                        .then(literal("speed").then(argument("value", IntegerArgumentType.integer(60, 720)).executes(c -> {
                            Pilot.CONFIG.turnSpeed = IntegerArgumentType.getInteger(c, "value");
                            Pilot.CONFIG.save();
                            return 1;
                        })))
                        .then(literal("hand").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.handPlace = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))
                        .then(literal("place").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.build = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))
                        .then(literal("defense").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.defense = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))
                        .then(literal("autoeat").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.autoEat = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))
                        .then(literal("lowend").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.lowEnd = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            Pilot.say("Low-end mode " + (Pilot.CONFIG.lowEnd ? "on" : "off"));
                            return 1;
                        })))
                        .then(literal("natural").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.natural = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            Pilot.say("Natural pacing " + (Pilot.CONFIG.natural ? "on" : "off"));
                            return 1;
                        })))
                        .then(literal("chest").executes(c -> { Restock.mark(); return 1; }))
                        .then(literal("break").then(argument("on", BoolArgumentType.bool()).executes(c -> {
                            Pilot.CONFIG.breaking = BoolArgumentType.getBool(c, "on");
                            Pilot.CONFIG.save();
                            return 1;
                        })))));
    }

    private static KeyMapping key(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(
                new KeyMapping(name, InputConstants.Type.KEYBOARD, code, CATEGORY));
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
