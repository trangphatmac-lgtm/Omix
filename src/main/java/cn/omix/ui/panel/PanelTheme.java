package cn.omix.ui.panel;

/**
 * Exact light & dark visual palette extracted from the original Omix Web ClickGUI
 * ({@code ClickGuiScreen.svelte}), used by the native NanoVG Panel mode.
 */
public final class PanelTheme {
    public static final int ACCENT = 0xFF6874EC;
    public static final int ACCENT_RGB = 0x006874EC;
    public static final int TRAFFIC_RED = 0xFFE66F74;
    public static final int TRAFFIC_AMBER = 0xFFE9AD4F;
    public static final int TRAFFIC_GREEN = 0xFF45B998;
    public static final int ACTIVE_PILL_TEXT = 0xFF21A182;
    public static final int ACTIVE_PILL_BG = 0x1A21A182;
    public static final int PROTECTED_TEXT = 0xFF29A78A;
    public static final int PROTECTED_DOT = 0xFF29B394;
    public static final int PROTECTED_HALO = 0x1A29B394;
    public static final int DANGER = 0xFFD9535F;
    public static final int DANGER_BG = 0x14DC565D;
    public static final int DANGER_BORDER = 0x47DC565D;
    public static final int TOAST_OK_TEXT = 0xFF218F77;
    public static final int TOAST_OK_BORDER = 0x332AA689;
    public static final int TOAST_ERR_TEXT = 0xFFD5525E;
    public static final int TOAST_ERR_BORDER = 0x33D8525E;

    public static final PanelTheme LIGHT = new PanelTheme(
            false,
            0xE0E1E3EA, // shell: rgba(225, 227, 234, .88)
            0x85FFFFFF, // shellBorder: rgba(255, 255, 255, .52)
            0xB3FFFFFF, // shellInnerTop: rgba(255, 255, 255, .70)
            0xC2F4F5F9, // sidebar: rgba(244, 245, 249, .76)
            0xD9FAFAFC, // surface: rgba(250, 250, 252, .85)
            0xFFF7F7FA, // surfaceSolid: #f7f7fa
            0xF5FFFFFF, // surfaceHover: rgba(255, 255, 255, .96)
            0x8FFFFFFF, // panelBorder: rgba(255, 255, 255, .56)
            0x80FFFFFF, // panelInnerTop: rgba(255, 255, 255, .50)
            0xD1EBECF2, // soft: rgba(235, 236, 242, .82)
            0x21575C6F, // line: rgba(87, 92, 111, .13)
            0x334B5063, // lineStrong: rgba(75, 80, 99, .20)
            0xFF20232C, // text: #20232c
            0xFF818592, // muted: #818592
            0xFFAAADB7, // faint: #aaadb7
            0x47171B29, // shadow: rgba(23, 27, 41, .28)
            0x1A1C202E, // panelShadow: rgba(28, 32, 46, .10)
            0x3DFFFFFF, // titlebarBg: rgba(255, 255, 255, .24)
            0x38FFFFFF, // statusbarBg: rgba(255, 255, 255, .22)
            0x14FFFFFF, // settingRowBg: rgba(255, 255, 255, .08)
            0x3D121622, // menuShadow: rgba(18, 22, 34, .24)
            0x33000000  // backdropDim
    );

    public static final PanelTheme DARK = new PanelTheme(
            true,
            0xEB1C1F28, // shell: rgba(28, 31, 40, .92)
            0x24FFFFFF, // shellBorder
            0x14FFFFFF, // shellInnerTop
            0xCC171A22, // sidebar: rgba(23, 26, 34, .80)
            0xE6262934, // surface: rgba(38, 41, 52, .90)
            0xFF272A34, // surfaceSolid: #272a34
            0xFA313542, // surfaceHover: rgba(49, 53, 66, .98)
            0x14FFFFFF, // panelBorder: rgba(255, 255, 255, .08)
            0x0DFFFFFF, // panelInnerTop: rgba(255, 255, 255, .05)
            0xD61D2029, // soft: rgba(29, 32, 41, .84)
            0x17FFFFFF, // line: rgba(255, 255, 255, .09)
            0x29FFFFFF, // lineStrong: rgba(255, 255, 255, .16)
            0xFFF1F2F7, // text: #f1f2f7
            0xFF9B9FAC, // muted: #9b9fac
            0xFF6F7482, // faint: #6f7482
            0x80000000, // shadow: rgba(0, 0, 0, .50)
            0x30000000, // panelShadow: rgba(0, 0, 0, .19)
            0x07FFFFFF, // titlebarBg: rgba(255, 255, 255, .025)
            0x05FFFFFF, // statusbarBg: rgba(255, 255, 255, .02)
            0x05FFFFFF, // settingRowBg: rgba(255, 255, 255, .018)
            0x66000000, // menuShadow
            0x55000000  // backdropDim
    );

    public final boolean dark;
    public final int shell;
    public final int shellBorder;
    public final int shellInnerTop;
    public final int sidebar;
    public final int surface;
    public final int surfaceSolid;
    public final int surfaceHover;
    public final int panelBorder;
    public final int panelInnerTop;
    public final int soft;
    public final int line;
    public final int lineStrong;
    public final int text;
    public final int muted;
    public final int faint;
    public final int shadow;
    public final int panelShadow;
    public final int titlebarBg;
    public final int statusbarBg;
    public final int settingRowBg;
    public final int menuShadow;
    public final int backdropDim;

    private PanelTheme(
            boolean dark,
            int shell,
            int shellBorder,
            int shellInnerTop,
            int sidebar,
            int surface,
            int surfaceSolid,
            int surfaceHover,
            int panelBorder,
            int panelInnerTop,
            int soft,
            int line,
            int lineStrong,
            int text,
            int muted,
            int faint,
            int shadow,
            int panelShadow,
            int titlebarBg,
            int statusbarBg,
            int settingRowBg,
            int menuShadow,
            int backdropDim
    ) {
        this.dark = dark;
        this.shell = shell;
        this.shellBorder = shellBorder;
        this.shellInnerTop = shellInnerTop;
        this.sidebar = sidebar;
        this.surface = surface;
        this.surfaceSolid = surfaceSolid;
        this.surfaceHover = surfaceHover;
        this.panelBorder = panelBorder;
        this.panelInnerTop = panelInnerTop;
        this.soft = soft;
        this.line = line;
        this.lineStrong = lineStrong;
        this.text = text;
        this.muted = muted;
        this.faint = faint;
        this.shadow = shadow;
        this.panelShadow = panelShadow;
        this.titlebarBg = titlebarBg;
        this.statusbarBg = statusbarBg;
        this.settingRowBg = settingRowBg;
        this.menuShadow = menuShadow;
        this.backdropDim = backdropDim;
    }

    public static int accentAlpha(float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (a << 24) | ACCENT_RGB;
    }

    public static PanelTheme of(boolean dark) {
        return dark ? DARK : LIGHT;
    }
}
