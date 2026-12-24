package dev.resizer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Stationary ray. Right click: on/off. Sneak + right click: shrink/grow. Redstone also powers it. */
public class RayBlock extends Block implements EntityBlock {
    public static final EnumProperty<Direction> FACING = BlockStateProperties.FACING;
    public static final BooleanProperty ON = BooleanProperty.create("on");
    public static final BooleanProperty GROW = BooleanProperty.create("grow");

    public RayBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(ON, false).setValue(GROW, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON, GROW);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getNearestLookingDirection());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (player instanceof ServerPlayer p) {
            BlockState next = p.isShiftKeyDown() ? state.cycle(GROW) : state.cycle(ON);
            level.setBlock(pos, next, Block.UPDATE_ALL);
            p.sendOverlayMessage(Component.literal((next.getValue(GROW) ? "Grow" : "Shrink") + " ray "
                    + (next.getValue(ON) ? "on" : "off")));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RayEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide() || type != Resizer.RAY_ENTITY) return null;
        return (world, pos, current, entity) -> {
            if (!current.getValue(ON) && !world.hasNeighborSignal(pos)) return;
            if (world.getGameTime() % 4 != 0) return;
            Direction facing = current.getValue(FACING);
            Vec3 dir = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
           Beam.firePlaced(
        (ServerLevel) world,
        Vec3.atCenterOf(pos).add(dir.scale(0.75)),
        dir,
        current.getValue(GROW)
);
        };
    }
}
