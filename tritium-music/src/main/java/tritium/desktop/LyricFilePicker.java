package tritium.desktop;

import tritium.i18n.I18n;
import tritium.ncm.music.CloudMusic;
import tritium.ncm.music.dto.Music;
import tritium.ncm.music.lyrics.LocalLyricStore;
import tritium.utils.other.multithreading.MultiThreadingUtil;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LyricFilePicker {
    private static final AtomicBoolean OPEN = new AtomicBoolean();

    private LyricFilePicker() { }

    public static void choose(Music song) {
        if (song == null || !OPEN.compareAndSet(false, true)) return;
        if (MacDesktop.available()) {
            DesktopAppState.onGameThread(() -> {
                try {
                    Path path = MacDesktop.pick(I18n.text("lyrics.chooseFile"), null, null, false,
                            LocalLyricStore.EXTENSIONS.toArray(String[]::new));
                    if (path != null) {
                        MultiThreadingUtil.runAsync(() -> {
                            try { CloudMusic.importLyrics(song, path); }
                            catch (Exception failure) { showError(); }
                            finally { OPEN.set(false); }
                        });
                        return;
                    }
                } catch (RuntimeException | LinkageError failure) {
                    showError();
                }
                OPEN.set(false);
            });
            return;
        }
        MultiThreadingUtil.runAsync(() -> SwingUtilities.invokeLater(() -> {
            try {
                JFileChooser chooser = new JFileChooser();
                chooser.setDialogTitle(I18n.text("lyrics.chooseFile"));
                chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
                chooser.setMultiSelectionEnabled(false);
                chooser.setAcceptAllFileFilterUsed(false);
                chooser.setFileFilter(new FileNameExtensionFilter(I18n.text("lyrics.fileFilter"),
                        LocalLyricStore.EXTENSIONS.toArray(String[]::new)));
                if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) {
                    OPEN.set(false);
                    return;
                }
                Path file = chooser.getSelectedFile().toPath();
                MultiThreadingUtil.runAsync(() -> {
                    try {
                        CloudMusic.importLyrics(song, file);
                    } catch (Exception e) {
                        showError();
                    } finally {
                        OPEN.set(false);
                    }
                });
            } catch (RuntimeException e) {
                OPEN.set(false);
                showError();
            }
        }));
    }

    private static void showError() {
        if (MacDesktop.available()) {
            tritium.rendering.MusicToast.pushMusicToast(I18n.text("lyrics.importFailed"));
            return;
        }
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null,
                I18n.text("lyrics.importFailed"), I18n.text("lyrics.chooseFile"), JOptionPane.ERROR_MESSAGE));
    }
}
