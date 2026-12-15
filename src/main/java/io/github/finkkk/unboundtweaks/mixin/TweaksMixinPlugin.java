package io.github.finkkk.unboundtweaks.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class TweaksMixinPlugin implements IMixinConfigPlugin {
    /** The only Unbound client build whose VR injection points have been verified. */
    private static final String VR_COMPAT_UNBOUND_VERSION = "0.18.2";

    private boolean nativeSable;
    private boolean sablePresent;
    private boolean l2ComplementsPresent;
    private boolean l2HostilityPresent;
    private boolean flanPresent;
    private static boolean vivecraftCompatSupported;
    private static boolean vivecraftPresent;
    private boolean minoPresent;

    @Override
    public void onLoad(String mixinPackage) {
        var mods = LoadingModList.get();
        sablePresent = mods != null && mods.getModFileById("sable") != null;
        nativeSable = sablePresent && mods.getModFileById("dimensional_sable") == null;
        l2ComplementsPresent = mods != null && mods.getModFileById("l2complements") != null;
        l2HostilityPresent = mods != null && mods.getModFileById("l2hostility") != null;
        flanPresent = mods != null && mods.getModFileById("flan") != null;
        // Unbound client internals change between releases; keep the VR hooks on an explicit whitelist.
        vivecraftPresent = mods != null && mods.getModFileById("vivecraft") != null;
        minoPresent = mods != null && mods.getModFileById("minopp") != null;
        vivecraftCompatSupported = vivecraftPresent
                && mods.getMods().stream().anyMatch(mod -> mod.getModId().equals("unbound")
                        && mod.getVersion().toString().equals(VR_COMPAT_UNBOUND_VERSION));
    }

    public static boolean hasVivecraft() {
        return vivecraftPresent;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".flan.FlanEntityInteractMixin")) {
            return flanPresent;
        }
        if (mixinClassName.endsWith(".vivecraft.MinoTableCursorMixin")) {
            return vivecraftPresent && minoPresent;
        }
        if (mixinClassName.startsWith("io.github.finkkk.unboundtweaks.mixin.client.vivecraft.")) {
            return vivecraftCompatSupported;
        }
        if (mixinClassName.endsWith(".l2.L2ComplementsImmunityMixin")) {
            return l2ComplementsPresent;
        }
        if (mixinClassName.endsWith(".l2.L2HostilityImmunityMixin")) {
            return l2HostilityPresent;
        }
        if (mixinClassName.endsWith(".l2.UnboundClimateDamageMixin")) {
            return l2ComplementsPresent || l2HostilityPresent;
        }
        if (mixinClassName.endsWith(".sable.SablePlayerMoveGuardMixin")) {
            return sablePresent;
        }
        return !mixinClassName.startsWith("io.github.finkkk.unboundtweaks.mixin.sable.") || nativeSable;
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> targets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
