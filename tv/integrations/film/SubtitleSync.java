package mov.film;

import java.util.Collections;
import java.util.List;

final class SubtitleSync {
    static void take(PlayerActivity player, SubsOnline.Found choice, int turn, String label,
                     String video, boolean resumed) {
        List<?> cues;
        try {
            cues = SubsOnline.load(choice);
        } catch (Exception failure) {
            Diag.e("Online subtitle download", failure);
            cues = Collections.emptyList();
        }
        if (player.airSubtitleTurn() != turn) return;

        player.airShowSubtitles(turn, choice, label, video, resumed || !cues.isEmpty(), cues, "", false, false, null);
    }

    private final String video;
    private final Align.Job job = new Align.Job(180_000L);
    private List<?> windows;

    private SubtitleSync(String video) {
        this.video = video;
    }

    static void cancel(PlayerActivity player) {
        if (player.airSync != null) player.airSync.job.cancel();
        player.airSync = null;
    }

    static void selected(PlayerActivity player, List<?> cues) {
        String video = player.airSubtitleVideo();
        SubtitleSync sync = player.airSync;
        if (sync != null && !sync.video.equals(video)) cancel(player);
        if (video == null || video.isEmpty() || cues.size() < 20 || player.airSubtitleFitted()
                || player.airSubtitleShift() != 0) return;
        int duration = player.airSubtitleDuration();
        if (duration < 600_000) return;
        Align.Side side = player.airSpeechSide(video);
        if (side == null || player.airSpeechBlocked(side)) return;
        if (player.airSync == null) player.airSync = new SubtitleSync(video);
        SubsOnline.Found choice = player.airSubtitleChoice();
        player.airSync.start(player, side, duration, player.airSubtitleTurn(), cues, choice == null ? 0 : choice.fps);
    }

    private void start(PlayerActivity player, Align.Side side, int duration, int turn, List<?> cues, double fps) {
        new Thread(() -> {
            try {
                List<?> speech = samples(player, side, duration);
                if (speech == null || job.isCancelled() || player.airSubtitleTurn() != turn) return;
                SubsSync.Fit fit = SubsSpeech.fit(speech, cues, duration, fps);
                if (fit == null || !fit.ok) return;
                List<?> aligned = SubsSync.apply(cues, fit);
                player.runOnUiThread(() -> {
                    if (player.airSync == this && !player.isFinishing() && !player.isDestroyed()
                            && video.equals(player.airSubtitleVideo()) && turn == player.airSubtitleTurn()
                            && player.airSubtitleCues() == cues && player.airSubtitleShift() == 0) {
                        player.airApplyFit(aligned, fit);
                    }
                });
            } catch (Exception failure) {
                if (!job.isCancelled()) Diag.e("Subtitle speech alignment", failure);
            }
        }, "subtitle-speech").start();
    }

    // Reuse the same audio analysis if the viewer changes tracks during playback.
    private synchronized List<?> samples(PlayerActivity player, Align.Side side, int duration) {
        if (windows == null && !job.isCancelled()) {
            windows = Speech.windows(player.getApplicationContext(), side, duration, job);
        }
        return windows;
    }
}
