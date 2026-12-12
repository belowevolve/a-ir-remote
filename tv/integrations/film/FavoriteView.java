package mov.film;

import android.app.AlertDialog;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class FavoriteView {
    private static final int FAVORITES_TAB = 4;
    private static final int BY_GENRE = 1;
    private static final int BY_DECADE = 2;
    private static final int NOTE_LIST = 1;
    private static final String[] SORT = {
        "Порядок избранного", "По названию", "Сначала новые", "По рейтингу"
    };
    private static final String[] GROUP = {
        "Без групп", "По основному жанру", "По десятилетиям"
    };
    private static final String[] LAYOUT = {
        "Плитки", "Список с комментариями"
    };
    private static final Executor METADATA = Executors.newSingleThreadExecutor();

    private final Activity owner;
    private final Consumer<Boolean> refresh;
    private TextView button;
    private final SharedPreferences options;
    private final SharedPreferences genres;
    private final SharedPreferences notes;
    private final Map<Integer, String> headers = new HashMap<>();
    private final Set<String> requested = new HashSet<>();
    private boolean loading;

    FavoriteView(PhoneActivity owner, TextView button) {
        this(owner, owner::refreshFavoriteView);
        this.button = button;
        button.setOnClickListener(view -> chooseMode(true));
        setTab(0, 0);
    }

    FavoriteView(Activity owner, Consumer<Boolean> refresh) {
        this.owner = owner;
        this.refresh = refresh;
        options = owner.getSharedPreferences("air_favorite_view", Context.MODE_PRIVATE);
        genres = owner.getSharedPreferences("air_favorite_genres", Context.MODE_PRIVATE);
        notes = FavoriteViewNotes.store(owner);
    }

    void setTab(int tab, int count) {
        button.setVisibility(tab == FAVORITES_TAB && count > 0 ? View.VISIBLE : View.GONE);
        button.setText(loading && option("group", GROUP) == BY_GENRE
                ? Lang.t("Жанры загружаются…") : Lang.t("Порядок"));
    }

    private int option(String key, String[] choices) {
        int value = options.getInt(key, 0);
        return value >= 0 && value < choices.length ? value : 0;
    }

    void chooseMode(boolean phone) {
        String sort = Lang.t("Сортировка") + " · " + Lang.t(SORT[option("sort", SORT)]);
        String group = Lang.t("Группировка") + " · " + Lang.t(GROUP[option("group", GROUP)]);
        new AlertDialog.Builder(owner)
                .setTitle(Lang.t("Порядок избранного"))
                .setItems(phone ? new String[] {sort, group,
                        Lang.t("Вид") + " · " + Lang.t(LAYOUT[option("layout", LAYOUT)])}
                        : new String[] {sort, group}, (dialog, which) -> {
                    if (which == 0) choose("Сортировка", "sort", SORT);
                    else if (which == 1) choose("Группировка", "group", GROUP);
                    else choose("Вид избранного", "layout", LAYOUT);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void choose(String title, String key, String[] choices) {
        String[] labels = new String[choices.length];
        for (int i = 0; i < choices.length; i++) labels[i] = Lang.t(choices[i]);
        new AlertDialog.Builder(owner)
                .setTitle(Lang.t(title))
                .setSingleChoiceItems(labels, option(key, choices), (dialog, which) -> {
                    options.edit().putInt(key, which).apply();
                    if ("group".equals(key) && which == BY_GENRE) requested.clear();
                    dialog.dismiss();
                    refresh.accept(true);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    List<Film> arrange(List<Film> films) {
        headers.clear();
        int sort = option("sort", SORT);
        int group = option("group", GROUP);
        if (sort == 0 && group == 0) return films;

        Locale locale = owner.getResources().getConfiguration().getLocales().get(0);
        Collator collator = Collator.getInstance(locale);
        collator.setStrength(Collator.SECONDARY);
        Comparator<Film> byTitle = Comparator.comparing(film -> film.title, collator);
        List<Film> ordered = new ArrayList<>(films);
        switch (sort) {
            case 1:
                ordered.sort(byTitle);
                break;
            case 2:
                ordered.sort(Comparator.comparingInt(FavoriteView::year).reversed().thenComparing(byTitle));
                break;
            case 3:
                ordered.sort(Comparator.comparingDouble(FavoriteView::rating).reversed().thenComparing(byTitle));
                break;
            default:
                break;
        }
        if (group == 0) return ordered;
        if (group == BY_GENRE) loadMissingGenres(films);

        Comparator<String> groupOrder = group == BY_DECADE
                ? Comparator.reverseOrder() : collator::compare;
        Map<String, List<Film>> groups = new TreeMap<>(groupOrder);
        List<Film> unknown = new ArrayList<>();
        for (Film film : ordered) {
            String name = group == BY_GENRE ? primaryGenre(genres.getString(film.link, ""), locale)
                    : decade(film);
            if (name.isEmpty()) unknown.add(film);
            else groups.computeIfAbsent(name, unused -> new ArrayList<>()).add(film);
        }

        ordered.clear();
        for (Map.Entry<String, List<Film>> section : groups.entrySet()) {
            addGroup(ordered, section.getKey(), section.getValue());
        }
        if (!unknown.isEmpty()) {
            addGroup(ordered, Lang.t(group == BY_GENRE ? "Жанр неизвестен" : "Год неизвестен"), unknown);
        }
        return ordered;
    }

    private void addGroup(List<Film> ordered, String title, List<Film> group) {
        headers.put(ordered.size(), title);
        ordered.addAll(group);
    }

    void renderHeader(LinearLayout grid, int position) {
        String title = headers.get(position);
        if (title == null) return;
        TextView label = new TextView(owner);
        Type.key(label);
        label.setText(title);
        label.setGravity(Gravity.CENTER_VERTICAL);
        if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true);
        float density = owner.getResources().getDisplayMetrics().density;
        label.setMinHeight(Math.round(38 * density));
        label.setPadding(0, Math.round(8 * density), 0, Math.round(6 * density));
        grid.addView(label);
    }

    static String[] backupSettings(String[] upstream) {
        return FavoriteViewNotes.backupSettings(upstream);
    }

    void addTileNote(LinearLayout tile, Film film) {
        String note = notes.getString(film.link, "");
        if (note.isEmpty()) return;
        TextView preview = notePreview(film, note, 2);
        preview.setPadding(0, dp(5), 0, dp(5));
        tile.addView(preview, new LinearLayout.LayoutParams(-1, -2));
    }

    boolean renderRow(LinearLayout grid, Film film) {
        if (option("layout", LAYOUT) != NOTE_LIST) return false;
        LinearLayout row = new LinearLayout(owner);
        row.setGravity(Gravity.TOP);
        String note = notes.getString(film.link, "");
        TextView preview = notePreview(film, note, 8);
        preview.setPadding(dp(14), dp(4), 0, dp(6));
        row.addView(((PhoneActivity) owner).favoriteNoteTile(film, dp(108)));
        row.addView(preview, new LinearLayout.LayoutParams(0, -2, 1f));
        grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return true;
    }

    private TextView notePreview(Film film, String note, int lines) {
        TextView preview = new TextView(owner);
        if (note.isEmpty()) Type.noteKey(preview);
        else Type.note(preview);
        preview.setText(note.isEmpty() ? Lang.t("Добавить комментарий") : note);
        preview.setMaxLines(lines);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        preview.setOnClickListener(view -> editNote(film));
        return preview;
    }

    void editNote(Film film) {
        EditText field = new EditText(owner);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setMinLines(4);
        field.setMaxLines(8);
        field.setHint(Lang.t("Комментарий"));
        field.setText(notes.getString(film.link, ""));
        field.setSelection(field.length());
        LinearLayout container = new LinearLayout(owner);
        container.setPadding(dp(20), 0, dp(20), 0);
        container.addView(field, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog editor = new AlertDialog.Builder(owner)
                .setTitle(film.title)
                .setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(Lang.t("Сохранить"), (dialog, which) -> {
                    String text = field.getText().toString().trim();
                    FavoriteViewNotes.save(owner, film.link, text);
                    refresh.accept(false);
                })
                .create();
        editor.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        field.requestFocus();
        editor.show();
    }

    private int dp(int size) {
        return Math.round(size * owner.getResources().getDisplayMetrics().density);
    }

    private static int year(Film film) {
        try {
            return Integer.parseInt(film.year());
        } catch (NumberFormatException missing) {
            return 0;
        }
    }

    private static String decade(Film film) {
        int year = year(film);
        return year == 0 ? "" : (year / 10 * 10) + "–" + (year / 10 * 10 + 9);
    }

    private static double rating(Film film) {
        try {
            double value = Double.parseDouble(film.rating.trim().replace(',', '.'));
            return Double.isFinite(value) && value > 0 ? value : -1;
        } catch (NumberFormatException missing) {
            return -1;
        }
    }

    private static String primaryGenre(String value, Locale locale) {
        String name = value.split("[,;/·]", 2)[0].trim();
        if (name.isEmpty()) return "";
        return name.substring(0, 1).toUpperCase(locale) + name.substring(1);
    }

    private void loadMissingGenres(List<Film> films) {
        if (loading) return;
        List<Film> missing = new ArrayList<>();
        for (Film film : films) {
            if (!film.link.isEmpty() && !genres.contains(film.link) && requested.add(film.link)) {
                missing.add(film);
            }
        }
        if (missing.isEmpty()) return;

        loading = true;
        WeakReference<FavoriteView> reference = new WeakReference<>(this);
        SharedPreferences cache = genres;
        METADATA.execute(() -> {
            SharedPreferences.Editor edits = cache.edit();
            for (Film film : missing) {
                try {
                    Source source = Sources.byId(film.source);
                    Details details = source == null ? null : source.details(film.link);
                    if (details != null && details.genres != null && !details.genres.trim().isEmpty()) {
                        edits.putString(film.link, details.genres);
                    }
                } catch (RuntimeException unavailable) {
                    android.util.Log.d("FilmFavoriteView", "Genre metadata unavailable", unavailable);
                }
            }
            edits.apply();
            FavoriteView current = reference.get();
            if (current != null) {
                current.owner.runOnUiThread(() -> {
                    current.loading = false;
                    if (!current.owner.isDestroyed() && current.option("group", GROUP) == BY_GENRE) {
                        current.refresh.accept(false);
                    }
                });
            }
        });
    }
}
