package mov.film;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class SubtitleSearch {
    private static final String API = "https://api.thesubtitledb.org";
    private static final String CLIENT = "client=film-mov";
    private static final Pattern IMDB = Pattern.compile("tt[0-9]{7,9}");
    private static final Pattern EPISODE = Pattern.compile("(?i)(?:s(\\d{1,2})[ ._-]*e(\\d{1,3})|(\\d{1,2})x(\\d{1,3}))(?!\\d)");

    static List<SubsOnline.Found> search(String imdb, boolean movie, int season, int episode,
                                         Consumer<List<SubsOnline.Found>> preview) {
        FutureTask<List<SubsOnline.Found>> online = new FutureTask<>(
            () -> SubsOnline.search(imdb, movie, season, episode));
        new Thread(online, "subs-open").start();
        List<SubsOnline.Found> extra = subtitleDb(imdb, movie, season, episode);
        // The player keeps the preview list. Never mutate it from this worker.
        boolean shown = !extra.isEmpty() && !online.isDone();
        if (shown) preview.accept(extra);
        try {
            List<SubsOnline.Found> tracks = online.get();
            if (extra.isEmpty()) return tracks;
            List<SubsOnline.Found> merged = new ArrayList<>(shown ? extra : tracks);
            merged.addAll(shown ? tracks : extra);
            return merged;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failure) {
            Diag.e("OpenSubtitles lookup", failure.getCause());
        }
        return extra;
    }

    private static List<SubsOnline.Found> subtitleDb(String imdb, boolean movie, int season, int episode) {
        List<SubsOnline.Found> results = new ArrayList<>();
        if (imdb == null || !IMDB.matcher(imdb).matches() || (!movie && (season <= 0 || episode <= 0))) return results;

        String identity = "/v1/by-imdb/" + imdb;
        if (!movie) identity += "/season/" + season + "/episode/" + episode;
        String language = Lang.en() ? "en" : "ru";
        String trackLanguage = language.equals("en") ? "eng" : "rus";
        try {
            JSONObject bundle = new JSONObject(read(API + identity + "?lang=" + language + "&format=srt&limit=40&" + CLIENT));
            JSONObject title = bundle.optJSONObject("title");
            if (title == null || !imdb.equals(title.optString("imdb")) || !(movie ? "movie" : "tv").equals(title.optString("media_type"))) {
                return results;
            }
            JSONObject subtitles = bundle.optJSONObject("subtitles");
            JSONArray items = subtitles == null ? null : subtitles.optJSONArray("items");
            if (items == null) return results;

            Set<Long> added = new HashSet<>();
            for (int i = 0; i < items.length() && added.size() < 8; i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null || !language.equals(item.optString("language")) || !"srt".equals(item.optString("format"))) continue;
                long id = item.optLong("id");
                String release = item.optString("release_name");
                // Some uploaded files are mislabelled in the index. Require the release
                // name to confirm the episode before offering it for this stream.
                if (id <= 0 || item.optInt("cues") < 20 || (!movie && !matchesEpisode(release, season, episode)) || !added.add(id)) continue;
                String label = release.trim().isEmpty() ? "SubtitleDB" : "SubtitleDB · " + release.trim();
                results.add(new SubsOnline.Found(trackLanguage, API + "/get/" + id + "?" + CLIENT,
                    label, false, item.optDouble("fps", 0)));
            }
        } catch (Exception failure) {
            Diag.e("SubtitleDB lookup", failure);
        }
        return results;
    }

    private static boolean matchesEpisode(String release, int season, int episode) {
        Matcher number = EPISODE.matcher(release);
        if (!number.find()) return false;
        int group = number.group(1) == null ? 3 : 1;
        return Integer.parseInt(number.group(group)) == season && Integer.parseInt(number.group(group + 1)) == episode;
    }

    private static String read(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(2500);
        connection.setReadTimeout(3000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "film-mov/5.0");
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() == 404) return "{}";
            try (InputStream source = connection.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[4096];
                for (int read; (read = source.read(chunk)) != -1;) {
                    if (buffer.size() + read > 256 * 1024) throw new IOException("SubtitleDB response too large");
                    buffer.write(chunk, 0, read);
                }
                return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
