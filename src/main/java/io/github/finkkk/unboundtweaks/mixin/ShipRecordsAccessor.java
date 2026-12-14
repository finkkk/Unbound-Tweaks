package io.github.finkkk.unboundtweaks.mixin;

import java.util.Map;
import java.util.UUID;
import me.moltea.unbound.space.ship.ShipRecords;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 为服务端 OP 视角星舰管理终端暴露 {@link ShipRecords} 内部的全服星舰登记表。
 */
@Mixin(value = ShipRecords.class, remap = false)
public interface ShipRecordsAccessor {
    @Accessor("entries")
    Map<UUID, ShipRecords.Entry> unboundtweaks$entries();
}
