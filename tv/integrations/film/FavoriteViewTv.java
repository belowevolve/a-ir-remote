package mov.film;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

final class FavoriteViewTv extends BaseAdapter {
    private final MainActivity owner;
    private final FavoriteView favorites;
    private List<Film> films = Collections.emptyList();

    private FavoriteViewTv(MainActivity owner) {
        this.owner = owner;
        favorites = new FavoriteView(owner, reset -> reload());
    }

    static void attach(MainActivity owner, LinearLayout tabs, TextView chip) {
        chip.setText(Lang.t("Список с комментариями"));
        chip.setCompoundDrawables(null, null, null, null);
        chip.setOnClickListener(view -> new FavoriteViewTv(owner).open());
        tabs.addView(chip);
    }

    private void open() {
        reload();
        LinearLayout panel = new LinearLayout(owner);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), 0, dp(20), 0);

        Button order = new Button(owner);
        order.setText(Lang.t("Порядок"));
        order.setOnClickListener(view -> favorites.chooseMode(false));
        panel.addView(order, new LinearLayout.LayoutParams(-2, -2));

        ListView list = new ListView(owner);
        list.setAdapter(this);
        panel.addView(list, new LinearLayout.LayoutParams(-1,
                Math.round(owner.getResources().getConfiguration().screenHeightDp * 0.61f * density())));
        list.setOnItemClickListener((parent, view, index, id) -> favorites.editNote(getItem(index)));
        AlertDialog dialog = new AlertDialog.Builder(owner)
                .setTitle(Lang.t("Избранное"))
                .setView(panel)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        list.setOnItemLongClickListener((parent, view, index, id) -> {
            dialog.dismiss();
            owner.openFavoriteCard(getItem(index));
            return true;
        });
        dialog.show();
        dialog.getWindow().setLayout(Math.min(dp(780),
                Math.round(owner.getResources().getDisplayMetrics().widthPixels * 0.85f)), -2);
        list.requestFocus();
    }

    private void reload() {
        films = favorites.arrange(owner.favoriteFilms());
        notifyDataSetChanged();
    }

    @Override public int getCount() { return films.size(); }
    @Override public Film getItem(int position) { return films.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override public View getView(int position, View convertView, ViewGroup parent) {
        Film film = getItem(position);
        LinearLayout section = new LinearLayout(owner);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        favorites.renderHeader(section, position);

        LinearLayout row = new LinearLayout(owner);
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
        ImageView poster = new ImageView(owner);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ImageLoader.load(poster, Posters.best(film));
        row.addView(poster, new LinearLayout.LayoutParams(dp(72), dp(108)));

        LinearLayout detail = new LinearLayout(owner);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(dp(16), dp(2), 0, 0);
        TextView title = new TextView(owner);
        Type.key(title);
        String year = film.year();
        title.setText(year.isEmpty() ? film.title : film.title + " · " + year);
        detail.addView(title);
        String note = FavoriteViewNotes.store(owner).getString(film.link, "");
        TextView text = new TextView(owner);
        Type.note(text);
        text.setText(note.isEmpty() ? Lang.t("Добавить комментарий") : note);
        text.setMaxLines(4);
        text.setEllipsize(TextUtils.TruncateAt.END);
        detail.addView(text);
        row.addView(detail, new LinearLayout.LayoutParams(0, -2, 1f));
        section.addView(row);
        return section;
    }

    private float density() { return owner.getResources().getDisplayMetrics().density; }
    private int dp(int value) { return Math.round(value * density()); }
}
