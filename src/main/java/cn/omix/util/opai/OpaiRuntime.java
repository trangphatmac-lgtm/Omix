package cn.omix.util.opai;

import cn.omix.Client;
import cn.omix.ui.opai.HudEditorScreen;
import cn.omix.ui.opai.OpaiClickGuiScreen;
import cn.omix.util.opai.bridge.FeatureManager;
import cn.omix.util.opai.island.DynamicIslandManager;
import cn.omix.util.opai.render.NVGRenderer;
import cn.omix.util.opai.render.NanoGui;
import net.minecraft.client.MinecraftClient;

public final class OpaiRuntime {
   public static void renderHud() {
      var mc = MinecraftClient.getInstance();
      if (!canRender(mc)) return;

      var hud = FeatureManager.hud();
      if (!showsWidgets(mc, hud) || !NVGRenderer.beginFrame()) return;

      try {
         hud.renderNano();
         DynamicIslandManager.renderNano();
      } finally {
         finishFrame();
      }
   }

   public static void renderScreen() {
      var mc = MinecraftClient.getInstance();
      if (!canRender(mc)) return;

      var screen = mc.currentScreen;
      var hud = FeatureManager.hud();
      boolean widgets = showsWidgets(mc, hud);
      boolean chestOverlay = widgets && DynamicIslandManager.hasChestOverlay();
      boolean editorOutline = widgets && screen instanceof HudEditorScreen;
      if (!(screen instanceof NanoGui) && !chestOverlay && !editorOutline) return;
      if (!NVGRenderer.beginFrame()) return;

      try {
         if (chestOverlay) DynamicIslandManager.renderChestOverlay();
         if (screen instanceof NanoGui gui) {
            gui.renderNano();
            if (gui instanceof OpaiClickGuiScreen opai) opai.drawHudEditButton();
         }
         if (editorOutline) ((HudEditorScreen) screen).renderOutline();
      } finally {
         finishFrame();
      }
   }

   private static boolean canRender(MinecraftClient mc) {
      return Client.instance != null && Client.instance.getModuleManager() != null && mc.getOverlay() == null;
   }

   private static boolean showsWidgets(MinecraftClient mc, OpaiHud hud) {
      return mc.player != null && mc.world != null && hud != null && !mc.options.hudHidden
         && (hud.isEnabled() || mc.currentScreen instanceof HudEditorScreen);
   }

   private static void finishFrame() {
      try {
         NVGRenderer.endFrame();
      } finally {
         NVGRenderer.clearScissors();
      }
   }
}
