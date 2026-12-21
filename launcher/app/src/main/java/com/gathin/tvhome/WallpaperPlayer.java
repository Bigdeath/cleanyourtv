package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Displays and rotates a theme's local wallpaper images while Home is visible. */
final class WallpaperPlayer {
    private final FrameLayout root;
    private final ImageView image;
    private final ImageView fadeImage;
    private final String liveUrl;
    private final long liveInterval;
    private final int fadeDurationMs;
    private final boolean fadeLocal;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable liveTick = this::updateLive;
    private final boolean fastLocal;
    private final Runnable localTick = new Runnable() {
        @Override public void run() {
            if (!active || closed) return;
            update();
            main.postDelayed(this, 1000L);
        }
    };
    private Bitmap pendingFade;
    private long nextLiveAt;
    private final int backgroundColor;
    private final List<File> files;
    private final long interval;
    private final String order;
    private final SharedPreferences preferences;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private final int width;
    /** config wallpaper_true_color: ARGB_8888 instead of RGB_565. */
    private final Bitmap.Config bitmapConfig;
    private final int height;
    /** wallpaper_dim as an ARGB black, painted into each picture once instead of a full-screen shade view. */
    private final int dimColor;
    /** The picture on screen, released once the next one has been drawn. */
    private Bitmap current;
    private static java.lang.ref.WeakReference<Bitmap> preview = new java.lang.ref.WeakReference<>(null);

    static Bitmap previewBitmap() {
        Bitmap bitmap = preview.get();
        return bitmap != null && !bitmap.isRecycled() ? bitmap : null;
    }
    private boolean active;
    private boolean closed;
    private boolean loading;
    private String displayed = "";
    /** wallpaper_captions: the shown picture's name from wallpapers/captions.txt; null when off or there are none. */
    private final TextView caption;
    private final Map<String, String> names;
    /** The grid is scrolled away from the dock, so the caption is faded out (scrolledAway). */
    private boolean captionAway;
    /** wallpaper_moods: the collection's groups by time of day; empty rotates through all of it. */
    private final Map<String, Set<String>> moods;
    /** config.xml latitude and longitude for the sun's times, and today's {sunrise, sunset} once worked out. */
    private final String latitude, longitude;
    private LocalDate sunDay;
    private int[] sun;

    WallpaperPlayer(Context context, FrameLayout root, Config config) {
        this.root = root;
        backgroundColor = config.backgroundColor;
        files = new ArrayList<>(config.wallpapers);
        SharedPreferences settings = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        int seconds = settings.getInt("live_wallpaper_interval_seconds", -1);
        fastLocal = seconds >= 10 && seconds <= 1800;
        interval = fastLocal ? seconds * 1000L : config.wallpaperRotationMinutes * 60_000L;
        liveUrl = config.liveWallpaperUrl;
        liveInterval = liveIntervalSeconds(settings, config.wallpaperRotationMinutes) * 1000L;
        fadeDurationMs = fadeMillis(settings);
        // Keep upstream's immediate local rotations unless the user explicitly sets a fade.
        fadeLocal = settings.contains("wallpaper_fade_seconds");
        bitmapConfig = config.wallpaperTrueColor ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        // The dim is painted into the picture (decode), so no full-screen shade layer is drawn on every frame.
        dimColor = config.wallpaperDim > 0 ? (config.wallpaperDim * 255 / 100) << 24 : 0;
        order = config.wallpaperOrder;
        preferences = context.getSharedPreferences("wallpaper_rotation", Context.MODE_PRIVATE);
        moods = config.wallpaperMoods;
        latitude = moods.isEmpty() ? "" : context.getString(R.string.latitude);
        longitude = moods.isEmpty() ? "" : context.getString(R.string.longitude);
        // Playback state belongs to one collection. Changing the collection starts from its first
        // picture instead of resuming a filename that belonged to the previous one.
        String collection = collectionKey(files);
        if (!collection.equals(preferences.getString("collection", ""))) {
            preferences.edit().putString("collection", collection)
                    .remove("image").remove("changed").apply();
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        names = config.wallpaperCaptions && config.wallpaperEnabled && !files.isEmpty()
                ? WallpaperCaptions.read(files.get(0).getParentFile()) : Collections.emptyMap();
        caption = names.isEmpty() ? null : makeCaption(context, root);
        fadeImage = new ImageView(context);
        fadeImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        fadeImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        fadeImage.setVisibility(View.GONE);
        if (config.wallpaperEnabled && (!files.isEmpty() || !liveUrl.isEmpty())) {
            root.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (!liveUrl.isEmpty() || fadeLocal) {
                root.addView(fadeImage, 1, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            // Local theme picture is a fallback until the first URL image arrives.
            if (!files.isEmpty()) showFirst();
        }
    }

    /**
     * The picture Home opens with is decoded right here, on the main thread, as the single wallpaper always was:
     * Home's first frame already has it instead of drawing the plain colour and the picture popping in later.
     * Only the later changes of a rotation decode in the background.
     */
    private void showFirst() {
        String previous = preferences.getString("image", "");
        List<File> playable = playable();
        File first = WallpaperRotation.find(playable, previous);
        if (first == null) first = WallpaperRotation.pick(playable, previous, order, random);
        while (first != null) {
            Bitmap bitmap = decode(first);
            if (bitmap != null) {
                show(bitmap);
                // The picture covers the whole screen: the root's plain colour under it is overdraw.
                root.setBackground(null);
                displayed = first.getName();
                showCaption(false);
                if (!displayed.equals(previous)) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
                return;
            }
            files.remove(first);   // unreadable or over 4K: try another, or keep the plain colour
            playable = playable();
            first = WallpaperRotation.pick(playable, previous, order, random);
        }
    }

    void start() {
        active = true;
        if (liveUrl.isEmpty()) {
            update();
            main.removeCallbacks(localTick);
            if (fastLocal && files.size() > 1) main.postDelayed(localTick, 1000L);
        } else scheduleLive();
    }

    void stop() {
        active = false;
        main.removeCallbacks(liveTick);
        main.removeCallbacks(localTick);
        // Complete an already decoded transition before hiding Home, so it cannot hang.
        if (pendingFade != null) finishFade();
    }

    /** Drops the wallpaper texture when Home is hidden and Android asks the process to free memory. */
    void releaseForMemoryPressure() {
        cancelFade();
        nextLiveAt = 0;
        if (current == null) return;
        image.setImageDrawable(null);
        // The renderer may still have a queued frame that references this hardware bitmap. Drop our references and
        // let Android reclaim its native buffer after rendering releases it instead of recycling it mid-frame.
        current = null;
        displayed = "";
        root.setBackgroundColor(backgroundColor);
    }

    /** The pictures the rotation picks from now: wallpaper_moods' group for the time of day, or the whole collection. */
    private List<File> playable() {
        if (moods.isEmpty()) return files;
        LocalDateTime now = LocalDateTime.now();
        if (!now.toLocalDate().equals(sunDay)) {
            sunDay = now.toLocalDate();
            sun = WallpaperMood.sun(sunDay, latitude, longitude, ZoneId.systemDefault());
        }
        return WallpaperMood.select(files, moods, WallpaperMood.timeOfDay(now.getHour() * 60 + now.getMinute(), sun[0], sun[1]));
    }

    void close() {
        active = false;
        closed = true;
        main.removeCallbacks(liveTick);
        main.removeCallbacks(localTick);
        cancelFade();
        decoder.shutdownNow();
    }

    void update() {
        if (!active || closed || loading || pendingFade != null || files.isEmpty()
                || !liveUrl.isEmpty()) return;
        String previous = preferences.getString("image", "");
        // A picture outside the time of day's group (the group changed) is replaced at once, not after the interval.
        List<File> playable = playable();
        File selected = WallpaperRotation.find(playable, previous);
        long changed = preferences.getLong("changed", 0);
        if (selected == null || WallpaperRotation.due(changed, System.currentTimeMillis(), interval)) {
            selected = WallpaperRotation.pick(playable, previous, order, random);
        }
        if (selected == null || selected.getName().equals(displayed)) return;
        File next = selected;
        loading = true;
        decoder.execute(() -> {
            Bitmap bitmap = decode(next);
            root.post(() -> {
                loading = false;
                if (closed || !active) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    files.remove(next);
                    Log.w("TvHome.Wallpaper", "Skipping unreadable image: " + next.getName());
                    update();
                    return;
                }
                if (fadeLocal) crossfade(bitmap);
                else show(bitmap);
                displayed = next.getName();
                showCaption(true);
                if (!displayed.equals(previous) || changed == 0) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
            });
        });
    }

    /**
     * Small light text under the top-right buttons, above everything else and never focusable. It sits a gap
     * below the buttons' row rather than flush against it; the offset is fixed, so a taller top bar (font scale,
     * an extra date line) eats into that gap — and it has to stay clear of the clock block and of the tiles.
     */
    private static TextView makeCaption(Context context, FrameLayout root) {
        float dp = context.getResources().getDisplayMetrics().density;
        TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        text.setTextColor(0xD9FFFFFF);
        text.setShadowLayer(6 * dp, 0, dp, 0xCC000000);
        // Room for the shadow (6 dp of blur, 1 dp down) inside the view: Home's root, and the layer a fade draws
        // through, cut everything at the view's edges, which left a hard-edged dark box around the text. The
        // margins below take the padding back, so the text stays where it was.
        int pad = Math.round(8 * dp);
        text.setPadding(pad, pad, pad, pad);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Math.round(520 * dp) + 2 * pad);
        text.setFocusable(false);
        text.setAlpha(0f);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = Math.round(137 * dp) - pad;
        params.setMarginEnd(Math.round(62 * dp) - pad);
        // In a holder of its own, so scrolling can fade it (scrolledAway) without fighting the picture-change fade.
        FrameLayout holder = new FrameLayout(context);
        holder.addView(text, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(holder, params);
        return text;
    }

    /**
     * Home scrolled away from the dock (true) or back to it (false). The caption sits on the screen, not in the
     * grid, so rows scrolled up under it would put the text over the tiles: it fades out while the grid is scrolled.
     */
    void scrolledAway(boolean away) {
        if (caption == null || away == captionAway) return;
        captionAway = away;
        View holder = (View) caption.getParent();
        holder.animate().cancel();
        holder.animate().alpha(away ? 0f : 1f).setDuration(away ? 150 : 300).start();
    }

    /** The displayed picture's name, faded across a change; a picture without a name hides the caption. */
    private void showCaption(boolean fade) {
        if (caption == null) return;
        String name = names.get(displayed);
        caption.animate().cancel();
        if (name == null) {
            caption.setAlpha(0f);
            return;
        }
        caption.setContentDescription(name);
        if (!fade || caption.getAlpha() == 0f) {
            caption.setText(name);
            caption.setAlpha(1f);
            return;
        }
        caption.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            caption.setText(name);
            caption.animate().alpha(1f).setDuration(350).start();
        }).start();
    }

    static int liveIntervalSeconds(SharedPreferences settings, int themeMinutes) {
        int seconds = settings.getInt("live_wallpaper_interval_seconds", -1);
        if (seconds >= 10 && seconds <= 1800) return seconds;
        int minutes = settings.getInt("live_wallpaper_interval", themeMinutes);
        return (int) Math.max(10L, Math.min(1800L, minutes * 60L));
    }

    static int fadeMillis(SharedPreferences settings) {
        int seconds = settings.getInt("wallpaper_fade_seconds", 2);
        return seconds == 0 ? 500 : Math.max(1, Math.min(10, seconds)) * 1000;
    }

    private void scheduleLive() {
        main.removeCallbacks(liveTick);
        if (active && !closed && !loading && pendingFade == null) {
            main.postDelayed(liveTick, Math.max(0L, nextLiveAt - SystemClock.elapsedRealtime()));
        }
    }

    private void updateLive() {
        if (!active || closed || loading || pendingFade != null) return;
        loading = true;
        decoder.execute(() -> {
            Bitmap bitmap = fetchLive();
            main.post(() -> {
                loading = false;
                if (closed || !active) {
                    if (bitmap != null) bitmap.recycle();
                    else nextLiveAt = SystemClock.elapsedRealtime() + liveInterval;
                    return;
                }
                if (bitmap == null) {
                    nextLiveAt = SystemClock.elapsedRealtime() + liveInterval;
                    scheduleLive();
                    return;
                }
                displayed = "";
                showCaption(false);
                crossfade(bitmap);
            });
        });
    }

    /** Fetch directly into RAM. Decode off the UI thread, retain no disk cache. */
    private Bitmap fetchLive() {
        HttpURLConnection conn = null;
        Bitmap decoded = null;
        try {
            URL url = new URL(liveUrl);
            if (!"http".equals(url.getProtocol()) && !"https".equals(url.getProtocol()))
                throw new IOException("Unsupported wallpaper scheme");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(8000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "image/jpeg,image/png,image/webp");
            if (conn.getResponseCode() != 200) throw new IOException("HTTP " + conn.getResponseCode());
            final int limit = 8 * 1024 * 1024;
            if (conn.getContentLength() > limit) throw new IOException("Image too large");
            byte[] data;
            long deadline = SystemClock.elapsedRealtime() + 20000L;
            try (InputStream stream = conn.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                for (int n; (n = stream.read(buf)) != -1; ) {
                    if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() > deadline
                            || bytes.size() + n > limit) throw new IOException("Image download limit");
                    bytes.write(buf, 0, n);
                }
                data = bytes.toByteArray();
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            int w = options.outWidth, h = options.outHeight;
            if (w <= h || h <= 0) throw new IOException("Not a landscape photo");
            int sample = WallpaperSize.sampleSize(w, h, width, height);
            if (!WallpaperSize.accepted(w / sample, h / sample)) throw new IOException("Image dimensions unsupported");
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(w / sample, h / sample, width, height);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = bitmapConfig;
            options.inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
            options.inMutable = dimColor != 0;
            decoded = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (decoded == null) return null;
            if (dimColor != 0) new Canvas(decoded).drawColor(dimColor);
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu != null) {
                decoded.recycle();
                decoded = gpu;
            }
            Bitmap result = decoded;
            decoded = null;
            return result;
        } catch (Exception | OutOfMemoryError ex) {
            // Do not log the URL (it may contain a private kiosk token).
            Log.w("TvHome.Wallpaper", "Live wallpaper fetch failed: " + ex.getClass().getSimpleName());
            return null;
        } finally {
            if (decoded != null) decoded.recycle();
            if (conn != null) conn.disconnect();
        }
    }

    private void crossfade(Bitmap bitmap) {
        if (current == null || fadeImage.getParent() == null) {
            show(bitmap);
            liveShown();
            return;
        }
        pendingFade = bitmap;
        fadeImage.setImageBitmap(bitmap);
        fadeImage.setAlpha(0f);
        fadeImage.setVisibility(View.VISIBLE);
        fadeImage.animate().alpha(1f).setDuration(fadeDurationMs).withEndAction(this::finishFade).start();
    }

    private void cancelFade() {
        fadeImage.animate().withEndAction(null).cancel();
        fadeImage.setVisibility(View.GONE);
        fadeImage.setImageDrawable(null);
        pendingFade = null;
    }

    private void finishFade() {
        Bitmap bitmap = pendingFade;
        if (bitmap == null) return;
        // Clear our reference before canceling the animator to prevent reentrant completion.
        pendingFade = null;
        show(bitmap);
        cancelFade();
        liveShown();
    }

    private void liveShown() {
        if (!liveUrl.isEmpty()) {
            // The interval begins only once the new picture is fully visible.
            nextLiveAt = SystemClock.elapsedRealtime() + liveInterval;
            scheduleLive();
        }
    }

    /** Names plus sizes: enough to notice a different collection without hashing every image. */
    private static String collectionKey(List<File> images) {
        StringBuilder key = new StringBuilder();
        for (File file : images) key.append(file.getName()).append(':').append(file.length()).append(';');
        return key.toString();
    }

    /** Puts a picture on screen and releases the previous one after a frame has drawn the new one. */
    private void show(Bitmap bitmap) {
        Bitmap old = current;
        current = bitmap;
        preview = new java.lang.ref.WeakReference<>(bitmap);
        // The wallpaper covers the whole root; avoid drawing the fallback colour under it.
        root.setBackground(null);
        image.setImageBitmap(bitmap);
        if (old != null && old != bitmap) image.postDelayed(old::recycle, 500);
    }

    private Bitmap decode(File file) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            int width = options.outWidth, height = options.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = WallpaperSize.sampleSize(width, height, this.width, this.height);
            if (!WallpaperSize.accepted(width / sample, height / sample)) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(width / sample, height / sample, this.width, this.height);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = bitmapConfig;
            // Into sRGB once, here. A photo with an Adobe RGB or Display P3 profile otherwise keeps that colour space
            // and the GPU converts the full-screen picture on every frame: ~90% late frames on a MiTV-MOOQ1 (Mali,
            // Android 10) against 0% for the same picture without the profile.
            options.inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
            options.inMutable = dimColor != 0;
            Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
            if (decoded == null) return null;
            if (dimColor != 0) new Canvas(decoded).drawColor(dimColor);
            // One copy in GPU memory instead of a software bitmap plus its texture; the decode stays off the UI
            // thread for rotations, and Home's return no longer uploads 4-8 MB to the GPU.
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu == null) return decoded;
            decoded.recycle();
            return gpu;
        } catch (Exception | OutOfMemoryError failure) {
            return null;
        }
    }
}
