package dev.buildpilot;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Positions saved in the config as "dimension|x|y|z". */
final class Spots {
    static String key(Level level, BlockPos p) {
        return level.dimension().identifier() + "|" + p.getX() + "|" + p.getY() + "|" + p.getZ();
    }

    /** The position, or null if it is in another dimension or unreadable. */
    static BlockPos here(Level level, String key) {
        String[] part = key.split("\\|");
        if (part.length != 4 || !part[0].equals(level.dimension().identifier().toString())) return null;
        try {
            return new BlockPos(Integer.parseInt(part[1]), Integer.parseInt(part[2]), Integer.parseInt(part[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
