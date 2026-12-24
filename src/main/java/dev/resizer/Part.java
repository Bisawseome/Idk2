package dev.resizer;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** One mini (or giant) block: its state, world position, size and display entity ("" if hidden). */
public record Part(BlockState state, double x, double y, double z, double sx, double sy, double sz, String entity) {
    public static final Codec<Part> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockState.CODEC.fieldOf("state").forGetter(Part::state),
            Codec.DOUBLE.fieldOf("x").forGetter(Part::x),
            Codec.DOUBLE.fieldOf("y").forGetter(Part::y),
            Codec.DOUBLE.fieldOf("z").forGetter(Part::z),
            Codec.DOUBLE.fieldOf("sx").forGetter(Part::sx),
            Codec.DOUBLE.fieldOf("sy").forGetter(Part::sy),
            Codec.DOUBLE.fieldOf("sz").forGetter(Part::sz),
            Codec.STRING.fieldOf("entity").forGetter(Part::entity)
    ).apply(i, Part::new));

    public List<AABB> boxes(boolean solid) {
        var shape = solid ? state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
                : state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        List<AABB> out = new ArrayList<>();
        for (AABB b : shape.toAabbs()) {
            out.add(new AABB(x + b.minX * sx, y + b.minY * sy, z + b.minZ * sz,
                    x + b.maxX * sx, y + b.maxY * sy, z + b.maxZ * sz));
        }
        return out;
    }

    /** The full grid space this part occupies. */
    public AABB bounds() {
        return new AABB(x, y, z, x + sx, y + sy, z + sz);
    }

    public boolean at(double px, double py, double pz) {
        return Math.abs(x - px) < 1e-5 && Math.abs(y - py) < 1e-5 && Math.abs(z - pz) < 1e-5;
    }

    public Part with(BlockState newState, String newEntity) {
        return new Part(newState, x, y, z, sx, sy, sz, newEntity);
    }
}
