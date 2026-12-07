package cn.omix.ui.panel;

import cn.omix.module.Category;
import cn.omix.module.impl.render.ClickGui;
import cn.omix.module.value.Value;
import cn.omix.module.value.impl.ModeValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class PanelClickGuiTest {
    @Test
    void clickGuiReplacesWebModeWithPanelDefaultAndIgnoresLegacyWebValue() throws Exception {
        ClickGui gui = new ClickGui();
        ModeValue mode = null;
        for (var field : ClickGui.class.getDeclaredFields()) {
            if (Value.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                Value value = (Value) field.get(gui);
                if ("Mode".equals(value.getName())) {
                    mode = (ModeValue) value;
                    break;
                }
            }
        }
        assertNotNull(mode);
        assertEquals("Panel", mode.getValue());
        assertFalse(Arrays.asList(mode.getModes()).contains("Web"));
        assertTrue(Arrays.asList(mode.getModes()).contains("Panel"));

        // Legacy saved configs containing "Web" must stay on the Panel default.
        mode.setValue("Web");
        assertEquals("Panel", mode.getValue());
    }

    @Test
    void stateStoreRoundTripsThemeAndNavigation(@TempDir Path dir) {
        Path file = dir.resolve("panel-clickgui.json");
        PanelStateStore store = new PanelStateStore(file);
        assertFalse(store.isDarkTheme());
        assertEquals(PanelStateStore.View.MODULES, store.getView());
        assertEquals("Combat", store.getActiveCategory());

        store.setDarkTheme(true);
        store.setView(PanelStateStore.View.CONFIGS);
        store.setActiveCategory("Render");
        store.setSelectedModuleName("ClickGui");
        store.setSearch("aura");
        store.setSelectedConfig("Hypixel");
        store.setModuleScroll(120.5f);
        store.setSettingsScroll(-50f);
        store.setConfigScroll(Float.NaN);
        store.save();

        PanelStateStore reloaded = new PanelStateStore(file);
        assertTrue(reloaded.isDarkTheme());
        assertEquals(PanelStateStore.View.CONFIGS, reloaded.getView());
        assertEquals("Render", reloaded.getActiveCategory());
        assertEquals("ClickGui", reloaded.getSelectedModuleName());
        assertEquals("aura", reloaded.getSearch());
        assertEquals("Hypixel", reloaded.getSelectedConfig());
        assertEquals(120.5f, reloaded.getModuleScroll(), 0.001f);
        assertEquals(0f, reloaded.getSettingsScroll(), 0.001f);
        assertEquals(0f, reloaded.getConfigScroll(), 0.001f);
    }

    @Test
    void stateStoreHandlesCorruptJsonGracefully(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("broken.json");
        Files.writeString(file, "{not valid json");
        PanelStateStore store = new PanelStateStore(file);
        assertFalse(store.isDarkTheme());
        assertEquals(PanelStateStore.View.MODULES, store.getView());
        assertEquals("Combat", store.getActiveCategory());
    }

    @Test
    void formattingValidationAndIconsMatchWebBehavior() {
        for (Category category : Category.values()) {
            assertNotNull(PanelClickGuiScreen.categoryIcon(category));
        }

        assertTrue(PanelClickGuiScreen.isValidConfigName("Default"));
        assertTrue(PanelClickGuiScreen.isValidConfigName("Hypixel_2.0 - Legit"));
        assertFalse(PanelClickGuiScreen.isValidConfigName(""));
        assertFalse(PanelClickGuiScreen.isValidConfigName(".."));
        assertFalse(PanelClickGuiScreen.isValidConfigName("bad/name"));

        assertEquals("14", PanelClickGuiScreen.formatNumber(14f, 1f));
        assertEquals("3.8", PanelClickGuiScreen.formatNumber(3.8f, 0.1f));
        assertEquals("0.25", PanelClickGuiScreen.formatNumber(0.25f, 0.05f));

        assertEquals(3.8f, PanelClickGuiScreen.quantizeNumber(3.82f, 3f, 8f, 0.1f), 0.0001f);
        assertEquals(8f, PanelClickGuiScreen.quantizeNumber(12f, 3f, 8f, 0.1f), 0.0001f);

        assertEquals("#6874ec", PanelClickGuiScreen.formatColorHex(new Color(0x68, 0x74, 0xEC)));
        assertEquals(new Color(0x68, 0x74, 0xEC), PanelClickGuiScreen.parseHexColor("#6874EC"));
        assertNull(PanelClickGuiScreen.parseHexColor("6874ec"));
        assertNull(PanelClickGuiScreen.parseHexColor("#12345"));
    }

    @Test
    void bundledBrandLogoResourceExists() {
        Path root = Path.of(System.getProperty("omix.test.root"));
        assertTrue(Files.isRegularFile(root.resolve("src/main/resources/assets/omix/textures/mainmenu/omix.png")));
    }
}
