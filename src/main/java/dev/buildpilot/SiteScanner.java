package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Incremental inspection of the nearby schematic volume for cave openings and vertical holes. */
final class SiteScanner {
    private static final int HORIZONTAL_RANGE = 20;
    private static final int VERTICAL_RANGE_UP = 8;
    private static final int VERTICAL_RANGE_DOWN = 12;
    private static final int SHELL_RANGE = 8;
    private static final int HOLE_DEPTH = 4;
    private static final int MAX_CELLS_PER_TICK = 220;
    private static final long TIME_BUDGET_NANOS = 1_200_000L;

    private record Volume(int id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                          int scanMinX, int scanMinY, int scanMinZ,
                          int scanMaxX, int scanMaxY, int scanMaxZ) {
        boolean contains(BlockPos p) {
            return p.getX() >= minX && p.getX() <= maxX
                    && p.getY() >= minY && p.getY() <= maxY
                    && p.getZ() >= minZ && p.getZ() <= maxZ;
        }

        int distanceOutside(BlockPos p) {
            int dx = p.getX() < minX ? minX - p.getX() : p.getX() > maxX ? p.getX() - maxX : 0;
            int dy = p.getY() < minY ? minY - p.getY() : p.getY() > maxY ? p.getY() - maxY : 0;
            int dz = p.getZ() < minZ ? minZ - p.getZ() : p.getZ() > maxZ ? p.getZ() - maxZ : 0;
            return Math.max(dx, Math.max(dy, dz));
        }
    }

    private static SiteScanner active;

    private final List<Volume> volumes = new ArrayList<>();
    private final Set<BlockPos> visited = new HashSet<>();
    private int volumeIndex;
    private int x, y, z;
    private boolean cursorReady;
    private boolean finished;
    private boolean caveWarned;
    private boolean holeWarned;

    private SiteScanner(Minecraft mc) {
        BlockPos center = mc.player.blockPosition();
        // Cave checks are intentionally disabled unless the player and the schematic both
        // have solid overhead cover. This prevents surface bases from being labelled as caves.
        if (mc.level.canSeeSky(center)) {
            finished = true;
            return;
        }
        String dimension = mc.level.dimension().identifier().toString();
        try {
            for (int id : BuildPrint.ids()) {
                if (!BuildPrint.visible(id) || !dimension.equals(BuildPrint.dimension(id))) continue;
                int[] b = BuildPrint.bounds(id);
                if (!validBounds(b) || !schematicIsUnderground(mc, b)) continue;

                int scanMinX = Math.max(b[0] - SHELL_RANGE, center.getX() - HORIZONTAL_RANGE);
                int scanMaxX = Math.min(b[3] + SHELL_RANGE, center.getX() + HORIZONTAL_RANGE);
                int scanMinY = Math.max(b[1] - VERTICAL_RANGE_DOWN,
                        Math.max(mc.level.getMinY(), center.getY() - VERTICAL_RANGE_DOWN));
                int scanMaxY = Math.min(b[4] + 2, center.getY() + VERTICAL_RANGE_UP);
                int scanMinZ = Math.max(b[2] - SHELL_RANGE, center.getZ() - HORIZONTAL_RANGE);
                int scanMaxZ = Math.min(b[5] + SHELL_RANGE, center.getZ() + HORIZONTAL_RANGE);

                if (scanMinX <= scanMaxX && scanMinY <= scanMaxY && scanMinZ <= scanMaxZ) {
                    volumes.add(new Volume(id, b[0], b[1], b[2], b[3], b[4], b[5],
                            scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ));
                }
            }
        } catch (RuntimeException e) {
            finished = true;
            System.err.println("[BuildPilot] Underground site scan unavailable: " + e);
        }
        if (volumes.isEmpty()) finished = true;
    }

    static void start(Minecraft mc) {
        active = Pilot.CONFIG.caveWarnings && mc != null && mc.player != null && mc.level != null
                ? new SiteScanner(mc) : null;
        if (active != null && !active.finished) {
            Pilot.say("Underground site check: scanning only because both you and the schematic are underground.");
        }
    }

    static void tick(Minecraft mc) {
        if (active == null || active.finished || !Pilot.CONFIG.caveWarnings) return;
        if (mc == null || mc.player == null || mc.level == null) {
            active = null;
            return;
        }
        // The player must remain underground for the duration of the incremental scan.
        // If they leave the cave, stop instead of continuing an inspection from the surface.
        if (mc.level.canSeeSky(mc.player.blockPosition())) {
            active = null;
            Pilot.status = "Cave inspection skipped: player is not underground";
            return;
        }
        active.advance(mc);
    }

    static void stop() { active = null; }

    static boolean isScanning() {
        return Pilot.CONFIG.caveWarnings && active != null && !active.finished;
    }

    private void advance(Minecraft mc) {
        int checked = 0;
        long started = System.nanoTime();
        try {
            while (checked < MAX_CELLS_PER_TICK && System.nanoTime() - started < TIME_BUDGET_NANOS) {
                BlockPos pos = nextPosition();
                if (pos == null) {
                    finished = true;
                    if (!caveWarned && !holeWarned) {
                        Pilot.say("Site check complete: no nearby cave opening or deep hole was detected.");
                    } else {
                        Pilot.say("Underground site check complete. Review the cave/hole warnings before building.");
                    }
                    return;
                }
                checked++;
                if (!visited.add(pos)) continue;
                inspect(mc, pos);
            }
        } catch (RuntimeException e) {
            finished = true;
            System.err.println("[BuildPilot] Underground site scan stopped: " + e);
            Pilot.say("Underground site check could not finish. Check the log before building underground.");
        }
    }

    private BlockPos nextPosition() {
        while (volumeIndex < volumes.size()) {
            Volume v = volumes.get(volumeIndex);
            if (!cursorReady) {
                x = v.scanMinX();
                y = v.scanMinY();
                z = v.scanMinZ();
                cursorReady = true;
            }
            BlockPos result = new BlockPos(x, y, z);
            if (z < v.scanMaxZ()) {
                z++;
            } else if (y < v.scanMaxY()) {
                y++;
                z = v.scanMinZ();
            } else if (x < v.scanMaxX()) {
                x++;
                y = v.scanMinY();
                z = v.scanMinZ();
            } else {
                volumeIndex++;
                cursorReady = false;
            }
            return result;
        }
        return null;
    }

    private void inspect(Minecraft mc, BlockPos pos) {
        Volume owner = null;
        boolean inside = false;
        for (Volume volume : volumes) {
            if (volume.contains(pos)) {
                owner = volume;
                inside = true;
                break;
            }
            if (volume.distanceOutside(pos) <= SHELL_RANGE && owner == null) owner = volume;
        }
        if (owner == null) return;

        // Never probe unloaded chunks: client-side placeholder air must not be reported as a cave.
        if (!mc.level.hasChunkAt(pos)) return;
        BlockState state = mc.level.getBlockState(pos);
        if (!state.isAir() || !state.getFluidState().isEmpty()) return;

        if (inside) {
            String status = BuildPrint.status(owner.id(), pos.getX(), pos.getY(), pos.getZ());
            if (!"MISSING".equals(status)) return;
            if (Pilot.itemFor(BuildPrint.expected(owner.id(), pos.getX(), pos.getY(), pos.getZ()))
                    == net.minecraft.world.item.Items.AIR) return;
        }

        boolean hole = !holeWarned && pos.getY() <= owner.minY() + 1 && looksLikeHole(mc, pos);
        if (hole) {
            holeWarned = true;
            Pilot.say("Underground warning: a deep hole or drop shaft was detected near the schematic floor. Check the footing and support blocks before entering.");
            Pilot.status = "Warning: nearby hole detected";
        } else if (!caveWarned && looksLikeCave(mc, pos)) {
            caveWarned = true;
            Pilot.say("Underground warning: a nearby cave or hollow space may touch the schematic. Inspect the surrounding walls and supports before building.");
            Pilot.status = "Warning: nearby cave detected";
        }
    }

    private static boolean looksLikeCave(Minecraft mc, BlockPos pos) {
        if (mc.level.canSeeSky(pos)) return false;
        int adjacentAir = 0;
        for (Direction direction : Direction.values()) {
            BlockPos neighborPos = pos.relative(direction);
            if (!mc.level.hasChunkAt(neighborPos)) continue;
            BlockState neighbor = mc.level.getBlockState(neighborPos);
            if (neighbor.isAir() && neighbor.getFluidState().isEmpty()) adjacentAir++;
        }
        // Two connected air neighbours are enough to catch narrow cave corridors;
        // sky-exposed openings are filtered out above and vertical shafts are classified below.
        return adjacentAir >= 2;
    }

    private static boolean looksLikeHole(Minecraft mc, BlockPos pos) {
        int depth = 0;
        for (int dy = 0; dy < 10; dy++) {
            BlockPos below = pos.below(dy);
            if (!mc.level.hasChunkAt(below)) break;
            BlockState state = mc.level.getBlockState(below);
            if (!state.isAir() || !state.getFluidState().isEmpty()) break;
            depth++;
        }
        if (depth < HOLE_DEPTH) return false;

        int solidSides = 0;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos sidePos = pos.relative(direction);
            if (!mc.level.hasChunkAt(sidePos)) continue;
            BlockState side = mc.level.getBlockState(sidePos);
            if (!side.isAir() && side.getFluidState().isEmpty()
                    && !side.getCollisionShape(mc.level, sidePos).isEmpty()) {
                solidSides++;
            }
        }
        return solidSides >= 2;
    }

    private static boolean schematicIsUnderground(Minecraft mc, int[] bounds) {
        // Sample the air immediately above the schematic, not the topmost schematic blocks.
        // A solid roof block in an otherwise surface build must not count as underground cover.
        int y = bounds[4] + 1;
        if (y >= mc.level.getMaxY()) return false;
        int midX = bounds[0] + (bounds[3] - bounds[0]) / 2;
        int midZ = bounds[2] + (bounds[5] - bounds[2]) / 2;
        int[][] samples = {
                {midX, midZ},
                {bounds[0], bounds[2]},
                {bounds[0], bounds[5]},
                {bounds[3], bounds[2]},
                {bounds[3], bounds[5]}
        };
        int loaded = 0;
        int covered = 0;
        for (int[] sample : samples) {
            BlockPos pos = new BlockPos(sample[0], y, sample[1]);
            if (!mc.level.hasChunkAt(pos)) continue;
            loaded++;
            if (!mc.level.canSeeSky(pos)) covered++;
        }
        // Require at least three loaded samples and majority cover immediately above the
        // schematic's highest blocks, so a surface build is not cave-scanned merely because
        // its own roof blocks are solid.
        return loaded >= 3 && covered >= 3;
    }

    private static boolean validBounds(int[] b) {
        return b != null && b.length >= 6
                && b[0] <= b[3] && b[1] <= b[4] && b[2] <= b[5];
    }
}
