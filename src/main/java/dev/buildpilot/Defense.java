package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.function.Predicate;

/** Pauses building to deal with hostile mobs: melee, shield or totem, and ranged weapons. */
final class Defense {
    private enum Use { NONE, BLOCK, DRAW }
    private enum Hand { READY, WAIT, NONE }

    private static final Set<String> NEVER = Set.of("warden", "wither", "ender_dragon");
    /** Left alone until they are attacking. */
    private static final Set<String> NEUTRAL = Set.of("enderman", "zombified_piglin", "piglin", "spider", "cave_spider");
    private static final Set<String> SHOOTERS = Set.of("skeleton", "stray", "bogged", "parched", "pillager",
            "piglin", "illusioner");

    private static boolean engaged, fetching, totemMode;
    private static Use use = Use.NONE;
    private static Mob target;
    private static Vec3 anchor = Vec3.ZERO;
    private static int clock, linger, attackWait, shotWait, swapWait, stall, stashSlot = -1;
    private static int offhandRetry, pathAge;
    private static double closest;
    private static Deque<PathFinder.Step> chase, escape;
    private static int escapeAge;
    /** Mobs that could not be reached or shot, and when to look at them again. */
    private static final Map<Integer, Integer> ignored = new HashMap<>();

    static void reset() {
        engaged = fetching = totemMode = false;
        use = Use.NONE;
        target = null;
        chase = escape = null;
        escapeAge = 0;
        stashSlot = -1;
        linger = attackWait = shotWait = swapWait = stall = offhandRetry = 0;
        ignored.clear();
    }

    static boolean engaged() { return engaged; }

    static boolean threatened(Minecraft mc, LocalPlayer player, double range) {
        return threats(mc, player).stream().anyMatch(m -> player.distanceTo(m) <= range);
    }

    /** Puts away the shield or bow so something else can use the button. True once free. */
    static boolean freeHands(Minecraft mc, LocalPlayer player) {
        if (!cancelDraw(mc, player)) return false;
        if (use == Use.BLOCK) lower(mc, player);
        return !player.isUsingItem();
    }

    /** True if defense used this tick, so building must wait. */
    static boolean tick(Minecraft mc, LocalPlayer player) {
        clock++;
        if (attackWait > 0) attackWait--;
        if (shotWait > 0) shotWait--;
        if (swapWait > 0) swapWait--;
        Config c = Pilot.CONFIG;
        // A menu opened by the player pauses everything, as it does for building.
        if (mc.gui.screen() != null && !Backpack.active()) return false;
        if (!c.defense) {
            if (engaged) end(mc);
            return false;
        }

        List<Mob> threats = threats(mc, player);
        Projectile incoming = c.shield ? incoming(mc, player) : null;
        boolean danger = !threats.isEmpty() || incoming != null;

        if (Backpack.active()) {
            if (!danger) return false;
            // Restocking for building can wait; our own fetch is left to finish.
            if (!fetching && !threats.isEmpty() && player.distanceTo(threats.get(0)) < 6) Backpack.reset(mc);
            else {
                Backpack.tick(mc);
                return true;
            }
        }
        fetching = false;

        if (!danger) {
            if (!engaged) return prepare(mc, player);
            if (!cancelDraw(mc, player)) return true;
            if (--linger > 0) return true;
            end(mc);
            return false;
        }
        if (!engaged) begin(mc, player, threats);
        linger = 10;
        fight(mc, player, threats, incoming);
        return true;
    }

    private static void begin(Minecraft mc, LocalPlayer player, List<Mob> threats) {
        Pilot.release();
        BuildPrint.setPrinter(false);
        engaged = true;
        escape = null;
        escapeAge = 10;
        anchor = player.position();
        target = null;
        stall = 0;
        Pilot.status = "Defending";
        if (!threats.isEmpty()) Pilot.say("Defending against " + threats.get(0).getName().getString() + ".");
    }

    private static void end(Minecraft mc) {
        engaged = false;
        target = null;
        chase = null;
        Pilot.release();
        use = Use.NONE;
        Pilot.status = "Running";
        Pilot.resume();
    }

    private static String id(Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
    }

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    /** Hostile mobs in range and in sight, nearest first. Players and named mobs are never included. */
    private static List<Mob> threats(Minecraft mc, LocalPlayer player) {
        List<Mob> found = new ArrayList<>();
        int range = Pilot.CONFIG.detectRange;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Mob mob) || !(e instanceof Enemy) || !mob.isAlive() || mob.hasCustomName()) continue;
            double distance = player.distanceTo(mob);
            if (distance > range || Math.abs(mob.getY() - player.getY()) > 6) continue;
            String type = id(mob);
            if (NEVER.contains(type) || NEUTRAL.contains(type) && !mob.isAggressive()) continue;
            Integer until = ignored.get(mob.getId());
            if (until != null && clock < until && distance > 4) continue;
            if (!player.hasLineOfSight(mob)) continue;
            found.add(mob);
        }
        found.sort(Comparator.comparingDouble(player::distanceTo));
        return found;
    }

    /** A projectile in flight that will pass through us. */
    private static Projectile incoming(Minecraft mc, LocalPlayer player) {
        Vec3 body = player.position().add(0, 1, 0);
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Projectile p) || p.getOwner() == player || e.distanceTo(player) > 16) continue;
            // Measured movement, so arrows stuck in the ground do not count.
            Vec3 move = new Vec3(e.getX() - e.xo, e.getY() - e.yo, e.getZ() - e.zo);
            if (move.lengthSqr() < 0.09) continue;
            Vec3 to = body.subtract(e.position());
            double along = to.dot(move.normalize());
            if (along > 0 && to.lengthSqr() - along * along < 1.7) return p;
        }
        return null;
    }

    private static void fight(Minecraft mc, LocalPlayer player, List<Mob> threats, Projectile incoming) {
        boolean scaffold = Pilot.onScaffold();
        mc.options.keyShift.setDown(scaffold);
        Mob next = threats.isEmpty() ? null : threats.get(0);
        if (next != target) {
            target = next;
            chase = null;
            pathAge = 10;
            stall = 0;
            closest = Double.MAX_VALUE;
        }

        if (offhand(mc, player) == Hand.WAIT) { stopMoving(mc); return; }

        double distance = target == null ? Double.MAX_VALUE : player.distanceTo(target);
        boolean shieldUp = Pilot.CONFIG.shield && player.getOffhandItem().is(Items.SHIELD)
                && !player.getCooldowns().isOnCooldown(player.getOffhandItem());
        boolean aimedAt = threats.stream().anyMatch(m -> player.distanceTo(m) > 3.5 && SHOOTERS.contains(id(m))
                && (m.isUsingItem() || CrossbowItem.isCharged(m.getMainHandItem())));

        // An arrow on its way comes before everything else.
        if (incoming != null && shieldUp) {
            stopMoving(mc);
            Head.lookAt(player, incoming.position());
            block(mc, player);
            return;
        }
        if (target == null) { stopMoving(mc); lower(mc, player); return; }

        if (distance < closest - 0.5) {
            closest = distance;
            stall = 0;
        }
        if (++stall > 200 && distance > 4) {
            ignored.put(target.getId(), clock + 600);
            stopMoving(mc);
            lower(mc, player);
            return;
        }

        if (Pilot.CONFIG.flee && !scaffold
                && player.getHealth() + player.getAbsorptionAmount() <= Pilot.CONFIG.fleeHealth
                && flee(mc, player, threats)) return;

        boolean spear = holdingSpear(player);
        boolean inMelee = player.getEyePosition().distanceTo(nearestPoint(player, target)) <= (spear ? 4.3 : 3.0);
        if (!inMelee && distance > 5 && !(aimedAt && use != Use.DRAW && shieldUp) && shoot(mc, player, threats)) {
            stopMoving(mc);
            return;
        }
        if (!cancelDraw(mc, player)) return;

        Hand weapon = melee(mc, player, distance);
        if (weapon == Hand.WAIT) { stopMoving(mc); return; }

        boolean charged = player.getAttackStrengthScale(0.5f) >= 0.95f;
        if (inMelee) {
            chase = null;
            pathAge = 10;
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            Head.lookAt(player, target.getBoundingBox().getCenter());
            backAway(mc, player, scaffold, distance, charged);
            boolean onTarget = mc.hitResult instanceof EntityHitResult hit && threats.contains(hit.getEntity());
            if (charged && onTarget) {
                // Attacks are ignored while the shield is up, so lower it and swing next tick.
                if (use != Use.NONE || player.isUsingItem()) { lower(mc, player); return; }
                if (attackWait == 0) {
                    Input.tap(mc.options.keyAttack);
                    attackWait = 4;
                    stall = 0;
                }
            } else if (shieldUp && !charged) {
                block(mc, player);
            } else {
                lower(mc, player);
            }
            return;
        }

        mc.options.keyDown.setDown(false);
        boolean mayChase = Pilot.CONFIG.chase && !scaffold && target.position().distanceTo(anchor)
                <= Pilot.CONFIG.detectRange + 2;
        if (!(mayChase && chase(mc, player))) {
            stopMoving(mc);
            Head.lookAt(player, target.getBoundingBox().getCenter());
        }
        if (shieldUp && (aimedAt || distance < 4.5)) block(mc, player);
        else lower(mc, player);
    }

    private static Vec3 nearestPoint(LocalPlayer player, Entity e) {
        Vec3 eye = player.getEyePosition();
        var box = e.getBoundingBox();
        return new Vec3(Math.clamp(eye.x, box.minX, box.maxX), Math.clamp(eye.y, box.minY, box.maxY),
                Math.clamp(eye.z, box.minZ, box.maxZ));
    }

    private static void stopMoving(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    /** Steps back from a creeper between hits, only onto safe ground. */
    private static void backAway(Minecraft mc, LocalPlayer player, boolean scaffold, double distance, boolean charged) {
        boolean creeper = !charged && distance < 3 && id(target).equals("creeper");
        // A spear cannot hit something right against us.
        boolean tooClose = holdingSpear(player) && distance < 2.2;
        boolean wanted = !scaffold && (creeper || tooClose) && Head.yawError(player) < 30f;
        if (wanted) {
            double yaw = Math.toRadians(player.getYRot());
            BlockPos behind = BlockPos.containing(player.getX() + Math.sin(yaw), player.getY() + 0.2,
                    player.getZ() - Math.cos(yaw));
            wanted = PathFinder.standable(mc.level, behind);
        }
        mc.options.keyDown.setDown(wanted);
    }

    private static boolean holdingSpear(LocalPlayer player) {
        return id(player.getMainHandItem()).endsWith("_spear");
    }

    /** Runs to somewhere well clear of every threat. False if there is no way out. */
    private static boolean flee(Minecraft mc, LocalPlayer player, List<Mob> threats) {
        if (!cancelDraw(mc, player)) return true;
        lower(mc, player);
        if (++escapeAge >= 10) {
            Vec3 away = player.position().subtract(target.position()).multiply(1, 0, 1).normalize().scale(16);
            BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
            escape = PathFinder.find(mc.level, feet, BlockPos.containing(player.position().add(away)),
                    p -> threats.stream().allMatch(m -> Vec3.atBottomCenterOf(p).distanceTo(m.position()) >= 14),
                    0, p -> false, true);
            escapeAge = 0;
        }
        if (escape == null || escape.isEmpty()) return false;
        mc.options.keyDown.setDown(false);
        if (Pilot.moveTo(mc, player, escape.peekFirst().to(), false)) escape.pollFirst();
        return true;
    }

    /** Walks toward the target without placing blocks or making drops it cannot climb back. */
    private static boolean chase(Minecraft mc, LocalPlayer player) {
        if (++pathAge >= 10) {
            Mob mob = target;
            BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
            chase = PathFinder.find(mc.level, feet, mob.blockPosition(),
                    p -> Vec3.atBottomCenterOf(p).distanceTo(mob.position()) <= 2.0, 0, p -> false, true);
            pathAge = 0;
        }
        if (chase == null || chase.isEmpty()) return false;
        if (Pilot.moveTo(mc, player, chase.peekFirst().to(), false)) chase.pollFirst();
        return true;
    }

    // ---- shield and totem ----

    private static void block(Minecraft mc, LocalPlayer player) {
        if (!cancelDraw(mc, player)) return;
        // A block or a bow in the main hand would be used instead of the shield.
        if (!quiet(player.getMainHandItem())) {
            int slot = quietSlot(player);
            if (slot < 0 || Pilot.select(mc, player, slot) == 0) return;
        }
        // Do not open a chest or door instead of blocking.
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && Faces.needsSneak(mc.level, hit.getBlockPos())) {
            mc.options.keyShift.setDown(true);
            if (!player.isShiftKeyDown()) return;
        }
        Input.hold(mc.options.keyUse);
        use = Use.BLOCK;
    }

    private static boolean quiet(ItemStack s) {
        return !(s.getItem() instanceof BlockItem) && !Eat.edible(s) && !id(s).endsWith("_spear") && !s.is(Items.BOW) && !s.is(Items.CROSSBOW) && !s.is(Items.TRIDENT);
    }

    private static int quietSlot(LocalPlayer player) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        for (int i = 0; i < 9; i++) if (id(items.get(i)).endsWith("_sword")) return i;
        for (int i = 0; i < 9; i++) if (quiet(items.get(i))) return i;
        return -1;
    }

    private static void lower(Minecraft mc, LocalPlayer player) {
        if (use == Use.DRAW && !cancelDraw(mc, player)) return;
        Input.release(mc.options.keyUse);
        use = Use.NONE;
    }

    /** Letting go of a drawn bow would fire it, so a draw is cancelled by changing slot. True once safe. */
    private static boolean cancelDraw(Minecraft mc, LocalPlayer player) {
        if (use != Use.DRAW) return true;
        int selected = player.getInventory().getSelectedSlot();
        if (stashSlot >= 0 && selected == stashSlot) {
            Input.release(mc.options.keyUse);
            use = Use.NONE;
            stashSlot = -1;
            return true;
        }
        if (stashSlot < 0) {
            stashSlot = quietSlot(player);
            if (stashSlot < 0 || stashSlot == selected) stashSlot = (selected + 1) % 9;
        }
        Pilot.select(mc, player, stashSlot);
        return false;
    }

    private static int find(LocalPlayer player, Predicate<ItemStack> wanted) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        int limit = Pilot.CONFIG.inventorySwitch ? items.size() : 9;
        for (int i = 0; i < limit; i++) if (wanted.test(items.get(i))) return i;
        return -1;
    }

    /** Shield first; a totem when there is no shield, or when health is low. */
    private static Item wantedOffhand(LocalPlayer player) {
        Config c = Pilot.CONFIG;
        ItemStack off = player.getOffhandItem();
        boolean shield = c.shield && (off.is(Items.SHIELD) || find(player, s -> s.is(Items.SHIELD)) >= 0);
        boolean totem = c.totem && (off.is(Items.TOTEM_OF_UNDYING)
                || find(player, s -> s.is(Items.TOTEM_OF_UNDYING)) >= 0);
        // The gap between the two limits stops it swapping back and forth.
        if (player.getHealth() <= c.totemHealth) totemMode = true;
        else if (player.getHealth() > c.totemHealth + 4) totemMode = false;
        if (totem && (totemMode || !shield)) return Items.TOTEM_OF_UNDYING;
        return shield ? Items.SHIELD : null;
    }

    private static Hand offhand(Minecraft mc, LocalPlayer player) {
        Item item = wantedOffhand(player);
        if (item == null || player.getOffhandItem().is(item)) return Hand.READY;
        // The server has to confirm a swap; pressing again too soon would undo it.
        if (swapWait > 0) return Hand.NONE;
        int slot = find(player, s -> s.is(item));
        if (slot < 0) return Hand.NONE;
        if (!cancelDraw(mc, player)) return Hand.WAIT;
        lower(mc, player);
        if (slot < 9) {
            if (Pilot.select(mc, player, slot) != 0) {
                Input.tap(mc.options.keySwapOffhand);
                swapWait = 15;
            }
        } else {
            Backpack.fetchOffhand(mc, slot);
            fetching = true;
            swapWait = 15;
        }
        return Hand.WAIT;
    }

    /** Gets the shield or totem ready while it is calm. */
    private static boolean prepare(Minecraft mc, LocalPlayer player) {
        if (clock < offhandRetry || Pilot.onScaffold() || !player.onGround()) return false;
        Item item = wantedOffhand(player);
        if (item == null || player.getOffhandItem().is(item) || swapWait > 0) return false;
        Pilot.release();
        Hand result = offhand(mc, player);
        if (fetching || swapWait > 0) offhandRetry = clock + 100;
        return result == Hand.WAIT;
    }

    // ---- melee ----

    private static int meleeRank(ItemStack s, boolean bystanders) {
        String id = id(s);
        // A sword's sweep would also hit anything standing next to the target.
        int kind = id.endsWith("_sword") ? (bystanders ? 2 : 5) : id.endsWith("_axe") ? 4
                : id.equals("mace") || id.equals("trident") ? 3
                : Pilot.CONFIG.spears && id.endsWith("_spear") ? 1 : 0;
        if (kind == 0 || !Pilot.usable(s)) return 0;
        int material = id.startsWith("netherite") ? 6 : id.startsWith("diamond") ? 5 : id.startsWith("iron") ? 4
                : id.startsWith("copper") ? 3 : id.startsWith("stone") ? 2 : 1;
        return kind * 10 + material;
    }

    /** Best hotbar melee weapon; the inventory is used only if the hotbar has none. */
    private static Hand melee(Minecraft mc, LocalPlayer player, double distance) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        boolean bystanders = false;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof LivingEntity && e != player && !(e instanceof Enemy) && e.distanceTo(target) < 2) {
                bystanders = true;
                break;
            }
        }
        int best = -1, rank = 0;
        for (int i = 0; i < 9; i++) {
            int r = meleeRank(items.get(i), bystanders);
            if (r > rank) { best = i; rank = r; }
        }
        if (best < 0 && Pilot.CONFIG.inventorySwitch && distance > 3) {
            for (int i = 9; i < items.size(); i++) {
                int r = meleeRank(items.get(i), bystanders);
                if (r > rank) { best = i; rank = r; }
            }
            if (best >= 0) {
                lower(mc, player);
                Backpack.fetch(mc, best, List.of());
                fetching = true;
                return Hand.WAIT;
            }
        }
        if (best < 0) return Hand.NONE;
        if (player.getInventory().getSelectedSlot() != best) {
            lower(mc, player);
            Pilot.select(mc, player, best);
            return Hand.WAIT;
        }
        return Hand.READY;
    }

    // ---- ranged ----

    private static int rangedSlot(LocalPlayer player) {
        boolean arrows = player.getInventory().getNonEquipmentItems().stream().anyMatch(s -> id(s).endsWith("arrow"))
                || id(player.getOffhandItem()).endsWith("arrow");
        int slot = find(player, s -> s.is(Items.CROSSBOW) && Pilot.usable(s)
                && (arrows || CrossbowItem.isCharged(s)));
        if (slot < 0 && arrows) slot = find(player, s -> s.is(Items.BOW) && Pilot.usable(s));
        if (slot < 0 && Pilot.CONFIG.throwTrident) slot = find(player, s -> s.is(Items.TRIDENT) && Pilot.usable(s));
        return slot;
    }

    /** True if this tick went into shooting at the target. */
    private static boolean shoot(Minecraft mc, LocalPlayer player, List<Mob> threats) {
        if (!Pilot.CONFIG.ranged) return false;
        int slot = rangedSlot(player);
        if (slot < 0) return false;
        ItemStack stack = player.getInventory().getNonEquipmentItems().get(slot);
        double speed = stack.is(Items.TRIDENT) ? 2.5 : stack.is(Items.CROSSBOW) ? 3.15 : 3.0;

        Vec3 eye = player.getEyePosition().add(0, -0.1, 0);
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 velocity = new Vec3(target.getX() - target.xo, 0, target.getZ() - target.zo);
        Vec3 point = center;
        double[] aim = Ballistics.solve(eye.x, eye.y, eye.z, point.x, point.y, point.z, speed);
        for (int i = 0; i < 2 && aim != null; i++) {
            point = center.add(velocity.scale(aim[2]));
            aim = Ballistics.solve(eye.x, eye.y, eye.z, point.x, point.y, point.z, speed);
        }
        if (aim == null || !clearShot(mc, player, threats, eye, point)) return false;

        if (slot >= 9) {
            if (!cancelDraw(mc, player)) return true;
            lower(mc, player);
            Backpack.fetch(mc, slot, List.of());
            fetching = true;
            return true;
        }
        if (player.getInventory().getSelectedSlot() != slot) {
            if (!cancelDraw(mc, player)) return true;
            lower(mc, player);
            Pilot.select(mc, player, slot);
            return true;
        }
        if (use == Use.BLOCK) { lower(mc, player); return true; }

        Head.look((float) aim[0], (float) aim[1]);
        boolean lined = Head.yawError(player) < 3f && Head.pitchError(player) < 3f;
        if (stack.is(Items.CROSSBOW)) {
            if (CrossbowItem.isCharged(stack)) {
                if (use == Use.DRAW) {          // loaded: let go before pressing again
                    Input.release(mc.options.keyUse);
                    use = Use.NONE;
                    shotWait = 3;
                } else if (lined && shotWait == 0) {
                    Input.tap(mc.options.keyUse);
                    shotWait = 8;
                    stall = 0;
                }
            } else if (use == Use.DRAW && player.getTicksUsingItem() >= 30) {
                Input.release(mc.options.keyUse);
                use = Use.NONE;
                shotWait = 6;
            } else if (shotWait == 0) {
                Input.hold(mc.options.keyUse);
                use = Use.DRAW;
                stashSlot = -1;
            }
            return true;
        }
        if (use != Use.DRAW) {
            if (shotWait == 0) {
                Input.hold(mc.options.keyUse);
                use = Use.DRAW;
                stashSlot = -1;
            }
            return true;
        }
        int needed = stack.is(Items.TRIDENT) ? 12 : 21;
        if (lined && player.getTicksUsingItem() >= needed) {
            Input.release(mc.options.keyUse);
            use = Use.NONE;
            shotWait = 6;
            stall = 0;
        }
        return true;
    }

    /** No blocks, players, villagers or animals in the way. */
    private static boolean clearShot(Minecraft mc, LocalPlayer player, List<Mob> threats, Vec3 from, Vec3 to) {
        if (!player.hasLineOfSight(target)) return false;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == player || !(e instanceof LivingEntity) || threats.contains(e)) continue;
            if (e.getBoundingBox().inflate(0.6).clip(from, to).isPresent()) return false;
        }
        return true;
    }
}
