package dev.resizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public class ScaledBlockEntity extends BlockEntity {
    private List<Part> parts = List.of();
    private String buildId = "";
    private BlockPos min = BlockPos.ZERO;
    private BlockPos max = BlockPos.ZERO;
    private VoxelShape solid, outline;

    public ScaledBlockEntity(BlockPos pos, BlockState state) {
        super(Resizer.SCALED_ENTITY, pos, state);
    }

    public List<Part> parts() { return parts; }
    public String buildId() { return buildId; }
    public BlockPos min() { return min; }
    public BlockPos max() { return max; }

    public void fill(String buildId, BlockPos min, BlockPos max, List<Part> parts) {
        this.buildId = buildId;
        this.min = min;
        this.max = max;
        this.parts = List.copyOf(parts);
        solid = outline = null;
        setChanged();
    }

    public VoxelShape shape(boolean collision) {
        if (collision) {
            if (solid == null) solid = build(true);
            return solid;
        }
        if (outline == null) outline = build(false);
        return outline;
    }

    private VoxelShape build(boolean collision) {
        BlockPos p = getBlockPos();
        List<AABB> boxes = new ArrayList<>();
        for (Part part : parts) {
            for (AABB b : part.boxes(collision)) {
                AABB local = new AABB(
                        Math.max(b.minX - p.getX(), 0), Math.max(b.minY - p.getY(), 0), Math.max(b.minZ - p.getZ(), 0),
                        Math.min(b.maxX - p.getX(), 1), Math.min(b.maxY - p.getY(), 1), Math.min(b.maxZ - p.getZ(), 1));
                if (b.maxX - p.getX() > 1e-6 && b.maxY - p.getY() > 1e-6 && b.maxZ - p.getZ() > 1e-6
                        && b.minX - p.getX() < 1 - 1e-6 && b.minY - p.getY() < 1 - 1e-6 && b.minZ - p.getZ() < 1 - 1e-6) {
                    boxes.add(local);
                }
            }
        }
        // Join touching boxes first, so thousands of mini cubes stay fast.
        for (int axis = 0; axis < 3; axis++) boxes = merge(boxes, axis);
        VoxelShape shape = Shapes.empty();
        for (AABB b : boxes) {
            shape = Shapes.joinUnoptimized(shape,
                    Shapes.box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ), BooleanOp.OR);
        }
        return shape.optimize();
    }

    private static List<AABB> merge(List<AABB> in, int axis) {
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        in.sort(Comparator.<AABB>comparingDouble(b -> lo(b, u)).thenComparingDouble(b -> hi(b, u))
                .thenComparingDouble(b -> lo(b, v)).thenComparingDouble(b -> hi(b, v))
                .thenComparingDouble(b -> lo(b, axis)));
        List<AABB> out = new ArrayList<>();
        for (AABB b : in) {
            AABB last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && lo(last, u) == lo(b, u) && hi(last, u) == hi(b, u)
                    && lo(last, v) == lo(b, v) && hi(last, v) == hi(b, v) && lo(b, axis) <= hi(last, axis) + 1e-7) {
                out.set(out.size() - 1, last.minmax(b));
            } else {
                out.add(b);
            }
        }
        return out;
    }

    private static double lo(AABB b, int axis) { return axis == 0 ? b.minX : axis == 1 ? b.minY : b.minZ; }
    private static double hi(AABB b, int axis) { return axis == 0 ? b.maxX : axis == 1 ? b.maxY : b.maxZ; }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("parts", Part.CODEC.listOf(), parts);
        output.putString("build", buildId);
        output.store("min", BlockPos.CODEC, min);
        output.store("max", BlockPos.CODEC, max);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        parts = input.read("parts", Part.CODEC.listOf()).orElse(List.of());
        buildId = input.getStringOr("build", "");
        min = input.read("min", BlockPos.CODEC).orElse(BlockPos.ZERO);
        max = input.read("max", BlockPos.CODEC).orElse(BlockPos.ZERO);
        solid = outline = null;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
