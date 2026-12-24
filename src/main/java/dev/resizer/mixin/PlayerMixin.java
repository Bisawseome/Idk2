package dev.resizer.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps menus open for blocks in the far-away live copies. */
@Mixin(Player.class)
public class PlayerMixin {
    @Inject(method = "isWithinBlockInteractionRange", at = @At("HEAD"), cancellable = true)
    private void resizer$reachLiveCopy(BlockPos pos, double buffer, CallbackInfoReturnable<Boolean> info) {
        if (pos.getX() >= 19_999_000 && pos.getZ() >= 19_999_000) info.setReturnValue(true);
    }
}
