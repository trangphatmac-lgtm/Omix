package cn.omix.ui.agent.harness;

/**
 * Exact DeepSeek Harness design tokens extracted from {@code @deepseek-ai/dsh-client-ui-theme}
 * for both Dark ({@code #151517}) and Light ({@code #ffffff}) themes.
 */
public final class HarnessTheme {
    public final boolean dark;

    // Surfaces
    public final int bgBase;
    public final int sidebarFill;
    public final int sidebarHover;
    public final int sidebarActive;
    public final int newChatFill;
    public final int newChatHover;
    public final int layer1;
    public final int layer2;
    public final int layer3;
    public final int composerFill;
    public final int menuFill;
    public final int modalBackdrop;

    // Borders
    public final int borderL1;
    public final int borderL2;
    public final int borderL3;
    public final int borderL4;

    // Typography
    public final int textPrimary;
    public final int textSecondary;
    public final int textTertiary;
    public final int textCaption;

    // Brand & Accents
    public final int brandPrimary;
    public final int brandInverted;
    public final int accent;
    public final int accentSolid;
    public final int folderBlue;
    public final int previewBadgeBg;
    public final int previewBadgeText;
    public final int sendBtnActive;
    public final int sendBtnIdle;
    public final int sendBtnText;

    // Chat & Markdown
    public final int userBubble;
    public final int codeBlock;
    public final int codeBanner;
    public final int inlineCode;
    public final int toolTableBg;
    public final int taskDrawerBg;

    // Syntax highlighting
    public final int synKeyword;
    public final int synType;
    public final int synString;
    public final int synComment;
    public final int synMethod;

    // Semantic status & Trajectory swimlanes
    public final int success;
    public final int warning;
    public final int error;
    public final int laneInput;
    public final int laneModel;
    public final int laneTool;
    public final int badgeUserBg;
    public final int badgeUserText;
    public final int badgeAssistantBg;
    public final int badgeAssistantText;
    public final int badgeToolBg;
    public final int badgeToolText;

    // Omix floating switcher bar (top-right)
    public final int switcherBg = 0xE81E1F29;
    public final int switcherBorder = 0x24FFFFFF;
    public final int switcherPillActive = 0xDF6366F1;
    public final int switcherPillIdle = 0x16FFFFFF;
    public final int switcherPillHover = 0x28FFFFFF;
    public final int switcherLabel = 0xFF94A3B8;
    public final int switcherTextActive = 0xFFFFFFFF;
    public final int switcherTextIdle = 0xFFCBD5E1;

    private HarnessTheme(
            boolean dark,
            int bgBase, int sidebarFill, int sidebarHover, int sidebarActive,
            int newChatFill, int newChatHover,
            int layer1, int layer2, int layer3,
            int composerFill, int menuFill, int modalBackdrop,
            int borderL1, int borderL2, int borderL3, int borderL4,
            int textPrimary, int textSecondary, int textTertiary, int textCaption,
            int brandPrimary, int brandInverted,
            int accent, int accentSolid, int folderBlue,
            int previewBadgeBg, int previewBadgeText,
            int sendBtnActive, int sendBtnIdle, int sendBtnText,
            int userBubble, int codeBlock, int codeBanner, int inlineCode,
            int toolTableBg, int taskDrawerBg,
            int synKeyword, int synType, int synString, int synComment, int synMethod,
            int success, int warning, int error,
            int laneInput, int laneModel, int laneTool,
            int badgeUserBg, int badgeUserText,
            int badgeAssistantBg, int badgeAssistantText,
            int badgeToolBg, int badgeToolText
    ) {
        this.dark = dark;
        this.bgBase = bgBase;
        this.sidebarFill = sidebarFill;
        this.sidebarHover = sidebarHover;
        this.sidebarActive = sidebarActive;
        this.newChatFill = newChatFill;
        this.newChatHover = newChatHover;
        this.layer1 = layer1;
        this.layer2 = layer2;
        this.layer3 = layer3;
        this.composerFill = composerFill;
        this.menuFill = menuFill;
        this.modalBackdrop = modalBackdrop;
        this.borderL1 = borderL1;
        this.borderL2 = borderL2;
        this.borderL3 = borderL3;
        this.borderL4 = borderL4;
        this.textPrimary = textPrimary;
        this.textSecondary = textSecondary;
        this.textTertiary = textTertiary;
        this.textCaption = textCaption;
        this.brandPrimary = brandPrimary;
        this.brandInverted = brandInverted;
        this.accent = accent;
        this.accentSolid = accentSolid;
        this.folderBlue = folderBlue;
        this.previewBadgeBg = previewBadgeBg;
        this.previewBadgeText = previewBadgeText;
        this.sendBtnActive = sendBtnActive;
        this.sendBtnIdle = sendBtnIdle;
        this.sendBtnText = sendBtnText;
        this.userBubble = userBubble;
        this.codeBlock = codeBlock;
        this.codeBanner = codeBanner;
        this.inlineCode = inlineCode;
        this.toolTableBg = toolTableBg;
        this.taskDrawerBg = taskDrawerBg;
        this.synKeyword = synKeyword;
        this.synType = synType;
        this.synString = synString;
        this.synComment = synComment;
        this.synMethod = synMethod;
        this.success = success;
        this.warning = warning;
        this.error = error;
        this.laneInput = laneInput;
        this.laneModel = laneModel;
        this.laneTool = laneTool;
        this.badgeUserBg = badgeUserBg;
        this.badgeUserText = badgeUserText;
        this.badgeAssistantBg = badgeAssistantBg;
        this.badgeAssistantText = badgeAssistantText;
        this.badgeToolBg = badgeToolBg;
        this.badgeToolText = badgeToolText;
    }

    public static final HarnessTheme DARK = new HarnessTheme(
            true,
            0xFF151517, // bgBase (--dsw-alias-bg-base)
            0xFF1B1B1C, // sidebarFill (--dsw-specific-sidebar-fill)
            0xFF28292C, // sidebarHover
            0xFF353638, // sidebarActive
            0xFF43454A, // newChatFill (+ 新会话 pill)
            0xFF4E5056, // newChatHover
            0xFF232324, // layer1
            0xFF2C2C2E, // layer2 / settings card
            0xFF353638, // layer3
            0xFF2C2C2E, // composerFill
            0xF2303136, // menuFill
            0x88000000, // modalBackdrop
            0x0FFFFFFF, // borderL1 (6%)
            0x1FFFFFFF, // borderL2 (12%)
            0x29FFFFFF, // borderL3 (16%)
            0x33FFFFFF, // borderL4 (20%)
            0xFFF9FAFB, // textPrimary
            0xFFCFD3D6, // textSecondary
            0xFFADB2B8, // textTertiary
            0xFF81858C, // textCaption
            0xFFF9FAFB, // brandPrimary
            0xFF151517, // brandInverted
            0xFF7AAAFF, // accent (deepseek-400)
            0xFF5686FE, // accentSolid (deepseek-450)
            0xFF5B87E8, // folderBlue
            0xFF283142, // previewBadgeBg
            0xFFB7C8FE, // previewBadgeText
            0xFF5686FE, // sendBtnActive
            0xFF3C5382, // sendBtnIdle
            0xFFF9FAFB, // sendBtnText
            0xFF2C2C2E, // userBubble
            0xFF1B1B1C, // codeBlock
            0xFF222224, // codeBanner
            0xFF29292C, // inlineCode
            0xFF1E1E20, // toolTableBg
            0xFF232326, // taskDrawerBg
            0xFFF472B6, // synKeyword
            0xFF7AAAFF, // synType
            0xFF6EE7B7, // synString
            0xFF6B7280, // synComment
            0xFFC4B5FD, // synMethod
            0xFF22C55E, // success
            0xFFF59E0B, // warning
            0xFFF25A5A, // error
            0xFF6E7BF2, // laneInput
            0xFF7E66B8, // laneModel
            0xFFD99B43, // laneTool
            0xFF263354, // badgeUserBg
            0xFF8AB4FF, // badgeUserText
            0xFF312849, // badgeAssistantBg
            0xFFB99EFF, // badgeAssistantText
            0xFF3B2E1E, // badgeToolBg
            0xFFF5B04C  // badgeToolText
    );

    public static final HarnessTheme LIGHT = new HarnessTheme(
            false,
            0xFFFFFFFF, // bgBase
            0xFFF9FAFB, // sidebarFill
            0xFFF1F3F5, // sidebarHover
            0xFFEBEEF2, // sidebarActive
            0xFFF3F4F6, // newChatFill
            0xFFE9ECF2, // newChatHover
            0xFFFFFFFF, // layer1
            0xFFFFFFFF, // layer2
            0xFFF5F6F7, // layer3
            0xFFFFFFFF, // composerFill
            0xF5FFFFFF, // menuFill
            0x55000000, // modalBackdrop
            0x0A000000, // borderL1 (4%)
            0x1A000000, // borderL2 (10%)
            0x1F000000, // borderL3 (12%)
            0x29000000, // borderL4 (16%)
            0xFF0F1115, // textPrimary
            0xFF61666B, // textSecondary
            0xFF81858C, // textTertiary
            0xFFADB2B8, // textCaption
            0xFF0F1115, // brandPrimary
            0xFFFFFFFF, // brandInverted
            0xFF4176E6, // accent (deepseek-500)
            0xFF4176E6, // accentSolid
            0xFF4176E6, // folderBlue
            0xFFE4EDFD, // previewBadgeBg
            0xFF4176E6, // previewBadgeText
            0xFF4176E6, // sendBtnActive
            0xFFAEC6FA, // sendBtnIdle
            0xFFFFFFFF, // sendBtnText
            0xFFEDF3FE, // userBubble (deepseek-50)
            0xFFF9FAFB, // codeBlock
            0xFFF3F4F6, // codeBanner
            0xFFF1F3F5, // inlineCode
            0xFFF9FAFB, // toolTableBg
            0xFFF9FAFB, // taskDrawerBg
            0xFFBE185D, // synKeyword
            0xFF2563EB, // synType
            0xFF047857, // synString
            0xFF9CA3AF, // synComment
            0xFF6D28D9, // synMethod
            0xFF16A34A, // success
            0xFFDD8629, // warning
            0xFFEC1313, // error
            0xFF5686FE, // laneInput
            0xFF8B5CF6, // laneModel
            0xFFE59A2E, // laneTool
            0xFFE4EDFD, // badgeUserBg
            0xFF2563EB, // badgeUserText
            0xFFF3E8FF, // badgeAssistantBg
            0xFF7C3AED, // badgeAssistantText
            0xFFFEF3C7, // badgeToolBg
            0xFFD97706  // badgeToolText
    );
}
