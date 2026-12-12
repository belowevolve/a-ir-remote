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

    private final PlayerActivity player;
    private final String video;
    private final Align.Job job = new Align.Job(180_000L);
    private List<?> windows;
    private int activeTurn;
    private String progress;

    private SubtitleSync(PlayerActivity player, String video) {
        this.player = player;
        this.video = video;
        progress = Lang.en() ? "Syncing subtitles…" : "Сверяю субтитры…";
    }

    static void cancel(PlayerActivity player) {
        if (player.airSync == null) return;
        player.airSync.job.cancel();
        player.airSync = null;
        player.airSpeechProgress("");
    }

    static void selected(PlayerActivity player, List<?> cues) {
        String video = player.airSubtitleVideo();
        if (player.airSync != null && !player.airSync.video.equals(video)) cancel(player);
        if (video == null || video.isEmpty() || cues.size() < 20 || player.airSubtitleFit() != null
                || player.airSubtitleShift() != 0) return;
        int duration = player.airSubtitleDuration();
        if (duration < 600_000) return;
        Align.Side side = player.airSpeechSide(video);
        if (side == null || player.airSpeechBlocked(side)) return;
        if (player.airSync == null) player.airSync = new SubtitleSync(player, video);
        SubsOnline.Found choice = player.airSubtitleChoice();
        player.airSync.start(side, duration, player.airSubtitleTurn(), cues, choice == null ? 0 : choice.fps);
    }

    private boolean current(int turn) {
        return player.airSync == this && !player.isFinishing() && !player.isDestroyed()
            && video.equals(player.airSubtitleVideo()) && turn == player.airSubtitleTurn()
            && player.airSubtitleShift() == 0;
    }

    private void start(Align.Side side, int duration, int turn, List<?> cues, double fps) {
        activeTurn = turn;
        // The download callback clears the player badge after assigning the cues.
        player.getWindow().getDecorView().post(() -> {
            if (current(turn)) player.airSpeechProgress(progress);
        });
        new Thread(() -> {
            try {
                List<?> speech = samples(side, duration);
                if (job.isCancelled() || player.airSubtitleTurn() != turn) return;
                SubsSync.Fit fit = speech == null ? null : SubsSpeech.fit(speech, cues, duration, fps);
                List<?> aligned = fit != null && fit.ok ? SubsSync.apply(cues, fit) : null;
                player.runOnUiThread(() -> finish(turn, cues, aligned, fit));
            } catch (Exception failure) {
                if (!job.isCancelled()) Diag.e("Subtitle speech alignment", failure);
                player.runOnUiThread(() -> finish(turn, cues, null, null));
            }
        }, "subtitle-speech").start();
    }

    private void finish(int turn, List<?> cues, List<?> aligned, SubsSync.Fit fit) {
        if (!current(turn) || player.airSubtitleCues() != cues) return;
        player.airSpeechProgress("");
        if (aligned != null) {
            player.airApplyFit(aligned, fit);
            player.say(SubtitleControls.autoLabel(fit, Lang.en()));
        } else {
            if (windows == null) player.airSync = null;
            player.say(Lang.en() ? "No reliable match · timing unchanged" : "Нет точного совпадения · сдвиг не изменён");
        }
    }

    // Reuse the same audio analysis if the viewer changes tracks during playback.
    private synchronized List<?> samples(Align.Side side, int duration) {
        if (windows == null && !job.isCancelled()) {
            windows = Speech.windows(player.getApplicationContext(), side, duration, job, (done, total) ->
                player.runOnUiThread(() -> {
                    progress = (Lang.en() ? "Subtitles · " : "Субтитры · ") + done + "/" + total;
                    if (current(activeTurn)) player.airSpeechProgress(progress);
                }));
        }
        return windows;
    }
}
