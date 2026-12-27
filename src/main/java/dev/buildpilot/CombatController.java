package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;
import java.util.List;

/** Survival equipment and nearby-hostile controller. Actions use vanilla key mappings. */
final class CombatController {
    private static boolean active;
    private static int previousSelectedSlot = -1;
    private static int combatSelectedSlot = -1;
    private static int swappedWeaponSource = -1;
    private static long lastArmorTick = Long.MIN_VALUE / 2;
    private static long lastAttackTick;

    private CombatController() {}

    static void maintainEquipment(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        LocalPlayer player = mc.player;
        if (player.hasInfiniteMaterials()) {
            if (active) release(mc);
            return;
        }
        long now = mc.level.getGameTime();

        // Armor swaps are infrequent, but the offhand decision is checked every tick so a totem
        // can be moved into place immediately after health drops.
        if (Pilot.CONFIG.autoArmor && now - lastArmorTick >= 20) {
            lastArmorTick = now;
            equipBestArmor(mc, player);
        }
        if (Pilot.CONFIG.autoTotem || Pilot.CONFIG.autoShield) maintainOffhand(mc, player);
    }

    /** Returns true while a hostile mob is close enough that building should yield. */
    static boolean tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) return false;
        if (player.hasInfiniteMaterials()) {
            if (active) release(mc);
            return false;
        }
        if (!Pilot.CONFIG.autoCombat) {
            if (active) release(mc);
            return false;
        }

        List<LivingEntity> nearby = mc.level.getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().inflate(9.0), mob -> mob instanceof Enemy && mob.isAlive());
        LivingEntity threat = nearby.stream()
                .min(Comparator.comparingDouble(m -> threatScore(m, player)))
                .orElse(null);
        if (threat == null) {
            if (active) release(mc);
            return false;
        }

        if (!active) {
            active = true;
            ensureCombatWeapon(mc, player);
        }
        Pilot.pauseForCombat(mc);
        NativeInput.releaseAttack(mc);
        AimController.lookAt(player, threat.getBoundingBox().getCenter(), 16.0f, 12.0f);

        double distance = Math.sqrt(threat.distanceToSqr(player));
        boolean creeper = threat instanceof Creeper;
        boolean shield = Pilot.CONFIG.autoShield && player.getOffhandItem().is(Items.SHIELD);
        boolean criticalHealth = player.getHealth() <= Math.max(4.0f, Pilot.CONFIG.minHealth);
        boolean retreat = creeper && distance < 5.2 || criticalHealth;
        boolean block = shield && (criticalHealth || (creeper && distance < 6.0)
                || (!creeper && distance > 3.8));

        double yaw = Math.toRadians(player.getYRot());
        double forwardX = -Math.sin(yaw);
        double forwardZ = Math.cos(yaw);
        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);

        boolean canForward = safeStep(mc, player, forwardX, forwardZ);
        boolean canBackward = safeStep(mc, player, -forwardX, -forwardZ);
        boolean canLeft = safeStep(mc, player, -rightX, -rightZ);
        boolean canRight = safeStep(mc, player, rightX, rightZ);

        boolean moveForward = !retreat && distance > (creeper ? 5.8 : 2.8) && canForward;
        boolean moveBackward = retreat && canBackward;
        if (creeper && distance >= 5.2 && distance <= 5.8) {
            moveForward = false;
            moveBackward = false;
        }
        mc.options.keyUp.setDown(moveForward);
        mc.options.keyDown.setDown(moveBackward);
        mc.options.keySprint.setDown(moveForward && distance > 4.5 && !block);
        mc.options.keyJump.setDown(false);

        if (block) {
            mc.options.keyLeft.setDown(false);
            mc.options.keyRight.setDown(false);
            NativeInput.holdUse(mc);
            Pilot.status = criticalHealth ? "Retreating behind shield" : "Blocking with shield";
            return true;
        }
        NativeInput.releaseUse(mc);

        // Controlled side-steps are only allowed when the predicted landing cell is safe.
        boolean meleeRange = distance <= 3.5 && !creeper && !criticalHealth;
        boolean strafeLeft = meleeRange && canLeft && (mc.level.getGameTime() / 10 % 2 == 0);
        boolean strafeRight = meleeRange && canRight && !strafeLeft;
        mc.options.keyLeft.setDown(strafeLeft);
        mc.options.keyRight.setDown(strafeRight);

        if (criticalHealth) {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            Pilot.status = "Retreating to recover health";
            return true;
        }

        // Vanilla's attack mapping handles the swing; wait for a full cooldown and a real crosshair hit.
        if (distance <= 3.5 && mc.crosshairPickEntity == threat
                && player.getAttackStrengthScale(0.5f) >= 0.95f) {
            long now = mc.level.getGameTime();
            if (now - lastAttackTick >= 4) {
                NativeInput.clickAttack(mc);
                lastAttackTick = now;
            }
            Pilot.status = "Fighting nearby " + threat.getType().getDescription().getString();
        } else if (retreat) {
            Pilot.status = "Avoiding a nearby creeper";
        } else {
            Pilot.status = "Approaching nearby " + threat.getType().getDescription().getString();
        }
        return true;
    }

    private static double threatScore(LivingEntity mob, LocalPlayer player) {
        double distance = mob.distanceToSqr(player);
        // Creepers are given an urgency bonus because their threat is proximity-based.
        return mob instanceof Creeper ? distance * 0.55 : distance;
    }

    /** Prevents melee pursuit or strafing from walking straight off a ledge or into lava. */
    private static boolean safeStep(Minecraft mc, LocalPlayer player, double dx, double dz) {
        BlockPos next = BlockPos.containing(player.getX() + dx * 0.8, player.getY() + 0.05,
                player.getZ() + dz * 0.8);
        if (player.isInWater()) {
            return mc.level.getBlockState(next).getFluidState().is(net.minecraft.tags.FluidTags.WATER)
                    && !mc.level.getBlockState(next).getFluidState().is(net.minecraft.tags.FluidTags.LAVA);
        }
        // Allow level ground, a single step up, or a one-block drop. Deeper drops and
        // unsupported cells are rejected. PathFinder also excludes lava, magma and fire.
        return PathFinder.standable(mc.level, next)
                || PathFinder.standable(mc.level, next.above())
                || PathFinder.standable(mc.level, next.below());
    }

    /** Keeps a little distance from nearby hostiles while food temporarily occupies the main hand. */
    static void retreatWhileEating(Minecraft mc) {
        if (mc.player == null || mc.level == null || !Pilot.CONFIG.autoCombat) return;
        LocalPlayer player = mc.player;
        LivingEntity threat = mc.level.getEntitiesOfClass(LivingEntity.class,
                        player.getBoundingBox().inflate(7.0), mob -> mob instanceof Enemy && mob.isAlive())
                .stream().min(Comparator.comparingDouble(m -> threatScore(m, player))).orElse(null);
        if (threat == null) return;
        AimController.lookAt(player, threat.getBoundingBox().getCenter(), 14.0f, 10.0f);
        double yaw = Math.toRadians(player.getYRot());
        double backX = Math.sin(yaw);
        double backZ = -Math.cos(yaw);
        double distance = Math.sqrt(threat.distanceToSqr(player));
        boolean retreat = distance < 6.0 && safeStep(mc, player, backX, backZ);
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(retreat);
        mc.options.keySprint.setDown(retreat && distance < 4.0);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
    }

    static void release(Minecraft mc) {
        if (mc == null) return;
        active = false;
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        NativeInput.releaseAttack(mc);
        NativeInput.releaseUse(mc);
        restoreCombatWeapon(mc);
    }

    private static void ensureCombatWeapon(Minecraft mc, LocalPlayer player) {
        previousSelectedSlot = player.getInventory().getSelectedSlot();
        combatSelectedSlot = previousSelectedSlot;
        swappedWeaponSource = -1;
        ItemStack held = player.getMainHandItem();
        int heldScore = weaponScore(held);
        var inventory = player.getInventory().getNonEquipmentItems();
        int bestIndex = -1;
        int bestScore = heldScore;
        for (int i = 0; i < inventory.size(); i++) {
            int score = weaponScore(inventory.get(i));
            if (score > bestScore) {
                bestScore = score;
                bestIndex = i;
            }
        }
        if (bestIndex >= 0 && InventoryHelper.swapInventoryItemToSelectedHotbar(mc, player, bestIndex)) {
            combatSelectedSlot = player.getInventory().getSelectedSlot();
            if (bestIndex >= 9) swappedWeaponSource = bestIndex;
        }
    }

    private static void restoreCombatWeapon(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || previousSelectedSlot < 0) {
            clearWeaponRestore();
            return;
        }
        // Restore only if the player has not manually selected another hotbar slot.
        if (player.getInventory().getSelectedSlot() == combatSelectedSlot) {
            if (swappedWeaponSource >= 9) {
                InventoryHelper.restoreSwap(mc, player, swappedWeaponSource, previousSelectedSlot);
            }
            player.getInventory().setSelectedSlot(previousSelectedSlot);
        }
        clearWeaponRestore();
    }

    private static void clearWeaponRestore() {
        previousSelectedSlot = -1;
        combatSelectedSlot = -1;
        swappedWeaponSource = -1;
    }

    static boolean shouldRestockArmor(LocalPlayer player, ItemStack candidate) {
        int part = armorPart(candidate);
        if (part < 0) return false;
        int best = armorScore(player.inventoryMenu.getSlot(InventoryMenu.ARMOR_SLOT_START + part).getItem(), part);
        for (ItemStack held : player.getInventory().getNonEquipmentItems()) {
            best = Math.max(best, armorScore(held, part));
        }
        return armorScore(candidate, part) > best;
    }

    static boolean shouldRestockWeapon(LocalPlayer player, ItemStack candidate) {
        int candidateScore = weaponScore(candidate);
        if (candidateScore == 0) return false;
        int best = weaponScore(player.getMainHandItem());
        for (ItemStack held : player.getInventory().getNonEquipmentItems()) {
            best = Math.max(best, weaponScore(held));
        }
        return candidateScore > best;
    }

    private static int armorPart(ItemStack stack) {
        for (int part = 0; part < 4; part++) {
            if (armorScore(stack, part) > 0) return part;
        }
        return -1;
    }

    private static int weaponScore(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        var item = stack.getItem();
        int tier = item == Items.NETHERITE_SWORD ? 60 : item == Items.NETHERITE_AXE ? 58
                : item == Items.DIAMOND_SWORD ? 50 : item == Items.DIAMOND_AXE ? 48
                : item == Items.IRON_SWORD ? 40 : item == Items.IRON_AXE ? 38
                : item == Items.STONE_SWORD ? 30 : item == Items.STONE_AXE ? 28
                : item == Items.GOLDEN_SWORD ? 20 : item == Items.GOLDEN_AXE ? 18
                : item == Items.WOODEN_SWORD ? 10 : item == Items.WOODEN_AXE ? 8 : 0;
        if (tier == 0) return 0;
        int durability = stack.isDamageableItem()
                ? Math.max(0, (stack.getMaxDamage() - stack.getDamageValue()) * 9
                        / Math.max(1, stack.getMaxDamage())) : 9;
        return tier * 10 + durability;
    }

    private static void maintainOffhand(Minecraft mc, LocalPlayer player) {
        ItemStack offhand = player.getOffhandItem();
        boolean lowHealth = player.getHealth() <= Math.max(1, Pilot.CONFIG.minHealth + 2);
        if (lowHealth && Pilot.CONFIG.autoTotem && !offhand.is(Items.TOTEM_OF_UNDYING)) {
            int totem = findItem(player, Items.TOTEM_OF_UNDYING);
            if (totem >= 0) {
                InventoryHelper.swapIntoOffhand(mc, player, totem);
                return;
            }
        }
        if (!lowHealth && Pilot.CONFIG.autoShield && !offhand.is(Items.SHIELD)) {
            int shield = findItem(player, Items.SHIELD);
            if (shield >= 0) InventoryHelper.swapIntoOffhand(mc, player, shield);
        }
    }

    private static int findItem(LocalPlayer player, net.minecraft.world.item.Item item) {
        var inventory = player.getInventory().getNonEquipmentItems();
        for (int i = 0; i < inventory.size(); i++) {
            if (inventory.get(i).is(item)) return i;
        }
        return -1;
    }

    private static void equipBestArmor(Minecraft mc, LocalPlayer player) {
        int start = InventoryMenu.ARMOR_SLOT_START;
        var inventory = player.getInventory().getNonEquipmentItems();
        for (int armorPart = 0; armorPart < 4; armorPart++) {
            int menuSlot = start + armorPart;
            ItemStack equipped = player.inventoryMenu.getSlot(menuSlot).getItem();
            int currentScore = armorScore(equipped, armorPart);
            int bestIndex = -1;
            int bestScore = currentScore;
            for (int i = 0; i < inventory.size(); i++) {
                ItemStack candidate = inventory.get(i);
                int score = armorScore(candidate, armorPart);
                if (score > bestScore) {
                    bestScore = score;
                    bestIndex = i;
                }
            }
            if (bestIndex >= 0) InventoryHelper.equipArmor(mc, player, bestIndex, menuSlot);
        }
    }

    /** Material tier plus remaining durability; zero means the item is not for this armor slot. */
    private static int armorScore(ItemStack stack, int part) {
        if (stack.isEmpty()) return 0;
        var item = stack.getItem();
        int tier = switch (part) {
            case 0 -> item == Items.NETHERITE_HELMET ? 6 : item == Items.DIAMOND_HELMET ? 5
                    : item == Items.IRON_HELMET ? 4 : item == Items.CHAINMAIL_HELMET ? 3
                    : item == Items.TURTLE_HELMET ? 3 : item == Items.GOLDEN_HELMET ? 2
                    : item == Items.LEATHER_HELMET ? 1 : 0;
            case 1 -> item == Items.NETHERITE_CHESTPLATE ? 6 : item == Items.DIAMOND_CHESTPLATE ? 5
                    : item == Items.IRON_CHESTPLATE ? 4 : item == Items.CHAINMAIL_CHESTPLATE ? 3
                    : item == Items.GOLDEN_CHESTPLATE ? 2 : item == Items.LEATHER_CHESTPLATE ? 1 : 0;
            case 2 -> item == Items.NETHERITE_LEGGINGS ? 6 : item == Items.DIAMOND_LEGGINGS ? 5
                    : item == Items.IRON_LEGGINGS ? 4 : item == Items.CHAINMAIL_LEGGINGS ? 3
                    : item == Items.GOLDEN_LEGGINGS ? 2 : item == Items.LEATHER_LEGGINGS ? 1 : 0;
            case 3 -> item == Items.NETHERITE_BOOTS ? 6 : item == Items.DIAMOND_BOOTS ? 5
                    : item == Items.IRON_BOOTS ? 4 : item == Items.CHAINMAIL_BOOTS ? 3
                    : item == Items.GOLDEN_BOOTS ? 2 : item == Items.LEATHER_BOOTS ? 1 : 0;
            default -> 0;
        };
        if (tier == 0) return 0;
        int durability = stack.isDamageableItem()
                ? Math.max(0, (stack.getMaxDamage() - stack.getDamageValue()) * 10
                        / Math.max(1, stack.getMaxDamage())) : 10;
        return tier * 100 + durability;
    }
}
