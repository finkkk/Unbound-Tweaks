package io.github.finkkk.unboundtweaks.mixin;

import me.moltea.unbound.space.station.Station;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnSurvey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 复用 Unbound 原生 {@link OwnSurvey#stand(OwnStation)} 构造空间站运行时几何表示。
 */
@Mixin(value = OwnSurvey.class, remap = false)
public interface OwnSurveyInvoker {
    @Invoker("stand")
    static Station unboundtweaks$stand(OwnStation own) {
        throw new AssertionError();
    }
}
