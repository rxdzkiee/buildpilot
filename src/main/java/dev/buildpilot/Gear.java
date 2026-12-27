package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.List;

/** Puts carried armor into empty armor slots by holding it and pressing use. */
final class Gear {
    private record Piece(EquipmentSlot slot, TagKey<Item> kind) {}

    private static final List<Piece> PIECES = List.of(
            new Piece(EquipmentSlot.HEAD, ItemTags.HEAD_ARMOR), new Piece(EquipmentSlot.CHEST, ItemTags.CHEST_ARMOR),
            new Piece(EquipmentSlot.LEGS, ItemTags.LEG_ARMOR), new Piece(EquipmentSlot.FEET, ItemTags.FOOT_ARMOR));
    private static int tries, rest;

    static void reset() { tries = rest = 0; }

    /** True if putting armor on used this tick. */
    static boolean tick(Minecraft mc, LocalPlayer player) {
        if (rest > 0) { rest--; return false; }
        if (!Pilot.CONFIG.armor || !player.onGround()) return false;
        for (Piece piece : PIECES) {
            if (!player.getItemBySlot(piece.slot()).isEmpty()) continue;
            int ready = Pilot.equip(mc, player, s -> s.is(piece.kind()) && Pilot.usable(s));
            if (ready < 0) continue;
            // Give up for a while rather than standing here for ever.
            if (++tries > 60) {
                tries = 0;
                rest = 600;
                return false;
            }
            if (ready == 0) return true;
            // Look at open air, or at least at nothing that opens when clicked.
            if (mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS) {
                Head.look(player.getYRot(), -90f);
                if (!(mc.hitResult instanceof BlockHitResult hit) || Faces.needsSneak(mc.level, hit.getBlockPos())) return true;
            }
            if (tries % 10 == 0) Input.tap(mc.options.keyUse);
            return true;
        }
        tries = 0;
        return false;
    }
}
