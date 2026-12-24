package dev.resizer;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Block display entities, tracked by UUID. */
final class Displays {
    private static final List<Runnable> NEXT = new ArrayList<>();
    private static final List<Runnable> LATER = new ArrayList<>();

    /** Returns the new entity's UUID, or "" if the summon failed. */
    static String summon(ServerLevel level, Part p, boolean animate, boolean ghost) {
        BlockState state = p.state();
        double x = p.x(), y = p.y(), z = p.z(), sx = p.sx(), sy = p.sy(), sz = p.sz();
        boolean chest = state.getBlock() instanceof AbstractChestBlock<?>;
        BlockState shownState = state;
        if (state.getBlock() instanceof LiquidBlock) {
            shownState = (state.getFluidState().is(FluidTags.LAVA) ? Blocks.ORANGE_STAINED_GLASS
                    : Blocks.LIGHT_BLUE_STAINED_GLASS).defaultBlockState();
            sy *= state.getFluidState().getOwnHeight();
        }
        String kind, content;
        if (chest) {
            // An item display is centred on its position.
            kind = "item_display";
            x += sx / 2;
            y += p.sy() / 2;
            z += sz / 2;
            float yaw = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? state.getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot() : 0;
            content = String.format(Locale.ROOT, "Rotation:[%.1ff,0f],item:{id:\"%s\",count:1}",
                    yaw, BuiltInRegistries.BLOCK.getKey(state.getBlock()));
        } else {
            kind = "block_display";
            content = "block_state:" + BlockState.CODEC.encodeStart(NbtOps.INSTANCE, shownState).getOrThrow();
        }
        AABB at = new AABB(x - 0.01, y - 0.01, z - 0.01, x + 0.01, y + 0.01, z + 0.01);
        Set<UUID> before = new HashSet<>();
        for (Display e : level.getEntitiesOfClass(Display.class, at)) before.add(e.getUUID());

        String command = String.format(Locale.ROOT, "summon minecraft:%s %.6f %.6f %.6f {%s,view_range:4f%s,%s}",
                kind, x, y, z, content, ghost ? ",Glowing:1b" : "",
                transform(animate ? 0 : sx, animate ? 0 : sy, animate ? 0 : sz));
        double fx = sx, fy = sy, fz = sz;
        if (!run(level, command)) return "";

        for (Display e : level.getEntitiesOfClass(Display.class, at)) {
            if (before.contains(e.getUUID())) continue;
            String id = e.getUUID().toString();
            if (animate) {
                LATER.add(() -> run(level, "data merge entity " + id + " {start_interpolation:0,interpolation_duration:8,"
                        + transform(fx, fy, fz) + "}"));
            }
            return id;
        }
        return "";
    }

    private static String transform(double x, double y, double z) {
        return String.format(Locale.ROOT, "transformation:{translation:[0f,0f,0f],left_rotation:[0f,0f,0f,1f],"
                + "scale:[%.6ff,%.6ff,%.6ff],right_rotation:[0f,0f,0f,1f]}", x, y, z);
    }

    static void discard(ServerLevel level, String id) {
        if (id.isEmpty()) return;
        Entity e = level.getEntity(UUID.fromString(id));
        if (e != null) e.discard();
    }

    static boolean run(ServerLevel level, String command) {
        try {
            level.getServer().getCommands().getDispatcher().execute(command,
                    level.getServer().createCommandSourceStack().withLevel(level).withSuppressedOutput());
            return true;
        } catch (CommandSyntaxException e) {
            System.err.println("[resizer] " + e.getMessage() + " in: " + command);
            return false;
        }
    }

    /** Animations start a tick after the summon so the client sees the change. */
    static void tick() {
        List<Runnable> due = new ArrayList<>(NEXT);
        NEXT.clear();
        NEXT.addAll(LATER);
        LATER.clear();
        due.forEach(Runnable::run);
    }
}
