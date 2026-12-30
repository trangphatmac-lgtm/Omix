package cn.omix.module.impl.render;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.util.render.ShaderPackCompat;
import cn.omix.util.render.rain.RainReflectionRenderer;
import cn.omix.util.render.rain.RainSurface;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.world.ClientWorld;

public final class RainReflections extends Module {
    private final ModeValue quality = new ModeValue("Reflection quality", "Classic", "Classic", "Cinematic SSR");
    private final RainSurface surface = new RainSurface();
    private final RainReflectionRenderer renderer = new RainReflectionRenderer();

    public RainReflections() {
        super("Rain Reflections", Category.Render);
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> invalidateChunk(chunk.getPos().x, chunk.getPos().z));
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> invalidateChunk(chunk.getPos().x, chunk.getPos().z));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!isNativeBehaviorActive()) return;
            if (quality.is("Classic") || client.world == null || !client.world.canHaveWeather() || ShaderPackCompat.active()) {
                surface.clear();
            } else if (!client.isPaused()) {
                surface.tick(client.world, client.getCameraEntity());
            }
        });
    }

    public void invalidateChunk(int cx, int cz) {
        if (mc.isOnThread()) renderer.invalidateChunk(cx, cz);
        else mc.execute(() -> renderer.invalidateChunk(cx, cz));
    }

    public void resetProfileSettings() {
        quality.setValue("Classic");
        surface.clear();
    }

    @Override
    public void onDisable() {
        surface.clear();
        mc.execute(renderer::close);
    }

    @EventTarget
    private void onWorld(WorldEvent event) {
        onDisable();
    }

    public void splash(ClientWorld world, double x, double y, double z) {
        if (isNativeBehaviorActive() && quality.is("Cinematic SSR")) surface.splash(world, x, y, z);
    }

    @EventTarget
    @EventPriority(Integer.MIN_VALUE)
    private void render(Render3DEvent event) {
        if (mc.world == null || !mc.world.canHaveWeather() || mc.getCameraEntity() == null) return;
        float rain = mc.world.getRainGradient(event.getTickDelta());
        RainSurface film = quality.is("Classic") ? null : surface;
        if (rain <= .01F && (film == null || !film.wet())) return;
        var camera = mc.gameRenderer.getCamera();
        var medium = camera.getSubmersionType();
        if (medium == CameraSubmersionType.WATER || medium == CameraSubmersionType.LAVA || ShaderPackCompat.active()) return;
        renderer.render(mc.world, camera, event, rain, film);
    }
}
