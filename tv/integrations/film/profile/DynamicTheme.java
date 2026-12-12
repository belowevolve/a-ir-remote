package mov.film;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** Injected palette client. Drawing reads the cached palette. */
public final class DynamicTheme {
  private static final boolean WATCH_AIR_HOME = AIR_HOME_OBSERVER;
  private static final Uri THEME_URI = Uri.parse("content://belowevolve.tvhome.theme/palette");
  private static final String[] KEYS = {"accent", "accent_hot", "accent_soft", "back", "surface", "text", "muted"};
  private static volatile int[] palette = FALLBACK;
  private static final WeakHashMap<Activity, Integer> screens = new WeakHashMap<>();
  private static final WeakHashMap<ProgressBar, Boolean> progressBars = new WeakHashMap<>();
  private static final WeakHashMap<View, Consumer<View>> playerStyles = new WeakHashMap<>();
  private static final WeakHashMap<TextView, IntSupplier> playerTextColors = new WeakHashMap<>();
  private static final WeakHashMap<View, ResourceBackground> playerBackgrounds = new WeakHashMap<>();
  private static final WeakHashMap<ImageView, Integer> playerImages = new WeakHashMap<>();
  private static final WeakHashMap<ImageView, Boolean> playerShapeTints = new WeakHashMap<>();
  private static WeakReference<Activity> resumed = new WeakReference<>(null);
  private static boolean observing;

  public static void init(Activity activity) {
    SharedPreferences saved = activity.getSharedPreferences("airhome_theme", 0);
    int[] cached = palette.clone();
    for (int i = 0; i < KEYS.length; i++) cached[i] = saved.getInt(KEYS[i], cached[i]);
    palette = cached;
    refresh(activity);
    screens.put(activity, Arrays.hashCode(palette));
    if (WATCH_AIR_HOME && !observing) observe(activity.getApplication());
  }

  private static void observe(Application app) {
    try {
      app.getContentResolver().registerContentObserver(THEME_URI, false,
          new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange) {
              Activity active = resumed.get();
              if (active != null && !active.isFinishing()) resume(active);
            }
          });
    } catch (RuntimeException unavailable) {
      return;
    }
    observing = true;
    app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
      @Override public void onActivityResumed(Activity a) { resumed = new WeakReference<>(a); }
      @Override public void onActivityPaused(Activity a) { if (resumed.get() == a) resumed.clear(); }
      @Override public void onActivityCreated(Activity a, Bundle state) {}
      @Override public void onActivityStarted(Activity a) {}
      @Override public void onActivityStopped(Activity a) {}
      @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
      @Override public void onActivityDestroyed(Activity a) {}
    });
  }

  private static void refresh(Context context) {
    long started = android.os.SystemClock.elapsedRealtime();
    try {
      Bundle result = readPalette(context);
      if (result == null || result.getInt("v") != 1) return;
      int[] next = new int[KEYS.length];
      for (int i = 0; i < next.length; i++) {
        if (!result.containsKey(KEYS[i])) return;
        next[i] = result.getInt(KEYS[i]);
        if (i != 2 && (next[i] >>> 24) != 255) return;
      }
      SharedPreferences saved = context.getSharedPreferences("airhome_theme", 0);
      boolean changed = !Arrays.equals(next, palette);
      if (changed || !saved.contains("accent_hot")) {
        palette = next;
        SharedPreferences.Editor e = saved.edit();
        for (int i = 0; i < next.length; i++) e.putInt(KEYS[i], next[i]);
        e.apply();
      }
      if (changed && WATCH_AIR_HOME) {
        Palette.apply(false);
        for (ProgressBar progress : progressBars.keySet()) tintProgress(progress);
        playerBackgrounds.forEach((view, background) -> {
          if (background.applied.get() == view.getBackground()) {
            restylePlayerControl(view, background::apply);
          }
        });
        playerStyles.forEach(DynamicTheme::restylePlayerControl);
        playerTextColors.forEach((view, color) -> view.setTextColor(color.getAsInt()));
        playerImages.forEach((view, id) -> view.setImageDrawable(drawable(view.getContext(), id)));
        for (ImageView view : playerShapeTints.keySet()) view.setImageTintList(shapeColors());
      }
      android.util.Log.i("FilmTheme", "palette=" + Integer.toHexString(Arrays.hashCode(next))
          + " read_ms=" + (android.os.SystemClock.elapsedRealtime() - started));
    } catch (RuntimeException unavailable) {
      // Launcher absent, permission denied or provider unavailable: retain the local palette.
    }
  }

  private static Bundle readPalette(Context context) {
    PALETTE_SOURCE
  }

  public static void resume(Activity activity) {
    refresh(activity);
    // Never recreate a player, including on a return from PiP or a system dialog.
    if (isPlayer(activity)) return;
    Integer before = screens.get(activity);
    int now = Arrays.hashCode(palette);
    if (before != null && before != now && !activity.isFinishing()) {
      screens.put(activity, now);
      android.util.Log.i("FilmTheme", "refresh_screen=" + activity.getClass().getSimpleName());
      activity.recreate();
    }
  }

  private static boolean isPlayer(Context context) {
    return context.getClass().getName().equals("mov.film.PlayerActivity");
  }

  private static int blend(int surface, int accent) {
    int out = 0xff000000;
    for (int s = 0; s <= 16; s += 8) {
      out |= Math.round(((surface >>> s) & 255) * .88f + ((accent >>> s) & 255) * .12f) << s;
    }
    return out;
  }

  public static int color(int original) {
    int[] p = palette;
    int opaque = original | 0xff000000;
    int mapped;
    switch (opaque) {
      COLOR_CASES
      default: return original;
    }
    return (original & 0xff000000) | (mapped & 0xffffff);
  }

  public static android.content.res.ColorStateList shapeColors() {
    return new android.content.res.ColorStateList(
        new int[][]{{android.R.attr.state_focused}, {}},
        new int[]{android.graphics.Color.WHITE, color(0xffa855f7)});
  }

  public static void progress(ProgressBar view) {
    if (WATCH_AIR_HOME) progressBars.put(view, Boolean.TRUE);
    tintProgress(view);
  }

  private static void tintProgress(ProgressBar view) {
    int[] p = palette;
    android.content.res.ColorStateList accent = android.content.res.ColorStateList.valueOf(p[1]);
    android.content.res.ColorStateList track = android.content.res.ColorStateList.valueOf(p[2]);
    view.setIndeterminateTintList(accent);
    view.setProgressTintList(accent);
    view.setSecondaryProgressTintList(track);
    view.setProgressBackgroundTintList(track);
  }

  public static void background(View view, int id) {
    if (WATCH_AIR_HOME && isPlayer(view.getContext())) {
      Drawable generated = id == 0 ? null : DynamicDrawables.create(view.getResources(), id);
      if (generated != null) {
        playerBackgrounds.put(view, new ResourceBackground(id, generated));
        view.setBackground(generated);
        return;
      }
      playerBackgrounds.remove(view);
    }
    view.setBackground(id == 0 ? null : drawable(view.getContext(), id));
  }

  private static final class ResourceBackground {
    final int id;
    WeakReference<Drawable> applied;

    ResourceBackground(int id, Drawable applied) {
      this.id = id;
      this.applied = new WeakReference<>(applied);
    }

    void apply(View view) {
      Drawable next = drawable(view.getContext(), id);
      view.setBackground(next);
      applied = new WeakReference<>(next);
    }
  }

  public static void playerText(TextView view, IntSupplier color) {
    if (WATCH_AIR_HOME && isPlayer(view.getContext())) playerTextColors.put(view, color);
    view.setTextColor(color.getAsInt());
  }

  public static void playerShapeTint(ImageView view, ColorStateList tint) {
    if (WATCH_AIR_HOME) {
      if (tint == null) playerShapeTints.remove(view);
      else playerShapeTints.put(view, Boolean.TRUE);
    }
    view.setImageTintList(tint);
  }

  public static void redrawOnPalette(View view) {
    if (WATCH_AIR_HOME) playerStyles.put(view, View::invalidate);
  }

  PLAYER_COLOR_BINDINGS

  // Styles take the view as an argument so they can be stored without retaining it.
  public static void playerStyle(View view, Consumer<View> style) {
    if (WATCH_AIR_HOME) playerStyles.put(view, style);
    style.accept(view);
  }

  private static void restylePlayerControl(View view, Consumer<View> style) {
    boolean relative = view.isPaddingRelative();
    int start = relative ? view.getPaddingStart() : view.getPaddingLeft();
    int end = relative ? view.getPaddingEnd() : view.getPaddingRight();
    int top = view.getPaddingTop();
    int bottom = view.getPaddingBottom();
    style.accept(view);
    if (relative) view.setPaddingRelative(start, top, end, bottom);
    else view.setPadding(start, top, end, bottom);
  }

  public static void image(ImageView view, int id) {
    if (WATCH_AIR_HOME && isPlayer(view.getContext())) {
      Drawable themed = id == 0 ? null : DynamicDrawables.create(view.getResources(), id);
      if (themed != null) {
        playerImages.put(view, id);
        view.setImageDrawable(themed);
        return;
      }
      playerImages.remove(view);
    }
    view.setImageDrawable(id == 0 ? null : drawable(view.getContext(), id));
  }

  public static Drawable drawable(Context c, int id) {
    return drawable(c.getResources(), id, c.getTheme());
  }

  public static Drawable drawable(Resources r, int id) {
    return drawable(r, id, null);
  }

  public static Drawable drawable(Resources r, int id, Resources.Theme theme) {
    Drawable generated = DynamicDrawables.create(r, id);
    return generated == null ? r.getDrawable(id, theme) : generated;
  }
}
