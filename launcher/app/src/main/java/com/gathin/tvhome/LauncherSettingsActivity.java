package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.net.Uri;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Remote-friendly settings owned by the launcher; system settings stay one row away. */
public final class LauncherSettingsActivity extends Activity {
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    static final String EXTRA_REORDER = "com.gathin.tvhome.extra.REORDER_FROM_SETTINGS";
    private SharedPreferences choices;
    private final TextView[] columnChoices = new TextView[4];
    private final TextView[] rowChoices = new TextView[4];
    private TextView dockLayoutChoice;
    private static final String[] CLOCK_FORMATS = {"system", "12", "24"};
    private final TextView[] clockChoices = new TextView[CLOCK_FORMATS.length];
    private TextView wallpaperChoice;
    private TextView liveUrlChoice, liveIntervalChoice, liveFadeChoice;
    private TextView animationsChoice;
    private TextView advancedChoice;
    private TextView followThemeChoice;
    private TextView openOnStartChoice;
    private int columns;
    private int rowsBelowDock;
    private int dockOpacity;
    private int dockPosition;
    private String clockFormat;
    private boolean animations;
    private boolean advancedEffects;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_launcher_settings);
        choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        Config config = Config.load(this);
        View reorderChoice = findViewById(R.id.reorderChoice);
        reorderChoice.setVisibility(config.launcherSettingsButton ? View.VISIBLE : View.GONE);
        reorderChoice.setOnClickListener(v -> {
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_REORDER, true));
            finish();
        });
        columns = config.columns;
        rowsBelowDock = config.rowsBelowDock;
        dockOpacity = config.dockOpacity;
        dockPosition = config.dockPosition;
        clockFormat = config.clockFormat;
        animations = config.animations;
        advancedEffects = config.animations && config.advancedEffects;

        int[] ids = {R.id.columns4, R.id.columns5, R.id.columns6, R.id.columns7};
        for (int i = 0; i < ids.length; i++) {
            final int value = i + 4;
            columnChoices[i] = findViewById(ids[i]);
            columnChoices[i].setOnClickListener(v -> {
                if (columns == value) return;
                columns = value;
                choices.edit().putInt("columns", value).apply();
                changed();
                refresh();
            });
        }
        int[] rowIds = {R.id.rows0, R.id.rows1, R.id.rows2, R.id.rows3};
        for (int i = 0; i < rowIds.length; i++) {
            final int value = i;
            rowChoices[i] = findViewById(rowIds[i]);
            rowChoices[i].setOnClickListener(v -> {
                if (rowsBelowDock == value) return;
                rowsBelowDock = value;
                choices.edit().putInt(Config.ROWS_BELOW_DOCK_KEY, value).apply();
                changed();
                refresh();
            });
        }
        dockLayoutChoice = findViewById(R.id.dockLayoutChoice);
        dockLayoutChoice.setOnClickListener(v -> showDockLayout());
        int[] clockIds = {R.id.clockSystem, R.id.clock12, R.id.clock24};
        for (int i = 0; i < clockIds.length; i++) {
            final String value = CLOCK_FORMATS[i];
            clockChoices[i] = findViewById(clockIds[i]);
            clockChoices[i].setOnClickListener(v -> {
                if (value.equals(clockFormat)) return;
                clockFormat = value;
                choices.edit().putString(Config.CLOCK_FORMAT_KEY, value).apply();
                changed();
                refresh();
            });
        }
        // Mirror text alignment without globally opting the launcher into RTL. Numeric rows
        // still need explicit ordering in Android's no-supportsRtl compatibility mode.
        if (getResources().getBoolean(R.bool.rtl_menu_bar))
            findViewById(android.R.id.content).setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        if (getResources().getBoolean(R.bool.rtl_app_grid)) {
            reverseRow(columnChoices);
            reverseRow(rowChoices);
            reverseRow(clockChoices);
        }
        addLiveWallpaperSettings();
        addRemoteButtonSettings();
        wallpaperChoice = findViewById(R.id.wallpaperChoice);
        wallpaperChoice.setOnClickListener(v -> showWallpaperPicker());
        animationsChoice = findViewById(R.id.animationsChoice);
        animationsChoice.setOnClickListener(v -> {
            animations = !animations;
            if (!animations) advancedEffects = false;
            choices.edit().putBoolean("animations", animations)
                    .putBoolean("advanced_effects", advancedEffects).apply();
            changed();
            refresh();
        });
        advancedChoice = findViewById(R.id.advancedChoice);
        advancedChoice.setOnClickListener(v -> {
            if (advancedEffects) {
                setAdvanced(false);
            } else {
                new AlertDialog.Builder(this)
                        .setTitle(R.string.advanced_effects)
                        .setMessage(R.string.advanced_effects_warning)
                        .setPositiveButton(R.string.enable, (dialog, which) -> setAdvanced(true))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        });
        openOnStartChoice = findViewById(R.id.openOnStartChoice);
        if (config.openOnStartChoice) {
            openOnStartChoice.setVisibility(View.VISIBLE);
            openOnStartChoice.setOnClickListener(v -> showOpenOnStartPicker());
        }
        followThemeChoice = findViewById(R.id.followThemeChoice);
        followThemeChoice.setOnClickListener(v -> {
            if (!hasOnTvChoices()) return;
            choices.edit().remove("columns").remove(Config.ROWS_BELOW_DOCK_KEY).remove("animations")
                    .remove("advanced_effects").remove(Config.WALLPAPER_CHOICE_KEY)
                    .remove(Config.DOCK_OPACITY_KEY).remove(Config.DOCK_POSITION_KEY).remove(Config.CLOCK_FORMAT_KEY).remove(OpenOnStart.KEY)
                    .remove("live_wallpaper_url").remove("live_wallpaper_interval")
                    .remove("live_wallpaper_interval_seconds").remove("live_wallpaper_disabled")
                    .remove("wallpaper_fade_seconds").commit();
            Config current = Config.load(this);
            columns = current.columns;
            rowsBelowDock = current.rowsBelowDock;
            dockOpacity = current.dockOpacity;
            dockPosition = current.dockPosition;
            clockFormat = current.clockFormat;
            animations = current.animations;
            advancedEffects = current.animations && current.advancedEffects;
            changed();
            refresh();
        });
        findViewById(R.id.defaultHomeChoice).setOnClickListener(v ->
                open(new Intent(this, HomeSettingsActivity.class)));
        findViewById(R.id.tvSettingsChoice).setOnClickListener(v ->
                open(SystemSettings.intent(this, Settings.ACTION_SETTINGS)));
        refresh();
        if (config.launcherSettingsButton) reorderChoice.requestFocus();
        else columnChoices[Math.max(0, Math.min(columns - 4, 3))].requestFocus();
    }

    private void showDockLayout() {
        Config config = Config.load(this);
        DockPreview preview = new DockPreview(this, config, dockPosition < 0 ? 100 : dockPosition, dockOpacity);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(android.view.Gravity.CENTER_VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(8));
        content.addView(preview, new LinearLayout.LayoutParams(0, dp(170), 1.15f));
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(20), 0, 0, 0);
        content.addView(controls, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView positionLabel = new TextView(this);
        TextView opacityLabel = new TextView(this);
        android.widget.SeekBar position = new android.widget.SeekBar(this);
        android.widget.SeekBar opacity = new android.widget.SeekBar(this);
        position.setMax(100);
        opacity.setMax(100);
        position.setKeyProgressIncrement(1);
        opacity.setKeyProgressIncrement(1);
        position.setFocusable(true);
        opacity.setFocusable(true);
        position.setProgress(dockPosition < 0 ? 100 : dockPosition);
        opacity.setProgress(dockOpacity);
        for (View v : new View[]{positionLabel, position, opacityLabel, opacity}) {
            controls.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        Runnable update = () -> {
            positionLabel.setText("Position: " + position.getProgress() + " %");
            opacityLabel.setText("Deckkraft: " + opacity.getProgress() + " %");
            position.setContentDescription(positionLabel.getText());
            opacity.setContentDescription(opacityLabel.getText());
            preview.update(position.getProgress(), opacity.getProgress());
        };
        android.widget.SeekBar.OnSeekBarChangeListener listener = new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int value, boolean fromUser) { update.run(); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        };
        position.setOnSeekBarChangeListener(listener);
        opacity.setOnSeekBarChangeListener(listener);
        update.run();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("App-Leiste · Live-Vorschau")
                .setView(content)
                .setPositiveButton("Speichern", (d, w) -> {
                    dockPosition = position.getProgress();
                    dockOpacity = opacity.getProgress();
                    choices.edit().putInt(Config.DOCK_POSITION_KEY, dockPosition)
                            .putInt(Config.DOCK_OPACITY_KEY, dockOpacity).apply();
                    changed();
                    refresh();
                })
                .setNeutralButton("Zurücksetzen", (d, w) -> {
                    choices.edit().remove(Config.DOCK_POSITION_KEY).remove(Config.DOCK_OPACITY_KEY).apply();
                    Config current = Config.load(this);
                    dockPosition = current.dockPosition;
                    dockOpacity = current.dockOpacity;
                    changed();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null).create();
        dialog.show();
        int width = Math.min(getResources().getDisplayMetrics().widthPixels - dp(36), dp(800));
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        position.requestFocus();
    }

    private void addLiveWallpaperSettings() {
        View anchor = findViewById(R.id.wallpaperChoice);
        LinearLayout host = (LinearLayout) anchor.getParent();
        int insert = host.indexOfChild(anchor);

        // Reuse the launcher settings selector, including its DPAD focus highlight.
        liveUrlChoice = settingsRow();
        liveUrlChoice.setOnClickListener(v -> editLiveUrl());
        host.addView(liveUrlChoice, insert++);

        liveIntervalChoice = settingsRow();
        liveIntervalChoice.setOnClickListener(v -> selectLiveInterval());
        host.addView(liveIntervalChoice, insert++);

        liveFadeChoice = settingsRow();
        liveFadeChoice.setOnClickListener(v -> selectFadeDuration());
        host.addView(liveFadeChoice, insert++);

        TextView backgroundMode = settingsRow();
        backgroundMode.setText("Hintergrund anzeigen / ausschalten");
        backgroundMode.setOnClickListener(v -> selectBackgroundMode());
        host.addView(backgroundMode, insert);
    }

    private void addRemoteButtonSettings() {
        View anchor = findViewById(R.id.tvSettingsChoice);
        LinearLayout host = (LinearLayout) anchor.getParent();
        int insert = host.indexOfChild(anchor);
        TextView heading = new TextView(this);
        heading.setText("Fernbedienungstasten");
        heading.setTextColor(0xffffffff);
        heading.setTextSize(20);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(28);
        heading.setLayoutParams(hp);
        host.addView(heading, insert++);
        // Visual order: YouTube, Netflix, Star. Keep persisted key indices unchanged.
        for (int keyIndex : new int[]{0, 2, 1}) {
            final int index = keyIndex;
            TextView row = settingsRow();
            row.setText(remoteButtonLabel(index));
            row.setOnClickListener(v -> RemoteButtonSettings.pick(this, index,
                    () -> row.setText(remoteButtonLabel(index))));
            host.addView(row, insert++);
        }
        TextView authorize = settingsRow();
        authorize.setText("ADB-Zugriff autorisieren");
        authorize.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Lokalen ADB-Zugriff autorisieren")
                .setMessage("Nur bei fehlender Berechtigung. Bestätige den bekannten Fingerabdruck am TV. Wenn du dem Schlüssel vertraust, wähle immer zulassen.")
                .setPositiveButton("Anfrage starten", (d, w) -> {
                    try {
                        startForegroundService(new Intent(this, ButtonKeeperService.class)
                                .setAction(ButtonKeeperService.ACTION_AUTHORIZE));
                        Toast.makeText(this, "Autorisierung angefordert – ggf. am TV bestätigen.", Toast.LENGTH_LONG).show();
                    } catch (RuntimeException e) {
                        Toast.makeText(this, "ADB-Dienst konnte nicht gestartet werden", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null).show());
        host.addView(authorize, insert);
    }

    private String remoteButtonLabel(int index) {
        return new String[]{"YouTube", "Stern", "Netflix"}[index] + ": "
                + RemoteButtonSettings.summary(this, index);
    }

    private TextView settingsRow() {
        // The original SettingsRow style includes spacing, focus and pressed states.
        TextView row = new TextView(this, null, 0, R.style.SettingsRow);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        params.topMargin = dp(12);
        row.setLayoutParams(params);
        row.setFocusable(true);
        row.setClickable(true);
        return row;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void selectBackgroundMode() {
        String[] options = {"Live-Hintergrund (URL)", "Statisches Ersatzbild", "Kein Hintergrund"};
        new AlertDialog.Builder(this)
                .setTitle("Hintergrund")
                .setItems(options, (dialog, selected) -> {
                    SharedPreferences.Editor edit = choices.edit();
                    if (selected == 0) {
                        edit.remove(Config.WALLPAPER_CHOICE_KEY);
                        edit.remove("live_wallpaper_disabled");
                    } else if (selected == 1) {
                        edit.remove(Config.WALLPAPER_CHOICE_KEY);
                        edit.putBoolean("live_wallpaper_disabled", true);
                    } else {
                        edit.putString(Config.WALLPAPER_CHOICE_KEY, "none");
                        edit.putBoolean("live_wallpaper_disabled", true);
                    }
                    edit.apply();
                    changed();
                    refresh();
                })
                .show();
    }

    private void editLiveUrl() {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setText(choices.getString("live_wallpaper_url", Config.load(this).liveWallpaperUrl));
        field.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Hintergrund-URL")
                .setMessage("Direkte HTTP(S)-Bildadresse. Leer lassen zum Deaktivieren.")
                .setView(field)
                .setPositiveButton("Speichern", (dialog, which) -> {
                    String value = field.getText().toString().trim();
                    if (!value.isEmpty()) {
                        Uri uri = Uri.parse(value);
                        String scheme = uri.getScheme();
                        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                                || uri.getHost() == null) {
                            Toast.makeText(this, "Bitte eine gültige HTTP(S)-URL eingeben", Toast.LENGTH_LONG).show();
                            return;
                        }
                    }
                    choices.edit().putString("live_wallpaper_url", value)
                            .remove(Config.WALLPAPER_CHOICE_KEY).remove("live_wallpaper_disabled").apply();
                    changed();
                    refresh();
                })
                .setNeutralButton("Theme-Standard", (dialog, which) -> {
                    choices.edit().remove("live_wallpaper_url").remove("live_wallpaper_disabled")
                            .remove(Config.WALLPAPER_CHOICE_KEY).apply();
                    changed();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void selectLiveInterval() {
        String[] labels = {
                "10 Sekunden", "15 Sekunden", "20 Sekunden",
                "30 Sekunden", "45 Sekunden", "1 Minute",
                "2 Minuten", "5 Minuten", "10 Minuten", "30 Minuten"
        };
        int[] seconds = {10, 15, 20, 30, 45, 60, 120, 300, 600, 1800};
        new AlertDialog.Builder(this).setTitle("Hintergrundwechsel")
                .setItems(labels, (dialog, which) -> {
                    choices.edit()
                            .remove("live_wallpaper_interval")
                            .putInt("live_wallpaper_interval_seconds", seconds[which])
                            .apply();
                    changed();
                    refresh();
                })
                .setNeutralButton("Theme-Standard", (dialog, which) -> {
                    choices.edit().remove("live_wallpaper_interval")
                            .remove("live_wallpaper_interval_seconds").apply();
                    changed();
                    refresh();
                })
                .show();
    }

    private void selectFadeDuration() {
        String[] labels = {
                "500 ms",
                "1 Sekunde", "2 Sekunden", "3 Sekunden",
                "4 Sekunden", "5 Sekunden", "6 Sekunden",
                "7 Sekunden", "8 Sekunden", "9 Sekunden",
                "10 Sekunden"
        };
        new AlertDialog.Builder(this)
                .setTitle("Hintergrund-Überblendung")
                .setItems(labels, (dialog, which) -> {
                    choices.edit()
                            .putInt("wallpaper_fade_seconds", which)
                            .apply();
                    changed();
                    refresh();
                })
                .setNeutralButton("Theme-Standard", (dialog, which) -> {
                    choices.edit().remove("wallpaper_fade_seconds").apply();
                    changed();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void reverseRow(TextView[] views) {
        LinearLayout row = (LinearLayout) views[0].getParent();
        row.removeAllViews();
        for (int i = views.length - 1; i >= 0; i--) row.addView(views[i]);
    }

    private void showWallpaperPicker() {
        File dir = Config.dir(this);
        List<File> images = new java.util.ArrayList<>(WallpaperRotation.images(
                dir == null ? null : new File(dir, "wallpapers")));
        // A theme with a single wallpaper.jpg offers that picture too (Config maps the choice back to it).
        File single = dir == null ? null : new File(dir, Config.WALLPAPER_NAME);
        if (single != null && single.isFile()) images.add(0, single);
        String[] labels = new String[images.size() + 1];
        for (int i = 0; i < images.size(); i++) labels[i] = images.get(i).getName();
        labels[images.size()] = getString(R.string.wallpaper_none);
        String current = choices.getString(Config.WALLPAPER_CHOICE_KEY, null);
        int checked = "none".equals(current) ? images.size()
                : indexOf(images, current);
        new AlertDialog.Builder(this)
                .setTitle(R.string.wallpaper_label)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == images.size()) {
                        choices.edit().putString(Config.WALLPAPER_CHOICE_KEY, "none").apply();
                    } else {
                        choices.edit().putString(Config.WALLPAPER_CHOICE_KEY,
                                images.get(which).getName()).apply();
                    }
                    changed();
                    Toast.makeText(this, R.string.wallpaper_applied, Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNeutralButton(R.string.wallpaper_theme_default, (dialog, which) -> {
                    choices.edit().remove(Config.WALLPAPER_CHOICE_KEY).remove("live_wallpaper_disabled").apply();
                    changed();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Off, then every app with a TV entry point by name. Saved at once; it is read on the next boot. */
    private void showOpenOnStartPicker() {
        PackageManager pm = getPackageManager();
        List<String[]> apps = new ArrayList<>();
        Intent tv = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(tv, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            boolean seen = false;
            for (String[] a : apps) seen |= a[1].equals(pkg);
            if (!seen) apps.add(new String[]{r.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        String[] labels = new String[apps.size() + 1];
        labels[0] = getString(R.string.off);
        String current = choices.getString(OpenOnStart.KEY, "");
        int checked = 0;
        for (int i = 0; i < apps.size(); i++) {
            labels[i + 1] = apps.get(i)[0];
            if (apps.get(i)[1].equals(current)) checked = i + 1;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.open_on_start_label)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) choices.edit().remove(OpenOnStart.KEY).apply();
                    else {
                        OpenOnStart.skipThisBoot(this);
                        choices.edit().putString(OpenOnStart.KEY, apps.get(which - 1)[1]).apply();
                    }
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The picked app's name, its package when it is gone, or Off. */
    private String openOnStartLabel() {
        String pkg = choices.getString(OpenOnStart.KEY, "");
        if (pkg.isEmpty()) return getString(R.string.off);
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private static int indexOf(List<File> images, String name) {
        if (name == null) return -1;
        for (int i = 0; i < images.size(); i++) {
            if (images.get(i).getName().equals(name)) return i;
        }
        return -1;
    }

    /**
     * A choice was saved. Home rebuilds when it next resumes because the change count moved, whether these
     * settings are left with Back or with the remote's Home button (which cancels the activity result).
     */
    private void changed() {
        setResult(RESULT_OK);
        choices.edit().putLong(Config.SETTINGS_REVISION_KEY,
                choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
    }

    private void setAdvanced(boolean enabled) {
        advancedEffects = enabled;
        choices.edit().putBoolean("advanced_effects", enabled).apply();
        changed();
        refresh();
    }

    private void refresh() {
        for (int i = 0; i < columnChoices.length; i++) {
            columnChoices[i].setSelected(columns == i + 4);
        }
        for (int i = 0; i < rowChoices.length; i++) {
            rowChoices[i].setSelected(rowsBelowDock == i);
        }
        dockLayoutChoice.setText("App-Leiste: " + (dockPosition < 0 ? "Automatisch" : dockPosition + " %")
                + " · Hintergrund " + dockOpacity + " %");
        for (int i = 0; i < clockChoices.length; i++) {
            clockChoices[i].setSelected(CLOCK_FORMATS[i].equals(clockFormat));
        }
        animationsChoice.setText(getString(R.string.animations_state,
                getString(animations ? R.string.on : R.string.off)));
        advancedChoice.setText(getString(R.string.advanced_effects_state,
                getString(advancedEffects ? R.string.on : R.string.off)));
        advancedChoice.setEnabled(animations);
        advancedChoice.setAlpha(animations ? 1f : 0.5f);
        String wallpaperCurrent = choices.getString(Config.WALLPAPER_CHOICE_KEY, null);
        wallpaperChoice.setText(getString(R.string.wallpaper_state,
                "none".equals(wallpaperCurrent) ? getString(R.string.wallpaper_none)
                        : wallpaperCurrent != null ? wallpaperCurrent
                        : getString(R.string.wallpaper_theme_default)));
        openOnStartChoice.setText(getString(R.string.open_on_start_state, openOnStartLabel()));
        Config live = Config.load(this);
        liveUrlChoice.setText("Hintergrund-URL: " + (live.liveWallpaperUrl.isEmpty() ? "Aus" : live.liveWallpaperUrl));
        int seconds = WallpaperPlayer.liveIntervalSeconds(choices, live.wallpaperRotationMinutes);
        liveIntervalChoice.setText("Bildwechsel: " + (seconds < 60
                ? seconds + " Sekunden" : seconds / 60 + (seconds == 60 ? " Minute" : " Minuten")));
        int fade = WallpaperPlayer.fadeMillis(choices);
        liveFadeChoice.setText("Bildübergang: " + (fade == 500 ? "500 ms" :
                fade / 1000 + (fade == 1000 ? " Sekunde" : " Sekunden")));
        followThemeChoice.setSelected(!hasOnTvChoices());
    }

    private boolean hasOnTvChoices() {
        return choices.contains("columns") || choices.contains(Config.ROWS_BELOW_DOCK_KEY)
                || choices.contains("animations") || choices.contains("advanced_effects")
                || choices.contains(Config.WALLPAPER_CHOICE_KEY) || choices.contains(Config.DOCK_OPACITY_KEY)
                || choices.contains(Config.DOCK_POSITION_KEY) || choices.contains(Config.CLOCK_FORMAT_KEY) || choices.contains(OpenOnStart.KEY)
                || choices.contains("live_wallpaper_url") || choices.contains("live_wallpaper_interval")
                || choices.contains("live_wallpaper_interval_seconds") || choices.contains("live_wallpaper_disabled")
                || choices.contains("wallpaper_fade_seconds");
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }
}
