package dev.resizer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class RayEntity extends BlockEntity {
    public RayEntity(BlockPos pos, BlockState state) {
        super(Resizer.RAY_ENTITY, pos, state);
    }
}
