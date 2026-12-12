package mov.film;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class PlayerMenuStyle {
    private static final String PREFERENCES = "air_player_menu";
    private static final String COMPACT = "compact";
    private static final String TRANSLUCENT = "translucent";
    private static final String OPACITY = "opacity_level";
    private static final int[] TRANSPARENCIES = {0, 25, 35, 50, 60};
    private static final int PANEL_RADIUS = 16;
    private static final int CONTROL_RADIUS = 8;
    static final int TV_EDGE_MARGIN = 12;

    static void addSettings(SettingsActivity settings, boolean english) {
        SharedPreferences preferences = preferences(settings);
        settings.airPlayerMenuToggle(english ? "Compact player menus" : "Компактные меню плеера", compact(settings), () -> {
            preferences.edit().putBoolean(COMPACT, !compact(settings)).apply();
            settings.airRefreshPlayerMenuSettings();
        });
        CharSequence[] labels = new CharSequence[TRANSPARENCIES.length];
        for (int i = 0; i < labels.length; i++) labels[i] = TRANSPARENCIES[i] + "%";
        settings.airPlayerMenuChoice(english ? "Menu transparency" : "Прозрачность меню",
            labels, opacityLevel(settings),
            level -> {
                preferences.edit().putInt(OPACITY, level).apply();
                settings.airRefreshPlayerMenuSettings();
            });
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    static boolean compact(Context context) {
        return preferences(context).getBoolean(COMPACT, true);
    }

    private static int opacityLevel(Context context) {
        SharedPreferences preferences = preferences(context);
        int level = preferences.getInt(OPACITY, preferences.getBoolean(TRANSLUCENT, true) ? 1 : 0);
        return Math.max(0, Math.min(TRANSPARENCIES.length - 1, level));
    }

    static void styleSheet(View sheet) {
        Context context = sheet.getContext();
        if (compact(context)) {
            int sides = dp(context, 8);
            int vertical = dp(context, 6);
            sheet.setPadding(sides, vertical, sides, vertical);
        }
    }

    static void refreshSheetBackground(View sheet) {
        setReviewsSheet(sheet, null);
        setPanelSurface(sheet, true);
    }

    static void styleRemoteSheet(View sheet) {
        styleSheet(sheet);
        setPanelSurface(sheet, false);
    }

    static void clearWindowSurface(Window window) {
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    }

    static void setPanelSurface(View panel, boolean allowTransparency) {
        DynamicTheme.playerStyle(panel, view -> {
            Context context = view.getContext();
            int color = Palette.CARD;
            if (allowTransparency) {
                int transparency = TRANSPARENCIES[opacityLevel(context)];
                int alpha = Math.round(255 * (100 - transparency) / 100f);
                color = withAlpha(mix(color, Color.BLACK, 24), alpha);
            }
            view.setBackground(shape(context, color, PANEL_RADIUS));
        });
        panel.setClipToOutline(true);
    }

    static void styleScrim(View view, boolean top) {
        int[] colors = top
            ? new int[] {0xb0000000, 0x79000000, Color.TRANSPARENT}
            : new int[] {0xc0000000, 0x70000000, Color.TRANSPARENT};
        view.setBackground(new GradientDrawable(top ? GradientDrawable.Orientation.TOP_BOTTOM
            : GradientDrawable.Orientation.BOTTOM_TOP, colors));
    }

    static void styleSourceBadge(TextView badge) {
        DynamicTheme.playerStyle(badge, view -> {
            ((TextView) view).setTextColor(new ColorStateList(
                new int[][] {{android.R.attr.state_focused}, {}},
                new int[] {Palette.TEXT, Palette.ACCENT_HOT}));
        });
    }

    static void styleFootLabel(TextView label, int tint) {
        int alpha = Color.alpha(tint);
        DynamicTheme.playerText(label, () -> withAlpha(Palette.TEXT, alpha));
    }

    static void styleRowLabel(TextView label, int tint) {
        if (tint == Palette.TEXT) DynamicTheme.playerText(label, () -> Palette.TEXT);
        else if (tint == Palette.TEXT_DIM) DynamicTheme.playerText(label, () -> Palette.TEXT_DIM);
        else if (tint == Palette.ACCENT_HOT) DynamicTheme.playerText(label, () -> Palette.ACCENT_HOT);
        else if (tint == Palette.ACCENT) DynamicTheme.playerText(label, () -> Palette.ACCENT);
        else label.setTextColor(tint);
    }

    static void styleNoteLabel(TextView label) {
        DynamicTheme.playerStyle(label, view -> ((TextView) view).setTextColor(noteTint()));
    }

    static void styleNoteIcon(ImageView icon) {
        DynamicTheme.playerStyle(icon, view -> ((ImageView) view).setImageTintList(noteTint()));
    }

    private static ColorStateList noteTint() {
        return new ColorStateList(new int[][] {{android.R.attr.state_focused}, {android.R.attr.state_selected}, {}},
            new int[] {Color.WHITE, Color.WHITE, Palette.NOTE});
    }

    static void styleFootCheck(ImageView icon) {
        DynamicTheme.playerStyle(icon, view -> ((ImageView) view).setImageTintList(new ColorStateList(
            new int[][] {{android.R.attr.state_focused}, {}}, new int[] {Color.WHITE, Palette.ACCENT_HOT})));
    }

    static void styleHudButton(View view, int resource) {
        if (resource != R.drawable.player_play && resource != R.drawable.player_round) {
            view.setBackgroundResource(resource);
            return;
        }
        boolean play = resource == R.drawable.player_play;
        styleHudButton(view, play, play ? 0x48000000 : Color.TRANSPARENT);
    }

    static void stylePhoneTransport(LinearLayout transport, View play) {
        for (int i = 0; i < transport.getChildCount(); i++) {
            View button = transport.getChildAt(i);
            styleHudButton(button, button == play, button == play ? 0x70000000 : 0x68000000);
        }
    }

    private static void styleHudButton(View view, boolean play, int resting) {
        DynamicTheme.playerStyle(view, button -> button.setBackground(
            controlBackground(button.getContext(), play ? 12 : CONTROL_RADIUS, resting)));
    }

    static void styleMenuCell(View cell, boolean active) {
        DynamicTheme.playerStyle(cell, view -> {
            int resting = active ? focusColor() : withAlpha(Palette.TEXT, 18);
            view.setBackground(controlBackground(view.getContext(), CONTROL_RADIUS, resting));
        });
    }

    private static StateListDrawable controlBackground(Context context, int radius, int resting) {
        GradientDrawable focus = shape(context, withAlpha(focusColor(), 224), radius);
        focus.setStroke(dp(context, 1), withAlpha(Palette.LIT, 210));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_pressed}, focus);
        background.addState(new int[] {android.R.attr.state_focused}, focus.getConstantState().newDrawable().mutate());
        background.addState(new int[] {android.R.attr.state_activated}, focus.getConstantState().newDrawable().mutate());
        background.addState(new int[] {android.R.attr.state_selected}, shape(context, withAlpha(focusColor(), 176), radius));
        background.addState(new int[0], shape(context, resting, radius));
        return background;
    }

    static void setMenuTextShadow(TextView text, boolean overVideo) {
        if (!overVideo || TRANSPARENCIES[opacityLevel(text.getContext())] < 50) return;
        setVideoTextShadow(text);
    }

    static void setVideoTextShadow(TextView text) {
        text.setShadowLayer(dp(text.getContext(), 2), 0, dp(text.getContext(), 1), Color.BLACK);
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00ffffff);
    }

    private static GradientDrawable shape(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    static int focusColor() {
        int fill = mix(Palette.CARD, Palette.LIT, 19);
        double lighter = Math.max(Color.luminance(fill), Color.luminance(Palette.TEXT));
        double darker = Math.min(Color.luminance(fill), Color.luminance(Palette.TEXT));
        return (lighter + 0.05) / (darker + 0.05) >= 4.5
            ? fill : mix(Palette.CARD, Palette.TEXT, 14);
    }

    private static int mix(int base, int tint, int percent) {
        return Color.rgb((Color.red(base) * (100 - percent) + Color.red(tint) * percent) / 100,
            (Color.green(base) * (100 - percent) + Color.green(tint) * percent) / 100,
            (Color.blue(base) * (100 - percent) + Color.blue(tint) * percent) / 100);
    }

    static StateListDrawable selector(Context context) {
        return rowSelector(context, false, false);
    }

    static Drawable buttonSelector(Context context, int verticalInset) {
        int side = dp(context, 1);
        int vertical = dp(context, verticalInset);
        return new InsetDrawable(selector(context), side, vertical, side, vertical);
    }

    static void styleRowBackground(View row, int stockResource) {
        boolean check = stockResource == R.drawable.sheet_row_on;
        boolean active = stockResource == R.drawable.menu_item_on;
        DynamicTheme.playerStyle(row, view -> view.setBackground(rowSelector(view.getContext(), check, active)));
    }

    private static StateListDrawable rowSelector(Context context, boolean check, boolean active) {
        StateListDrawable selector = new StateListDrawable();
        int focused = focusColor();
        selector.addState(new int[] {android.R.attr.state_pressed}, rowFill(context, focused, check));
        selector.addState(new int[] {android.R.attr.state_focused}, rowFill(context, focused, check));
        selector.addState(new int[] {android.R.attr.state_selected}, rowFill(context, focused, check));
        int resting = check || active ? focused : Color.TRANSPARENT;
        selector.addState(new int[0], rowFill(context, resting, check));
        return selector;
    }

    private static Drawable rowFill(Context context, int color, boolean check) {
        GradientDrawable fill = shape(context, color, CONTROL_RADIUS);
        if (!check) return fill;
        Drawable mark = context.getDrawable(R.drawable.ic_check).mutate();
        mark.setTint(Palette.TEXT);
        LayerDrawable layers = new LayerDrawable(new Drawable[] {fill, mark});
        layers.setLayerGravity(1, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        layers.setLayerSize(1, dp(context, 16), dp(context, 16));
        layers.setLayerInsetLeft(1, dp(context, 8));
        return layers;
    }

    static int sheetWidth(Context context, int original) {
        if (!compact(context) || original > 460) return original;
        return original * 4 / 5;
    }

    static int tvMenuHeight(int screenHeight) {
        return screenHeight * 58 / 100;
    }

    static void placeTvSheet(View sheet) {
        if (Look.phone()) return;
        FrameLayout.LayoutParams position = (FrameLayout.LayoutParams) sheet.getLayoutParams();
        position.gravity = Gravity.RIGHT | Gravity.BOTTOM;
        position.rightMargin = dp(sheet.getContext(), TV_EDGE_MARGIN);
        position.bottomMargin = position.rightMargin;
        sheet.setLayoutParams(position);
    }

    static int limitTvSheetWidth(View sheet, int width) {
        if (Look.phone()) return width;
        int screen = sheet.getRootView().getWidth();
        if (screen <= 0) screen = sheet.getResources().getDisplayMetrics().widthPixels;
        return Math.min(width, Math.max(1, screen - dp(sheet.getContext(), TV_EDGE_MARGIN * 2)));
    }

    static void setReviewsSheet(View view, View opener) {
        Sheet sheet = (Sheet) view;
        clearReviewsHighlight(view);
        sheet.reviewKey = opener;
        if (opener != null) opener.setActivated(true);
        boolean expanded = opener != null;
        if (sheet.expanded == expanded) return;
        sheet.expanded = expanded;
        sheet.requestLayout();
    }

    static void clearReviewsHighlight(View view) {
        Sheet sheet = (Sheet) view;
        if (sheet.reviewKey == null) return;
        sheet.reviewKey.setActivated(false);
        sheet.reviewKey = null;
    }

    static final class Sheet extends LinearLayout {
        private boolean expanded;
        private View reviewKey;

        Sheet(Context context) {
            super(context);
        }

        @Override protected void onMeasure(int width, int height) {
            if (!Look.phone() && !expanded) {
                View root = getRootView();
                int screen = root.getHeight();
                if (screen <= 0) screen = getResources().getDisplayMetrics().heightPixels;
                int cap = tvMenuHeight(screen);
                int mode = MeasureSpec.getMode(height);
                if (mode == MeasureSpec.UNSPECIFIED || MeasureSpec.getSize(height) > cap) {
                    height = MeasureSpec.makeMeasureSpec(cap, mode == MeasureSpec.EXACTLY
                        ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST);
                }
            }
            super.onMeasure(width, height);
        }
    }

    static int remoteWidth(View content, int original) {
        return compact(content.getContext()) ? original * 9 / 10 : original;
    }

    static int bottomPadding(View sheet, int original) {
        Context context = sheet.getContext();
        return compact(context) ? Math.min(original / 2, dp(context, 6)) : original;
    }

    static void styleRow(View row) {
        compactRow(row, Look.phone() ? 44 : 30, 30);
    }

    static void styleRemoteRow(View row) {
        compactRow(row, 44, 8);
    }

    private static void compactRow(View row, int height, int left) {
        Context context = row.getContext();
        if (!compact(context)) return;
        row.setMinimumHeight(dp(context, height));
        row.setPadding(dp(context, left), row.getPaddingTop() / 3,
            dp(context, 8), row.getPaddingBottom() / 3);
    }

    static void avoidCoveringControls(PlayerActivity player) {
        View sheet = player.airSubtitlePanel();
        View root = sheet.getRootView();
        root.getViewTreeObserver().addOnPreDrawListener(new SheetChrome(sheet, player.airMenuChrome()));
    }

    private static final class SheetChrome implements ViewTreeObserver.OnPreDrawListener {
        private final View sheet;
        private final View[] chrome;
        private final int[] sheetLocation = new int[2];
        private final int[] location = new int[2];
        private final Rect bounds = new Rect();
        private final Rect clip = new Rect();
        private final Rect[] applied;
        private boolean open;

        SheetChrome(View sheet, View[] chrome) {
            this.sheet = sheet;
            this.chrome = chrome;
            applied = new Rect[chrome.length];
        }

        @Override public boolean onPreDraw() {
            boolean visible = sheet.getVisibility() == View.VISIBLE && sheet.getAlpha() > 0f;
            if (!visible && !open) return true;
            open = visible;
            if (visible) sheet.getLocationInWindow(sheetLocation);
            for (int i = 0; i < chrome.length; i++) {
                View view = chrome[i];
                if (view == null) continue;
                Rect next = visible && getClip(view) ? clip : null;
                if (next == null ? applied[i] == null : next.equals(applied[i])) continue;
                view.setClipBounds(next);
                applied[i] = next == null ? null : new Rect(next);
            }
            return true;
        }

        private boolean getClip(View view) {
            view.getLocationInWindow(location);
            int width = view.getWidth();
            int height = view.getHeight();
            int left = sheetLocation[0] - location[0];
            int top = sheetLocation[1] - location[1];
            bounds.set(left, top, left + sheet.getWidth(), top + sheet.getHeight());
            if (!bounds.intersect(0, 0, width, height)) return false;
            clip.set(0, 0, width, height);
            if (bounds.left >= width / 4) {
                clip.right = bounds.left;
                if (view instanceof LinearLayout && ((LinearLayout) view).getOrientation() == LinearLayout.HORIZONTAL) {
                    LinearLayout row = (LinearLayout) view;
                    for (int i = 0; i < row.getChildCount(); i++) {
                        View child = row.getChildAt(i);
                        if (child instanceof ImageView && child.isShown()
                                && child.getLeft() < clip.right && child.getRight() > clip.right) {
                            clip.right = child.getLeft();
                            break;
                        }
                    }
                }
            } else {
                clip.bottom = bounds.top;
            }
            return true;
        }
    }

    static void addCastControls(PlayerActivity player, LinearLayout castBox) {
        boolean english = Lang.en();
        LinearLayout row = new LinearLayout(player);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(player, 8), dp(player, 8), dp(player, 8), 0);
        addMenuButton(row, "−10 " + (english ? "s" : "с"), english ? "Rewind 10 seconds" : "Назад на 10 секунд",
            v -> player.scrub(-SubtitleControls.VIDEO_SKIP_MS));
        addMenuButton(row, english ? "Play / pause" : "Пуск / пауза", null, v -> player.toggle());
        addMenuButton(row, "+10 " + (english ? "s" : "с"), english ? "Skip 10 seconds" : "Вперёд на 10 секунд",
            v -> player.scrub(SubtitleControls.VIDEO_SKIP_MS));
        castBox.addView(row);
    }

    static void addMenuButton(LinearLayout row, String label, String description, View.OnClickListener action) {
        Context context = row.getContext();
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(dp(context, 44));
        button.setPadding(dp(context, 10), 0, dp(context, 10), 0);
        if (description != null) button.setContentDescription(description);
        DynamicTheme.playerStyle(button, view -> {
            ((Button) view).setTextColor(Palette.TEXT);
            GradientDrawable surface = shape(view.getContext(), Palette.CARD, CONTROL_RADIUS);
            ColorStateList ripple = ColorStateList.valueOf(withAlpha(Palette.LIT, 85));
            view.setBackground(new RippleDrawable(ripple, surface, null));
        });
        button.setOnClickListener(action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        if (row.getChildCount() != 0) params.setMarginStart(dp(context, 4));
        row.addView(button, params);
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
