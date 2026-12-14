package io.github.finkkk.unboundtweaks.mixin;

import me.moltea.unbound.space.station.own.OwnBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 复用 Unbound 原生 {@link OwnBuilder#undo(String, String)} 构造待拆解部件任务键。
 */
@Mixin(value = OwnBuilder.class, remap = false)
public interface OwnBuilderInvoker {
    @Invoker("undo")
    static String unboundtweaks$undo(String part, String module) {
        throw new AssertionError();
    }
}
