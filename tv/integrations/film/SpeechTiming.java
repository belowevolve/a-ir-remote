package mov.film;

import java.util.Arrays;
import java.util.List;

/** Compare short speech samples with the dialogue mask at 100 ms resolution. */
final class SpeechTiming {
    static final int MIN_SAMPLES = 6;
    private static final int CELL = 100;
    private static final int REACH = 180_000 / CELL;
    private final int[][] voice;
    private final int[] start;
    private final int count;
    private final int sum;
    private final int squares;

    private SpeechTiming(List<SubsSpeech.Window> samples) {
        voice = new int[samples.size()][];
        start = new int[samples.size()];
        int cells = 0, total = 0, energy = 0;
        for (int i = 0; i < samples.size(); i++) {
            SubsSpeech.Window window = samples.get(i);
            start[i] = (window.fromMs + CELL / 2) / CELL;
            int[] row = voice[i] = new int[window.speech.length / 10];
            for (int j = 0; j < row.length; j++) {
                for (int k = 0; k < 10; k++) if (window.speech[j * 10 + k]) row[j]++;
                total += row[j];
                energy += row[j] * row[j];
            }
            cells += row.length;
        }
        count = cells;
        sum = total;
        squares = energy;
    }

    static SubsSync.Fit fit(List<SubsSpeech.Window> samples, List<Subs.Cue> cues, long duration, double fps) {
        if (samples.size() < MIN_SAMPLES || cues.size() < 20 || duration > 43_200_000L) return null;
        SpeechTiming timing = new SpeechTiming(samples);
        // Silence and near-continuous speech cannot identify a unique alignment.
        if (timing.sum < 800 || timing.sum > timing.count * 8) return null;
        boolean[] mask = new boolean[(int) (duration / CELL) + 2 * REACH + 2];
        SubsSync.Fit best = null;
        for (double rate : SubsSync.rates(fps)) {
            Arrays.fill(mask, false);
            for (Subs.Cue cue : cues) {
                int from = (int) Math.round(cue.from * rate / CELL);
                // Text usually stays visible a little beyond the end of the line.
                int to = (int) Math.round((cue.from + (cue.to - cue.from) * 0.75) * rate / CELL);
                if (from >= 0 && from < mask.length && to > from) {
                    Arrays.fill(mask, from, Math.min(to, mask.length), true);
                }
            }
            SubsSync.Fit match = timing.match(mask, duration, rate);
            if (match == null) continue;
            if (rate == 1) return match;
            if (best != null && Math.abs(match.score - best.score) < 0.05) return null;
            if (best == null || match.score > best.score) best = match;
        }
        return best;
    }

    private SubsSync.Fit match(boolean[] mask, long duration, double rate) {
        double[] scores = new double[2 * REACH + 1];
        int peak = 0;
        for (int i = 0; i < scores.length; i++) {
            int hits = 0, covered = 0;
            for (int w = 0; w < voice.length; w++) {
                int offset = start[w] + REACH - i;
                int[] row = voice[w];
                for (int j = Math.max(0, -offset); j < row.length && j + offset < mask.length; j++) {
                    if (mask[j + offset]) {
                        covered++;
                        hits += row[j];
                    }
                }
            }
            scores[i] = correlation(count, sum, squares, covered, hits);
            if (scores[i] > scores[peak]) peak = i;
        }
        if (scores[peak] < (rate == 1 ? 0.42 : 0.58)) return null;
        for (int i = 0; i < scores.length; i++) {
            if (Math.abs(i - peak) > 10 && scores[peak] - scores[i] < 0.055) return null;
        }

        // A single busy scene must not move subtitles for the whole episode.
        int support = 0;
        boolean early = false, late = false;
        int shift = peak - REACH;
        for (int w = 0; w < voice.length; w++) {
            int[] row = voice[w];
            int hits = 0, covered = 0, total = 0, energy = 0;
            for (int j = 0; j < row.length; j++) {
                int at = start[w] + j - shift;
                total += row[j];
                energy += row[j] * row[j];
                if (at >= 0 && at < mask.length && mask[at]) {
                    hits += row[j];
                    covered++;
                }
            }
            if (total < 50 || correlation(row.length, total, energy, covered, hits) < 0.2) continue;
            support++;
            if (start[w] * CELL < duration / 2) early = true;
            else late = true;
        }
        if (support < 4 || !early || !late) return null;
        return new SubsSync.Fit(rate, shift * CELL, scores[peak], true, "");
    }

    private static double correlation(int n, int sum, int squares, int covered, int hits) {
        double variance = (n * squares - sum * sum) * (double) covered * (n - covered);
        return variance <= 0 ? 0 : (n * hits - sum * covered) / Math.sqrt(variance);
    }
}
