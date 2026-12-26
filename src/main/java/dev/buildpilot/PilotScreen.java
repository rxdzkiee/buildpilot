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
        button(0, 0, 64, Pilot.isRunning() ? "Stop" : "Start", () -> {
            if (Pilot.isRunning()) Pilot.stop("stopped by you");
            else { Pilot.start(); onClose(); }
        });
        button(0, 68, 64, "Defense...", () -> minecraft.gui.setScreen(new DefenseScreen(this)));
        button(0, 136, 64, "Food...", () -> minecraft.gui.setScreen(new FoodScreen(this)));
        button(1, 0, 200, "Placing: " + (c.build ? "ON" : "OFF"), () -> c.build = !c.build);
        button(2, 0, 200, "Breaking: " + (c.breaking ? "ON" : "OFF"), () -> c.breaking = !c.breaking);
        button(3, 0, 98, "Food stop: " + c.minFood, () -> c.minFood = (c.minFood + 2) % 20);
        button(3, 102, 98, "Health stop: " + c.minHealth, () -> c.minHealth = (c.minHealth + 2) % 20);
        button(4, 0, 200, "Keep tool durability: " + c.toolReserve, () -> c.toolReserve = (c.toolReserve + 5) % 55);
        button(5, 0, 200, "Turn speed: " + c.turnSpeed, () -> c.turnSpeed = c.turnSpeed >= 600 ? 120 : c.turnSpeed + 60);
        button(6, 0, 98, "By hand: " + (c.handPlace ? "ON" : "OFF"), () -> c.handPlace = !c.handPlace);
        button(6, 102, 98, "Scaffold: " + (c.scaffold ? "ON" : "OFF"), () -> c.scaffold = !c.scaffold);
        button(7, 0, 64, "Blocks...", () -> minecraft.gui.setScreen(new BlocksScreen(this)));
        button(7, 68, 64, "More...", () -> minecraft.gui.setScreen(new MoreScreen(this)));
        button(7, 136, 64, "Done", this::onClose);
    }

    private void button(int row, int dx, int w, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            Pilot.CONFIG.save();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        }).bounds(width / 2 - 100 + dx, 50 + row * 24, w, 20).build());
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
