
package dev.resizer;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import virtuoel.pehkui.api.ScaleTypes;

final class Beam {
    private static final double RANGE = 16, MIN = 0.0625, MAX = 8;

    private static final class Contact {
        long last;
        int time;
    }

    private static final Map<Object, Contact> CONTACTS = new HashMap<>();

    private static double factor(ServerLevel level, Object target, boolean grow) {
        long now = level.getGameTime();
        Contact c = CONTACTS.computeIfAbsent(target, k -> new Contact());

        if (c.time > 0 && now - c.last < 4) return 1;
        if (now - c.last > 12) c.time = 0;

        c.last = now;
        c.time++;

        double step = Math.min(0.08, 0.01 + c.time * 0.002);
        return grow ? 1 + step : 1 - step;
    }

    // ORIGINAL HANDHELD BEAM
    static void fire(ServerLevel level, Vec3 start, Vec3 direction,
                     boolean grow, LivingEntity shooter) {
        Vec3 dir = direction.normalize();
        BlockPos previous = null;

        for (double d = 0; d < RANGE; d += 0.25) {
            Vec3 v = start.add(dir.scale(d));

            if (d % 0.5 == 0) {
                level.sendParticles(
                        grow ? ParticleTypes.FLAME : ParticleTypes.END_ROD,
                        v.x, v.y, v.z, 1, 0, 0, 0, 0
                );
            }

            AABB point = new AABB(v, v).inflate(0.15);

            List<LivingEntity> hit = level.getEntitiesOfClass(
                    LivingEntity.class, point,
                    e -> e != shooter && e.isAlive() && !e.isSpectator()
            );

            if (!hit.isEmpty()) {
                scale(level, hit.get(0), grow);
                return;
            }

            BlockPos pos = BlockPos.containing(v);
            if (pos.equals(previous)) continue;
            previous = pos;

            BlockState state = level.getBlockState(pos);

            if (state.is(Resizer.SCALED_BLOCK)
                    || !state.getCollisionShape(level, pos).isEmpty()) {
                block(level, pos.immutable(), grow);
                return;
            }
        }
    }

    private static void scale(ServerLevel level, LivingEntity target, boolean grow) {
        AttributeInstance size = target.getAttribute(Attributes.SCALE);
        if (size == null) return;

        double factor = factor(level, target.getUUID(), grow);
        if (factor == 1) return;

        double next = Math.max(MIN,
                Math.min(MAX, size.getBaseValue() * factor));

        size.setBaseValue(next);

        if (target instanceof ServerPlayer p) {
            p.sendOverlayMessage(Component.literal(
                    String.format(Locale.ROOT, "Size x%.2f", next)
            ));
        }
    }

    private static void block(ServerLevel level, BlockPos pos, boolean grow) {
        BlockState state = level.getBlockState(pos);

        ScaledBlockEntity be = level.getBlockEntity(pos)
                instanceof ScaledBlockEntity s ? s : null;

        Part old = null;
        double size = 1;

        if (state.is(Resizer.SCALED_BLOCK)) {
            if (be == null || !be.buildId().startsWith("ray-")
                    || be.parts().size() != 1) return;

            old = be.parts().get(0);
            state = old.state();
            size = old.sx();

        } else if (grow || level.getBlockEntity(pos) != null
                || state.getDestroySpeed(level, pos) < 0
                || state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                || state.hasProperty(BlockStateProperties.BED_PART)) {
            return;
        }

        double factor = factor(level, pos, grow);
        if (factor == 1) return;

        double next = Math.max(MIN, size * factor);

        if (old != null) Displays.discard(level, old.entity());

        if (next >= 1) {
            level.setBlock(pos, state, 3);
            return;
        }

        Part part = new Part(
                state,
                pos.getX() + (1 - next) / 2,
                pos.getY(),
                pos.getZ() + (1 - next) / 2,
                next, next, next, ""
        );

        part = part.with(state, Displays.summon(level, part, false, false));

        String id = old != null ? be.buildId() : "ray-" + UUID.randomUUID();

        World.write(level, pos, id, pos, pos, List.of(part));
    }

    // PLACED SHRINK RAY SYSTEM

    private static final long BREAK_TIME = 100;
    private static final long LEAVE_DELAY = 5;

    private record RayTarget(ServerLevel level, Object id) {}

    private static final Map<RayTarget, Contact> PLACED_CONTACTS =
            new HashMap<>();

    private static final class PendingPlayer {
        final ServerPlayer player;
        ServerLevel level;
        double multiplier = 1;
        long lastSeen;

        PendingPlayer(ServerPlayer player, ServerLevel level, long now) {
            this.player = player;
            this.level = level;
            this.lastSeen = now;
        }
    }

    private static final class BlockExposure {
        long started;
        long lastSeen;

        BlockExposure(long now) {
            started = now;
            lastSeen = now;
        }
    }

    private static final Map<UUID, PendingPlayer> PENDING_PLAYERS =
            new HashMap<>();

    private static final Map<RayTarget, BlockExposure> BLOCK_EXPOSURES =
            new HashMap<>();

    private static double placedFactor(
            ServerLevel level, Object target, boolean grow) {

        long now = level.getGameTime();

        Contact c = PLACED_CONTACTS.computeIfAbsent(
                new RayTarget(level, target), k -> new Contact()
        );

        if (c.time > 0 && now - c.last < 4) return 1;
        if (now - c.last > 12) c.time = 0;

        c.last = now;
        c.time++;

        double step = Math.min(0.08, 0.01 + c.time * 0.002);
        return grow ? 1 + step : 1 - step;
    }

    static void firePlaced(
            ServerLevel level, Vec3 start, Vec3 direction, boolean grow) {

        Vec3 dir = direction.normalize();
        BlockPos previous = null;

        for (double d = 0; d < RANGE; d += 0.25) {
            Vec3 v = start.add(dir.scale(d));

            if (d % 0.5 == 0) {
                level.sendParticles(
                        grow ? ParticleTypes.FLAME : ParticleTypes.END_ROD,
                        v.x, v.y, v.z, 1, 0, 0, 0, 0
                );
            }

            AABB point = new AABB(v, v).inflate(0.15);

            List<LivingEntity> hit = level.getEntitiesOfClass(
                    LivingEntity.class, point,
                    e -> e.isAlive() && !e.isSpectator()
            );

            if (!hit.isEmpty()) {
                placedEntity(level, hit.get(0), grow);
                return;
            }

            BlockPos pos = BlockPos.containing(v);
            if (pos.equals(previous)) continue;
            previous = pos;

            BlockState state = level.getBlockState(pos);

            if (state.is(Resizer.SCALED_BLOCK)
                    || !state.getCollisionShape(level, pos).isEmpty()) {
                placedBlock(level, pos.immutable(), grow);
                return;
            }
        }
    }

    private static void placedEntity(
            ServerLevel level, LivingEntity target, boolean grow) {

        double step = placedFactor(level, target.getUUID(), grow);
        if (step == 1) return;

        if (target instanceof ServerPlayer player) {
            long now = level.getGameTime();

            PendingPlayer pending = PENDING_PLAYERS.computeIfAbsent(
                    player.getUUID(),
                    id -> new PendingPlayer(player, level, now)
            );

            pending.level = level;
            pending.lastSeen = now;
            pending.multiplier = Math.max(
                    MIN, Math.min(MAX, pending.multiplier * step)
            );

            return;
        }

        var data = ScaleTypes.BASE.getScaleData(target);

        double next = Math.max(
                MIN, Math.min(MAX, data.getBaseScale() * step)
        );

        data.setBaseScale((float) next);
    }

    private static void placedBlock(
            ServerLevel level, BlockPos pos, boolean grow) {

        BlockState state = level.getBlockState(pos);

        ScaledBlockEntity be = level.getBlockEntity(pos)
                instanceof ScaledBlockEntity s ? s : null;

        Part old = null;
        double size = 1;

        if (state.is(Resizer.SCALED_BLOCK)) {
            if (be == null || !be.buildId().startsWith("ray-")
                    || be.parts().size() != 1) return;

            old = be.parts().get(0);
            state = old.state();
            size = old.sx();

        } else if (grow || level.getBlockEntity(pos) != null
                || state.getDestroySpeed(level, pos) < 0
                || state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                || state.hasProperty(BlockStateProperties.BED_PART)) {
            return;
        }

        RayTarget key = new RayTarget(level, pos);

        if (grow) {
            BLOCK_EXPOSURES.remove(key);
        } else {
            long now = level.getGameTime();

            BlockExposure exposure = BLOCK_EXPOSURES.computeIfAbsent(
                    key, k -> new BlockExposure(now)
            );

            if (now - exposure.lastSeen > LEAVE_DELAY) {
                exposure.started = now;
            }

            exposure.lastSeen = now;

            if (now - exposure.started >= BREAK_TIME) {
                if (old != null && be != null) {
                    destroyShrunkenBlock(level, pos, be, old);
                }

                BLOCK_EXPOSURES.remove(key);
                return;
            }
        }

        double step = placedFactor(level, pos, grow);
        if (step == 1) return;

        double next = Math.max(MIN, size * step);

        if (old != null) Displays.discard(level, old.entity());

        if (next >= 1) {
            level.setBlock(pos, state, 3);
            return;
        }

        Part part = new Part(
                state,
                pos.getX() + (1 - next) / 2,
                pos.getY(),
                pos.getZ() + (1 - next) / 2,
                next, next, next, ""
        );

        part = part.with(state, Displays.summon(level, part, false, false));

        String id = old != null ? be.buildId() : "ray-" + UUID.randomUUID();

        World.write(level, pos, id, pos, pos, List.of(part));
    }

    private static void destroyShrunkenBlock(
            ServerLevel level, BlockPos pos,
            ScaledBlockEntity be, Part part) {

        BlockState original = part.state();

        List<ItemStack> drops = Block.getDrops(
                original, level, pos, null
        );

        World.reveal(level, be, part);
        Displays.discard(level, part.entity());

        World.edit(level, be, part, null);

        for (ItemStack stack : drops) {
            Block.popResource(level, pos, stack);
        }

        level.sendParticles(
                ParticleTypes.POOF,
                pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5,
                12, 0.2, 0.2, 0.2, 0.02
        );
    }

    /** Called once per server tick. */
    static void tickPlaced() {
        Iterator<Map.Entry<UUID, PendingPlayer>> iterator =
                PENDING_PLAYERS.entrySet().iterator();

        while (iterator.hasNext()) {
            PendingPlayer pending = iterator.next().getValue();
            ServerPlayer player = pending.player;

            if (player.isRemoved()) {
                iterator.remove();
                continue;
            }

            ServerLevel current = (ServerLevel) player.level();

            if (current != pending.level
                    || current.getGameTime() - pending.lastSeen > LEAVE_DELAY) {

                var data = ScaleTypes.BASE.getScaleData(player);

                double next = Math.max(
                        MIN,
                        Math.min(MAX,
                                data.getBaseScale() * pending.multiplier)
                );

                data.setBaseScale((float) next);

                player.sendOverlayMessage(Component.literal(
                        String.format(Locale.ROOT, "Size x%.2f", next)
                ));

                iterator.remove();
            }
        }

        BLOCK_EXPOSURES.entrySet().removeIf(entry ->
                entry.getKey().level().getGameTime()
                        - entry.getValue().lastSeen > LEAVE_DELAY
        );

        PLACED_CONTACTS.entrySet().removeIf(entry ->
                entry.getKey().level().getGameTime()
                        - entry.getValue().last > 12
        );
    }
}
