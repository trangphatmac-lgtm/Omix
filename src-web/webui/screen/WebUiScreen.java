package im.webui.screen;

import im.webui.WebUiRuntime;
import im.webui.backend.BrowserPreparationProgress;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class WebUiScreen extends Screen {
    private final Screen parent;
    private final WebScreenType type;
    private boolean closing;

    public WebUiScreen(Screen parent, WebScreenType type) {
        super(Text.literal("Omix WebUI — " + type.routeName()));
        // Web panels share a runtime: navigating between them replaces the panel.
        // Returning to a retired WebUiScreen would leave its browser hidden forever.
        this.parent = parent instanceof WebUiScreen web ? web.parent
                : parent instanceof net.minecraft.client.gui.screen.ChatScreen ? null : parent;
        this.type = type;
    }

    public WebScreenType getType() {
        return type;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        WebUiRuntime runtime = WebUiRuntime.getInstance();
        if (runtime.isBrowserTextureReady()) {
            runtime.render(context);
            return;
        }

        context.fill(0, 0, width, height, 0xFF101218);
        boolean failed = runtime.getState() == im.webui.WebUiState.FAILED;
        String status = failed ? "WebUI failed — press Esc" : "Loading WebUI…";
        context.drawCenteredTextWithShadow(
                textRenderer,
                Text.literal(status),
                width / 2,
                height / 2 - 16,
                failed ? 0xFFFF7777 : 0xFFFFFFFF
        );

        if (failed) {
            Throwable failure = runtime.getFailure();
            String detail = failure == null || failure.getMessage() == null
                    ? runtime.getState().name()
                    : failure.getMessage();
            int detailWidth = Math.max(1, width - 32);
            int centerX = width / 2;
            int detailY = height / 2 + 2;
            int bottom = height - 12;
            var lines = textRenderer.wrapLines(Text.literal(detail), detailWidth);
            int limit = Math.max(1, Math.min(8, (bottom - detailY) / (textRenderer.fontHeight + 2)));
            for (int i = 0; i < Math.min(lines.size(), limit); i++) {
                if (i == limit - 1 && lines.size() > limit) {
                    context.drawCenteredTextWithShadow(textRenderer, Text.literal("…"), centerX, detailY, 0xFFFFAAAA);
                } else {
                    context.drawCenteredTextWithShadow(textRenderer, lines.get(i), centerX, detailY, 0xFFFFAAAA);
                }
                detailY += textRenderer.fontHeight + 2;
            }
            return;
        }

        BrowserPreparationProgress progress = runtime.getPreparationProgress();
        String detail = preparationDetail(runtime, progress);
        context.drawCenteredTextWithShadow(
                textRenderer,
                Text.literal(detail),
                width / 2,
                height / 2 + 2,
                0xFFB8C0D9
        );

        if (progress.progress() >= 0.0F) {
            int barWidth = Math.min(240, Math.max(120, width / 3));
            int barX = width / 2 - barWidth / 2;
            int barY = height / 2 + 20;
            context.fill(barX, barY, barX + barWidth, barY + 4, 0xFF303541);
            context.fill(
                    barX,
                    barY,
                    barX + Math.round(barWidth * progress.progress()),
                    barY + 4,
                    0xFF55A8FF
            );
        }
    }

    @Override
    public void close() {
        WebUiRuntime runtime = WebUiRuntime.getInstance();
        if (type.equals(WebScreenType.CLICK_GUI) && runtime.isBrowserTextureReady()) {
            if (closing) {
                return;
            }
            closing = true;
            runtime.beginScreenCloseAnimation();
            long closeDelay = 300L;
            CompletableFuture.delayedExecutor(closeDelay, TimeUnit.MILLISECONDS)
                    .execute(() -> MinecraftClient.getInstance().execute(this::finishClose));
            return;
        }
        finishClose();
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
            close();
            return true;
        }
        return closing || super.keyPressed(input);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private void finishClose() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.currentScreen == this) {
            // An old ClickGUI animation must not close a newer panel.
            WebUiRuntime.getInstance().closeScreen();
            client.setScreen(parent);
        }
    }

    private static String preparationDetail(
            WebUiRuntime runtime,
            BrowserPreparationProgress progress
    ) {
        if (runtime.getState() != im.webui.WebUiState.CEF_PREPARING) {
            return runtime.getState().name();
        }
        if (progress.totalBytes() > 0L) {
            double downloaded = progress.bytesRead() / 1024.0D / 1024.0D;
            double total = progress.totalBytes() / 1024.0D / 1024.0D;
            return "%s — %.1f / %.1f MB".formatted(progress.task(), downloaded, total);
        }
        if (progress.progress() >= 0.0F) {
            return "%s — %d%%".formatted(progress.task(), Math.round(progress.progress() * 100.0F));
        }
        return progress.task();
    }
}
