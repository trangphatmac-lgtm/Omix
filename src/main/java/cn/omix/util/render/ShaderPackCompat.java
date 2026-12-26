package cn.omix.util.render;

import cn.omix.Client;
import net.fabricmc.loader.api.FabricLoader;

/** Resolve optional APIs once, but query the live pipeline after shader pack switches. */
public final class ShaderPackCompat {
    private interface Probe {
        boolean active() throws ReflectiveOperationException;
    }

    private static Probe probe;

    private ShaderPackCompat() {}

    public static boolean active() {
        try {
            if (probe == null) probe = find();
            return probe.active();
        } catch (ReflectiveOperationException | LinkageError error) {
            Client.logger.warn("Cannot query shader pack state, skipping world post-processing", error);
            probe = () -> true;
            return true;
        }
    }

    private static Probe find() throws ReflectiveOperationException {
        if (FabricLoader.getInstance().isModLoaded("iris")) {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object iris = api.getMethod("getInstance").invoke(null);
            var inUse = api.getMethod("isShaderPackInUse");
            return () -> Boolean.TRUE.equals(inUse.invoke(iris));
        }
        try {
            var loaded = Class.forName("net.optifine.shaders.Shaders", false, ShaderPackCompat.class.getClassLoader())
                    .getDeclaredField("shaderPackLoaded");
            loaded.setAccessible(true);
            return () -> loaded.getBoolean(null);
        } catch (ClassNotFoundException absent) {
            return () -> false;
        }
    }
}
