package dev.resizer;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Reading and writing resized builds in the world. */
final class World {
    static final int MAX_PARTS_PER_CELL = 4096;

    record Build(String id, BlockPos min, BlockPos max, List<Part> parts) {}

    static List<BlockPos> cells(Part p) {
        AABB b = p.bounds();
        // Fences and walls collide above their own space.
        double top = b.maxY;
        for (AABB box : p.boxes(true)) top = Math.max(top, box.maxY);
        List<BlockPos> out = new ArrayList<>();
        for (int x = (int) Math.floor(b.minX + 1e-6); x < b.maxX - 1e-6; x++)
            for (int y = (int) Math.floor(b.minY + 1e-6); y < top - 1e-6; y++)
                for (int z = (int) Math.floor(b.minZ + 1e-6); z < b.maxZ - 1e-6; z++)
                    out.add(new BlockPos(x, y, z));
        return out;
    }

    static void write(ServerLevel level, BlockPos pos, String id, BlockPos min, BlockPos max, List<Part> parts) {
        if (parts.isEmpty()) {
            if (level.getBlockState(pos).is(Resizer.SCALED_BLOCK)) level.removeBlock(pos, false);
            return;
        }
        int light = 0;
        for (Part p : parts) light = Math.max(light, p.state().getLightEmission());
        BlockState state = Resizer.SCALED_BLOCK.defaultBlockState().setValue(ScaledBlock.LIGHT, light);
        level.setBlock(pos, state, Block.UPDATE_ALL);
        if (level.getBlockEntity(pos) instanceof ScaledBlockEntity be) {
            be.fill(id, min, max, parts);
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL);
        }
    }

    /** Replace, add (old == null) or delete (now == null) one part in every cell it touches. */
    static boolean edit(ServerLevel level, ScaledBlockEntity from, Part old, Part now) {
        return edit(level, from.buildId(), from.min(), from.max(), old, now);
    }

    static boolean edit(ServerLevel level, String id, BlockPos min, BlockPos max, Part old, Part now) {
        List<BlockPos> targets = cells(old != null ? old : now);
        if (now != null) {
            for (BlockPos pos : targets) {
                boolean mine = level.getBlockEntity(pos) instanceof ScaledBlockEntity be && be.buildId().equals(id);
                if (!mine && !level.getBlockState(pos).canBeReplaced()) return false;
            }
            for (BlockPos pos : targets) {
                min = BlockPos.min(min, pos);
                max = BlockPos.max(max, pos);
            }
        }
        for (BlockPos pos : targets) {
            List<Part> parts = new ArrayList<>();
            if (level.getBlockEntity(pos) instanceof ScaledBlockEntity be && be.buildId().equals(id)) {
                parts.addAll(be.parts());
            }
            if (old != null) parts.removeIf(p -> p.at(old.x(), old.y(), old.z()));
            if (now != null) parts.add(now);
            if (parts.size() > MAX_PARTS_PER_CELL) continue;
            write(level, pos, id, min, max, parts);
        }
        return true;
    }

    /** The part under a point in this cell, or null. */
    static Part partAt(ScaledBlockEntity be, Vec3 v) {
        for (Part p : be.parts()) {
            for (AABB box : p.boxes(false)) {
                if (box.inflate(1e-4).contains(v)) return p;
            }
        }
        return null;
    }

    /** After breaking a mini block, show the hidden blocks behind it. */
    static void reveal(ServerLevel level, ScaledBlockEntity near, Part gone) {
        double[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (double[] d : dirs) {
            double x = gone.x() + d[0] * gone.sx(), y = gone.y() + d[1] * gone.sy(), z = gone.z() + d[2] * gone.sz();
            BlockPos pos = BlockPos.containing(x + 1e-5, y + 1e-5, z + 1e-5);
            if (!(level.getBlockEntity(pos) instanceof ScaledBlockEntity be) || !be.buildId().equals(near.buildId())) continue;
            for (Part p : be.parts()) {
                if (p.entity().isEmpty() && p.at(x, y, z)) {
                    edit(level, be, p, p.with(p.state(), Displays.summon(level, p, false, false)));
                    break;
                }
            }
        }
    }

    /** Doors, trapdoors, gates and levers. */
    static boolean toggle(ServerLevel level, ScaledBlockEntity be, Part part) {
        var property = part.state().hasProperty(BlockStateProperties.OPEN) ? BlockStateProperties.OPEN
                : part.state().hasProperty(BlockStateProperties.POWERED) ? BlockStateProperties.POWERED : null;
        if (property == null) return false;
        List<Part> group = new ArrayList<>(List.of(part));
        if (part.state().hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            for (double dy : new double[] {part.sy(), -part.sy()}) {
                BlockPos pos = BlockPos.containing(part.x() + 1e-5, part.y() + dy + 1e-5, part.z() + 1e-5);
                if (level.getBlockEntity(pos) instanceof ScaledBlockEntity other) {
                    for (Part p : other.parts()) {
                        if (p.state().getBlock() == part.state().getBlock() && p.at(part.x(), part.y() + dy, part.z())
                                && p.state().getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)
                                != part.state().getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)) group.add(p);
                    }
                }
            }
        }
        boolean value = !part.state().getValue(property);
        for (Part p : group) {
            BlockState state = p.state().setValue(property, value);
            Displays.discard(level, p.entity());
            Part now = p.with(state, "");
            edit(level, be, p, now.with(state, Displays.summon(level, now, false, false)));
        }
        return true;
    }

    /** Delete a whole resized build and return what was in it. */
    static Build remove(ServerLevel level, ScaledBlockEntity hit) {
        String id = hit.buildId();
        BlockPos min = hit.min(), max = hit.max();
        Map<String, Part> parts = new LinkedHashMap<>();
        List<BlockPos> targets = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (level.getBlockEntity(pos) instanceof ScaledBlockEntity be && be.buildId().equals(id)) {
                targets.add(pos.immutable());
                for (Part p : be.parts()) parts.put(p.x() + "," + p.y() + "," + p.z(), p);
            }
        }
        for (Part p : parts.values()) Displays.discard(level, p.entity());
        for (BlockPos pos : targets) level.removeBlock(pos, false);
        Live.removed(level, id);
        return new Build(id, min, max, new ArrayList<>(parts.values()));
    }

    /** Place a resized build. Parts with entity "?" get a display, "" stay hidden. Returns false if blocked. */
    static boolean place(ServerLevel level, String id, List<Part> parts, boolean animate) {
        Map<BlockPos, List<Part>> cells = new HashMap<>();
        for (Part p : parts) {
            for (BlockPos pos : cells(p)) {
                List<Part> list = cells.computeIfAbsent(pos, k -> new ArrayList<>());
                list.add(p);
                if (list.size() > MAX_PARTS_PER_CELL || cells.size() > 200_000) return false;
            }
        }
        BlockPos min = null, max = null;
        for (BlockPos pos : cells.keySet()) {
            if (pos.getY() < level.getMinY() || pos.getY() > level.getMaxY() || !level.isLoaded(pos)
                    || !level.getBlockState(pos).canBeReplaced()) return false;
            min = min == null ? pos : BlockPos.min(min, pos);
            max = max == null ? pos : BlockPos.max(max, pos);
        }
        Map<Part, Part> shown = new IdentityHashMap<>();
        for (Part p : parts) {
            if (!p.entity().isEmpty()) shown.put(p, p.with(p.state(), Displays.summon(level, p, animate, false)));
        }
        for (var entry : cells.entrySet()) {
            write(level, entry.getKey(), id, min, max,
                    entry.getValue().stream().map(p -> shown.getOrDefault(p, p)).toList());
        }
        return true;
    }
}
