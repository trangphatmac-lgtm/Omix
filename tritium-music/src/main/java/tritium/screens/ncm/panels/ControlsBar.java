package tritium.screens.ncm.panels;

import tritium.i18n.I18n;
import tritium.rendering.material.UiMaterials;
import tritium.desktop.input.DesktopMouse;
import tritium.desktop.DesktopAppState;
import tritium.desktop.AppTheme;
import tritium.rendering.rendersystem.RenderSystem;
import tritium.management.FontManager;
import tritium.ncm.music.AudioPlayer;
import tritium.ncm.music.CloudMusic;
import tritium.rendering.ui.widgets.*;
import tritium.screens.ncm.MusicLyricsPanel;
import tritium.screens.ncm.NCMPanel;
import tritium.screens.ncm.NCMScreen;
import tritium.widget.impl.MusicLyricsWidget;

import java.awt.*;

/**
 * @author IzumiiKonata
 * Date: 2025/10/17 21:24
 */
public class ControlsBar extends NCMPanel {

    public ControlsBar() {
    }

    @Override
    public void onInit() {
        RectWidget bg = new RectWidget().setMaterial(true);

        this.addChild(bg);

        bg.setAlpha(.95f)
          .setBeforeRenderCallback(() -> bg.setMargin(0).setColor(AppTheme.color(0xFF1D1D1D, 0xFFFFFFFF))
                  .setAlpha(.95f * AppTheme.backgroundPanelOpacity()));

        RoundedImageWidget playingCover = new RoundedImageWidget(() -> {
            if (CloudMusic.currentlyPlaying == null)
                return null;

            return CloudMusic.currentlyPlaying.getSmallCoverLocation();
        }, 0 , 0, 0, 0);

        this.addChild(playingCover);

        playingCover
                .fadeIn()
                .setLinearFilter(true)
                .setShouldOverrideMouseCursor(true)
                .setBeforeRenderCallback(() -> playingCover
                        .setMargin(5)
                        .setBounds(playingCover.getHeight(), playingCover.getHeight())
                        .setRadius(2))
                .setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                    if (CloudMusic.currentlyPlaying != null) {
                        NCMScreen.getInstance().toggleLyrics();
                    }

                    return true;
                });

        double buttonsYOffset = -4;

        IconWidget playPause = new IconWidget("B", FontManager.icon30, 0, 0, 20, 20);

        playPause.setInheritMaterial(true);
        this.addChild(playPause);

        playPause
                .setBeforeRenderCallback(() -> {
                    boolean showPausingIcon = CloudMusic.player == null || CloudMusic.player.isPausing();

                    playPause
                            .center()
                            .setIcon(showPausingIcon ? "B" : "A")
                            .setPosition(playPause.getRelativeX(), playPause.getRelativeY() + buttonsYOffset)
                            .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
                })
                .setOnClickCallback((x, y, i) -> {
                    boolean hasCurrentlyPlaying = CloudMusic.player != null && CloudMusic.currentlyPlaying != null;
                    if (hasCurrentlyPlaying) {
                        if (CloudMusic.player.isPausing())
                            CloudMusic.setPaused(false);
                        else
                            CloudMusic.setPaused(true);
                    }
                    return true;
                });

        IconWidget prev = new IconWidget("H", FontManager.icon30, 0, 0, 20, 20);

        prev.setInheritMaterial(true);
        this.addChild(prev);

        prev
                .setOnClickCallback((x, y, i) -> {
                    if (CloudMusic.player != null && CloudMusic.currentlyPlaying != null)
                        CloudMusic.prev();

                    return true;
                })
                .setBeforeRenderCallback(() -> prev
                        .center()
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                        .setPosition(prev.getRelativeX() - 20 - prev.getWidth() * .5, prev.getRelativeY() + buttonsYOffset));

        IconWidget next = new IconWidget("E", FontManager.icon30, 0, 0, 20, 20);
        next.setInheritMaterial(true);
        this.addChild(next);

        next
                .setOnClickCallback((x, y, i) -> {
                    if (CloudMusic.player != null && CloudMusic.currentlyPlaying != null)
                        CloudMusic.next();

                    return true;
                })
                .setBeforeRenderCallback(() -> next
                        .center()
                        .setPosition(next.getRelativeX() + next.getWidth() * .5 + 20, next.getRelativeY() + buttonsYOffset)
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT)));

        RoundedRectWidget progressBarBg = new RoundedRectWidget() {

            boolean prevMouse = false;

            @Override
            public void onRender(double mouseX, double mouseY) {
                super.onRender(mouseX, mouseY);

                if (prevMouse && !DesktopMouse.isButtonDown(0))
                    prevMouse = false;

                if (this.testHovered(mouseX, mouseY, 1) && DesktopMouse.isButtonDown(0) && !prevMouse) {
                    prevMouse = true;
                    double xDelta = Math.max(0, Math.min(this.getWidth(), (mouseX - this.getX())));
                    double percent = xDelta / this.getWidth();

                    if (CloudMusic.player != null) {
                        float progress = (float) (percent * CloudMusic.player.getTotalTimeMillis());
                        CloudMusic.seek(progress);
                        MusicLyricsWidget.resetProgress(progress);
                        MusicLyricsPanel.resetProgress(progress);
                    }
                }
            }
        };

        this.addChild(progressBarBg);

        progressBarBg
                .setColor(Color.GRAY)
                .setRadius(1)
                .setBounds(135, 3)
                .setShouldOverrideMouseCursor(true)
                .setBeforeRenderCallback(() -> progressBarBg
                        .center()
                        .setPosition(progressBarBg.getRelativeX(), progressBarBg.getRelativeY() + 8));

        RoundedRectWidget progressBar = new RoundedRectWidget();

        progressBarBg.addChild(progressBar);
        progressBar
                .setWidth(0)
                .setClickable(false)
                .setBeforeRenderCallback(() -> {
                    progressBar.setMargin(0).setColor(AppTheme.foreground());

                    AudioPlayer player = CloudMusic.player;
                    if (player == null)
                        return;

                    float perc = player.getCurrentTimeMillis() / player.getTotalTimeMillis();
                    progressBar
                            .setWidth(perc * progressBarBg.getWidth())
                            .setRadius(perc);
                });

        LabelWidget lblCurTime = new LabelWidget(
                () -> {
                    if (CloudMusic.player == null)
                        return "00:00";
                    return formatDuration(CloudMusic.player.getCurrentTimeMillis());
                },
                FontManager.pf12
        );
        this.addChild(lblCurTime);

        lblCurTime
                .setClickable(false)
                .setBeforeRenderCallback(() -> lblCurTime
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                        .setPosition(
                                progressBarBg.getRelativeX() - lblCurTime.getWidth() - 4,
                                progressBarBg.getRelativeY() + progressBarBg.getHeight() * .5 - lblCurTime.getHeight() * .5
                        ));

        LabelWidget lblRemainingTime = new LabelWidget(
                () -> {
                    if (CloudMusic.player == null)
                        return "00:00";
                    return "-" + formatDuration(CloudMusic.player.getTotalTimeMillis() - CloudMusic.player.getCurrentTimeMillis());
                },
                FontManager.pf12
        );
        this.addChild(lblRemainingTime);

        lblRemainingTime
                .setClickable(false)
                .setBeforeRenderCallback(() -> lblRemainingTime
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                        .setPosition(progressBarBg.getRelativeX() + progressBarBg.getWidth() + 4, lblCurTime.getRelativeY()));

        FavoriteButton favoriteButton = new FavoriteButton(20).setMonochrome(true);
        favoriteButton.setInheritMaterial(true);
        this.addChild(favoriteButton);
        favoriteButton.setBeforeRenderCallback(() -> favoriteButton
                .setPosition(playingCover.getRelativeX() + playingCover.getWidth() + 4,
                        this.getHeight() * .5 - favoriteButton.getHeight() * .5));

        LabelWidget lblMusicName = new LabelWidget(() -> CloudMusic.currentlyPlaying == null ? I18n.text("player.idle") : CloudMusic.currentlyPlaying.getName(), FontManager.pf14bold);
        this.addChild(lblMusicName);

        lblMusicName
                .setClickable(false)
                .setBeforeRenderCallback(() -> lblMusicName
                        .centerVertically()
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                        .setMaxWidth(lblCurTime.getRelativeX() - lblMusicName.getRelativeX() - 4)
                        .setPosition(
                                favoriteButton.getRelativeX() + favoriteButton.getWidth() + 4,
                                lblMusicName.getRelativeY() - lblMusicName.getHeight() * .5 - 2
                        ));

        LabelWidget lblMusicArtist = new LabelWidget(
                () -> {
                    if (CloudMusic.currentlyPlaying == null)
                        return I18n.text("common.none");
                    return CloudMusic.currentlyPlaying.getArtistAndAlbumName();
                },
                FontManager.pf14bold
        );
        this.addChild(lblMusicArtist);

        lblMusicArtist
                .setClickable(false)
                .setBeforeRenderCallback(() -> lblMusicArtist
                        .centerVertically()
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                        .setMaxWidth(lblCurTime.getRelativeX() - lblMusicArtist.getRelativeX() - 4)
                        .setPosition(
                                favoriteButton.getRelativeX() + favoriteButton.getWidth() + 4,
                                lblMusicArtist.getRelativeY() + lblMusicArtist.getHeight() * .5 + 2
                        ));

        double volumeBarHeight = 5;
        double volumeRightPadding = 16;

        LabelWidget lblVolumeMin = new LabelWidget("I", FontManager.music40);
        this.addChild(lblVolumeMin);

        lblVolumeMin
                .setClickable(false)
                .setBeforeRenderCallback(() -> lblVolumeMin
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                        .setPosition(
                                this.getWidth() - volumeRightPadding - FontManager.music40.getStringWidthD("J") - 4 - volumeBarWidth() - FontManager.music40.getStringWidthD("I") - 2,
                                this.getHeight() * .5 - FontManager.music40.getHeight() * .5 - .5
                        ));

        PlayModeButton playModeButton = new PlayModeButton(20);
        playModeButton.setInheritMaterial(true);
        this.addChild(playModeButton);
        playModeButton.setBeforeRenderCallback(() -> playModeButton
                .setPosition(
                        lblVolumeMin.getRelativeX() - playModeButton.getWidth() - 3,
                        this.getHeight() * .5 - playModeButton.getHeight() * .5));

        RoundedRectWidget volumeBarBg = new RoundedRectWidget() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                double volume = DesktopAppState.preferences().volume().getValue();
                volume = Math.max(0, Math.min(1, volume));

                UiMaterials.control(this.getX(), this.getY(), this.getWidth(), this.getHeight(), 1.5, RenderSystem.reAlpha(AppTheme.foreground(), this.getAlpha() * .5f));
                double filledWidth = this.getWidth() * volume;
                if (filledWidth > 0) {
                    UiMaterials.control(this.getX(), this.getY(), filledWidth, this.getHeight(), 1.5, RenderSystem.reAlpha(AppTheme.foreground(), this.getAlpha()));
                }

                if (this.testHovered(mouseX, mouseY, 2) && DesktopMouse.isButtonDown(0)) {
                    double xDelta = Math.max(0, Math.min(this.getWidth(), mouseX - this.getX()));
                    double percent = xDelta / this.getWidth();
                    DesktopAppState.preferences().volume().setValue(percent);
                    if (CloudMusic.player != null) {
                        CloudMusic.setVolume((float) percent);
                    }
                }
            }
        };

        this.addChild(volumeBarBg);

        volumeBarBg
                .setRadius(1.5)
                .setShouldOverrideMouseCursor(true)
                .setBeforeRenderCallback(() -> volumeBarBg
                        .setBounds(volumeBarWidth(), volumeBarHeight)
                        .setPosition(
                                lblVolumeMin.getRelativeX() + FontManager.music40.getStringWidthD("I") + 2,
                                this.getHeight() * .5 - volumeBarHeight * .5
                        ));

        LabelWidget lblVolumeMax = new LabelWidget("J", FontManager.music40);
        this.addChild(lblVolumeMax);

        lblVolumeMax
                .setClickable(false)
                .setBeforeRenderCallback(() -> lblVolumeMax
                        .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                        .setPosition(
                                this.getWidth() - volumeRightPadding - FontManager.music40.getStringWidthD("J"),
                                lblVolumeMin.getRelativeY()
                        ));
    }

    private double volumeBarWidth() {
        return Math.max(24, Math.min(125, (getWidth() - 350) * .5));
    }

    private String formatDuration(float totalMillis) {
        int totalSeconds = (int) (totalMillis / 1000);
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;

        String result = "";

        if (hours > 0) {
            result += (hours < 10 ? "0" : "") + hours + ":";
        }

        result += (minutes < 10 ? "0" : "") + minutes + ":";
        result += (seconds < 10 ? "0" : "") + seconds;

        return result;
    }
}
