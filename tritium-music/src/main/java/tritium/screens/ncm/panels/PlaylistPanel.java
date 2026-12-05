package tritium.screens.ncm.panels;

import tritium.i18n.I18n;
import tritium.desktop.input.DesktopKeyboard;
import tritium.management.FontManager;
import tritium.desktop.AppTheme;
import tritium.ncm.music.CloudMusic;
import tritium.ncm.music.dto.Music;
import tritium.ncm.music.dto.PlayList;
import tritium.rendering.TextureManager;
import tritium.rendering.animation.Interpolations;
import tritium.rendering.rendersystem.RenderSystem;
import tritium.rendering.texture.Textures;
import tritium.rendering.ui.container.Panel;
import tritium.rendering.ui.container.ScrollPanel;
import tritium.rendering.ui.widgets.*;
import tritium.screens.ncm.NCMPanel;
import tritium.screens.ncm.NCMScreen;
import tritium.utils.KeyboardUtils;
import tritium.utils.Location;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author IzumiiKonata
 * Date: 2025/10/17 18:42
 */
public class PlaylistPanel extends NCMPanel {

    private static final double ACTION_BUTTON_HEIGHT = 20;

    public PlayList playList;

    public PlaylistPanel(PlayList playlist) {
        this.playList = playlist;
        if (!playlist.isSearchMode()) navigationContent = tritium.screens.ncm.navigation.NavigationContent.tracks(playlist);
    }

    private TextFieldWidget tfSearch;
    private double tfOpenAnimation = 20;
    private String searchStatus = "";

    public void setSearchStatus(String searchStatus) {
        this.searchStatus = searchStatus;
    }

    @Override
    public void onInit() {

        this.getChildren().clear();

        double musicsContainerOffsetY;

        if (!playList.isSearchMode()) {
            RoundedImageWidget cover = new RoundedImageWidget(this.playList.getCoverLocation(), 0, 0, 0, 0);

            cover.setPosition(24, 24);
            cover.setBounds(128, 128);
            cover.fadeIn();
            cover.setLinearFilter(true);

            this.addChild(cover);
            this.loadCover();

            cover.setBeforeRenderCallback(() -> cover.setRadius(4));

//        LabelWidget lblPlaylistName = new LabelWidget(playList.name, FontManager.pf);
            RoundedButtonWidget btnPlay = new RoundedButtonWidget(() -> I18n.text("playlist.play"), FontManager.pf16bold);
            this.addChild(btnPlay);

            btnPlay.setBeforeRenderCallback(() -> {
                btnPlay.setBounds(Math.max(57, FontManager.pf16bold.getStringWidthD(I18n.text("playlist.play")) + 16), ACTION_BUTTON_HEIGHT);
                btnPlay.setPosition(cover.getRelativeX() + cover.getWidth() + 12, cover.getRelativeY() + cover.getHeight() - btnPlay.getHeight());
                btnPlay.setRadius(3);
                btnPlay.setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
                btnPlay.setTextColor(NCMScreen.getColor(NCMScreen.ColorType.ON_ACCENT));
            });

            btnPlay.setOnClickCallback((relativeX, relativeY, mouseButton) -> {

                if (mouseButton == 0) {
                    playList.loadMusicsWithCallback(musics -> CloudMusic.play(musics, 0, playList));
                }

                return true;
            });

            RoundedButtonWidget btnPlayRandomOrder = new RoundedButtonWidget(() -> I18n.text("playlist.shuffle"), FontManager.pf16bold);
            this.addChild(btnPlayRandomOrder);

            btnPlayRandomOrder.setBeforeRenderCallback(() -> {
                btnPlayRandomOrder.setBounds(Math.max(57, FontManager.pf16bold.getStringWidthD(I18n.text("playlist.shuffle")) + 16), ACTION_BUTTON_HEIGHT);
                btnPlayRandomOrder.setPosition(cover.getRelativeX() + cover.getWidth() + 12 + btnPlay.getWidth() + 8, cover.getRelativeY() + cover.getHeight() - btnPlayRandomOrder.getHeight());
                btnPlayRandomOrder.setRadius(3);
                btnPlayRandomOrder.setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
                btnPlayRandomOrder.setTextColor(NCMScreen.getColor(NCMScreen.ColorType.ON_ACCENT));
            });

            btnPlayRandomOrder.setOnClickCallback((relativeX, relativeY, mouseButton) -> {

                if (mouseButton == 0) {
                    playList.loadMusicsWithCallback(musics -> {
                        ArrayList<Music> music = new ArrayList<>(musics);
                        Collections.shuffle(music);
                        CloudMusic.play(music, 0, playList);
                    });
                }

                return true;
            });

            RoundedRectWidget searchBar = new RoundedRectWidget();
            this.addChild(searchBar);

            searchBar
                    .setShouldOverrideMouseCursor(true)
                    .setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                        if (mouseButton == 0) {
                            if (!this.tfSearch.isFocused()) {
                                this.tfSearch.setFocused(true);
                                this.tfSearch.getTextField().lmbPressed = true;
                            }
                        }

                        return true;
                    })
                    .setBeforeRenderCallback(() -> {
                        tfOpenAnimation = Interpolations.interpolate(tfOpenAnimation, this.tfSearch.isFocused() ? 80 : 20, .3f);

                        this.tfSearch.setHidden(!this.tfSearch.isFocused() && tfOpenAnimation < 21);

                        searchBar
                                .setAlpha(1f)
                                .setColor(0xFF5E5E5E)
                                .setWidth(tfOpenAnimation)
                                .setHeight(btnPlayRandomOrder.getHeight())
                                .setRadius(7)
                                .setPosition(btnPlayRandomOrder.getRelativeX() + btnPlayRandomOrder.getWidth() + 8, btnPlayRandomOrder.getRelativeY());
                    });

            RoundedRectWidget searchBarBg = new RoundedRectWidget();
            searchBar.addChild(searchBarBg);
            searchBarBg
                    .setClickable(false)
                    .setBeforeRenderCallback(() -> {
                        searchBarBg
                                .setMargin(.5)
                                .setAlpha(.6f)
                                .setRadius(searchBar.getRadius() - .5);
                        searchBarBg.setColor(AppTheme.inputBackground());
                    });

            LabelWidget lblSearchIcon = new LabelWidget("K", FontManager.music18);
            searchBar.addChild(lblSearchIcon);
            lblSearchIcon
                    .setClickable(false)
                    .setColor(hexColor(100, 100, 100))
                    .setBeforeRenderCallback(() -> lblSearchIcon
                            .centerVertically()
                            .setPosition((searchBar.getHeight() - lblSearchIcon.getWidth()) * .5, lblSearchIcon.getRelativeY()));

            this.tfSearch = new TextFieldWidget(FontManager.pf14bold);
            searchBar.addChild(tfSearch);

            this.tfSearch.setOnKeyTypedCallback((character, keyCode) -> {
                if (this.tfSearch.isFocused()) {
                    if (keyCode == DesktopKeyboard.KEY_ESCAPE)
                        this.tfSearch.setFocused(false);


                    return true;
                }

                return false;
            });

            this.setOnKeyTypedCallback((character, keyCode) -> {

                if (KeyboardUtils.isKeyComboCtrl(keyCode, DesktopKeyboard.KEY_G)) {
                    this.tfSearch.setFocused(true);
                    this.tfSearch.getTextField().selectAll();
                    return true;
                }

                return false;
            });

            tfSearch.setBeforeRenderCallback(() -> {
                tfSearch.drawUnderline(false);
                tfSearch.setMargin(2);
                double xSpacing = lblSearchIcon.getRelativeX() + lblSearchIcon.getWidth() + 4;
                tfSearch.setBounds(xSpacing, tfSearch.getRelativeY(), tfSearch.getWidth() - xSpacing, tfSearch.getHeight());
                tfSearch.setColor(this.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
                tfSearch.setDisabledTextColor(RenderSystem.reAlpha(this.getColor(NCMScreen.ColorType.PRIMARY_TEXT), .4f));
            });

            RoundedImageWidget creatorAvatar = new RoundedImageWidget(this.playList.getCreator().getAvatarLocation(), 0, 0, 0, 0);
            this.addChild(creatorAvatar);
            creatorAvatar.fadeIn();
            creatorAvatar.setLinearFilter(true);

            this.loadAvatar();

            creatorAvatar.setBeforeRenderCallback(() -> {
                creatorAvatar.setBounds(16, 16);
                creatorAvatar.setPosition(cover.getRelativeX() + cover.getWidth() + 12, btnPlay.getRelativeY() - 6 - creatorAvatar.getHeight());
                creatorAvatar.setRadius(7.25);
            });

            LabelWidget lblCreator = new LabelWidget(playList.getCreator().getName(), FontManager.pf16bold);
            this.addChild(lblCreator);

            lblCreator.setBeforeRenderCallback(() -> {
                lblCreator.setPosition(creatorAvatar.getRelativeX() + creatorAvatar.getWidth() + 4, creatorAvatar.getRelativeY() + creatorAvatar.getHeight() * .5 - lblCreator.getHeight() * .5);
                lblCreator.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            });

            LabelWidget lblPlaylistInfo = new LabelWidget(this::getPlayListInfo, FontManager.pf12);
            this.addChild(lblPlaylistInfo);

            lblPlaylistInfo.setBeforeRenderCallback(() -> {
                lblPlaylistInfo.setPosition(cover.getRelativeX() + cover.getWidth() + 12, creatorAvatar.getRelativeY() - 8 - lblPlaylistInfo.getHeight());
                lblPlaylistInfo.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            });

            LabelWidget lblPlaylistName = new LabelWidget(playList.getName(), FontManager.pf32);
            this.addChild(lblPlaylistName);

            lblPlaylistName.setBeforeRenderCallback(() -> {
                lblPlaylistName.setPosition(cover.getRelativeX() + cover.getWidth() + 12, lblPlaylistInfo.getRelativeY() - 4 - lblPlaylistName.getHeight());
                lblPlaylistName.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            });

            musicsContainerOffsetY = cover.getRelativeY() + cover.getHeight() + 24;
        } else {
            LabelWidget title = new LabelWidget(() -> I18n.text("search.results", playList.getName()), FontManager.pf25bold);
            title.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            title.setBeforeRenderCallback(() -> title.setPosition(24, 24).setColor(AppTheme.foreground())
                    .setMaxWidth(Math.max(0, getWidth() - 48)));
            addChild(title);
            LabelWidget status = new LabelWidget(() -> searchStatus.isEmpty() ? I18n.songCount(playList.musics.size())
                    : I18n.text(searchStatus), FontManager.pf14bold);
            status.setBeforeRenderCallback(() -> status.setPosition(24, 52).setColor(AppTheme.foreground()).setAlpha(.5f));
            addChild(status);
            musicsContainerOffsetY = 80;
        }

        Panel rwMusicsContainer = new Panel();

        this.addChild(rwMusicsContainer);

        rwMusicsContainer.setBeforeRenderCallback(() -> {
            rwMusicsContainer.setBounds(this.getWidth() - 36, this.getHeight() - (musicsContainerOffsetY));
            rwMusicsContainer.centerHorizontally();
            rwMusicsContainer.setPosition(rwMusicsContainer.getRelativeX(), musicsContainerOffsetY);
        });

        ScrollPanel musicsPanel = new ScrollPanel();

        rwMusicsContainer.addChild(musicsPanel);
        musicsPanel.setSpacing(0);

        musicsPanel.setBeforeRenderCallback(() -> musicsPanel.setMargin(0));

        playList.loadMusicsWithCallback(musics -> musicsPanel.addChild(musics.stream().map(music -> new MusicWidget(music, playList, musics.indexOf(music)).setShouldOverrideMouseCursor(true)).collect(Collectors.toList())));

        if (this.tfSearch != null) {
            this.tfSearch.setTextChangedCallback(text -> {
                if (text.isEmpty()) {
                    musicsPanel.getChildren().forEach(child -> child.setHidden(false));
                } else {
                    musicsPanel.getChildren()
                            .stream()
                            .filter(child -> child instanceof MusicWidget)
                            .map(child -> (MusicWidget) child)
                            .forEach(widget -> {
                                    if (
                                            widget.music.getName().toLowerCase().contains(text.toLowerCase()) ||
                                            widget.music.getTranslatedNames().toLowerCase().contains(text.toLowerCase()) ||
                                            widget.music.getArtists().stream().anyMatch(artist -> artist != null && artist.getName() != null && artist.getName().toLowerCase().contains(text.toLowerCase())) ||
                                            (widget.music.getAlbum() != null && widget.music.getAlbum().getName() != null && widget.music.getAlbum().getName().toLowerCase().contains(text.toLowerCase()))
                                    ) {
                                        widget.setHidden(false);
                                    } else {
                                        widget.setHidden(true);
                                    }
                            });
                }

            });
        }
    }

    private String formatDuration(long totalMillis) {
        long totalSeconds = totalMillis / 1000;

        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        StringBuilder sb = new StringBuilder();

        if (hours > 0) {
            sb.append(I18n.text("unit.hours", hours));
        }

        if (minutes > 0) {
            sb.append(I18n.text("unit.minutes", minutes));
        }

        sb.append(I18n.text("unit.durationSeconds", seconds));

        return sb.toString();
    }

    String cached = "";
    int lastSize = -1;
    private tritium.i18n.Language lastLanguage;

    private String getPlayListInfo() {
        if (!playList.musicsLoaded)
            return "";

        List<Music> musics = playList.musics;

        if (lastSize != musics.size() || lastLanguage != I18n.language()) {
            lastLanguage = I18n.language();
            lastSize = musics.size();
            if (musics.isEmpty()) {
                cached = I18n.songCount(0);
            } else {
                cached = I18n.text("playlist.info", I18n.songCount(musics.size()),
                        this.formatDuration(musics.stream().mapToLong(Music::getDuration).sum()));
            }
        }

        return cached;
    }

    private void loadCover() {

        TextureManager textureManager = TextureManager.getInstance();
        Location coverLoc = this.playList.getCoverLocation();
        if (textureManager.getTexture(coverLoc) != null)
            return;

        if (playList.getCoverUrl() != null && !playList.getCoverUrl().isBlank())
            Textures.downloadTextureAndLoadAsync(playList.getCoverUrl() + "?param=256y256", coverLoc);
    }

    private void loadAvatar() {
        TextureManager textureManager = TextureManager.getInstance();
        Location avatarLoc = this.playList.getCreator().getAvatarLocation();
        if (textureManager.getTexture(avatarLoc) != null)
            return;

        Textures.downloadTextureAndLoadAsync(playList.getCreator().getAvatarUrl() + "?param=32y32", avatarLoc);
    }

}
