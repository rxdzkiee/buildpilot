package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Handles emergency food and golden-apple use through the configured right-click binding. */
final class SurvivalController {
    private static boolean using;
    private static boolean startedUsing;
    private static int sourceIndex = -1;
    private static int previousSelected = -1;
    private static int usingSelectedSlot = -1;
    private static long startedAt;
    private static long retryAfter;

    private SurvivalController() {}

    /** Returns true while a native use action is being started or consumed. */
    static boolean tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) return false;
        if (player.hasInfiniteMaterials()) {
            if (using) release(mc);
            return false;
        }
        long now = mc.level.getGameTime();

        if (using) {
            if (player.isUsingItem()) {
                startedUsing = true;
                mc.options.keyUse.setDown(true);
                Pilot.pauseForSurvival(mc);
                CombatController.retreatWhileEating(mc);
                return true;
            }
            // Give vanilla a couple of ticks to process the queued mouse click.
            if (!startedUsing && now - startedAt <= 2) {
                mc.options.keyUse.setDown(true);
                Pilot.pauseForSurvival(mc);
                CombatController.retreatWhileEating(mc);
                return true;
            }
            finish(mc, player, now);
            // Re-evaluate on the next tick. A single apple or food item may not be enough
            // to get back above the configured threshold.
            return true;
        }

        if (now < retryAfter) {
            boolean stillNeedsGap = Pilot.CONFIG.autoGap
                    && player.getHealth() <= Math.max(1, Pilot.CONFIG.minHealth)
                    && findGoldenApple(player) >= 0;
            boolean stillNeedsFood = Pilot.CONFIG.autoEat
                    && player.getFoodData().getFoodLevel() <= Pilot.CONFIG.minFood
                    && findFood(player) >= 0;
            if (stillNeedsGap || stillNeedsFood) {
                Pilot.pauseForSurvival(mc);
                CombatController.retreatWhileEating(mc);
                return true;
            }
            return false;
        }
        if (player.isUsingItem()) return false;
        int healthThreshold = Math.max(1, Pilot.CONFIG.minHealth);
        if (Pilot.CONFIG.autoGap && player.getHealth() <= healthThreshold) {
            int gap = findGoldenApple(player);
            if (gap >= 0) return begin(mc, player, gap, now);
        }

        if (Pilot.CONFIG.autoEat && player.getFoodData().getFoodLevel() <= Pilot.CONFIG.minFood) {
            int food = findFood(player);
            if (food >= 0) return begin(mc, player, food, now);
        }
        return false;
    }

    private static boolean begin(Minecraft mc, LocalPlayer player, int index, long now) {
        previousSelected = player.getInventory().getSelectedSlot();
        sourceIndex = index;
        if (!InventoryHelper.swapInventoryItemToSelectedHotbar(mc, player, index)) {
            reset();
            return false;
        }
        usingSelectedSlot = player.getInventory().getSelectedSlot();
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            finish(mc, player, now);
            retryAfter = now + 20;
            return false;
        }
        using = true;
        startedUsing = false;
        startedAt = now;
        mc.options.keyUse.setDown(true);
        NativeInput.clickUse(mc);
        Pilot.pauseForSurvival(mc);
        Pilot.status = held.is(Items.GOLDEN_APPLE) || held.is(Items.ENCHANTED_GOLDEN_APPLE)
                ? "Eating a golden apple" : "Eating food";
        return true;
    }

    private static void finish(Minecraft mc, LocalPlayer player, long now) {
        mc.options.keyUse.setDown(false);
        if (sourceIndex >= 9) {
            InventoryHelper.restoreSwap(mc, player, sourceIndex, previousSelected);
        } else if (previousSelected >= 0
                && player.getInventory().getSelectedSlot() == usingSelectedSlot) {
            player.getInventory().setSelectedSlot(previousSelected);
        }
        retryAfter = now + 8;
        reset();
    }

    static void release(Minecraft mc) {
        if (mc == null || mc.player == null) {
            reset();
            return;
        }
        if (using) finish(mc, mc.player, mc.level == null ? startedAt : mc.level.getGameTime());
        else mc.options.keyUse.setDown(false);
    }

    private static void reset() {
        using = false;
        startedUsing = false;
        sourceIndex = -1;
        previousSelected = -1;
        usingSelectedSlot = -1;
        startedAt = 0;
    }

    private static int findGoldenApple(LocalPlayer player) {
        var items = player.getInventory().getNonEquipmentItems();
        // Save the rare enchanted apple unless health is critically low.
        int ordinary = -1;
        int enchanted = -1;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.is(Items.GOLDEN_APPLE) && ordinary < 0) ordinary = i;
            if (stack.is(Items.ENCHANTED_GOLDEN_APPLE) && enchanted < 0) enchanted = i;
        }
        if (player.getHealth() <= 4.0f && enchanted >= 0) return enchanted;
        return ordinary >= 0 ? ordinary : enchanted;
    }

    private static int findFood(LocalPlayer player) {
        var items = player.getInventory().getNonEquipmentItems();
        int bestIndex = -1;
        int bestNutrition = 0;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.isEmpty() || stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE)
                    || stack.is(Items.ROTTEN_FLESH) || stack.is(Items.SPIDER_EYE)
                    || stack.is(Items.PUFFERFISH) || stack.is(Items.POISONOUS_POTATO)
                    || stack.is(Items.CHICKEN) || stack.is(Items.SUSPICIOUS_STEW)) continue;
            FoodProperties food = stack.get(DataComponents.FOOD);
            // Some placeable items (notably cake) have food data but are not eaten from hand.
            if (food == null || stack.get(DataComponents.CONSUMABLE) == null
                    || !player.canEat(food.canAlwaysEat())) continue;
            int nutrition = food.nutrition();
            if (nutrition > bestNutrition) {
                bestNutrition = nutrition;
                bestIndex = i;
            }
        }
        return bestIndex;
    }
}
