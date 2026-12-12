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
}
