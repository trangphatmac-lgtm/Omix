package tritium.screens.ncm.panels;

import tritium.desktop.DesktopChatColor;
import tritium.desktop.AppTheme;
import tritium.desktop.DesktopAppState;
import tritium.rendering.material.UiMaterials;
import tritium.management.FontManager;
import tritium.ncm.music.CloudMusic;
import tritium.ncm.music.dto.Music;
import tritium.ncm.music.dto.PlayList;
import tritium.rendering.TextureManager;
import tritium.rendering.animation.Interpolations;
import tritium.rendering.texture.Textures;
import tritium.rendering.ui.widgets.LabelWidget;
import tritium.rendering.ui.widgets.IconWidget;
import tritium.rendering.ui.widgets.RoundedImageWidget;
import tritium.rendering.ui.widgets.RoundedRectWidget;
import tritium.screens.ncm.NCMScreen;
import tritium.utils.Location;

import java.awt.*;

/**
 * @author IzumiiKonata
 * Date: 2025/10/17 20:40
 */
public class MusicWidget extends RoundedRectWidget {

    private static final double RIGHT_PADDING = 8;
    private static final double ACTION_GAP = 6;
    private static final double ACTION_SIZE = 20;

    public PlayList playList;
    public Music music;
    boolean coverLoaded = false;
    private float materialHover;
    private long nextFeedbackUntil;

    public MusicWidget(Music music, PlayList playList, int index) {
        super(0, 0, 0, 30);
        this.music = music;
        this.playList = playList;
        DownloadButton downloadButton = new DownloadButton(ACTION_SIZE, this.music);

        RoundedRectWidget rrHoverIndicator = new RoundedRectWidget();
        this.addChild(rrHoverIndicator);
        rrHoverIndicator
                .setAlpha(0f)
                .setClickable(false);
        rrHoverIndicator.setBeforeRenderCallback(() -> rrHoverIndicator
                .setMargin(0)
                .setRadius(this.getRadius())
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)));

        RoundedRectWidget rrPlayingIndicator = new RoundedRectWidget();
        this.addChild(rrPlayingIndicator);
        rrPlayingIndicator
                .setAlpha(0f)
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT))
                .setClickable(false);
        if (CloudMusic.currentlyPlaying != null && CloudMusic.currentlyPlaying.getId() == music.getId()) {
            rrPlayingIndicator.setAlpha(1f);
        }
        rrPlayingIndicator.setBeforeRenderCallback(() -> rrPlayingIndicator
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT))
                .setMargin(0)
                .setRadius(this.getRadius()));

        this.setBeforeRenderCallback(() -> {
            downloadButton.setHidden(!DesktopAppState.preferences().navigation().isList());

            // 只在这个 music 被渲染的时候才加载封面
            if (!coverLoaded) {
                coverLoaded = true;
                this.loadCover();
            }

            this.setBounds(this.getParentWidth(), 30);
            this.setColor(NCMScreen.getColor(index % 2 == 0 ? NCMScreen.ColorType.ELEMENT_BACKGROUND : NCMScreen.ColorType.GENERIC_BACKGROUND));

            if (CloudMusic.currentlyPlaying != null && CloudMusic.currentlyPlaying.getId() == music.getId()) {
//                this.setColor(0xFFD60017);
                rrPlayingIndicator.setAlpha(Interpolations.interpolate(rrPlayingIndicator.getWidgetAlpha(), .9f, .4f));
                rrPlayingIndicator.setHidden(false);
            } else if (this.isHovering()) {
//                this.setColor(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER));
                rrHoverIndicator.setAlpha(Interpolations.interpolate(rrHoverIndicator.getWidgetAlpha(), 1, .3f));
                rrHoverIndicator.setHidden(false);
            } else {
                rrPlayingIndicator.setAlpha(Interpolations.interpolate(rrPlayingIndicator.getWidgetAlpha(), 0, .4f));
                rrHoverIndicator.setAlpha(Interpolations.interpolate(rrHoverIndicator.getWidgetAlpha(), 0, .3f));

                if (rrPlayingIndicator.getWidgetAlpha() <= .05f)
                    rrPlayingIndicator.setHidden(true);

                if (rrHoverIndicator.getWidgetAlpha() <= .05f)
                    rrHoverIndicator.setHidden(true);
            }

            // The glass row is painted once; legacy state layers would stack opaque materials.
            if (UiMaterials.enabled()) {
                rrHoverIndicator.setHidden(true);
                rrPlayingIndicator.setHidden(true);
            }
            this.setRadius(2);
        });

        this.setOnClickCallback((x, y, i) -> {

            if (i == 0)
                CloudMusic.play(playList.getMusics(), index, playList);

            return true;
        });

        RoundedImageWidget cover = new RoundedImageWidget(this.music.getSmallCoverLocation(), 0, 0, 0, 0);
        this.addChild(cover);
        cover.fadeIn();
        cover.setLinearFilter(true);
        cover.setBeforeRenderCallback(() -> {
            cover.setRadius(2);
            cover.setBounds(24, 24);
            cover.centerVertically();
            cover.setPosition(30, cover.getRelativeY());
        });
        cover.setClickable(false);

        LabelWidget lblMusicIndex = new LabelWidget(String.valueOf(index + 1), FontManager.pf14bold);
        this.addChild(lblMusicIndex);

        lblMusicIndex.setBeforeRenderCallback(() -> {
            if (useAccentText())
                lblMusicIndex.setColor(NCMScreen.getColor(NCMScreen.ColorType.ON_ACCENT));
            else
                lblMusicIndex.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            lblMusicIndex.centerVertically();
            lblMusicIndex.setPosition(cover.getRelativeX() - 4 - lblMusicIndex.getWidth(), lblMusicIndex.getRelativeY());
        });

        lblMusicIndex.setClickable(false);

        LabelWidget lblMusicDuration = new LabelWidget(formatDuration(music.getDuration()), FontManager.pf14bold);
        this.addChild(lblMusicDuration);
        lblMusicDuration.setBeforeRenderCallback(() -> {
            if (useAccentText())
                lblMusicDuration.setColor(NCMScreen.getColor(NCMScreen.ColorType.ON_ACCENT));
            else
                lblMusicDuration.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            lblMusicDuration.centerVertically();
            lblMusicDuration.setPosition(this.getWidth() - RIGHT_PADDING - lblMusicDuration.getWidth(), lblMusicDuration.getRelativeY());
        });
        lblMusicDuration.setClickable(false);

        FavoriteButton favoriteButton = new FavoriteButton(ACTION_SIZE, () -> this.music);
        favoriteButton.setInheritMaterial(true);
        this.addChild(favoriteButton);
        favoriteButton.setBeforeRenderCallback(() -> favoriteButton
                .setMonochrome(isPlaying())
                .setOnAccent(useAccentText())
                .setPosition(lblMusicDuration.getRelativeX()
                                - (DesktopAppState.preferences().navigation().isList() ? 3 : 2) * (ACTION_SIZE + ACTION_GAP),
                        (this.getHeight() - favoriteButton.getHeight()) * .5));

        // icomoon 'j': playlist-add, matching the neighboring favorite control.
        IconWidget playNext = new IconWidget("j", FontManager.icon30, 0, 0, ACTION_SIZE, ACTION_SIZE);
        playNext.setInheritMaterial(true);
        this.addChild(playNext);
        playNext.setBeforeRenderCallback(() -> {
            playNext.setPosition(favoriteButton.getRelativeX() + favoriteButton.getWidth() + ACTION_GAP,
                    (this.getHeight() - playNext.getHeight()) * .5);
            playNext.setColor(NCMScreen.getColor(useAccentText() ? NCMScreen.ColorType.ON_ACCENT
                    : System.currentTimeMillis() < nextFeedbackUntil ? NCMScreen.ColorType.ACCENT
                    : NCMScreen.ColorType.PRIMARY_TEXT));
        });
        playNext.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            CloudMusic.playNext(this.music);
            nextFeedbackUntil = System.currentTimeMillis() + 500;
            return true;
        });

        downloadButton.setBeforeRenderCallback(() -> downloadButton
                .setOnAccent(useAccentText())
                .setPosition(playNext.getRelativeX() + ACTION_SIZE + ACTION_GAP, (getHeight() - ACTION_SIZE) * .5));

        boolean musicDirty = music.isDirty();
        double dirtyIndicatorSize = 8;

        String translatedNames = music.getTranslatedNames();

        LabelWidget lblMusicName = new LabelWidget(music.getName() + (translatedNames.isEmpty() ? "" : DesktopChatColor.GRAY + " (" + translatedNames + ")"), FontManager.pf14bold);
        this.addChild(lblMusicName);

        lblMusicName
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setBeforeRenderCallback(() -> {
                    lblMusicName.setColor(NCMScreen.getColor(useAccentText()
                            ? NCMScreen.ColorType.ON_ACCENT : NCMScreen.ColorType.PRIMARY_TEXT));
                    lblMusicName.centerVertically();
                    lblMusicName.setPosition(cover.getRelativeX() + cover.getWidth() + 4, lblMusicName.getRelativeY() - lblMusicName.getHeight() * .5 - 2);
                    lblMusicName.setMaxWidth(Math.max(0, favoriteButton.getRelativeX() - 8
                            - lblMusicName.getRelativeX() - (musicDirty ? dirtyIndicatorSize + 4 : 0)));
                });
        lblMusicName.setClickable(false);

        if (musicDirty) {
            RoundedRectWidget dirtyIndicator = new RoundedRectWidget(0, 0, dirtyIndicatorSize, dirtyIndicatorSize);
            this.addChild(dirtyIndicator);
            dirtyIndicator
                    .setRadius(1.5)
                    .setColor(Color.GRAY);

            dirtyIndicator.setBeforeRenderCallback(() -> {
//                dirtyIndicator.centerVertically();
                dirtyIndicator.setPosition(lblMusicName.getRelativeX() + lblMusicName.getWidth() + 2, lblMusicName.getRelativeY() + lblMusicName.getHeight() * .5 - dirtyIndicatorSize * .5);
            });

            dirtyIndicator.setClickable(false);

            LabelWidget lblDirty = new LabelWidget("E", FontManager.pf12bold);
            dirtyIndicator.addChild(lblDirty);
            lblDirty.setBeforeRenderCallback(() -> {
                lblDirty.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
                lblDirty.center();
            });
        }

        LabelWidget lblMusicArtist = new LabelWidget(music.getArtistAndAlbumName(), FontManager.pf14);
        this.addChild(lblMusicArtist);

        lblMusicArtist
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setBeforeRenderCallback(() -> {
                    if (useAccentText())
                        lblMusicArtist.setColor(NCMScreen.getColor(NCMScreen.ColorType.ON_ACCENT));
                    else
                        lblMusicArtist.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
                    lblMusicArtist.centerVertically();
                    lblMusicArtist.setPosition(cover.getRelativeX() + cover.getWidth() + 4, lblMusicArtist.getRelativeY() + lblMusicArtist.getHeight() * .5 + 2);
                    lblMusicArtist.setMaxWidth(Math.max(0, favoriteButton.getRelativeX() - 8 - lblMusicArtist.getRelativeX()));
                });

        lblMusicArtist.setClickable(false);
        // Draw status over the row text, after the other children.
        this.addChild(downloadButton);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (!UiMaterials.enabled()) {
            super.onRender(mouseX, mouseY);
            return;
        }
        materialHover = Interpolations.interpolate(materialHover, isHovering() ? 1f : 0f, .3f);
        float baseOpacity = DesktopAppState.preferences().songRowOpacity().getValue().floatValue();
        float opacity = Math.min(1f, baseOpacity * (1f + materialHover * .18f + (isPlaying() ? .36f : 0f)));
        int tint = isPlaying() ? AppTheme.accent() : getHexColor();
        UiMaterials.surface(getX(), getY(), getWidth(), getHeight(), getRadius(), reAlpha(tint, getAlpha() * opacity));
    }

    private boolean useAccentText() {
        return isPlaying() && !UiMaterials.enabled();
    }

    private boolean isPlaying() {
        return CloudMusic.currentlyPlaying != null && CloudMusic.currentlyPlaying.getId() == music.getId();
    }

    private String formatDuration(long totalMillis) {
        long totalSeconds = totalMillis / 1000;

        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        StringBuilder sb = new StringBuilder();

        if (hours > 0) {
            sb.append(String.format("%02d:", hours));
        }

        sb.append(String.format("%02d:", minutes));
        sb.append(String.format("%02d", seconds));

        return sb.toString();
    }

    private void loadCover() {
        if (music.getCoverUrl(64).isEmpty()) return;

        TextureManager textureManager = TextureManager.getInstance();
        Location coverLoc = this.music.getSmallCoverLocation();
        if (textureManager.getTexture(coverLoc) != null)
            return;

        Textures.downloadTextureAndLoadAsync(music.getCoverUrl(64), coverLoc);
    }

}
