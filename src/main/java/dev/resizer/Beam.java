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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The shrink and grow beam. The longer something is hit, the faster it changes. */
final class Beam {
    private static final double RANGE = 16, MIN = 0.0625, MAX = 8;

    private static final class Contact { long last; int time; }
    private static final Map<Object, Contact> CONTACTS = new HashMap<>();

    /** Multiplier for this step, or 1 if this target was already handled. */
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

    static void fire(ServerLevel level, Vec3 start, Vec3 direction, boolean grow, LivingEntity shooter) {
        Vec3 dir = direction.normalize();
        BlockPos previous = null;
        for (double d = 0; d < RANGE; d += 0.25) {
            Vec3 v = start.add(dir.scale(d));
            if (d % 0.5 == 0) {
                level.sendParticles(grow ? ParticleTypes.FLAME : ParticleTypes.END_ROD, v.x, v.y, v.z, 1, 0, 0, 0, 0);
            }
            AABB point = new AABB(v, v).inflate(0.15);
            List<LivingEntity> hit = level.getEntitiesOfClass(LivingEntity.class, point,
                    e -> e != shooter && e.isAlive() && !e.isSpectator());
            if (!hit.isEmpty()) {
                scale(level, hit.get(0), grow);
                return;
            }
            BlockPos pos = BlockPos.containing(v);
            if (pos.equals(previous)) continue;
            previous = pos;
            BlockState state = level.getBlockState(pos);
            if (state.is(Resizer.SCALED_BLOCK) || !state.getCollisionShape(level, pos).isEmpty()) {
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
        double next = Math.max(MIN, Math.min(MAX, size.getBaseValue() * factor));
        size.setBaseValue(next);
        if (target instanceof ServerPlayer p) {
            p.sendOverlayMessage(Component.literal(String.format(Locale.ROOT, "Size x%.2f", next)));
        }
    }

    /** Single blocks shrink in place, and the grow beam turns them back. */
    private static void block(ServerLevel level, BlockPos pos, boolean grow) {
        BlockState state = level.getBlockState(pos);
        ScaledBlockEntity be = level.getBlockEntity(pos) instanceof ScaledBlockEntity s ? s : null;
        Part old = null;
        double size = 1;
        if (state.is(Resizer.SCALED_BLOCK)) {
            if (be == null || !be.buildId().startsWith("ray-") || be.parts().size() != 1) return;
            old = be.parts().get(0);
            state = old.state();
            size = old.sx();
        } else if (grow || level.getBlockEntity(pos) != null || state.getDestroySpeed(level, pos) < 0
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
        Part part = new Part(state, pos.getX() + (1 - next) / 2, pos.getY(), pos.getZ() + (1 - next) / 2,
                next, next, next, "");
        part = part.with(state, Displays.summon(level, part, false, false));
        String id = old != null ? be.buildId() : "ray-" + UUID.randomUUID();
        World.write(level, pos, id, pos, pos, List.of(part));
    }
}
