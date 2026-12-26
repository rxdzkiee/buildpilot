package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.List;
import java.util.Set;

/** Eats food when hungry and golden apples when health is low, by holding the use button. */
final class Eat {
    /** Best first. Anything that poisons, starves or teleports is left out on purpose. */
    private static final List<String> FOODS = List.of("cooked_beef", "cooked_porkchop", "golden_carrot",
            "cooked_mutton", "cooked_salmon", "cooked_chicken", "rabbit_stew", "bread", "baked_potato", "cooked_cod",
            "cooked_rabbit", "mushroom_stew", "beetroot_soup", "pumpkin_pie", "apple", "carrot", "melon_slice",
            "sweet_berries", "glow_berries", "cookie", "dried_kelp", "beetroot", "potato", "beef", "porkchop",
            "mutton", "rabbit", "cod", "salmon", "honey_bottle");
    private static final Set<String> PLANTABLE = Set.of("carrot", "potato", "sweet_berries", "glow_berries");

    private static boolean session, gap, holding;
    private static Item item;
    private static int count, clock, age, held, aiming, retry, gapAgain, grace;

    static void reset() {
        session = holding = false;
        retry = gapAgain = grace = 0;
    }

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    static boolean edible(ItemStack s) {
        return FOODS.contains(id(s)) || id(s).endsWith("golden_apple");
    }

    /** Hotbar first, then the rest of the inventory; within each, the earlier name wins. */
    private static int find(LocalPlayer player, List<String> names) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        int limit = Pilot.CONFIG.foodFromInventory ? items.size() : 9;
        for (int from = 0, to = 9; from < limit; from = to, to = limit) {
            for (String name : names) {
                for (int i = from; i < to; i++) {
                    if (!items.get(i).isEmpty() && id(items.get(i)).equals(name)) return i;
                }
            }
        }
        return -1;
    }

    private static int findGap(LocalPlayer player) {
        return find(player, Pilot.CONFIG.enchantedGapples
                ? List.of("golden_apple", "enchanted_golden_apple") : List.of("golden_apple"));
    }

    /** True if hunger can still be dealt with, so there is no need to stop for it. */
    static boolean canFeed(LocalPlayer player) {
        return Pilot.CONFIG.autoEat && find(player, FOODS) >= 0;
    }

    /** True if health should come back by waiting here. */
    static boolean recovering(LocalPlayer player) {
        return Pilot.CONFIG.autoEat && (clock < grace || player.hasEffect(MobEffects.REGENERATION)
                || player.getFoodData().getFoodLevel() >= 18 || canFeed(player));
    }

    /** True if eating used this tick. */
    static boolean tick(Minecraft mc, LocalPlayer player) {
        clock++;
        Config c = Pilot.CONFIG;
        if (mc.gui.screen() != null && !Backpack.active()) {
            session = holding = false;
            return false;
        }
        if (!c.autoEat) return session && finish(mc, false);

        int hunger = player.getFoodData().getFoodLevel();
        float health = player.getHealth() + player.getAbsorptionAmount();
        boolean fighting = c.defense && (Defense.engaged() || Defense.threatened(mc, player, 8));

        if (!session) {
            if (Backpack.active() || clock < retry) return false;
            boolean needGap = c.gapples && health <= c.gapHealth && clock >= gapAgain
                    && !player.hasEffect(MobEffects.REGENERATION) && findGap(player) >= 0;
            // Plain food waits for a fight to end, unless starving.
            boolean needFood = hunger < 20 && (hunger <= c.eatAt || player.getHealth() <= 14 && hunger < 18)
                    && (!fighting || hunger <= 6) && find(player, FOODS) >= 0;
            if (!needGap && !needFood) return false;
            if (!Defense.freeHands(mc, player)) return true;
            Pilot.release();
            BuildPrint.setPrinter(false);
            session = true;
            gap = needGap;
            holding = false;
            age = aiming = 0;
        }

        // A mob up close matters more than a snack.
        if (!gap && hunger > 6 && c.defense && Defense.threatened(mc, player, 4)) return finish(mc, false);
        mc.options.keyShift.setDown(Pilot.onScaffold());
        Pilot.status = "Eating";
        if (++age > 200) return finish(mc, false);
        if (Backpack.active()) {
            Backpack.tick(mc);
            return true;
        }

        ItemStack hand = player.getMainHandItem();
        if (holding) {
            if (!hand.is(item) || hand.getCount() < count) {
                if (gap) {
                    gapAgain = clock + 100;
                    grace = clock + 40;     // the effects take a moment to arrive
                }
                finish(mc, true);
                return true;
            }
            if (++held > 80) return finish(mc, false);
            Input.hold(mc.options.keyUse);
            return true;
        }

        int slot = gap ? findGap(player) : find(player, FOODS);
        if (slot < 0) return finish(mc, false);
        if (slot >= 9) {
            Backpack.fetch(mc, slot, List.of());
            return true;
        }
        if (Pilot.select(mc, player, slot) == 0) return true;
        hand = player.getMainHandItem();

        // Look at open air if we can, so the click eats and does nothing else.
        if (!fighting && mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS && aiming++ < 20) {
            Head.look(player.getYRot(), -90f);
            return true;
        }
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            if (PLANTABLE.contains(id(hand))) return finish(mc, false);
            if (Faces.needsSneak(mc.level, hit.getBlockPos())) {
                mc.options.keyShift.setDown(true);
                if (!player.isShiftKeyDown()) return true;
            }
        }
        item = hand.getItem();
        count = hand.getCount();
        held = 0;
        holding = true;
        Input.hold(mc.options.keyUse);
        return true;
    }

    /** Ends the meal. Always returns false, so a failed try does not use up the tick. */
    private static boolean finish(Minecraft mc, boolean ate) {
        if (Backpack.active()) Backpack.reset(mc);
        session = holding = false;
        if (!ate) retry = clock + 100;
        Pilot.release();
        Pilot.resume();
        Pilot.status = "Running";
        return false;
    }
}
