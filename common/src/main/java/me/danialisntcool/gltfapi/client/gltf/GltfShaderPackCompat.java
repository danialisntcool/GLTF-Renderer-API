package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.atomic.AtomicBoolean;

final class GltfShaderPackCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean INVOCATION_FAILURE_LOGGED = new AtomicBoolean();
    private static final MethodHandle IS_SHADER_PACK_IN_USE;
    private static final MethodHandle IS_RENDERING_SHADOW_PASS;
    private static final MethodHandle[] ENTITY_STATE = new MethodHandle[6];

    static {
        MethodHandle isShaderPackInUse = null;
        MethodHandle isRenderingShadowPass = null;
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            isShaderPackInUse = lookup.unreflect(api.getMethod("isShaderPackInUse")).bindTo(instance)
                    .asType(MethodType.methodType(boolean.class));
            isRenderingShadowPass = lookup.unreflect(api.getMethod("isRenderingShadowPass")).bindTo(instance)
                    .asType(MethodType.methodType(boolean.class));
            try {
                Class<?> state = Class.forName("net.irisshaders.iris.uniforms.CapturedRenderingState");
                Object captured = state.getField("INSTANCE").get(null);
                String[] getters = {"getCurrentRenderedEntity", "getCurrentRenderedBlockEntity", "getCurrentRenderedItem"};
                String[] setters = {"setCurrentEntity", "setCurrentBlockEntity", "setCurrentRenderedItem"};
                for (int index = 0; index < 3; index++) {
                    ENTITY_STATE[index] = lookup.unreflect(state.getMethod(getters[index])).bindTo(captured)
                            .asType(MethodType.methodType(int.class));
                    ENTITY_STATE[index + 3] = lookup.unreflect(state.getMethod(setters[index], int.class)).bindTo(captured)
                            .asType(MethodType.methodType(void.class, int.class));
                }
            } catch (ReflectiveOperationException | LinkageError exception) {
                java.util.Arrays.fill(ENTITY_STATE, null);
            }
            LOGGER.info("Oculus/Iris shader-pack integration detected");
        } catch (ClassNotFoundException exception) {
            if (Platform.isModLoaded(Platform.SHADER_MOD)) {
                LOGGER.error("{} is loaded but its shader API is unavailable. Support: {}",
                        Platform.SHADER_MOD_NAME, GltfRendererApi.SUPPORT_URL, exception);
            } else {
                LOGGER.debug("Oculus/Iris shader-pack integration is not installed");
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            LOGGER.error("Could not initialize Oculus/Iris shader-pack integration. Support: {}",
                    GltfRendererApi.SUPPORT_URL, exception);
        }
        IS_SHADER_PACK_IN_USE = isShaderPackInUse;
        IS_RENDERING_SHADOW_PASS = isRenderingShadowPass;
    }

    private GltfShaderPackCompat() {
    }

    private static final java.lang.reflect.Field SHADOW_VIEW = shadowField();

    private static java.lang.reflect.Field shadowField() {
        try {
            var field = Class.forName("net.irisshaders.iris.shadows.ShadowRenderer").getField("MODELVIEW");
            return field.getType() == org.joml.Matrix4f.class ? field : null;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    private enum Source { ENTITY, BLOCK, OTHER }
    private static final ClassValue<Source> WRAPPER = new ClassValue<>() {
        @Override
        protected Source computeValue(Class<?> type) {
            String name = type.getName();
            if (name.startsWith("net.minecraft.client.renderer.entity.EntityRenderDispatcher$$Lambda")) return Source.ENTITY;
            if (name.startsWith("net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher$$Lambda")) return Source.BLOCK;
            return Source.OTHER;
        }
    };

    // Newer versions wrap the buffers in a class of their own. The function inside tells what is being drawn.
    private static final MethodHandle WRAPPED_CHANGE = wrappedChange();

    private static MethodHandle wrappedChange() {
        try {
            var field = Class.forName("net.irisshaders.iris.layer.BufferSourceWrapper").getDeclaredField("typeChanger");
            field.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(field).asType(MethodType.methodType(Object.class, Object.class));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    private static Source source(net.minecraft.client.renderer.MultiBufferSource buffers) {
        if (WRAPPED_CHANGE == null || !buffers.getClass().getName().equals("net.irisshaders.iris.layer.BufferSourceWrapper")) return WRAPPER.get(buffers.getClass());
        try {
            return WRAPPER.get(((Object) WRAPPED_CHANGE.invokeExact((Object) buffers)).getClass());
        } catch (Throwable failure) {
            if (failure instanceof Error fatal) throw fatal;
            return Source.OTHER;
        }
    }

    static boolean isWorldSource(net.minecraft.client.renderer.MultiBufferSource buffers) {
        if (buffers == net.minecraft.client.Minecraft.getInstance().renderBuffers().bufferSource()) return true;
        if (!isShaderPackInUse()) return false;
        if (source(buffers) != Source.OTHER) return PHASES != null;
        if (buffers.getClass().getName().startsWith("net.irisshaders") || buffers.getClass().getName().contains("Dispatcher")) {
            missing("batching of entities and block entities", buffers.getClass().getName());
        }
        return false;
    }

    private static final java.util.Set<String> MISSING = java.util.Collections.synchronizedSet(new java.util.TreeSet<>());

    static void missing(String feature, Object detail) {
        if (IS_SHADER_PACK_IN_USE != null && MISSING.add(feature)) {
            LOGGER.warn("This {} version does not support {} for glTF models, a slower path is used ({}). Support: {}",
                    Platform.SHADER_MOD_NAME, feature, detail, GltfRendererApi.SUPPORT_URL);
        }
    }

    static String missingFeatures() {
        return String.join(", ", MISSING);
    }

    static EntityState worldState(net.minecraft.client.renderer.MultiBufferSource buffers) {
        EntityState ids = captureEntityState();
        if (ids == null || !isShaderPackInUse()) return ids;
        Source source = source(buffers);
        if (source == Source.OTHER) return ids;
        return PHASES == null ? null : new EntityState(ids.entity, ids.blockEntity, ids.item, source);
    }

    private record Phases(MethodHandle pipeline, MethodHandle get, MethodHandle set, Object entity, Object block) {}
    private static final Phases PHASES = resolvePhases();

    private static Phases resolvePhases() {
        if (IS_SHADER_PACK_IN_USE == null) return null;
        try {
            var lookup = MethodHandles.publicLookup();
            var iris = Class.forName("net.irisshaders.iris.Iris");
            var manager = iris.getMethod("getPipelineManager").invoke(null);
            var pipeline = Class.forName("net.irisshaders.iris.pipeline.WorldRenderingPipeline");
            var phase = Class.forName("net.irisshaders.iris.pipeline.WorldRenderingPhase");
            return new Phases(lookup.unreflect(manager.getClass().getMethod("getPipelineNullable")).bindTo(manager),
                    lookup.unreflect(pipeline.getMethod("getPhase")), lookup.unreflect(pipeline.getMethod("setPhase", phase)),
                    phase.getField("ENTITIES").get(null), phase.getField("BLOCK_ENTITIES").get(null));
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            LOGGER.warn("Shader-pack world phases are unavailable, using caller buffers", unavailable);
            missing("batching", unavailable);
            return null;
        }
    }

    private static Object lastPipeline;

    static boolean packChanged() {
        if (PHASES == null) return false;
        try {
            Object pipeline = PHASES.pipeline.invoke();
            boolean changed = pipeline != lastPipeline;
            lastPipeline = pipeline;
            return changed;
        } catch (Throwable error) {
            if (error instanceof Error fatal) throw fatal;
            return false;
        }
    }

    static Phase enterPhase(EntityState ids) {
        if (ids.source == Source.OTHER) return Phase.UNCHANGED;
        try {
            Object pipeline = PHASES.pipeline.invoke();
            if (pipeline == null) return Phase.UNCHANGED;
            Object old = PHASES.get.invoke(pipeline);
            Object next = ids.source == Source.BLOCK ? PHASES.block : PHASES.entity;
            if (old == next) return Phase.UNCHANGED;
            PHASES.set.invoke(pipeline, next);
            return new Phase(pipeline, old);
        } catch (Throwable error) {
            if (error instanceof Error fatal) throw fatal;
            throw new IllegalStateException("Could not select shader-pack world phase", error);
        }
    }

    record Phase(Object pipeline, Object previous) implements AutoCloseable {
        static final Phase UNCHANGED = new Phase(null, null);

        public void close() {
            if (pipeline == null) return;
            try {
                PHASES.set.invoke(pipeline, previous);
            } catch (Throwable error) {
                if (error instanceof Error fatal) throw fatal;
                throw new IllegalStateException("Could not restore shader-pack world phase", error);
            }
        }
    }

    static org.joml.Matrix4f shadowView() {
        if (!isRenderingShadowPass()) return null;
        if (SHADOW_VIEW == null) {
            missing("shadow distance", "ShadowRenderer.MODELVIEW");
            return null;
        }
        try {
            return (org.joml.Matrix4f) SHADOW_VIEW.get(null);
        } catch (IllegalAccessException unavailable) {
            return null;
        }
    }

    static boolean isShaderPackInUse() {
        return invoke(IS_SHADER_PACK_IN_USE);
    }

    static boolean isRenderingShadowPass() {
        return invoke(IS_RENDERING_SHADOW_PASS);
    }

    static EntityState captureEntityState() {
        if (!isShaderPackInUse()) return EntityState.DEFAULT;
        if (ENTITY_STATE[0] == null) return null;
        try {
            return new EntityState((int) ENTITY_STATE[0].invokeExact(),
                    (int) ENTITY_STATE[1].invokeExact(), (int) ENTITY_STATE[2].invokeExact());
        } catch (Throwable exception) {
            if (exception instanceof VirtualMachineError fatal) throw fatal;
            if (exception instanceof ThreadDeath fatal) throw fatal;
            throw new IllegalStateException("Could not capture shader-pack entity state", exception);
        }
    }

    static void applyEntityState(EntityState state) {
        if (ENTITY_STATE[0] == null || !isShaderPackInUse()) return;
        try {
            ENTITY_STATE[3].invokeExact(state.entity);
            ENTITY_STATE[4].invokeExact(state.blockEntity);
            ENTITY_STATE[5].invokeExact(state.item);
        } catch (Throwable exception) {
            if (exception instanceof VirtualMachineError fatal) throw fatal;
            if (exception instanceof ThreadDeath fatal) throw fatal;
            throw new IllegalStateException("Could not restore shader-pack entity state", exception);
        }
    }

    record EntityState(int entity, int blockEntity, int item, Source source) {
        EntityState(int entity, int blockEntity, int item) {
            this(entity, blockEntity, item, Source.OTHER);
        }

        private static final EntityState DEFAULT = new EntityState(0, 0, 0);
    }

    private static boolean invoke(MethodHandle method) {
        if (method == null) {
            return false;
        }
        try {
            return (boolean) method.invokeExact();
        } catch (Throwable exception) {
            if (exception instanceof VirtualMachineError fatal) throw fatal;
            if (exception instanceof ThreadDeath fatal) throw fatal;
            if (INVOCATION_FAILURE_LOGGED.compareAndSet(false, true)) {
                LOGGER.error("Oculus/Iris shader-pack state query failed. Support: {}",
                        GltfRendererApi.SUPPORT_URL, exception);
            }
            return false;
        }
    }
}
