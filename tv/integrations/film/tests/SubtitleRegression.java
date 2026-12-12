package mov.film.lifecycle.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

/** Exercise the installed adapters. Network access requires an explicit IMDb ID. */
public final class SubtitleRegression extends Instrumentation {
    private Bundle args;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        args = arguments;
        start();
    }

    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass("mov.film." + name);
    }

    private Method method(String owner, String name, Class<?>... types) throws Exception {
        Method method = type(owner).getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        StringBuilder report = new StringBuilder();
        int code = Activity.RESULT_CANCELED;
        try {
            String srt = "1\n00:00:01,000 --> 00:00:05,000\nA\n\n2\n00:00:02,000 --> 00:00:03,000\nB\n";
            List<?> cues = (List<?>) method("Subs", "parse", String.class).invoke(null, srt);
            Method at = method("Subs", "at", List.class, int.class);
            if (cues.size() != 2 || !"A".equals(at.invoke(null, cues, 1500))
                    || !"B".equals(at.invoke(null, cues, 2500))
                    || !"".equals(at.invoke(null, cues, 3500))) throw new AssertionError("Overlapping cues");
            Method nearest = method("SubtitleControls", "nearest", List.class, int.class);
            if (!Integer.valueOf(1).equals(nearest.invoke(null, cues, 1900))) throw new AssertionError("Nearest cue");
            Method matches = method("SubtitleSearch", "matchesEpisode", String.class, int.class, int.class);
            if (!(Boolean) matches.invoke(null, "Pilot.S01E02", 1, 2)
                    || !(Boolean) matches.invoke(null, "Pilot 1x02", 1, 2)
                    || (Boolean) matches.invoke(null, "Pilot.S01E020", 1, 2)
                    || (Boolean) matches.invoke(null, "Pilot.S02E02", 1, 2)) throw new AssertionError("Episode filter");
            report.append("Timing and episode checks passed\n");
            speechAlignment(report);
            if (args.containsKey("imdb")) lookup(report);
            code = Activity.RESULT_OK;
        } catch (Throwable error) {
            report.append(android.util.Log.getStackTraceString(error));
        }
        result.putString("stream", report.toString());
        finish(code, result);
    }

    private void speechAlignment(StringBuilder report) throws Exception {
        java.lang.reflect.Constructor<?> cue = type("Subs$Cue").getDeclaredConstructor(int.class, int.class, String.class);
        java.lang.reflect.Constructor<?> window = type("SubsSpeech$Window").getDeclaredConstructor(int.class, boolean[].class);
        cue.setAccessible(true);
        window.setAccessible(true);
        Method fit = method("SpeechTiming", "fit", List.class, List.class, long.class, double.class);
        Field windowMs = type("Speech").getDeclaredField("WINDOW_MS");
        windowMs.setAccessible(true);
        int frames = windowMs.getInt(null) / 10;
        Field accepted = type("SubsSync$Fit").getDeclaredField("ok");
        Field shift = type("SubsSync$Fit").getDeclaredField("shiftMs");
        accepted.setAccessible(true);
        shift.setAccessible(true);
        for (int delay : new int[]{87_300, 123_600, -32_100, 0}) {
            Random random = new Random(31);
            List<Object> windows = new ArrayList<>();
            List<Object> cues = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int start = 180_000 + i * 360_000;
                boolean[] speech = new boolean[frames];
                for (int t = random.nextInt(6); t < frames / 10 - 12; ) {
                    int length = 6 + random.nextInt(7);
                    java.util.Arrays.fill(speech, t * 10, t * 10 + length * 8, true);
                    int from = start + t * 100 + delay;
                    cues.add(cue.newInstance(from, from + length * 100, "Реплика"));
                    t += length + 2 + random.nextInt(6);
                }
                windows.add(window.newInstance(start, speech));
            }
            Object result = fit.invoke(null, windows, cues, 3_000_000L, 0d);
            if (result == null || !accepted.getBoolean(result) || Math.abs(shift.getInt(result) + delay) > 200)
                throw new AssertionError("Wrong speech correction for delay " + delay);
            if (delay == 87_300) {
                Method label = method("SubtitleControls", "autoLabel", type("SubsSync$Fit"), boolean.class);
                String ru = (String) label.invoke(null, result, false);
                String en = (String) label.invoke(null, result, true);
                if (!ru.contains("-87,") || !en.contains("-87.")) throw new AssertionError("Sync result: " + ru + ", " + en);
            }
            if (delay == 0) {
                // Repeated dialogue can give two equally plausible time offsets.
                Field from = type("Subs$Cue").getDeclaredField("from");
                Field to = type("Subs$Cue").getDeclaredField("to");
                from.setAccessible(true);
                to.setAccessible(true);
                List<Object> repeated = new ArrayList<>(cues);
                for (Object line : cues) {
                    repeated.add(cue.newInstance(from.getInt(line) + 60_000, to.getInt(line) + 60_000, "Повтор"));
                }
                if (fit.invoke(null, windows, repeated, 3_000_000L, 0d) != null)
                    throw new AssertionError("Ambiguous dialogue should not move the track");
                if (fit.invoke(null, windows.subList(0, 4), cues, 3_000_000L, 0d) != null)
                    throw new AssertionError("Insufficient samples should not move the track");
                windows.clear();
                for (int i = 0; i < 8; i++) windows.add(window.newInstance(180_000 + i * 360_000, new boolean[frames]));
                result = fit.invoke(null, windows, cues, 3_000_000L, 0d);
                if (result != null && accepted.getBoolean(result)) throw new AssertionError("Aligned silence");
            }
        }
        report.append("Speech alignment, ambiguity and silence checks passed\n");
    }

    private void lookup(StringBuilder report) throws Exception {
        String imdb = args.getString("imdb");
        int season = Integer.parseInt(args.getString("season", "0"));
        int episode = Integer.parseInt(args.getString("episode", "0"));
        Method search = method("SubtitleSearch", "search", String.class, boolean.class, int.class, int.class, Consumer.class);
        long start = android.os.SystemClock.elapsedRealtime();
        List<Object> preview = new java.util.ArrayList<>();
        Consumer<List<?>> early = tracks -> {
            preview.addAll(tracks);
            report.append("Preview after ").append(android.os.SystemClock.elapsedRealtime() - start).append(" ms\n");
        };
        List<?> found = (List<?>) search.invoke(null, imdb, season == 0, season, episode, early);
        if (found.size() < preview.size() || !preview.equals(found.subList(0, preview.size()))) {
            throw new AssertionError("Preview order changed");
        }
        Method load = method("SubsOnline", "load", type("SubsOnline$Found"));
        Field url = type("SubsOnline$Found").getDeclaredField("url");
        url.setAccessible(true);
        Set<String> checked = new HashSet<>();
        int loaded = 0;
        report.append("Results: ").append(found.size()).append('\n');
        for (Object track : found) {
            String host = android.net.Uri.parse((String) url.get(track)).getHost();
            if (!checked.add(host)) continue;
            List<?> lines = (List<?>) load.invoke(null, track);
            report.append(host).append(" cues=").append(lines.size()).append('\n');
            if (!lines.isEmpty()) loaded++;
        }
        if (loaded == 0) throw new AssertionError("No playable online subtitles");
    }
}
