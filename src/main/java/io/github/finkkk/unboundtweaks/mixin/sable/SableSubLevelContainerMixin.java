package io.github.finkkk.unboundtweaks.mixin.sable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.util.BitSet;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SubLevelContainer.class, remap = false)
abstract class SableSubLevelContainerMixin {
    @WrapOperation(method = "getFirstEmptyPlot", at = @At(value = "INVOKE", target = "Ljava/util/BitSet;get(I)Z"))
    private boolean unboundTweaks$reservePlotAcrossDimensions(BitSet local, int index, Operation<Boolean> original) {
        if (original.call(local, index)) {
            return true;
        }
        SubLevelContainer current = (SubLevelContainer) (Object) this;
        if (!(current.getLevel() instanceof ServerLevel source)) {
            return false;
        }
        // Each dimension persists its own occupancy, including unloaded structures. Taking the
        // union on allocation lets source removals keep their normal Sable/BetterTPS lifecycle.
        int side = 1 << current.getLogSideLength();
        int x = index % side;
        int z = index / side;
        for (ServerLevel level : source.getServer().getAllLevels()) {
            if (level == source) {
                continue;
            }
            var other = SubLevelContainer.getContainer(level);
            if (other != null && x < (1 << other.getLogSideLength()) && z < (1 << other.getLogSideLength())
                    && other.getOccupancy().get(other.getIndex(x, z))) {
                return true;
            }
        }
        return false;
    }
}
