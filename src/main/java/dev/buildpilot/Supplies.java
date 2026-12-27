package dev.buildpilot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** What should be in the inventory: restock when below low, and fill up to full. */
final class Supplies {
    private Supplies() {}

    record Need(String name, Predicate<ItemStack> item, int low, int full) {
        int count(LocalPlayer player) {
            int n = 0;
            for (ItemStack s : player.getInventory().getNonEquipmentItems()) {
                if (!s.isEmpty() && item.test(s)) n += s.getCount();
            }
            ItemStack off = player.getOffhandItem();
            if (!off.isEmpty() && item.test(off)) n += off.getCount();
            return n;
        }
    }

    /** Only what the current settings and gear call for. */
    static List<Need> all(LocalPlayer player) {
        Config c = Pilot.CONFIG;
        List<Need> needs = new ArrayList<>();
        for (var block : Pilot.lacking) {
            needs.add(new Need(new ItemStack(block).getHoverName().getString(), s -> s.is(block), 1, 192));
        }
        if (c.scaffold) needs.add(new Need("temporary blocks", Pilot::isTempBlock, 16, 64));
        if (c.autoEat) {
            needs.add(new Need("food", s -> Eat.edible(s) && !id(s).endsWith("golden_apple"), 8, 32));
            if (c.gapples) needs.add(new Need("golden apples", s -> s.is(Items.GOLDEN_APPLE), 2, 8));
        }
        if (c.breaking) {
            needs.add(tool("pickaxe", s -> s.is(ItemTags.PICKAXES)));
            needs.add(tool("axe", s -> s.is(ItemTags.AXES)));
            needs.add(tool("shovel", s -> s.is(ItemTags.SHOVELS)));
        }
        if (c.defense) {
            needs.add(tool("sword", s -> s.is(ItemTags.SWORDS)));
            if (c.shield) needs.add(tool("shield", s -> s.is(Items.SHIELD)));
            if (c.totem) needs.add(new Need("totems", s -> s.is(Items.TOTEM_OF_UNDYING), 1, 3));
            boolean shooter = player.getInventory().getNonEquipmentItems().stream()
                    .anyMatch(s -> s.is(Items.BOW) || s.is(Items.CROSSBOW));
            if (c.ranged && shooter) {
                needs.add(new Need("arrows", s -> s.is(Items.ARROW) || s.is(Items.SPECTRAL_ARROW), 16, 64));
            }
        }
        return needs;
    }

    private static Need tool(String name, Predicate<ItemStack> kind) {
        return new Need(name, s -> kind.test(s) && Pilot.usable(s), 1, 1);
    }

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }
}
