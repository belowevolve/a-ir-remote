package mov.film;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

final class FavoriteViewNotes {
    private static final String STORE = "air_favorite_notes";
    private static final String CLOCK_PREFIX = "@noteAt/";

    private FavoriteViewNotes() {}

    static SharedPreferences store(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    static String[] backupSettings(String[] upstream) {
        String[] settings = Arrays.copyOf(upstream, upstream.length + 1);
        settings[upstream.length] = STORE;
        return settings;
    }

    static synchronized void save(Context context, String link, String text) {
        SharedPreferences notes = store(context);
        if (notes.getString(link, "").equals(text)) return;
        String clock = CLOCK_PREFIX + link;
        long at = Math.max(System.currentTimeMillis(), notes.getLong(clock, 0) + 1);
        notes.edit().putString(link, text).putLong(clock, at).apply();
        SyncCloud.changed(context);
        SyncLink.kick(context, true, null);
    }

    static void snapshot(Context context, JSONObject stores) throws JSONException {
        Map<String, ?> local = store(context).getAll();
        JSONObject payload = new JSONObject();
        for (Map.Entry<String, ?> entry : local.entrySet()) {
            String link = entry.getKey();
            if (link.startsWith(CLOCK_PREFIX) || !(entry.getValue() instanceof String)) continue;
            Object clock = local.get(CLOCK_PREFIX + link);
            long at = clock instanceof Number ? ((Number) clock).longValue() : 0;
            payload.put(link, new JSONObject().put("text", entry.getValue()).put("at", at));
        }
        stores.put(STORE, payload);
    }

    static synchronized int merge(Context context, JSONObject stores) {
        JSONObject payload = stores.optJSONObject(STORE);
        if (payload == null) return 0;
        SharedPreferences notes = store(context);
        SharedPreferences.Editor edits = notes.edit();
        int count = 0;
        for (Iterator<String> keys = payload.keys(); keys.hasNext();) {
            String link = keys.next();
            if (link.isEmpty() || link.startsWith(CLOCK_PREFIX)) continue;
            JSONObject entry = payload.optJSONObject(link);
            if (entry == null || !(entry.opt("text") instanceof String)) continue;
            String clock = CLOCK_PREFIX + link;
            long incomingAt = entry.optLong("at", -1);
            if (incomingAt < 0) continue;
            long localAt = notes.getLong(clock, 0);
            String incoming = entry.optString("text");
            String local = notes.getString(link, null);
            // A timestamped empty string is a deletion; keep it for offline peers.
            if (local == null || incomingAt > localAt
                    || (incomingAt == localAt && incoming.compareTo(local) > 0)) {
                edits.putString(link, incoming).putLong(clock, incomingAt);
                count++;
            }
        }
        if (count > 0) edits.apply();
        return count;
    }

    static List<SyncLink.Peer> syncPeers(Context context, List<SyncLink.Peer> discovered) {
        if (!discovered.isEmpty()) return discovered;
        JSONObject addresses = SyncLink.mateHosts(context);
        List<SyncLink.Peer> remembered = new ArrayList<>();
        for (SyncLink.Device device : SyncLink.devices(context)) {
            if (device.self) continue;
            String host = addresses.optString(device.id);
            if (!host.matches("[0-9.]+")) continue;
            try {
                if (!InetAddress.getByName(host).isSiteLocalAddress()) continue;
            } catch (UnknownHostException invalid) {
                continue;
            }
            // The normal exchange still authenticates the paired peer before sending data.
            remembered.add(new SyncLink.Peer(device.id, device.model, host, 45171, device.kind));
        }
        return remembered;
    }
}
