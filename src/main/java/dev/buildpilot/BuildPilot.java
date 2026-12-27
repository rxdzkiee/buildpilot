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
            CreativeInventoryController.tick(mc);
            Pilot.tick(mc);
            ChestRestockController.tick(mc);
            Pilot.updateActionbar(mc);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("buildpilot")
                        .then(literal("start").executes(c -> { Pilot.start(); return 1; }))
                        .then(literal("stop").executes(c -> { Pilot.stop("stopped by you"); return 1; }))
                        .then(literal("status").executes(c -> { Pilot.say(Pilot.status); return 1; }))
                        .then(literal("help").executes(c -> { Pilot.showHelp(); return 1; }))
                        .then(literal("setup").then(literal("skip").executes(c -> { Pilot.skipStartupSetup(); return 1; })))
                        .then(literal("gui").executes(c -> { openScreen = true; return 1; }))
                        .then(number("food", v -> Pilot.CONFIG.minFood = v, 20))
                        .then(number("health", v -> Pilot.CONFIG.minHealth = v, 20))
                        .then(number("reserve", v -> Pilot.CONFIG.toolReserve = v, 55))
                        .then(booleanSetting("clearpath", v -> Pilot.CONFIG.clearPath = v))
                        .then(booleanSetting("fight", v -> Pilot.CONFIG.autoCombat = v))
                        .then(booleanSetting("autoeat", v -> Pilot.CONFIG.autoEat = v))
                        .then(booleanSetting("autogap", v -> Pilot.CONFIG.autoGap = v))
                        .then(booleanSetting("autoarmor", v -> Pilot.CONFIG.autoArmor = v))
                        .then(booleanSetting("autoshield", v -> Pilot.CONFIG.autoShield = v))
                        .then(booleanSetting("autototem", v -> Pilot.CONFIG.autoTotem = v))
                        .then(booleanSetting("restock", v -> Pilot.CONFIG.autoRestock = v))
                        .then(booleanSetting("restockblocks", v -> Pilot.CONFIG.autoRestockBlocks = v))
                        .then(booleanSetting("restockutilities", v -> Pilot.CONFIG.autoRestockUtilities = v))
                        .then(booleanSetting("excavatefirst", v -> Pilot.CONFIG.excavateFirst = v))
                        .then(booleanSetting("cavewarnings", v -> Pilot.CONFIG.caveWarnings = v))
                        .then(booleanSetting("setupchest", v -> Pilot.CONFIG.startupChestSetup = v))
                        .then(booleanSetting("creativeloadout", v -> Pilot.CONFIG.creativeAutoLoadout = v))
                        .then(literal("restocknow").executes(c -> {
                            ChestRestockController.request();
                            Pilot.say("Chest restock queued. Open a chest-style container or keep it open.");
                            return 1;
                        }))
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
        return KeyMappingHelper.registerKeyMapping(
                new KeyMapping(name, InputConstants.Type.KEYBOARD, code, CATEGORY));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> booleanSetting(String name, java.util.function.Consumer<Boolean> setter) {
        return literal(name).then(argument("on", BoolArgumentType.bool()).executes(c -> {
            boolean value = BoolArgumentType.getBool(c, "on");
            setter.accept(value);
            Pilot.CONFIG.save();
            Pilot.say(name + " " + (value ? "enabled" : "disabled"));
            return 1;
        }));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> number(String name, IntConsumer setter, int maximum) {
        return literal(name).then(argument("value", IntegerArgumentType.integer(0, maximum)).executes(c -> {
            setter.accept(IntegerArgumentType.getInteger(c, "value"));
            Pilot.CONFIG.save();
            Pilot.say(name + " set to " + IntegerArgumentType.getInteger(c, "value"));
            return 1;
        }));
    }
}
