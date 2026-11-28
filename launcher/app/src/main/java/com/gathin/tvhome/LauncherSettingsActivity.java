package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Remote-friendly settings owned by the launcher; system settings stay one row away. */
public final class LauncherSettingsActivity extends Activity {
    static final String EXTRA_LAYOUT_CHANGED = "launcher_layout_changed";
    static final String EXTRA_MENU_ACTION = "settings_menu_action";
    static final String MENU_TV_SETTINGS = "tv_settings";
    static final String MENU_MODULE_CARDS = "module_cards";
    static final String MENU_REORDER = "reorder";
    private final Intent resultData = new Intent();
    private static final int[] IDLE_TIMEOUT_SECONDS = {0, 30, 60, 120, 300, 600, 900};
    private static final int[] WALLPAPER_SWITCH_MINUTES = {1, 5, 10, 15, 30, 60};
    private SharedPreferences choices;
    private final TextView[] columnChoices = new TextView[4];
    private TextView idleTimeoutChoice;
    private TextView wallpaperSwitchChoice;
    private TextView wallpaperThemeChoice;
    private TextView animationsChoice;
    private TextView advancedChoice;
    private TextView followThemeChoice;
    private int columns;
    private int idleTimeoutSeconds;
    private int wallpaperSwitchMinutes;
    private boolean animations;
    private boolean advancedEffects;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_launcher_settings);
        findViewById(R.id.scrim).setOnClickListener(v -> finish());
        FrostedMenu.apply(findViewById(R.id.panel));
        choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        Config config = Config.load(this);
        findViewById(R.id.tvSettingsChoice).setOnClickListener(v -> returnMenuAction(MENU_TV_SETTINGS));
        View castRecovery = findViewById(R.id.castRecoveryChoice);
        castRecovery.setVisibility(CastRecovery.available(this) ? View.VISIBLE : View.GONE);
        castRecovery.setOnClickListener(v -> {
            CastRecovery.start(this);
            finish();
        });
        View moduleChoice = findViewById(R.id.moduleCardsChoice);
        moduleChoice.setVisibility(config.moduleCards ? View.VISIBLE : View.GONE);
        moduleChoice.setOnClickListener(v -> returnMenuAction(MENU_MODULE_CARDS));
        findViewById(R.id.reorderChoice).setOnClickListener(v -> returnMenuAction(MENU_REORDER));
        columns = config.columns;
        idleTimeoutSeconds = choices.getInt(Config.IDLE_TIMEOUT_KEY, Config.IDLE_TIMEOUT_DEFAULT_SECONDS);
        wallpaperSwitchMinutes = choices.getInt(Config.WALLPAPER_SWITCH_INTERVAL_KEY,
                Config.WALLPAPER_SWITCH_INTERVAL_DEFAULT_MINUTES);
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
                setResult(RESULT_OK, resultData);
                refresh();
            });
        }
        // Keep the numeric choices increasing in the Hebrew reading direction. Reorder the
        // actual views so D-pad focus follows their positions without changing the saved values.
        if (getResources().getBoolean(R.bool.rtl_app_grid)) {
            LinearLayout row = (LinearLayout) columnChoices[0].getParent();
            row.removeAllViews();
            for (int i = columnChoices.length - 1; i >= 0; i--) row.addView(columnChoices[i]);
        }
        idleTimeoutChoice = findViewById(R.id.idleTimeoutChoice);
        idleTimeoutChoice.setOnClickListener(v -> showIdleTimeoutChoices());
        wallpaperThemeChoice = findViewById(R.id.wallpaperThemeChoice);
        wallpaperThemeChoice.setOnClickListener(v -> showWallpaperThemeChoices());
        wallpaperSwitchChoice = findViewById(R.id.wallpaperSwitchChoice);
        wallpaperSwitchChoice.setOnClickListener(v -> showWallpaperSwitchChoices());
        animationsChoice = findViewById(R.id.animationsChoice);
        animationsChoice.setOnClickListener(v -> {
            animations = !animations;
            if (!animations) advancedEffects = false;
            choices.edit().putBoolean("animations", animations)
                    .putBoolean("advanced_effects", advancedEffects).apply();
            markLayoutChanged();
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
        followThemeChoice = findViewById(R.id.followThemeChoice);
        followThemeChoice.setOnClickListener(v -> {
            if (!hasOnTvChoices()) return;
            choices.edit().remove("columns").remove("animations").remove("advanced_effects").commit();
            Config current = Config.load(this);
            columns = current.columns;
            animations = current.animations;
            advancedEffects = current.animations && current.advancedEffects;
            markLayoutChanged();
            refresh();
        });
        findViewById(R.id.defaultHomeChoice).setOnClickListener(v -> {
            Toast.makeText(this, R.string.home_settings_help, Toast.LENGTH_LONG).show();
            open(new Intent(Settings.ACTION_HOME_SETTINGS));
        });
        refresh();
        findViewById(R.id.tvSettingsChoice).requestFocus();
    }

    private void markLayoutChanged() {
        resultData.putExtra(EXTRA_LAYOUT_CHANGED, true);
        setResult(RESULT_OK, resultData);
    }

    private void returnMenuAction(String action) {
        resultData.putExtra(EXTRA_MENU_ACTION, action);
        setResult(RESULT_OK, resultData);
        finish();
    }

    private void setAdvanced(boolean enabled) {
        advancedEffects = enabled;
        choices.edit().putBoolean("advanced_effects", enabled).apply();
        markLayoutChanged();
        refresh();
    }

    private void refresh() {
        for (int i = 0; i < columnChoices.length; i++) {
            columnChoices[i].setSelected(columns == i + 4);
        }
        animationsChoice.setText(getString(R.string.animations_state,
                getString(animations ? R.string.on : R.string.off)));
        advancedChoice.setText(getString(R.string.advanced_effects_state,
                getString(advancedEffects ? R.string.on : R.string.off)));
        advancedChoice.setEnabled(animations);
        advancedChoice.setAlpha(animations ? 1f : 0.5f);
        idleTimeoutChoice.setText(getString(R.string.idle_timeout_value, idleTimeoutLabel(idleTimeoutSeconds)));
        wallpaperSwitchChoice.setText(getString(R.string.wallpaper_switch_value,
                wallpaperSwitchLabel(wallpaperSwitchMinutes)));
        wallpaperThemeChoice.setText(getString(R.string.wallpaper_theme_value,
                getString(UnsplashWallpapers.selected(this) ? R.string.wallpaper_theme_unsplash : R.string.wallpaper_theme_local)));
        followThemeChoice.setSelected(!hasOnTvChoices());
    }

    private void showIdleTimeoutChoices() {
        String[] labels = new String[IDLE_TIMEOUT_SECONDS.length];
        int selected = 0;
        for (int i = 0; i < IDLE_TIMEOUT_SECONDS.length; i++) {
            labels[i] = idleTimeoutLabel(IDLE_TIMEOUT_SECONDS[i]);
            if (IDLE_TIMEOUT_SECONDS[i] == idleTimeoutSeconds) selected = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.idle_timeout_title)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    idleTimeoutSeconds = IDLE_TIMEOUT_SECONDS[which];
                    choices.edit().putInt(Config.IDLE_TIMEOUT_KEY, idleTimeoutSeconds).apply();
                    setResult(RESULT_OK, resultData);
                    refresh();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showWallpaperThemeChoices() {
        String[] labels = {getString(R.string.wallpaper_theme_local), getString(R.string.wallpaper_theme_unsplash)};
        new AlertDialog.Builder(this)
                .setTitle(R.string.wallpaper_theme_title)
                .setSingleChoiceItems(labels, UnsplashWallpapers.selected(this) ? 1 : 0, (dialog, which) -> {
                    if (which == 1 && !new java.io.File(Config.dir(this), UnsplashWallpapers.KEY_FILE).isFile()) {
                        Toast.makeText(this, R.string.unsplash_key_missing, Toast.LENGTH_LONG).show();
                        return;
                    }
                    choices.edit().putString(UnsplashWallpapers.THEME_KEY, which == 1 ? "unsplash" : "local").apply();
                    markLayoutChanged();
                    refresh();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showWallpaperSwitchChoices() {
        String[] labels = new String[WALLPAPER_SWITCH_MINUTES.length];
        int selected = 0;
        for (int i = 0; i < WALLPAPER_SWITCH_MINUTES.length; i++) {
            labels[i] = wallpaperSwitchLabel(WALLPAPER_SWITCH_MINUTES[i]);
            if (WALLPAPER_SWITCH_MINUTES[i] == wallpaperSwitchMinutes) selected = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.wallpaper_switch_title)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    wallpaperSwitchMinutes = WALLPAPER_SWITCH_MINUTES[which];
                    choices.edit().putInt(Config.WALLPAPER_SWITCH_INTERVAL_KEY, wallpaperSwitchMinutes).apply();
                    setResult(RESULT_OK, resultData);
                    refresh();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String idleTimeoutLabel(int seconds) {
        if (seconds == 0) return getString(R.string.idle_timeout_never);
        if (seconds < 60) return getString(R.string.idle_timeout_seconds, seconds);
        return getResources().getQuantityString(R.plurals.idle_timeout_minutes, seconds / 60, seconds / 60);
    }

    private String wallpaperSwitchLabel(int minutes) {
        return getResources().getQuantityString(R.plurals.wallpaper_switch_minutes, minutes, minutes);
    }

    private boolean hasOnTvChoices() {
        return choices.contains("columns") || choices.contains("animations")
                || choices.contains("advanced_effects");
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }
}
