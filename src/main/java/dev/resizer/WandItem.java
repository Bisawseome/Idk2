package dev.resizer;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public class WandItem extends Item {
    public WandItem(Properties properties) {
        super(properties);
    }

    /** Right click on a block. */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() instanceof ServerPlayer player && player.hasInfiniteMaterials()) {
            if (player.isShiftKeyDown()) Builds.toggleMode(player);
            else if (Builds.hasClipboard(player)) Builds.place(player, context.getClickedPos(), context.getClickedFace());
            else Builds.setSecond(player, context.getClickedPos());
        }
        return InteractionResult.SUCCESS;
    }

    /** Right click in the air. */
    @Override
    public InteractionResult use(Level level, Player user, InteractionHand hand) {
        if (user instanceof ServerPlayer player && player.hasInfiniteMaterials() && player.isShiftKeyDown()) {
            Builds.toggleMode(player);
        }
        return InteractionResult.SUCCESS;
    }
}
