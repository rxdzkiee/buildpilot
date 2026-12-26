package dev.buildpilot;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Settings for eating. Every change is saved at once. */
public class FoodScreen extends Screen {
    private final Screen parent;

    public FoodScreen(Screen parent) {
        super(Component.literal("Auto eat"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Config c = Pilot.CONFIG;
        button(0, "Auto eat: " + onOff(c.autoEat), () -> c.autoEat = !c.autoEat);
        button(1, "Eat at hunger: " + c.eatAt, () -> c.eatAt = c.eatAt >= 18 ? 8 : c.eatAt + 2);
        button(2, "Golden apples: " + onOff(c.gapples), () -> c.gapples = !c.gapples);
        button(3, "Golden apple at health: " + c.gapHealth,
                () -> c.gapHealth = c.gapHealth >= 18 ? 4 : c.gapHealth + 2);
        button(4, "Enchanted golden apples: " + onOff(c.enchantedGapples),
                () -> c.enchantedGapples = !c.enchantedGapples);
        button(5, "Take from inventory: " + onOff(c.foodFromInventory),
                () -> c.foodFromInventory = !c.foodFromInventory);
        button(6, "Back", this::onClose);
    }

    private static String onOff(boolean on) { return on ? "ON" : "OFF"; }

    private void button(int row, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            Pilot.CONFIG.save();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        }).bounds(width / 2 - 100, 46 + row * 24, 200, 20).build());
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, title, width / 2, 20, 0xFFFFFFFF);
        g.centeredText(font, "Health is in half hearts (20 is full)", width / 2, 32, 0xFFAAAAAA);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
