package dev.resizer;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/** Hold right click to fire. Sneak to grow instead. */
public class RayGun extends Item {
    public RayGun(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level instanceof ServerLevel world && player.hasInfiniteMaterials()) {
            Beam.fire(world, player.getEyePosition().add(player.getLookAngle()), player.getLookAngle(),
                    player.isShiftKeyDown(), player);
        }
        return InteractionResult.SUCCESS;
    }
}
