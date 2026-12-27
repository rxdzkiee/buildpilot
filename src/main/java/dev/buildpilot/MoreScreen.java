package dev.buildpilot;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Movement, breaking, restocking and escape settings. */
public class MoreScreen extends Screen {
    private final Screen parent;

    public MoreScreen(Screen parent) {
        super(Component.literal("More settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Config c = Pilot.CONFIG;
        button(0, 0, "Swimming: " + onOff(c.swim), () -> c.swim = !c.swim);
        button(0, 1, "Doors: " + onOff(c.doors), () -> c.doors = !c.doors);
        button(1, 0, "Search wide: " + c.searchWide, () -> c.searchWide = c.searchWide >= 32 ? 12 : c.searchWide + 4);
        button(1, 1, "Search high: " + c.searchHigh, () -> c.searchHigh = c.searchHigh >= 16 ? 4 : c.searchHigh + 4);
        button(2, 0, "Break by water: " + onOff(c.breakNearWater), () -> c.breakNearWater = !c.breakNearWater);
        button(2, 1, "Break containers: " + onOff(c.breakContainers), () -> c.breakContainers = !c.breakContainers);
        button(3, 0, "Flee: " + onOff(c.flee), () -> c.flee = !c.flee);
        button(3, 1, "Flee at health: " + c.fleeHealth, () -> c.fleeHealth = c.fleeHealth >= 16 ? 2 : c.fleeHealth + 2);
        button(4, 0, "Spears: " + onOff(c.spears), () -> c.spears = !c.spears);
        button(4, 1, "Restock: " + onOff(c.restock), () -> c.restock = !c.restock);
        button(5, 0, "Mark looked-at chest", Restock::mark);
        button(5, 1, "Forget chests (" + c.chests.size() + ")", () -> c.chests.clear());
        button(6, 0, "Low-end mode: " + onOff(c.lowEnd), () -> c.lowEnd = !c.lowEnd);
        button(6, 1, "Natural pacing: " + onOff(c.natural), () -> c.natural = !c.natural);
        button(7, 0, "Armor: " + onOff(c.armor), () -> c.armor = !c.armor);
        button(7, 1, "Fireworks: " + onOff(c.fireworks), () -> c.fireworks = !c.fireworks);
        button(8, 0, "Potions: " + onOff(c.potions), () -> c.potions = !c.potions);
        button(8, 1, "Back", this::onClose);
    }

    private static String onOff(boolean on) { return on ? "ON" : "OFF"; }

    private void button(int row, int column, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            Pilot.CONFIG.save();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        }).bounds(width / 2 - 154 + column * 156, 34 + row * 22, 152, 20).build());
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, title, width / 2, 20, 0xFFFFFFFF);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
