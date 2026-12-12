package mov.film;

import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import static mov.film.PlayerMenuStyle.dp;
import static mov.film.SubtitleControls.*;

final class RemoteSubtitlePicker {
    private static final String COMMAND = "subsLine";
    private static final int PAGE_SIZE = 80;
    private final RemoteActivity remote;
    private final boolean english;
    private final Dialog dialog;
    private final TextView heading;
    private final ListView list;
    private final ImageView play;
    private final List<String> labels = new ArrayList<>();
    private final ArrayAdapter<String> rows;
    private JSONObject seenPlayer;
    private boolean pending;
    private boolean playing;
    private String track = "";
    private int start;
    private int count;
    private int total;

    RemoteSubtitlePicker(RemoteActivity remote, boolean english) {
        this.remote = remote;
        this.english = english;
        dialog = new Dialog(remote);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        LinearLayout header = pickerBar(remote);
        heading = addPickerHeading(header);
        heading.setText(english ? "Loading dialogue…" : "Загрузка реплик…");
        addPickerButton(header, currentMomentLabel(english), v -> request("read", -1));

        list = new ListView(remote);
        styleCueList(list);
        rows = new ArrayAdapter<String>(remote, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int index, View recycled, ViewGroup parent) {
                TextView text = (TextView) super.getView(index, recycled, parent);
                styleCueLabel(text, 44);
                return text;
            }
        };
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, view, chosen, id) -> {
            int index = chosen - (start > 0 ? 1 : 0);
            if (index < 0) request("read", Math.max(0, start - PAGE_SIZE));
            else if (index >= count) request("read", start + count);
            else request("apply", start + index);
        });

        LinearLayout footer = pickerBar(remote);
        addMediaButton(footer, ICON_REWIND, english ? "Rewind 10 seconds" : "Назад на 10 секунд",
            v -> request("skip", -VIDEO_SKIP_MS));
        play = addMediaButton(footer, ICON_PLAY, english ? "Play" : "Воспроизвести",
            v -> request("toggle", start));
        addMediaButton(footer, ICON_FORWARD, english ? "Skip 10 seconds" : "Вперёд на 10 секунд",
            v -> request("skip", VIDEO_SKIP_MS));
        addMediaButton(footer, ICON_RESET, resetLabel(english), v -> request("reset", 0));
        addPickerCancel(footer, dialog, english);
        dialog.setContentView(pickerPanel(header, list, footer, false));
    }

    void show() {
        dialog.show();
        Window window = dialog.getWindow();
        PlayerMenuStyle.clearWindowSurface(window);
        View screen = remote.getWindow().getDecorView();
        boolean landscape = screen.getWidth() > screen.getHeight();
        int width = landscape ? Math.min(dp(remote, 360), screen.getWidth() - dp(remote, 24))
            : screen.getWidth() * 9 / 10;
        window.setLayout(width, screen.getHeight() * (landscape ? 75 : 62) / 100);
        window.setGravity(landscape ? Gravity.END | Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
        dialog.setOnDismissListener(ignored -> heading.removeCallbacks(clock));
        request("read", -1);
        heading.post(clock);
    }

    private final Runnable clock = new Runnable() {
        @Override public void run() {
            if (!dialog.isShowing() || remote.isFinishing() || remote.isDestroyed()) return;
            JSONObject state = remote.airRemotePlayer();
            if (!pending && !track.isEmpty() && state != null && state != seenPlayer) {
                seenPlayer = state;
                updatePlayback(state);
            }
            heading.postDelayed(this, 250);
        }
    };

    private void updatePlayback(JSONObject state) {
        String title = (english ? "Video " : "Видео ") + timestamp(state.optInt("positionMs"));
        if (!title.contentEquals(heading.getText())) heading.setText(title);
        boolean next = state.optBoolean("playing");
        if (next != playing) {
            playing = next;
            play.setImageResource(playing ? ICON_PAUSE : ICON_PLAY);
            play.setContentDescription(playing ? (english ? "Pause" : "Пауза") : (english ? "Play" : "Воспроизвести"));
        }
    }

    private void request(String action, int argument) {
        if (pending) return;
        JSONObject request = new JSONObject();
        try {
            request.put("do", COMMAND).put("action", action).put("argument", argument);
            if (!(action.equals("read") && argument == -1)) request.put("track", track);
            pending = true;
            remote.airRemoteExecutor().execute(() -> {
                JSONObject reply;
                try {
                    reply = Remote.ask(remote.getApplicationContext(), request);
                } catch (Exception failure) {
                    Diag.e("Remote dialogue picker", failure);
                    reply = null;
                }
                JSONObject response = reply;
                remote.runOnUiThread(() -> receive(action, response));
            });
        } catch (JSONException | RejectedExecutionException failure) {
            receive(action, null);
        }
    }

    private void receive(String action, JSONObject response) {
        pending = false;
        if (!dialog.isShowing() || remote.isFinishing() || remote.isDestroyed()) return;
        if (response == null || !response.optBoolean("ok")) {
            String notice = response != null && "changed".equals(response.optString("error"))
                ? (english ? "Subtitle track changed" : "Дорожка субтитров сменилась")
                : (english ? "Couldn't read subtitles from the TV" : "Не удалось получить субтитры с телевизора");
            if (track.isEmpty()) heading.setText(notice);
            else Toast.makeText(remote, notice, Toast.LENGTH_SHORT).show();
            return;
        }
        if (action.equals("apply")) {
            dialog.dismiss();
            return;
        }
        seenPlayer = remote.airRemotePlayer();
        updatePlayback(response);
        if (action.equals("toggle") && !track.isEmpty()) return;
        JSONArray page = response.optJSONArray("lines");
        if (page == null) return;
        track = response.optString("track");
        start = response.optInt("start");
        count = page.length();
        total = response.optInt("total");
        labels.clear();
        if (start > 0) labels.add(english ? "Earlier lines" : "Более ранние реплики");
        for (int i = 0; i < count; i++) {
            JSONArray line = page.optJSONArray(i);
            labels.add(timestamp(line.optInt(0)) + "  " + line.optString(1));
        }
        if (start + count < total) labels.add(english ? "Later lines" : "Более поздние реплики");
        rows.notifyDataSetChanged();
        list.setSelection(response.optInt("selected") - start + (start > 0 ? 1 : 0));
    }

    static JSONObject handle(PlayerActivity player, String command, JSONObject request) throws JSONException {
        if (!COMMAND.equals(command)) return null;
        List<Subs.Cue> cues = player.airSubtitleCues();
        if (cues == null || cues.isEmpty()) return rejected("no-subs");
        String track = System.identityHashCode(player) + "/" + player.airSubtitleTurn() + "/" + System.identityHashCode(cues);
        if (request.has("track") && !track.equals(request.optString("track"))) return rejected("changed");

        String action = request.optString("action");
        int argument = request.optInt("argument", -1);
        int start = -1;
        switch (action) {
            case "apply":
                if (!request.has("track") || argument < 0 || argument >= cues.size()) return rejected("changed");
                player.airSetSubtitleShift(player.airSubtitlePosition() - cues.get(argument).from);
                return new JSONObject().put("ok", true);
            case "skip":
                player.scrub(argument < 0 ? -VIDEO_SKIP_MS : VIDEO_SKIP_MS);
                break;
            case "reset":
                player.airSetSubtitleShift(0);
                break;
            case "toggle":
                player.airSubtitlePlayback(!player.airSubtitlePlayWhenReady());
                return playbackState(player).put("ok", true);
            case "read":
                start = argument;
                break;
            default:
                return rejected("unknown");
        }
        int position = player.airSubtitlePosition();
        int nearest = nearest(cues, position - player.airSubtitleShift());
        if (start < 0) start = Math.max(0, nearest - PAGE_SIZE / 2);
        start = Math.min(start, Math.max(0, cues.size() - 1));
        int end = Math.min(start + PAGE_SIZE, cues.size());
        JSONArray lines = new JSONArray();
        for (int i = start; i < end; i++) {
            Subs.Cue cue = cues.get(i);
            String text = cue.text.replace('\n', ' ');
            if (text.length() > 200) text = text.substring(0, text.offsetByCodePoints(0, Math.min(196, text.codePointCount(0, text.length())))) + "…";
            lines.put(new JSONArray().put(cue.from).put(text));
        }
        return playbackState(player).put("ok", true).put("track", track).put("start", start)
            .put("total", cues.size()).put("selected", Math.max(start, Math.min(end - 1, nearest))).put("lines", lines);
    }

    private static JSONObject playbackState(PlayerActivity player) throws JSONException {
        return new JSONObject().put("playing", player.airSubtitlePlayWhenReady())
            .put("positionMs", player.airSubtitlePosition());
    }

    private static JSONObject rejected(String error) throws JSONException {
        return new JSONObject().put("ok", false).put("error", error);
    }
}
