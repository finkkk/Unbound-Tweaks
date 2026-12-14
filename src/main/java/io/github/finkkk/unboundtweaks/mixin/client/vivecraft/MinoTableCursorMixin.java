package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import io.github.finkkk.unboundtweaks.client.VivecraftCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "cn.zbx1425.minopp.block.BlockMinoTable$Client", remap = false)
abstract class MinoTableCursorMixin {
    @Inject(method = "getCursorPickedGame", at = @At("HEAD"), cancellable = true, require = 0)
    private static void unboundtweaks$skipMissingVrPick(CallbackInfoReturnable<BlockPos> cir) {
        var minecraft = Minecraft.getInstance();
        if ((minecraft.hitResult == null || minecraft.level == null) && VivecraftCompat.isActive()) {
            cir.setReturnValue(null);
        }
    }
}
