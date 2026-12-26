package dev.buildpilot;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Chooses which blocks may be used for temporary pillars, bridges and stairs. */
public class BlocksScreen extends Screen {
    private final Screen parent;
    private EditBox input;
    private String message = "Click a block to remove it";

    public BlocksScreen(Screen parent) {
        super(Component.literal("Temporary blocks"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Config c = Pilot.CONFIG;
        int x = width / 2 - 154;
        input = new EditBox(font, x, 46, 204, 20, Component.literal("Block id"));
        input.setMaxLength(100);
        addRenderableWidget(input);
        button(x + 208, 46, 100, "Add id", () -> add(input.getValue().trim()));
        button(x, 70, 152, "Add block in hand", () -> {
            if (minecraft.player == null) return;
            if (minecraft.player.getMainHandItem().getItem() instanceof BlockItem item) {
                add(BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString());
            } else {
                message = "Hold a block first";
            }
        });
        button(x + 156, 70, 152, "Max per route: " + c.maxTemp, () -> {
            c.maxTemp = c.maxTemp >= 64 ? 8 : c.maxTemp + 8;
            c.save();
            rebuildWidgets();
        });
        for (int i = 0; i < c.tempBlocks.size() && i < 10; i++) {
            String id = c.tempBlocks.get(i);
            button(x + i % 2 * 156, 98 + i / 2 * 22, 152, id.replace("minecraft:", ""), () -> {
                c.tempBlocks.remove(id);
                c.save();
                rebuildWidgets();
            });
        }
        button(width / 2 - 100, 212, 200, "Back", this::onClose);
    }

    private void add(String text) {
        Identifier id = Identifier.tryParse(text);
        if (text.isEmpty() || id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
            message = "Unknown block: " + text;
            return;
        }
        Block block = BuiltInRegistries.BLOCK.getValue(id);
        BlockState state = block.defaultBlockState();
        if (block instanceof FallingBlock || state.hasBlockEntity()
                || !state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
            message = "Use a solid full block that does not fall";
            return;
        }
        Config c = Pilot.CONFIG;
        if (c.tempBlocks.contains(id.toString())) message = "Already in the list";
        else if (c.tempBlocks.size() >= 10) message = "The list is full, remove one first";
        else {
            c.tempBlocks.add(id.toString());
            c.save();
            message = "Added " + id;
            rebuildWidgets();
        }
    }

    private void button(int x, int y, int w, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> action.run()).bounds(x, y, w, 20).build());
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, title, width / 2, 20, 0xFFFFFFFF);
        g.centeredText(font, message, width / 2, 34, 0xFFAAAAAA);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
