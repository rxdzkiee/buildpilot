package dev.buildpilot;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Settings for fighting off hostile mobs. Every change is saved at once. */
public class DefenseScreen extends Screen {
    private final Screen parent;

    public DefenseScreen(Screen parent) {
        super(Component.literal("Mob defense"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Config c = Pilot.CONFIG;
        button(0, 0, 200, "Mob defense: " + onOff(c.defense), () -> c.defense = !c.defense);
        button(1, 0, 98, "Shield: " + onOff(c.shield), () -> c.shield = !c.shield);
        button(1, 102, 98, "Totem: " + onOff(c.totem), () -> c.totem = !c.totem);
        button(2, 0, 200, "Totem over shield at health: " + c.totemHealth,
                () -> c.totemHealth = (c.totemHealth + 2) % 20);
        button(3, 0, 98, "Ranged: " + onOff(c.ranged), () -> c.ranged = !c.ranged);
        button(3, 102, 98, "Tridents: " + onOff(c.throwTrident), () -> c.throwTrident = !c.throwTrident);
        button(4, 0, 200, "Use inventory items: " + onOff(c.inventorySwitch),
                () -> c.inventorySwitch = !c.inventorySwitch);
        button(5, 0, 98, "Chase: " + onOff(c.chase), () -> c.chase = !c.chase);
        button(5, 102, 98, "Range: " + c.detectRange,
                () -> c.detectRange = c.detectRange >= 16 ? 4 : c.detectRange + 2);
        button(6, 0, 200, "Back", this::onClose);
    }

    private static String onOff(boolean on) { return on ? "ON" : "OFF"; }

    private void button(int row, int dx, int w, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            Pilot.CONFIG.save();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        }).bounds(width / 2 - 100 + dx, 46 + row * 24, w, 20).build());
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, title, width / 2, 20, 0xFFFFFFFF);
        g.centeredText(font, "Works while BuildPilot is running", width / 2, 32, 0xFFAAAAAA);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
