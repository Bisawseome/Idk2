package dev.resizer;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Live builds: a full-size copy runs far away in the sky, and the resized
 * build mirrors whatever Minecraft does to that copy.
 */
final class Live {
    static final int MAX_VOLUME = 4096;
    private static final int FAR = 20_000_000, Y = 200, SPACING = 512;

    static final class Record {
        String id, dimension;
        int slot, sx, sy, sz, x, y, z;
        double kx, ky, kz;
        transient BlockState[] last;

        BlockPos hidden(int i) {
            return new BlockPos(FAR + slot * SPACING + i % sx, Y + i / (sx * sz), FAR + (i / sx) % sz);
        }

        int index(int rx, int ry, int rz) {
            if (rx < 0 || ry < 0 || rz < 0 || rx >= sx || ry >= sy || rz >= sz) return -1;
            return rx + sx * (rz + sz * ry);
        }

        Part part(int i, BlockState state, String entity) {
            return new Part(state, x + (i % sx) * kx, y + (i / (sx * sz)) * ky, z + ((i / sx) % sz) * kz,
                    kx, ky, kz, entity);
        }

        BlockPos min() { return new BlockPos(x, y, z); }

        BlockPos max() {
            return BlockPos.containing(x + sx * kx - 1e-6, y + sy * ky + 1, z + sz * kz - 1e-6);
        }
    }

    private static final Map<String, Record> ALL = new HashMap<>();
    private static int ticks;

    private static ServerLevel level(MinecraftServer server, Record r) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().toString().equals(r.dimension)) return level;
        }
        return null;
    }

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("resizer_live.json");
    }

    static void load(MinecraftServer server) {
        ALL.clear();
        try {
            if (!Files.exists(file(server))) return;
            for (Record r : new Gson().fromJson(Files.readString(file(server)), Record[].class)) ALL.put(r.id, r);
        } catch (Exception e) {
            System.err.println("[resizer] could not load live builds: " + e);
        }
    }

    private static void save(MinecraftServer server) {
        try {
            Files.writeString(file(server), new Gson().toJson(ALL.values()));
        } catch (Exception e) {
            System.err.println("[resizer] could not save live builds: " + e);
        }
    }

    private static void forceload(ServerLevel level, Record r, String action) {
        BlockPos a = r.hidden(0);
        Displays.run(level, "forceload " + action + " " + (a.getX() - 16) + " " + (a.getZ() - 16) + " "
                + (a.getX() + r.sx + 16) + " " + (a.getZ() + r.sz + 16));
    }

    static boolean place(ServerPlayer p, List<Builds.Piece> pieces, int sx, int sy, int sz,
                         BlockPos origin, double kx, double ky, double kz) {
        ServerLevel level = (ServerLevel) p.level();
        if ((long) sx * sy * sz > MAX_VOLUME || sy > 100 || sx > 200 || sz > 200
                || sx * kx * sy * ky * sz * kz > 100_000) return false;
        Record r = new Record();
        r.id = UUID.randomUUID().toString();
        r.dimension = level.dimension().toString();
        r.slot = ALL.values().stream().mapToInt(o -> o.slot + 1).max().orElse(0);
        r.sx = sx; r.sy = sy; r.sz = sz;
        r.x = origin.getX(); r.y = origin.getY(); r.z = origin.getZ();
        r.kx = kx; r.ky = ky; r.kz = kz;
        for (BlockPos pos : BlockPos.betweenClosed(r.min(), r.max())) {
            if (pos.getY() > level.getMaxY() || !level.isLoaded(pos) || !level.getBlockState(pos).canBeReplaced()) {
                return false;
            }
        }

        forceload(level, r, "add");
        r.last = new BlockState[sx * sy * sz];
        Arrays.fill(r.last, Blocks.AIR.defaultBlockState());
        for (int i = 0; i < r.last.length; i++) {
            BlockPos h = r.hidden(i);
            if (h.getY() == Y) level.setBlock(h.below(), Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(h, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        for (Builds.Piece c : pieces) {
            int i = r.index(c.rel().getX(), c.rel().getY(), c.rel().getZ());
            if (i >= 0) level.setBlock(r.hidden(i), c.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        ALL.put(r.id, r);
        save(level.getServer());
        sync(level, r);
        return true;
    }

    /** Copy changes from the hidden build to the resized one. */
    private static void sync(ServerLevel level, Record r) {
        for (int i = 0; i < r.last.length; i++) {
            BlockState now = level.getBlockState(r.hidden(i));
            BlockState was = r.last[i];
            if (now == was) continue;
            r.last[i] = now;

            Part spot = r.part(i, was, "");
            String oldEntity = "";
            BlockPos cell = BlockPos.containing(spot.x() + 1e-5, spot.y() + 1e-5, spot.z() + 1e-5);
            if (level.getBlockEntity(cell) instanceof ScaledBlockEntity be && be.buildId().equals(r.id)) {
                for (Part part : be.parts()) {
                    if (part.at(spot.x(), spot.y(), spot.z())) oldEntity = part.entity();
                }
            }
            Displays.discard(level, oldEntity);
            if (!was.isAir()) World.edit(level, r.id, r.min(), r.max(), spot, null);
            if (!now.isAir()) {
                Part fresh = r.part(i, now, "");
                World.edit(level, r.id, r.min(), r.max(), null,
                        fresh.with(now, Displays.summon(level, fresh, false, false)));
            }
        }
    }

    static void tick(MinecraftServer server) {
        if (++ticks % 2 != 0) return;
        for (Record r : ALL.values()) {
            ServerLevel level = level(server, r);
            if (level == null || !level.isLoaded(r.min()) || !level.isLoaded(r.hidden(0))) continue;
            if (r.last == null) {
                // After a restart both copies already match.
                r.last = new BlockState[r.sx * r.sy * r.sz];
                for (int i = 0; i < r.last.length; i++) r.last[i] = level.getBlockState(r.hidden(i));
            }
            sync(level, r);
        }
    }

    /** Index of the live block under a mini part, or -1. */
    private static int indexOf(Record r, Part part) {
        return r.index((int) Math.round((part.x() - r.x) / r.kx), (int) Math.round((part.y() - r.y) / r.ky),
                (int) Math.round((part.z() - r.z) / r.kz));
    }

    /** Returns false if this is not a live build. */
    static boolean interact(ServerPlayer p, String id, Part part, Direction face, Block holding) {
        Record r = ALL.get(id);
        if (r == null) return false;
        ServerLevel level = (ServerLevel) p.level();
        int i = indexOf(r, part);
        if (i < 0) return true;
        BlockPos h = r.hidden(i);
        if (holding != null) {
            BlockPos at = h.relative(face);
            BlockPos a = r.hidden(0);
            if (r.index(at.getX() - a.getX(), at.getY() - a.getY(), at.getZ() - a.getZ()) < 0) {
                Builds.say(p, "Outside the copied area.");
                return true;
            }
            BlockState state = holding.defaultBlockState();
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, p.getDirection().getOpposite());
            }
            level.setBlock(at, Block.updateFromNeighbourShapes(state, level, at), Block.UPDATE_ALL);
        } else {
            // Same order as vanilla: item on block, then the block itself, then the item.
            BlockState state = level.getBlockState(h);
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(h), face, h, false);
            ItemStack stack = p.getMainHandItem();
            if (state.useItemOn(stack, level, p, InteractionHand.MAIN_HAND, hit).consumesAction()) return true;
            if (state.useWithoutItem(level, p, hit).consumesAction()) return true;
            if (!stack.isEmpty()) stack.useOn(new UseOnContext(p, InteractionHand.MAIN_HAND, hit));
        }
        return true;
    }

    /** Returns false if this is not a live build. */
    static boolean breakBlock(ServerLevel level, String id, Part part) {
        Record r = ALL.get(id);
        if (r == null) return false;
        int i = indexOf(r, part);
        if (i >= 0) level.removeBlock(r.hidden(i), false);
        return true;
    }

    /** The resized build was deleted, so clear its hidden copy. */
    static void removed(ServerLevel level, String id) {
        Record r = ALL.remove(id);
        if (r == null) return;
        for (int i = r.sx * r.sy * r.sz - 1; i >= 0; i--) {
            level.setBlock(r.hidden(i), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        forceload(level, r, "remove");
        save(level.getServer());
    }
}
