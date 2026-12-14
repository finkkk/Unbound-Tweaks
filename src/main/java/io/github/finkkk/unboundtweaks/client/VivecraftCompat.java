package io.github.finkkk.unboundtweaks.client;

import com.mojang.logging.LogUtils;
import io.github.finkkk.unboundtweaks.mixin.TweaksMixinPlugin;
import java.lang.reflect.Method;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionfc;
import org.slf4j.Logger;

/** Client-side access to Vivecraft's public API when it is installed. */
public final class VivecraftCompat {
    private static final Logger LOGGER = LogUtils.getLogger();

    private VivecraftCompat() {}

    public static boolean isActive() {
        return TweaksMixinPlugin.hasVivecraft() && Boolean.TRUE.equals(ClientApi.IS_ACTIVE.invoke());
    }

    public static boolean isFirstPersonPass() {
        if (!isActive() || !(RenderApi.CURRENT_PASS.invoke() instanceof Enum<?> pass)) {
            return false;
        }
        return switch (pass.name()) {
            case "LEFT", "RIGHT", "CENTER" -> true;
            default -> false;
        };
    }

    public static boolean isFirstRenderPass() {
        return Boolean.TRUE.equals(RenderApi.IS_FIRST_PASS.invoke());
    }

    public static Vec3 headDirection() {
        return headValue(HeadApi.DIRECTION) instanceof Vec3 vector ? vector : null;
    }

    public static Vec3 headPosition() {
        return headValue(HeadApi.POSITION) instanceof Vec3 vector ? vector : null;
    }

    public static Quaternionfc headRotation() {
        return headValue(HeadApi.ROTATION) instanceof Quaternionfc rotation ? rotation : null;
    }

    private static Object headValue(ApiCall getter) {
        Object pose = ClientApi.WORLD_POSE.invoke();
        Object head = pose == null ? null : HeadApi.HEAD.invokeOn(pose);
        return head == null ? null : getter.invokeOn(head);
    }

    public static Matrix4f eyeViewRotation() {
        Object pass = RenderApi.CURRENT_PASS.invoke();
        return pass != null && RenderApi.PASS_MATRIX.invoke(pass) instanceof Matrix4f matrix ? matrix.transpose() : null;
    }

    private static final class ClientApi {
        private static final ApiCall IS_ACTIVE = new ApiCall("VRClientAPI", "isVRActive");
        private static final ApiCall WORLD_POSE = new ApiCall("VRClientAPI", "getWorldRenderPose");
    }

    private static final class RenderApi {
        private static final ApiCall CURRENT_PASS = new ApiCall("VRRenderingAPI", "getCurrentRenderPass");
        private static final ApiCall IS_FIRST_PASS = new ApiCall("VRRenderingAPI", "isFirstRenderPass");
        private static final ApiCall PASS_MATRIX = new ApiCall("VRRenderingAPI", "getRenderPassMatrix", "client.data.RenderPass");
    }

    private static final class HeadApi {
        private static final ApiCall HEAD = new ApiCall("data.VRPose", "getHead", false);
        private static final ApiCall DIRECTION = new ApiCall("data.VRBodyPartData", "getDir", false);
        private static final ApiCall POSITION = new ApiCall("data.VRBodyPartData", "getPos", false);
        private static final ApiCall ROTATION = new ApiCall("data.VRBodyPartData", "getRotation", false);
    }

    private static final class ApiCall {
        private Object instance;
        private Method method;

        private ApiCall(String apiName, String methodName) {
            this("client." + apiName, methodName, true);
        }

        private ApiCall(String apiName, String methodName, String parameterType) {
            this("client." + apiName, methodName, true, parameterType);
        }

        private ApiCall(String apiName, String methodName, boolean singleton, String... parameterTypes) {
            try {
                var api = Class.forName("org.vivecraft.api." + apiName);
                var parameters = new Class<?>[parameterTypes.length];
                for (int i = 0; i < parameterTypes.length; i++) {
                    parameters[i] = Class.forName("org.vivecraft.api." + parameterTypes[i]);
                }
                instance = singleton ? api.getMethod("instance").invoke(null) : null;
                method = api.getMethod(methodName, parameters);
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOGGER.warn("Could not bind Vivecraft {}.{}", apiName, methodName, exception);
            }
        }

        private Object invoke(Object... arguments) {
            return invokeOn(instance, arguments);
        }

        private Object invokeOn(Object receiver, Object... arguments) {
            if (method == null || receiver == null) {
                return null;
            }
            try {
                return method.invoke(receiver, arguments);
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOGGER.warn("Could not call Vivecraft {}", method.getName(), exception);
                method = null;
                return null;
            }
        }
    }
}
