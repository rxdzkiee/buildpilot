package dev.buildpilot;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class PilotScreen extends Screen {
    public PilotScreen() { super(Component.literal("BuildPilot")); }

    @Override
    protected void init() {
        Config c = Pilot.CONFIG;
        button(0, 0, 200, Pilot.isRunning() ? "Stop" : "Start", () -> {
            if (Pilot.isRunning()) Pilot.stop("stopped by you");
            else { Pilot.start(); onClose(); }
        });
        button(1, 0, 200, "Placing: " + (c.build ? "ON" : "OFF"), () -> c.build = !c.build);
        button(2, 0, 200, "Breaking: " + (c.breaking ? "ON" : "OFF"), () -> c.breaking = !c.breaking);
        button(3, 0, 98, "Food stop: " + c.minFood, () -> c.minFood = (c.minFood + 2) % 20);
        button(3, 102, 98, "Health stop: " + c.minHealth, () -> c.minHealth = (c.minHealth + 2) % 20);
        button(4, 0, 200, "Keep tool durability: " + c.toolReserve, () -> c.toolReserve = (c.toolReserve + 5) % 55);
        button(5, 0, 200, "Break blocks in the way: " + (c.clearPath ? "ON" : "OFF"), () -> c.clearPath = !c.clearPath);
        button(6, 0, 200, "Mob defense: " + onOff(c.autoCombat), () -> c.autoCombat = !c.autoCombat);
        button(7, 0, 98, "Auto eat: " + onOff(c.autoEat), () -> c.autoEat = !c.autoEat);
        button(7, 102, 98, "Auto gaps: " + onOff(c.autoGap), () -> c.autoGap = !c.autoGap);
        button(8, 0, 98, "Auto armor: " + onOff(c.autoArmor), () -> c.autoArmor = !c.autoArmor);
        button(8, 102, 98, "Auto shield: " + onOff(c.autoShield), () -> c.autoShield = !c.autoShield);
        button(9, 0, 200, "Auto totem: " + onOff(c.autoTotem), () -> c.autoTotem = !c.autoTotem);
        button(10, 0, 200, "Chest restock: " + onOff(c.autoRestock), () -> c.autoRestock = !c.autoRestock);
        button(11, 0, 200, "Clear nearby blocks before placing: " + onOff(c.excavateFirst),
                () -> c.excavateFirst = !c.excavateFirst);
        button(12, 0, 200, "Cave and hole warnings: " + onOff(c.caveWarnings),
                () -> c.caveWarnings = !c.caveWarnings);
        button(13, 0, 98, "Survival setup: " + onOff(c.startupChestSetup),
                () -> c.startupChestSetup = !c.startupChestSetup);
        button(13, 102, 98, "Creative loadout: " + onOff(c.creativeAutoLoadout),
                () -> c.creativeAutoLoadout = !c.creativeAutoLoadout);
        button(14, 0, 200, "Done", this::onClose);
    }

    private static String onOff(boolean value) { return value ? "ON" : "OFF"; }

    private void button(int row, int dx, int w, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            Pilot.CONFIG.save();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        }).bounds(width / 2 - 100 + dx, 46 + row * 22, w, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, title, width / 2, 20, 0xFFFFFFFF);
        g.centeredText(font, Pilot.status, width / 2, 34, 0xFFAAAAAA);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
