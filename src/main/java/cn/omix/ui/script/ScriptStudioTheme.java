package cn.omix.ui.script;

/**
 * Modern frosted-glass Dark & Light color palettes for the native NanoVG
 * Omix Script Studio ({@link ScriptManagerScreen}).
 */
public final class ScriptStudioTheme {
    public static final int ACCENT = 0xFF6874EC;
    public static final int ACCENT_HOVER = 0xFF7B86F4;
    public static final int ACCENT_RGB = 0x006874EC;
    public static final int LIVE_GREEN = 0xFF2FD19A;
    public static final int WARN_AMBER = 0xFFE9AD4F;
    public static final int ERROR_RED = 0xFFE66F74;
    public static final int TRAFFIC_RED = 0xFFE66F74;
    public static final int TRAFFIC_AMBER = 0xFFE9AD4F;
    public static final int TRAFFIC_GREEN = 0xFF45B998;

    public static final ScriptStudioTheme DARK = new ScriptStudioTheme(
            true,
            0xEB151822, // shell
            0x26FFFFFF, // shellBorder
            0x18FFFFFF, // shellInnerTop
            0xD612151E, // sidebar
            0xE01B1F2B, // surface
            0xFF1F2330, // surfaceSolid
            0xF0252A3A, // surfaceHover
            0xD811141C, // editorBg
            0xE6151924, // gutterBg
            0xFF232838, // activeLineBg
            0x366874EC, // selectionBg
            0xD8171B26, // soft
            0x1AFFFFFF, // line
            0x2BFFFFFF, // lineStrong
            0xFFF1F3F9, // text
            0xFF9AA1B2, // muted
            0xFF687082, // faint
            0x88000000, // shadow
            0x55000000, // backdropDim
            // Java syntax colors (Tokyo Night / One Dark inspired)
            0xFFC694FF, // synKeyword
            0xFF7AC0FF, // synType
            0xFFE7B66B, // synAnnotation
            0xFF8BE2A8, // synString
            0xFFF2A477, // synNumber
            0xFF6A738B, // synComment
            0xFF87D0FA, // synCall
            0xFFA6B0C6, // synPunct
            0xFFE2E7F2  // synPlain
    );

    public static final ScriptStudioTheme LIGHT = new ScriptStudioTheme(
            false,
            0xE6E4E7F0, // shell
            0x90FFFFFF, // shellBorder
            0xC0FFFFFF, // shellInnerTop
            0xCCEEF0F7, // sidebar
            0xE8F9FAFD, // surface
            0xFFF7F8FC, // surfaceSolid
            0xF8FFFFFF, // surfaceHover
            0xEBFFFFFF, // editorBg
            0xEBF4F6FA, // gutterBg
            0xFFEFF2FA, // activeLineBg
            0x2C6874EC, // selectionBg
            0xD8EAEDF5, // soft
            0x22575C6F, // line
            0x364B5063, // lineStrong
            0xFF1E222C, // text
            0xFF747B8C, // muted
            0xFFA0A6B5, // faint
            0x44171B29, // shadow
            0x30000000, // backdropDim
            // Java syntax colors (Light IDE)
            0xFF7C3AED, // synKeyword
            0xFF2563EB, // synType
            0xFFB45309, // synAnnotation
            0xFF15803D, // synString
            0xFFC2410C, // synNumber
            0xFF8C94A6, // synComment
            0xFF0369A1, // synCall
            0xFF64748B, // synPunct
            0xFF1E293B  // synPlain
    );

    public final boolean dark;
    public final int shell;
    public final int shellBorder;
    public final int shellInnerTop;
    public final int sidebar;
    public final int surface;
    public final int surfaceSolid;
    public final int surfaceHover;
    public final int editorBg;
    public final int gutterBg;
    public final int activeLineBg;
    public final int selectionBg;
    public final int soft;
    public final int line;
    public final int lineStrong;
    public final int text;
    public final int muted;
    public final int faint;
    public final int shadow;
    public final int backdropDim;

    public final int synKeyword;
    public final int synType;
    public final int synAnnotation;
    public final int synString;
    public final int synNumber;
    public final int synComment;
    public final int synCall;
    public final int synPunct;
    public final int synPlain;

    private ScriptStudioTheme(
            boolean dark,
            int shell,
            int shellBorder,
            int shellInnerTop,
            int sidebar,
            int surface,
            int surfaceSolid,
            int surfaceHover,
            int editorBg,
            int gutterBg,
            int activeLineBg,
            int selectionBg,
            int soft,
            int line,
            int lineStrong,
            int text,
            int muted,
            int faint,
            int shadow,
            int backdropDim,
            int synKeyword,
            int synType,
            int synAnnotation,
            int synString,
            int synNumber,
            int synComment,
            int synCall,
            int synPunct,
            int synPlain
    ) {
        this.dark = dark;
        this.shell = shell;
        this.shellBorder = shellBorder;
        this.shellInnerTop = shellInnerTop;
        this.sidebar = sidebar;
        this.surface = surface;
        this.surfaceSolid = surfaceSolid;
        this.surfaceHover = surfaceHover;
        this.editorBg = editorBg;
        this.gutterBg = gutterBg;
        this.activeLineBg = activeLineBg;
        this.selectionBg = selectionBg;
        this.soft = soft;
        this.line = line;
        this.lineStrong = lineStrong;
        this.text = text;
        this.muted = muted;
        this.faint = faint;
        this.shadow = shadow;
        this.backdropDim = backdropDim;
        this.synKeyword = synKeyword;
        this.synType = synType;
        this.synAnnotation = synAnnotation;
        this.synString = synString;
        this.synNumber = synNumber;
        this.synComment = synComment;
        this.synCall = synCall;
        this.synPunct = synPunct;
        this.synPlain = synPlain;
    }

    public static int accentAlpha(float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (a << 24) | ACCENT_RGB;
    }

    public static int colorAlpha(int argb, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    public static ScriptStudioTheme of(boolean dark) {
        return dark ? DARK : LIGHT;
    }
}
