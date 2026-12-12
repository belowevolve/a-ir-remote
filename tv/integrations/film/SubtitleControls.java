package mov.film;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import org.json.JSONObject;

import static mov.film.PlayerMenuStyle.dp;
import static mov.film.PlayerMenuStyle.selector;

final class SubtitleControls {
    private static final int[] STEPS_MS = {-15000, -5000, -1000, -500, 0, 500, 1000, 5000, 15000};
    static final int ICON_RESET = R.drawable.ic_again;
    static final int ICON_REWIND = R.drawable.ic_back10;
    static final int ICON_FORWARD = R.drawable.ic_fwd10;
    static final int ICON_PAUSE = R.drawable.ic_pause;
    static final int ICON_PLAY = R.drawable.ic_play_solid;
    static final int VIDEO_SKIP_MS = 10_000;

    static void add(PlayerActivity player, boolean english) {
        if (!player.airHasSubtitleCues()) return;

        TextView value = new TextView(player);
        DynamicTheme.playerText(value, () -> Palette.TEXT);
        PlayerMenuStyle.setMenuTextShadow(value, true);
        value.setTextSize(15);
        value.setGravity(Gravity.CENTER_HORIZONTAL);
        int padding = dp(player, PlayerMenuStyle.compact(player) ? 4 : 8);
        value.setPadding(0, padding, 0, padding);
        updateValue(player, value, english);
        player.airAddSubtitleRow(player.airSubtitleRow(english ? "Sync to a line of dialogue" : "Совместить реплику со звуком",
            view -> matchLine(player, value, english)));
        player.airAddSubtitleRow(value);
        player.airAddSubtitleRow(stepButtons(player, english, STEPS_MS, step -> {
            remoteShift(player, step);
            updateValue(player, value, english);
        }));
    }

    private static void matchLine(PlayerActivity player, TextView value, boolean english) {
        List<Subs.Cue> cues = player.airSubtitleCues();
        if (cues == null || cues.isEmpty()) return;
        int turn = player.airSubtitleTurn();
        List<String> labels = new ArrayList<>(cues.size());
        for (Subs.Cue cue : cues) {
            labels.add(timestamp(cue.from) + "  " + cue.text.replace('\n', ' '));
        }
        boolean compact = PlayerMenuStyle.compact(player);
        LinearLayout header = pickerBar(player);
        TextView heading = addPickerHeading(header);
        ListView list = new ListView(player);
        styleCueList(list);
        TextView moment = addPickerButton(header, currentMomentLabel(english), v -> {
            list.requestFocus();
            showNearest(list, cues, player.airSubtitlePosition() - player.airSubtitleShift());
        });

        Dialog dialog = new Dialog(player);
        LinearLayout footer = pickerBar(player);
        addMediaButton(footer, ICON_REWIND, english ? "Rewind 10 seconds" : "Назад на 10 секунд",
            v -> player.scrub(-VIDEO_SKIP_MS));
        ImageView play = addMediaButton(footer, ICON_PLAY, null,
            v -> player.airSubtitlePlayback(!player.airSubtitlePlayWhenReady()));
        addMediaButton(footer, ICON_FORWARD, english ? "Skip 10 seconds" : "Вперёд на 10 секунд",
            v -> player.scrub(VIDEO_SKIP_MS));
        addMediaButton(footer, ICON_RESET, resetLabel(english), v -> {
            player.airSetSubtitleShift(0);
            updateValue(player, value, english);
            showNearest(list, cues, player.airSubtitlePosition());
        });
        addPickerCancel(footer, dialog, english);

        ArrayAdapter<String> rows = new ArrayAdapter<String>(player, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int index, View recycled, ViewGroup parent) {
                TextView text = (TextView) super.getView(index, recycled, parent);
                styleCueLabel(text, compact && !Look.phone() ? 34 : 44);
                return text;
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(pickerPanel(header, list, footer, true));
        dialog.setCanceledOnTouchOutside(true);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, view, chosen, id) -> {
            if (player.airSubtitleTurn() == turn && player.airSubtitleCues() == cues) {
                player.airSetSubtitleShift(player.airSubtitlePosition() - cues.get(chosen).from);
                updateValue(player, value, english);
            }
            dialog.dismiss();
        });
        View panel = player.airSubtitlePanel();
        View[] controls = player.airSubtitlePlayerControls();
        float panelAlpha = panel.getAlpha();
        View skipPrompt = player.airSubtitleSkipPrompt();
        Rect promptClip = skipPrompt.getClipBounds();
        float[] controlAlpha = new float[controls.length];
        dialog.show();
        player.airSubtitlePickerOpen(true);
        panel.setAlpha(0);
        skipPrompt.setClipBounds(new Rect());
        for (int i = 0; i < controls.length; i++) {
            controlAlpha[i] = controls[i].getAlpha();
            controls[i].animate().cancel();
            controls[i].setAlpha(0);
        }
        Window window = dialog.getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        PlayerMenuStyle.clearWindowSurface(window);
        View screen = player.getWindow().getDecorView();
        boolean landscape = screen.getWidth() > screen.getHeight();
        window.setGravity(landscape ? Gravity.RIGHT | Gravity.BOTTOM : Gravity.BOTTOM);
        int width = landscape ? Math.min(screen.getWidth(), Math.max(dp(player, 280), screen.getWidth() * 36 / 100))
            : screen.getWidth() - dp(player, 24);
        window.setLayout(width, landscape ? PlayerMenuStyle.tvMenuHeight(screen.getHeight()) : screen.getHeight() * 48 / 100);
        if (landscape) {
            WindowManager.LayoutParams position = window.getAttributes();
            position.x = dp(player, Look.phone() ? 12 : PlayerMenuStyle.TV_EDGE_MARGIN);
            position.y = position.x;
            window.setAttributes(position);
        }
        list.setFocusableInTouchMode(true);
        dialog.setOnKeyListener((ignored, code, event) -> {
            View next = null;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && list.hasFocus()) next = moment;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && !footer.hasFocus()) next = play;
            if ((moment.hasFocus() && code == KeyEvent.KEYCODE_DPAD_DOWN)
                    || (footer.hasFocus() && code == KeyEvent.KEYCODE_DPAD_UP)) next = list;
            if (next != null) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) next.requestFocusFromTouch();
                return true;
            }
            return mediaKey(player, event);
        });
        Runnable clock = new Runnable() {
            private int previous = player.airSubtitlePosition();
            private long updated = SystemClock.uptimeMillis();
            private int displayedSecond = -1;
            private Boolean playing;

            @Override public void run() {
                if (!dialog.isShowing()) return;
                int position = player.airSubtitlePosition();
                long now = SystemClock.uptimeMillis();
                if (position / 1000 != displayedSecond) {
                    displayedSecond = position / 1000;
                    heading.setText((english ? "Video " : "Видео ") + timestamp(position));
                }
                boolean nowPlaying = player.airSubtitlePlayWhenReady();
                if (playing == null || playing != nowPlaying) {
                    playing = nowPlaying;
                    play.setImageResource(nowPlaying ? ICON_PAUSE : ICON_PLAY);
                    play.setContentDescription(nowPlaying
                        ? (english ? "Pause" : "Пауза") : (english ? "Play" : "Воспроизвести"));
                }
                long advance = position - (long) previous;
                if (advance < -500 || advance > (now - updated) * 4 + 500) {
                    showNearest(list, cues, position - player.airSubtitleShift());
                }
                previous = position;
                updated = now;
                heading.postDelayed(this, 150);
            }
        };
        dialog.setOnDismissListener(ignored -> {
            heading.removeCallbacks(clock);
            player.airSubtitlePickerOpen(false);
            panel.setAlpha(panelAlpha);
            skipPrompt.setClipBounds(promptClip);
            for (int i = 0; i < controls.length; i++) controls[i].setAlpha(controlAlpha[i]);
        });
        list.requestFocus();
        showNearest(list, cues, player.airSubtitlePosition() - player.airSubtitleShift());
        clock.run();
    }

    static LinearLayout pickerPanel(LinearLayout header, ListView list, LinearLayout footer, boolean allowTransparency) {
        Context context = list.getContext();
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        PlayerMenuStyle.setPanelSurface(panel, allowTransparency);
        int side = dp(context, PlayerMenuStyle.compact(context) ? 6 : 8);
        int vertical = dp(context, 4);
        panel.setPadding(side, vertical, side, vertical);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        panel.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        return panel;
    }

    static LinearLayout pickerBar(Context context) {
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        return bar;
    }

    static TextView addPickerHeading(LinearLayout header) {
        Context context = header.getContext();
        TextView heading = new TextView(context);
        DynamicTheme.playerText(heading, () -> Palette.TEXT);
        PlayerMenuStyle.setMenuTextShadow(heading, context instanceof PlayerActivity);
        heading.setTextSize(16);
        heading.setMaxLines(1);
        heading.setPaddingRelative(dp(context, 6), 0, 0, 0);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        return heading;
    }

    static void styleCueList(ListView list) {
        DynamicTheme.playerStyle(list, view -> {
            ListView cues = (ListView) view;
            cues.setSelector(selector(cues.getContext()));
            cues.setDivider(new ColorDrawable(0x24000000 | (Palette.TEXT & 0x00ffffff)));
            cues.setDividerHeight(1);
        });
        list.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
    }

    static void styleCueLabel(TextView text, int minHeight) {
        Context context = text.getContext();
        int side = dp(context, PlayerMenuStyle.compact(context) ? 6 : 8);
        int vertical = dp(context, 3);
        int height = dp(context, minHeight);
        DynamicTheme.playerText(text, () -> Palette.TEXT);
        PlayerMenuStyle.setMenuTextShadow(text, context instanceof PlayerActivity);
        text.setTextSize(15);
        text.setMinHeight(height);
        text.setMinimumHeight(height);
        text.setPaddingRelative(side, vertical, side, vertical);
        text.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
    }

    static String currentMomentLabel(boolean english) {
        return english ? "Current time" : "Текущий момент";
    }

    static void addPickerCancel(LinearLayout footer, Dialog dialog, boolean english) {
        footer.addView(new View(footer.getContext()), new LinearLayout.LayoutParams(0, 0, 1));
        addPickerButton(footer, english ? "Cancel" : "Отмена", v -> dialog.dismiss());
    }

    static TextView addPickerButton(LinearLayout bar, String label,
            View.OnClickListener action) {
        Context context = bar.getContext();
        TextView button = new TextView(context);
        button.setText(label);
        button.setTextSize(14);
        PlayerMenuStyle.setMenuTextShadow(button, context instanceof PlayerActivity);
        button.setGravity(Gravity.CENTER);
        boolean tv = !Look.phone();
        DynamicTheme.playerStyle(button, view -> {
            ((TextView) view).setTextColor(Palette.TEXT);
            view.setBackground(PlayerMenuStyle.buttonSelector(view.getContext(), tv ? 2 : 4));
        });
        int inset = dp(context, 8);
        button.setPadding(inset, 0, inset, 0);
        button.setMinHeight(dp(context, tv ? 34 : 44));
        button.setFocusable(true);
        button.setOnClickListener(action);
        bar.addView(button, new LinearLayout.LayoutParams(-2, -2));
        return button;
    }

    static ImageView addMediaButton(LinearLayout row, int icon, String label,
            View.OnClickListener action) {
        Context context = row.getContext();
        ImageView button = new ImageView(context);
        button.setImageResource(icon);
        button.setContentDescription(label);
        boolean tv = !Look.phone();
        DynamicTheme.playerStyle(button, view -> {
            ((ImageView) view).setColorFilter(Palette.TEXT);
            view.setBackground(PlayerMenuStyle.buttonSelector(view.getContext(), tv ? 2 : 4));
        });
        button.setFocusable(true);
        button.setOnClickListener(action);
        int side = dp(context, 11);
        int vertical = dp(context, tv ? 6 : 11);
        button.setPadding(side, vertical, side, vertical);
        row.addView(button, new LinearLayout.LayoutParams(dp(context, 44), dp(context, tv ? 34 : 44)));
        return button;
    }

    static int nearest(List<Subs.Cue> cues, int expected) {
        int nearest = 0;
        for (int i = 1; i < cues.size(); i++) {
            if (Math.abs((long) cues.get(i).from - expected) < Math.abs((long) cues.get(nearest).from - expected)) nearest = i;
        }
        return nearest;
    }

    private static void showNearest(ListView list, List<Subs.Cue> cues, int expected) {
        list.setSelection(nearest(cues, expected));
    }

    static void addRemoteRows(RemoteActivity remote, JSONObject subtitles, LinearLayout list) {
        if (!subtitles.optBoolean("nudge")) return;
        boolean english = Lang.en();
        if (subtitles.optBoolean("matchLine")) {
            list.addView(remote.airRemoteRow(english ? "Sync to a line of dialogue" : "Совместить реплику со звуком",
                v -> new RemoteSubtitlePicker(remote, english).show()));
        }
        boolean hasShift = subtitles.has("shiftMs");
        if (hasShift) {
            TextView value = new TextView(remote);
            value.setText(formatShift(subtitles.optInt("shiftMs"), english));
            DynamicTheme.playerText(value, () -> Palette.TEXT);
            value.setGravity(Gravity.CENTER);
            value.setPadding(0, dp(remote, 4), 0, 0);
            list.addView(value);
        }
        int[] steps = hasShift ? STEPS_MS : new int[] {-500, 500};
        list.addView(stepButtons(remote, english, steps, step -> remote.airRemoteCommand("subsNudge", "ms", step)));
    }

    static void remoteShift(PlayerActivity player, int shift) {
        if (shift == 0) player.airSetSubtitleShift(0);
        else player.airShiftSubtitles(Math.max(-15000, Math.min(15000, shift)));
    }

    static boolean mediaKey(PlayerActivity player, KeyEvent event) {
        int skip = 0;
        boolean play = false;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                play = !player.airSubtitlePlayWhenReady();
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                play = true;
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
                break;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD:
                skip = -VIDEO_SKIP_MS;
                break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD:
                skip = VIDEO_SKIP_MS;
                break;
            default:
                return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (skip != 0) player.scrub(skip);
            else if (event.getRepeatCount() == 0) player.airSubtitlePlayback(play);
        }
        return true;
    }

    static String timestamp(int milliseconds) {
        return String.format(Locale.ROOT, "%d:%02d", milliseconds / 60_000, milliseconds / 1000 % 60);
    }

    private static StepRow stepButtons(Context context, boolean english, int[] steps, IntConsumer change) {
        StepRow row = new StepRow(context);
        int height = dp(context, Look.phone() ? 44 : 34);
        for (int step : steps) {
            if (step == 0) {
                ImageView reset = addMediaButton(row, ICON_RESET, resetLabel(english),
                    view -> change.accept(0));
                reset.setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8));
                reset.setLayoutParams(new LinearLayout.LayoutParams(0, height, 1));
                continue;
            }
            TextView button = new TextView(context);
            button.setText((step < 0 ? "−" : "+") + stepLabel(Math.abs(step), english));
            button.setTextSize(13);
            PlayerMenuStyle.setMenuTextShadow(button, context instanceof PlayerActivity);
            button.setGravity(Gravity.CENTER);
            button.setContentDescription(stepDescription(step, english));
            DynamicTheme.playerStyle(button, view -> {
                ((TextView) view).setTextColor(Palette.TEXT);
                view.setBackground(selector(view.getContext()));
            });
            button.setFocusable(true);
            button.setOnClickListener(view -> change.accept(step));
            row.addView(button, new LinearLayout.LayoutParams(0, height, 1));
        }
        return row;
    }

    static String resetLabel(boolean english) {
        return english ? "Reset subtitle timing" : "Сбросить сдвиг";
    }

    static boolean moveFocus(int key, View focus) {
        if (focus == null || (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN)) return false;
        if (!(focus.getParent() instanceof ViewGroup)) return false;
        ViewGroup parent = (ViewGroup) focus.getParent();
        boolean withinSteps = parent instanceof StepRow;
        if (withinSteps && !(parent.getParent() instanceof ViewGroup)) return false;
        View row = withinSteps ? parent : focus;
        ViewGroup list = withinSteps ? (ViewGroup) parent.getParent() : parent;
        int column = withinSteps ? parent.indexOfChild(focus) : 0;
        int direction = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
        for (int index = list.indexOfChild(row) + direction; index >= 0 && index < list.getChildCount(); index += direction) {
            View next = list.getChildAt(index);
            if (next.getVisibility() != View.VISIBLE) continue;
            if (next instanceof StepRow) return focusOn(((StepRow) next).getChildAt(column));
            if (next.isFocusable()) return withinSteps && focusOn(next);
        }
        return false;
    }

    private static boolean focusOn(View view) {
        view.setFocusableInTouchMode(true);
        return view.requestFocus();
    }

    private static void updateValue(PlayerActivity player, TextView value, boolean english) {
        SubsSync.Fit fit = player.airSubtitleFit();
        int nudge = player.airSubtitleShift();
        String manual = formatShift(nudge, english);
        value.setText(fit == null ? manual : autoLabel(fit, english) + (nudge == 0 ? "" : " · " + manual));
    }

    static String autoLabel(SubsSync.Fit fit, boolean english) {
        if (Math.abs(fit.shiftMs) < 50) return english ? "Subtitles synced" : "Субтитры синхронизированы";
        return String.format(english ? Locale.ENGLISH : Locale.forLanguageTag("ru"),
            english ? "Auto sync %+.1f s" : "Автосдвиг %+.1f с", fit.shiftMs / 1000.0);
    }

    private static String stepLabel(int step, boolean english) {
        return step == 500 ? (english ? "0.5" : "0,5") : Integer.toString(step / 1000);
    }

    private static String stepDescription(int shift, boolean english) {
        String direction = shift < 0 ? (english ? "Earlier" : "Раньше") : (english ? "Later" : "Позже");
        return direction + " " + stepLabel(Math.abs(shift), english) + (english ? " s" : " с");
    }

    private static String formatShift(int shift, boolean english) {
        Locale locale = english ? Locale.ENGLISH : Locale.forLanguageTag("ru");
        String title = english ? "Subtitle timing" : "Сдвиг субтитров";
        return String.format(locale, "%s  %+.1f %s", title, shift / 1000.0, english ? "s" : "с");
    }

    private static final class StepRow extends LinearLayout {
        StepRow(Context context) {
            super(context);
        }
    }
}
