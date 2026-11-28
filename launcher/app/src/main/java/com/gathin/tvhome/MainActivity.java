package com.gathin.tvhome;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.media.tv.TvView;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.SoundEffectConstants;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AnimationUtils;
import android.view.animation.LayoutAnimationController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * tvOS style home: black, a pinned dock row, an app grid, and one glass highlight that springs between tiles.
 */
public class MainActivity extends Activity implements AppAdapter.TileListener {

    private static final int LAUNCHER_SETTINGS_REQUEST = 42;
    private String pendingSettingsAction;
    /** Settings entry shared by the remote service and the launcher. */
    static final String ACTION_LAUNCHER_SETTINGS = "com.gathin.tvhome.action.LAUNCHER_SETTINGS";
    /** Tiles per row and dock slots (res/values/config.xml, columns). Set in onCreate. */
    static int COLUMNS = 4;
    private boolean rtlAppGrid;
    private static final long MINUTE_MS = 60_000L;
    private static final long IDLE_SHIFT_MS = 60_000L;
    /** Clock and wallpaper place label share a top or bottom row while the rest of Home is hidden. */
    private static final boolean[][] IDLE_CORNERS = {
            {false, false, true, false},
            {true, false, false, false},
            {false, true, true, true},
            {true, true, false, true}
    };
    private static final long STATS_MS = 10_000L;
    private String liveTvPkg;
    private String liveTvAction;
    private String inputAction;
    private String inputSourceBroadcastAction;
    private String inputSourceBroadcastPackage;
    private String sourcePanelService;
    private String sourcePanelAction;

    private AppAdapter adapter;
    private RecyclerView grid;
    private FrameLayout root;
    private TextureView wallpaperVideoView;
    private File wallpaperVideoFile;
    /** Owned exclusively by wallpaperPlayerHandler, including during asynchronous preparation. */
    private WallpaperPlayback wallpaperPlayback;
    private static HandlerThread wallpaperPlayerThread;
    private static Handler wallpaperMediaHandler;
    private Handler wallpaperPlayerHandler;
    private boolean wallpaperPlayerRequested;
    private volatile long wallpaperVideoGeneration;
    private boolean sourceHandoffPending;
    private boolean sourceHandoffLostFocus;
    private final Runnable resumeWallpaperVideo = () -> {
        if (this.resumed && hasWindowFocus() && !sourceHandoffPending
                && wallpaperVideoView != null && wallpaperVideoView.isAvailable()) {
            startWallpaperVideo(wallpaperVideoView.getSurfaceTexture());
        }
    };

    private static final class WallpaperPlayback {
        final MediaPlayer player;
        final Surface surface;
        final SurfaceTexture texture;
        private boolean released;

        WallpaperPlayback(MediaPlayer player, Surface surface, SurfaceTexture texture) {
            this.player = player;
            this.surface = surface;
            this.texture = texture;
        }

        void release() {
            if (released) return;
            released = true;
            try {
                player.release();
            } catch (RuntimeException e) {
                android.util.Log.w("TvHome", "Could not release wallpaper video", e);
            } finally {
                surface.release();
            }
        }
    }

    private static synchronized Handler wallpaperPlayerHandler() {
        if (wallpaperMediaHandler == null) {
            wallpaperPlayerThread = new HandlerThread("wallpaper-player");
            wallpaperPlayerThread.start();
            wallpaperMediaHandler = new Handler(wallpaperPlayerThread.getLooper());
        }
        return wallpaperMediaHandler;
    }
    private View wallpaperLayer;
    private final List<Config.WallpaperItem> wallpaperItems = new ArrayList<>();
    private static final String LAST_LOCAL_WALLPAPER_KEY = "last_local_wallpaper";
    private UnsplashWallpapers unsplashWallpapers;
    private Config.WallpaperItem unsplashWallpaper;
    private boolean wallpaperFadeIn;
    private View wallpaperLocationOverlay;
    private TextView wallpaperLocationZh;
    private TextView wallpaperLocationEn;
    private TextView wallpaperCredit;
    private int wallpaperLocationZhBaseGravity;
    private int wallpaperLocationEnBaseGravity;
    private View wallpaperHeaderShade;
    private volatile boolean resumed;
    private GlassView glass;
    private View ambient;
    private TextView heroName;
    private int ambientColor = -1;
    private ValueAnimator ambientAnimator;
    private boolean heroShown;
    private boolean animations;
    private boolean advancedEffects;
    private TextView greeting;
    private View btnInputs;
    private TextView btnWifi;
    private TextView shamsiDate;
    private TextView stats;
    /** config.xml show_stats, overridable by a theme. Off: the line is gone and nothing is read. */
    private boolean showStats;
    private boolean shamsi;
    /** greeting_name: said after the greeting, which is shown in capitals. */
    private String greetingName = "";
    /** Optional time-of-day backdrop (config.xml, sky_intensity); 0 keeps it hidden. */
    private SkyView sky;
    private String vpnApp;
    private SpringAnimation springX, springY;
    private float glassTargetX, glassTargetY;
    // How far the grid has scrolled the glass. springY works without it, in grid content space, so a
    // scroll moves the glass in lockstep with its tile instead of becoming a moving spring target.
    private float glassScrollShift;
    private boolean glassShown;
    private boolean idleMode;
    private int idlePositionIndex = -1;
    private View[] idleClockViews;
    private float[] idleClockBaseX;
    private float[] idleClockBaseY;
    private View[] idleFadeViews;
    private float[] idleFadeAlphas;
    private float wallpaperLocationBaseX;
    private float wallpaperLocationBaseY;
    private int wallpaperScrollOffset;
    private Integer pendingDesktopScroll;
    private Runnable updateDesktopLayout;
    private final List<ViewGroup> idleClipGroups = new ArrayList<>();
    private final List<Boolean> idleClipChildrenDefaults = new ArrayList<>();
    private final List<Boolean> idleClipToPaddingDefaults = new ArrayList<>();
    // Static so they survive the activity being destroyed while another app is open (low-memory TVs,
    // or Developer options → "Don't keep activities"); they only reset when the process dies.
    private static int lastFocused = 0;
    /** App of the last focused tile, so focus follows it when the app list changes. */
    private static String lastFocusedKey;
    private float density;
    /** Module cards (res/values/config.xml, module_cards): discovered on resume, shown only after the owner's Show. */
    private boolean moduleCards;
    /** config settings_key_keycodes / settings_key_panel, so the Settings button works on Home without HomeKeyService. */
    private int[] settingsKeycodes = new int[0];
    private boolean settingsKeyPanel;
    /** Calmer motion for weak GPUs (config.xml, reduced_motion): stiff spring, short fades, no replay. */
    private boolean reducedMotion;
    /** config.xml dock_row: the first row is a separate dock (band, parked low, top shelf) rather than plain grid. */
    private boolean dockRow;
    /** Festive skin from the theme (see Festival); applied while it is active today. */
    private Festival festival = Festival.NONE;
    private boolean festive;
    private DiyaDrawable diya;
    private BellDrawable bell;
    private MarigoldDrawable marigold;
    private int greetingColor;
    /** The day the petal shower last played, so it greets the first Home of each day only. */
    private static LocalDate lastPetalShower;
    /** hidden_apps as the adapter sees them (config.xml or a theme's config.json): a hidden app gets no card either. */
    private Set<String> hiddenApps = Collections.emptySet();
    private List<Cards.Card> cards = Collections.emptyList();
    /** The grid has been laid out and focused since the last resume; the card prompt waits for this. */
    private boolean tilesReady;
    private Dialog cardPrompt;
    /** Set when a decision could not be saved: no more prompts until the next resume, instead of asking in a loop. */
    private boolean promptsPaused;
    /** Rebuild the tiles on resume: Home was fully hidden by an app, or Home was pressed. Not after a side panel such as Wi-Fi settings. */
    private boolean rebuildOnResume = true;
    /** The Inputs or Module cards dropdown while one is open, so onPause can close it. */
    private PopupWindow openPopup;
    /** Reorder mode is on (top-bar button). */
    private boolean reordering;
    /** Key of the tile being carried in reorder mode, or null. */
    private String movingKey;
    /** Tile order when reorder mode started, to save only when something moved. */
    private List<String> orderAtStart;
    private View btnReorder;
    /** dock_apps as loaded, retained in the order file for format compatibility. */
    private List<String> dockApps;
    /** fill_dock false: the dock can have empty slots, which reorder mode leaves out and restores afterwards. */
    private boolean fillDockLeavesSlots;
    private AppLibraryDialog appLibrary;
    private boolean libraryFocusPending;
    private RecyclerView.OnScrollListener pendingFocusScroll;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable wallpaperSwitchTask = this::switchToNextWallpaper;
    /** Refreshes the network pill when the connection changes: at boot Wi-Fi often connects after Home is shown. */
    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            handler.post(MainActivity.this::updateWifiLabel);
        }

        @Override
        public void onLost(@NonNull Network network) {
            handler.post(MainActivity.this::updateWifiLabel);
        }
    };
    private final XiaomiHdmiConnections hdmiConnections = new XiaomiHdmiConnections();
    private TvView hdmiSignalMonitor;
    private String hdmiSignalMonitorInput;
    private boolean hdmiSignalWasUnavailable;

    /** Shows late-registered inputs and handles new HDMI signals while Xiaomi Home is visible. */
    private final TvInputManager.TvInputCallback inputCallback = new TvInputManager.TvInputCallback() {
        @Override
        public void onInputAdded(String inputId) {
            TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
            if (tim != null) {
                int source = hdmiConnections.added(inputId, tim.getInputState(inputId),
                        resumed && hasWindowFocus(), SystemClock.elapsedRealtime());
                autoSwitchToSource(source);
            }
            handler.post(MainActivity.this::startHdmiSignalMonitor);
            updateInputsButton();
        }

        @Override
        public void onInputRemoved(String inputId) {
            hdmiConnections.remove(inputId);
            if (inputId.equals(hdmiSignalMonitorInput)) {
                stopHdmiSignalMonitor();
                handler.post(MainActivity.this::startHdmiSignalMonitor);
            }
            updateInputsButton();
        }

        @Override
        public void onInputStateChanged(String inputId, int state) {
            autoSwitchToSource(hdmiConnections.changed(inputId, state,
                    resumed && hasWindowFocus(), SystemClock.elapsedRealtime()));
            handler.post(MainActivity.this::startHdmiSignalMonitor);
        }
    };
    private void autoSwitchToSource(int source) {
        if (source == 0 || !"com.xiaomi.mitv.settings".equals(inputSourceBroadcastPackage)
                || Settings.System.getInt(getContentResolver(), "tvapp_one_touch_play", 0) != 1) return;
        android.util.Log.i("TvHome", "New HDMI source detected: " + source);
        handoffToSource(() -> startActivity(new Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                .setPackage("com.xiaomi.mitv.tvplayer")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("input", source)));
    }

    /**
     * HDMI cable state can stay connected while a console sleeps. A tiny TvView observes an
     * unavailable -> available transition without pulling Home away on its initial tune.
     */
    private void startHdmiSignalMonitor() {
        if (!resumed || !hasWindowFocus() || sourceHandoffPending || root == null
                || !"com.xiaomi.mitv.settings".equals(inputSourceBroadcastPackage)
                || Settings.System.getInt(getContentResolver(), "tvapp_one_touch_play", 0) != 1) {
            stopHdmiSignalMonitor();
            return;
        }
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim == null) return;
        String physicalInput = null;
        String cecInput = null;
        for (TvInputInfo info : tim.getTvInputList()) {
            if (info.getType() != TvInputInfo.TYPE_HDMI || !info.isPassthroughInput()
                    || tim.getInputState(info.getId()) != TvInputManager.INPUT_STATE_CONNECTED
                    || XiaomiHdmiConnections.source(info.getId()) == 0) continue;
            if (info.getId().contains("/HW")) physicalInput = info.getId();
            else if (cecInput == null) cecInput = info.getId();
        }
        String inputId = physicalInput != null ? physicalInput : cecInput;
        if (inputId == null) {
            stopHdmiSignalMonitor();
            return;
        }
        if (hdmiSignalMonitor != null && inputId.equals(hdmiSignalMonitorInput)) return;

        stopHdmiSignalMonitor();
        TvView monitor = new TvView(this);
        monitor.setCallback(new TvView.TvInputCallback() {
            @Override
            public void onVideoAvailable(String activeInputId) {
                if (!inputId.equals(activeInputId) || !hdmiSignalWasUnavailable) return;
                hdmiSignalWasUnavailable = false;
                autoSwitchToSource(XiaomiHdmiConnections.source(activeInputId));
            }

            @Override
            public void onVideoUnavailable(String activeInputId, int reason) {
                if (inputId.equals(activeInputId)) hdmiSignalWasUnavailable = true;
            }
        });
        monitor.setStreamVolume(0f);
        root.addView(monitor, 0, new FrameLayout.LayoutParams(1, 1,
                Gravity.TOP | Gravity.START));
        hdmiSignalMonitor = monitor;
        hdmiSignalMonitorInput = inputId;
        hdmiSignalWasUnavailable = false;
        monitor.tune(inputId, TvContract.buildChannelUriForPassthroughInput(inputId));
        // Keep the TV input session alive without compositing its protected sideband over the
        // wallpaper. SurfaceView alpha is not honoured by this firmware.
        monitor.setVisibility(View.INVISIBLE);
        android.util.Log.i("TvHome", "Monitoring HDMI signal: " + inputId);
    }

    private void stopHdmiSignalMonitor() {
        TvView monitor = hdmiSignalMonitor;
        hdmiSignalMonitor = null;
        hdmiSignalMonitorInput = null;
        hdmiSignalWasUnavailable = false;
        if (monitor == null) return;
        monitor.setCallback(null);
        monitor.reset();
        if (monitor.getParent() instanceof ViewGroup) {
            ((ViewGroup) monitor.getParent()).removeView(monitor);
        }
    }

    /** Listens for any VPN coming up or going down, even one this app's traffic is excluded from. */
    private final ConnectivityManager.NetworkCallback vpnCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            handler.post(MainActivity.this::updateWifiLabel);
        }

        @Override
        public void onLost(@NonNull Network network) {
            handler.post(MainActivity.this::updateWifiLabel);
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener layoutChoicesListener = (preferences, key) -> {
        if ("columns".equals(key)) previewColumns();
    };
    private final IntentFilter packageFilter = new IntentFilter();
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Updates send REMOVED followed by ADDED; keep the tile until the new APK is ready.
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            reloadApps(false);
            if (appLibrary != null) appLibrary.refresh();
        }
    };
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            updateGreeting();
            updateWifiLabel();
            sky.update();
            handler.postDelayed(this, MINUTE_MS);
        }
    };
    private final Runnable idleTimeout = () -> {
        if (!resumed || idleMode || root == null) return;
        if (openPopup != null || cardPrompt != null || appLibrary != null || reordering) {
            scheduleIdleTimeout();
            return;
        }
        enterIdleMode();
    };
    private final Runnable idleShift = new Runnable() {
        @Override
        public void run() {
            if (!resumed || !idleMode) return;
            idlePositionIndex = (idlePositionIndex + 1) % IDLE_CORNERS.length;
            boolean[] corners = IDLE_CORNERS[idlePositionIndex];
            animateIdlePosition(corners[0], corners[1], corners[2], corners[3]);
            handler.postDelayed(this, IDLE_SHIFT_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startForegroundService(new Intent(this, LauncherKeepAliveService.class));
        if (savedInstanceState != null) {
            pendingSettingsAction = savedInstanceState.getString(LauncherSettingsActivity.EXTRA_MENU_ACTION);
        }
        android.content.SharedPreferences desktop = getSharedPreferences("desktop_position", MODE_PRIVATE);
        pendingDesktopScroll = desktop.getInt("scroll", 0);
        if (lastFocusedKey == null) {
            lastFocusedKey = desktop.getString("app", null);
            lastFocused = desktop.getInt("slot", 0);
        }
        wallpaperPlayerHandler = wallpaperPlayerHandler();
        setContentView(R.layout.activity_main);
        density = getResources().getDisplayMetrics().density;
        // config.xml, overlaid by config.json from a pushed theme (see Config and tools/theme.sh).
        Config cfg = Config.load(this);
        settingsKeycodes = cfg.settingsKeycodes;
        settingsKeyPanel = cfg.settingsKeyPanel;
        COLUMNS = cfg.columns;
        animations = cfg.animations;
        advancedEffects = cfg.animations && cfg.advancedEffects;
        reducedMotion = cfg.reducedMotion;
        dockRow = cfg.dockRow;
        festival = cfg.festival;
        festive = festival.active(LocalDate.now());
        liveTvPkg = cfg.liveTvPackage;
        liveTvAction = cfg.liveTvAction;
        inputAction = cfg.inputAction;
        inputSourceBroadcastAction = cfg.inputSourceBroadcastAction;
        inputSourceBroadcastPackage = cfg.inputSourceBroadcastPackage;
        sourcePanelService = cfg.sourcePanelService;
        sourcePanelAction = cfg.sourcePanelAction;

        root = findViewById(R.id.root);
        root.setBackgroundColor(cfg.backgroundColor);
        wallpaperLocationOverlay = findViewById(R.id.wallpaperLocationOverlay);
        wallpaperLocationZh = findViewById(R.id.wallpaperLocationZh);
        wallpaperLocationEn = findViewById(R.id.wallpaperLocationEn);
        wallpaperCredit = findViewById(R.id.wallpaperCredit);
        wallpaperLocationZhBaseGravity = wallpaperLocationZh.getGravity();
        wallpaperLocationEnBaseGravity = wallpaperLocationEn.getGravity();
        wallpaperLocationBaseX = wallpaperLocationOverlay.getTranslationX();
        wallpaperLocationBaseY = wallpaperLocationOverlay.getTranslationY();
        idleClockViews = new View[]{
                findViewById(R.id.clock),
                findViewById(R.id.ampm)
        };
        idleClockBaseX = new float[idleClockViews.length];
        idleClockBaseY = new float[idleClockViews.length];
        for (int i = 0; i < idleClockViews.length; i++) {
            idleClockBaseX[i] = idleClockViews[i].getTranslationX();
            idleClockBaseY[i] = idleClockViews[i].getTranslationY();
        }
        wallpaperHeaderShade = findViewById(R.id.wallpaperHeaderShade);
        if (UnsplashWallpapers.selected(this)) {
            unsplashWallpapers = new UnsplashWallpapers(this, handler);
            unsplashWallpaper = unsplashWallpapers.cachedNext(null);
            if (unsplashWallpaper != null) showWallpaperItem(unsplashWallpaper, false);
        } else wallpaperItems.addAll(cfg.wallpapers);
        if (!wallpaperItems.isEmpty()) {
            showLocalWallpaper(randomLocalWallpaperIndex(), false);
        }
        sky = findViewById(R.id.sky);
        sky.setIntensity(cfg.skyIntensity);
        glass = findViewById(R.id.glass);
        if (festive) glass.setAccent(festival.accentColor());
        ambient = findViewById(R.id.ambient);
        // The glow is one bitmap, so its alpha can be applied while drawing it. Otherwise every frame of
        // a fade renders it into a full-screen offscreen buffer first.
        ambient.forceHasOverlappingRendering(false);
        updateAmbientVisibility();
        heroName = findViewById(R.id.heroName);
        // dock_title false: the name above the dock never shows; the glow still follows the dock.
        if (!cfg.dockTitle) heroName.setVisibility(View.GONE);
        greeting = findViewById(R.id.greeting);
        greetingColor = greeting.getCurrentTextColor();
        btnWifi = findViewById(R.id.btnWifi);
        shamsiDate = findViewById(R.id.shamsiDate);
        stats = findViewById(R.id.stats);
        showStats = cfg.showStats;
        shamsi = cfg.shamsiDate;
        greetingName = cfg.greetingName;
        if (shamsi) {
            shamsiDate.setVisibility(View.VISIBLE);
            TextView date = findViewById(R.id.date);
            date.setTextSize(11f);
            date.setPadding(0, (int) (4 * density), 0, 0);
        }
        vpnApp = cfg.vpnApp;
        moduleCards = cfg.moduleCards;
        hiddenApps = new HashSet<>(cfg.hiddenApps);

        grid = findViewById(R.id.grid);
        idleFadeViews = new View[]{findViewById(R.id.topButtons), grid, glass, ambient,
                heroName, greeting, stats, findViewById(R.id.date), shamsiDate,
                findViewById(R.id.timeDivider)};
        idleFadeAlphas = new float[idleFadeViews.length];
        rtlAppGrid = getResources().getBoolean(R.bool.rtl_app_grid);
        // Mirror only the app grid; the header and other locales keep their own layouts.
        grid.setLayoutManager(new GridLayoutManager(this, COLUMNS) {
            @Override
            protected boolean isLayoutRTL() {
                return rtlAppGrid;
            }

            /**
             * Every "bring this tile on screen" scroll lands here, both RecyclerView's own on focus and
             * onTileFocused's. The stock version treats the grid's top padding as the visible top, but that
             * padding only pushes the dock down the screen: grid rows scroll up into it. With the stock rule,
             * Up into a row above the padding dragged that row down to the padding line, cut it off at the
             * bottom of the screen and could scroll the focused tile out entirely, dropping focus into the
             * top bar. Grid tiles now scroll just enough to show the rect between the grid's top edge and its
             * bottom; dock tiles are left to onTileFocused, which parks the dock row on the padding line.
             */
            @Override
            public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                         @NonNull Rect rect, boolean immediate,
                                                         boolean focusedChildVisible) {
                if (getPosition(child) < COLUMNS) return false;
                int top = child.getTop() + rect.top;
                int bottom = top + rect.height();
                // A row already fully on screen stays put, even inside the bottom padding (the last row
                // rows_below_dock leaves visible ends there; nudging it up was the bug). A row that has to scroll
                // in still stops at the padding line, clear of the screen edge, as before.
                int limitBottom = getHeight() - getPaddingBottom();
                int dy;
                if (top < 0) dy = top;
                else if (bottom <= getHeight()) dy = 0;
                else dy = Math.min(top, bottom - limitBottom);
                if (dy == 0) return false;
                if (immediate || reducedMotion || !animations) parent.scrollBy(0, dy);
                else parent.smoothScrollBy(0, dy);
                return true;
            }
        });
        ((GridLayoutManager) grid.getLayoutManager()).setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return adapter != null && adapter.isLibraryAt(position) ? COLUMNS : 1; }
        });
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        // Tiles that scroll out while one is carried come back from the view cache without a rebind; set their
        // dimming again whenever one attaches, so none stays dim after the drop.
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View v) {
                int pos = grid.getChildAdapterPosition(v);
                boolean carried = movingKey != null && pos != RecyclerView.NO_POSITION
                        && movingKey.equals(adapter.keyAt(pos));
                v.setAlpha(movingKey == null || carried ? 1f : 0.45f);
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View v) {
            }
        });
        if (dockRow) grid.addItemDecoration(new DockDecoration(COLUMNS, density));
        if (animations) {
            int enterAnim = reducedMotion ? R.anim.tile_enter_reduced : R.anim.tile_enter;
            float enterDelay = reducedMotion ? 0f : 0.06f;
            grid.setLayoutAnimation(new LayoutAnimationController(
                    AnimationUtils.loadAnimation(this, enterAnim), enterDelay));
        }
        adapter = new AppAdapter(this, this, COLUMNS, cfg);
        dockApps = cfg.dockApps;
        fillDockLeavesSlots = !cfg.fillDock;
        adapter.setSavedOrder(Order.ranks(Order.load(Order.file(this)), dockApps));
        grid.setAdapter(adapter);

        // Push the first row towards the bottom even without the dock band, leaving room for
        // rows_below_dock grid rows under it; the rest of the grid stays below until you press Down.
        int rowsBelowDock = cfg.rowsBelowDock;
        updateDesktopLayout = () -> {
            int h = grid.getHeight();
            // Item height follows the tile size, which follows the columns and the rows that must fit (AppAdapter.tileWidthPx).
            int inner = grid.getWidth() - grid.getPaddingLeft() - grid.getPaddingRight();
            int tileW = AppAdapter.tileWidthPx(inner, h, COLUMNS, rowsBelowDock, cfg.dockTitle, cfg.dockRow, density);
            int itemH = AppAdapter.itemHeightPx(AppAdapter.tileHeightPx(tileW), cfg.dockRow, density);
            int firstRowH = itemH + (cfg.dockRow ? (int) (AppAdapter.DOCK_EXTRA_DP * density) : 0);
            int gridRows = itemH * rowsBelowDock;
            // Keep the hero below the header when the library is enabled on a short screen,
            // even when the theme requests an extra visible row below the dock.
            int shelfClearance = cfg.dockRow && cfg.appLibrary ? heroName.getMeasuredHeight() + (int) (40 * density) : 0;
            int want = Math.max(shelfClearance, h - firstRowH - gridRows - (int) (AppAdapter.BOTTOM_ROOM_DP * density));
            // Where the rows cannot fit even at the smallest tile (3 rows with the title on), the title keeps its
            // room above the dock and the last rows run off the bottom instead of the title drawing over the clock.
            if (MainActivity.this.dockRow && cfg.dockTitle && rowsBelowDock > 0) want = Math.max(want, (int) (AppAdapter.TITLE_ROOM_DP * density));
            // The plain grid keeps the background showcase space too, with room for focus zoom at minimum.
            if (!MainActivity.this.dockRow) want = Math.max(want, (int) (AppAdapter.TOP_ROOM_DP * density));
            // The caption takes its measured height above the apps, including wrapped text.
            int captionRoom = wallpaperLocationOverlay.getVisibility() == View.VISIBLE
                    ? wallpaperLocationOverlay.getMeasuredHeight() + Math.round(32 * density) : 0;
            if (dockRow && cfg.dockTitle) captionRoom += heroName.getMeasuredHeight() + Math.round(40 * density);
            want = Math.max(want, captionRoom);
            if (grid.getPaddingTop() != want) {
                grid.setPadding(grid.getPaddingLeft(), want, grid.getPaddingRight(), grid.getPaddingBottom());
            }
            updateWallpaperLocationPosition();
        };
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateDesktopLayout.run());
        wallpaperLocationOverlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateDesktopLayout.run());

        // Keep the glass glued to its tile while the grid scrolls.
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                wallpaperScrollOffset += dy;
                updateWallpaperLocationPosition();
                if (pendingDesktopScroll == null && rv.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) {
                    saveDesktopScroll();
                }
                if (!glassShown) return;
                glassTargetY -= dy;
                glassScrollShift -= dy;
                glass.setTranslationY(glass.getTranslationY() - dy);
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE && pendingDesktopScroll == null) saveDesktopScroll();
            }
        });

        // Liquid feel: soft springs on the highlight's position.
        springX = new SpringAnimation(glass, DynamicAnimation.TRANSLATION_X);
        springY = new SpringAnimation(glass, new FloatPropertyCompat<View>("glassContentY") {
            @Override
            public float getValue(View v) {
                return v.getTranslationY() - glassScrollShift;
            }

            @Override
            public void setValue(View v, float value) {
                v.setTranslationY(value + glassScrollShift);
            }
        });
        for (SpringAnimation s : new SpringAnimation[]{springX, springY}) {
            if (reducedMotion) {
                // Stiff and almost critically damped: settles in a few frames instead of oscillating,
                // and stops once the highlight is within 1.5 px of its tile.
                s.setSpring(new SpringForce().setStiffness(1400f).setDampingRatio(0.95f));
                s.setMinimumVisibleChange(1.5f);
            } else {
                s.setSpring(new SpringForce().setStiffness(advancedEffects ? 320f : 260f)
                        .setDampingRatio(advancedEffects ? 0.76f : 0.58f));
            }
        }

        btnInputs = findViewById(R.id.btnInputs);
        View btnSettings = findViewById(R.id.btnSettings);
        btnInputs.setOnClickListener(v -> showInputs());
        btnWifi.setOnClickListener(v -> openNetworkPill());
        btnWifi.setOnLongClickListener(v -> {
            open(systemIntent(Settings.ACTION_WIFI_SETTINGS));
            return true;
        });
        btnSettings.setOnClickListener(v -> openLauncherSettingsMenu());
        btnReorder = findViewById(R.id.btnReorder);
        btnReorder.setOnClickListener(v -> toggleReorder());
        btnReorder.setVisibility(cfg.reorderButton ? View.VISIBLE : View.GONE);
        btnSettings.setOnLongClickListener(v -> {
            openLauncherSettingsMenu();
            return true;
        });

        // Keep focus on the top bar at its ends and at the top: Android's focus finder would otherwise
        // jump to a tile far below when there is nothing in that direction.
        boolean rtlMenuBar = getResources().getBoolean(R.bool.rtl_menu_bar);
        View.OnKeyListener pillKeys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                // Back to the dock tile Up came from, not wherever the focus finder lands.
                focusTile(lastFocused % COLUMNS);
                return true;
            }
            int firstButton = btnInputs.getVisibility() == View.VISIBLE ? R.id.btnInputs
                    : btnReorder.getVisibility() == View.VISIBLE ? R.id.btnReorder : R.id.btnSettings;
            int leftButton = rtlMenuBar ? R.id.btnSettings : firstButton;
            int rightButton = rtlMenuBar ? firstButton : R.id.btnSettings;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return v.getId() == leftButton;
            return keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == rightButton;
        };
        btnInputs.setOnKeyListener(pillKeys);
        btnWifi.setOnKeyListener(pillKeys);
        btnSettings.setOnKeyListener(pillKeys);
        btnReorder.setOnKeyListener(pillKeys);
        if (advancedEffects) {
            for (View button : new View[]{btnInputs, btnWifi, btnReorder, btnSettings}) {
                button.setOnFocusChangeListener((view, focused) -> view.animate()
                        .scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f)
                        .setDuration(160).start());
            }
        }
        if (festive) applyFestiveSkin((TextView) btnInputs, (TextView) btnSettings);

        // Hide the glass when focus leaves the tiles.
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            boolean onTile = newF != null && newF.getId() == R.id.card;
            if (!onTile) hideGlass();
        });

        packageFilter.addAction(Intent.ACTION_PACKAGE_ADDED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packageFilter.addDataScheme("package");

        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim != null) {
            for (TvInputInfo info : tim.getTvInputList()) {
                hdmiConnections.remember(info.getId(), tim.getInputState(info.getId()));
            }
            tim.registerCallback(inputCallback, handler);
            handler.post(this::startHdmiSignalMonitor);
        }
        if (cm != null) {
            cm.registerDefaultNetworkCallback(networkCallback);
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(), vpnCallback);
        }
        getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(layoutChoicesListener);
        // Not after recreate(): the launch intent survives it and would open the settings again.
        if (savedInstanceState == null) openLauncherSettingsIfAsked(getIntent());
    }

    private boolean openLauncherSettingsIfAsked(Intent intent) {
        if (intent == null || !ACTION_LAUNCHER_SETTINGS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        openLauncherSettingsMenu();
        return true;
    }

    /** Update the visible desktop behind the translucent menu without rebuilding either Activity. */
    private void previewColumns() {
        Config config = Config.load(this);
        if (COLUMNS == config.columns) return;
        COLUMNS = config.columns;
        cancelPendingFocusScroll();
        hideGlass();
        hideHero();
        GridLayoutManager layout = (GridLayoutManager) grid.getLayoutManager();
        layout.setSpanCount(COLUMNS);
        if (dockRow) {
            grid.removeItemDecorationAt(0);
            grid.addItemDecoration(new DockDecoration(COLUMNS, density));
        }
        adapter = new AppAdapter(this, this, COLUMNS, config);
        adapter.setSavedOrder(Order.ranks(Order.load(Order.file(this)), dockApps));
        grid.setAdapter(adapter);
        reloadTiles();
        updateDesktopLayout.run();
        layout.scrollToPositionWithOffset(0, 0);
        // Refresh the glass only after the resized icons have been drawn into Home's window.
        grid.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                grid.getViewTreeObserver().removeOnPreDrawListener(this);
                grid.post(() -> FrostedMenu.refresh(MainActivity.this));
                return true;
            }
        });
    }

    private void openLauncherSettingsMenu() {
        FrostedMenu.capture(this, () -> startActivityForResult(
                new Intent(this, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST));
    }

    /**
     * A full-screen playlist picture behind everything. Decoded once at the size CENTER_CROP shows, so it
     * costs a screen-sized bitmap (about 4 MB at 1080p), which is the price of a wallpaper on a 1 GB TV.
     * A picture over 4K is refused rather than decoded (#166); the plain colour stays.
     */
    private boolean showWallpaper(File file, boolean fadeIn) {
        try {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(file.getPath(), opts);
            int w = opts.outWidth, h = opts.outHeight;
            if (w <= 0 || h <= 0) return false;
            int sample = WallpaperSize.sampleSize(w, h, dm.widthPixels, dm.heightPixels);
            // The limit applies to what is decoded, so a 12 MP photo still works once it is sampled down.
            if (!WallpaperSize.accepted(w / sample, h / sample)) return false;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(w / sample, h / sample, dm.widthPixels, dm.heightPixels);
            if (scale != null) {
                opts.inScaled = true;
                opts.inDensity = scale[0];
                opts.inTargetDensity = scale[1];
            }
            opts.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;   // no alpha needed, half the memory
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(file.getPath(), opts);
            if (bmp == null) return false;
            android.widget.ImageView wall = new android.widget.ImageView(this);
            wall.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            wall.setImageBitmap(bmp);
            wall.setAlpha(fadeIn ? 0f : 1f);
            wallpaperLayer = wall;
            root.addView(wall, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (fadeIn) revealWallpaperLayer();
            return true;
        } catch (Exception | OutOfMemoryError e) {
            // A bad or huge picture must never take the home screen down; the plain colour stays.
            return false;
        }
    }

    private void showWallpaperItem(Config.WallpaperItem item, boolean fadeIn) {
        wallpaperLocationOverlay.setFocusable(!item.sourceUrl.isEmpty());
        wallpaperLocationOverlay.setClickable(!item.sourceUrl.isEmpty());
        wallpaperLocationOverlay.setOnClickListener(item.sourceUrl.isEmpty() ? null : v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(item.sourceUrl).buildUpon()
                        .appendQueryParameter("utm_source", "cleanyourtv")
                        .appendQueryParameter("utm_medium", "referral").build()));
            } catch (android.content.ActivityNotFoundException e) {
                android.widget.Toast.makeText(this, R.string.not_available, android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        wallpaperCredit.setText(item.photographer + " / Unsplash");
        wallpaperCredit.setVisibility(item.sourceUrl.isEmpty() ? View.GONE : View.VISIBLE);
        wallpaperLocationZh.setText(item.locationZh);
        wallpaperLocationEn.setText(item.locationEn);
        wallpaperLocationZh.setVisibility(item.locationZh.isEmpty() ? View.GONE : View.VISIBLE);
        wallpaperLocationEn.setVisibility(item.locationEn.isEmpty() ? View.GONE : View.VISIBLE);
        wallpaperLocationOverlay.setVisibility(!item.locationZh.isEmpty() || !item.locationEn.isEmpty()
                || !item.sourceUrl.isEmpty() ? View.VISIBLE : View.GONE);
        wallpaperHeaderShade.setVisibility(View.VISIBLE);
        if (updateDesktopLayout != null) grid.post(updateDesktopLayout);
        wallpaperFadeIn = fadeIn;
        if (item.video) showWallpaperVideo(item.file, fadeIn);
        else showWallpaper(item.file, fadeIn);
        updateAmbientVisibility();
    }

    private void showWallpaperVideo(File file, boolean fadeIn) {
        wallpaperVideoFile = file;
        TextureView video = new TextureView(this);
        wallpaperVideoView = video;
        wallpaperLayer = video;
        video.setAlpha(fadeIn ? 0f : 1f);
        video.setOpaque(false);
        video.setFocusable(false);
        if ("MiTV-ASTR0".equals(Build.MODEL)) {
            // Xiaomi's player leaves a ~10 px bottom strip on a full-height 1080p texture.
            // Crop that edge with a small uniform zoom, keeping the top edge in place.
            video.setPivotY(0f);
            video.setScaleX(1.01f);
            video.setScaleY(1.01f);
        }
        video.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                startWallpaperVideo(surface);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                if (video == wallpaperVideoView) releaseWallpaperVideo();
                wallpaperPlayerHandler.post(() -> {
                    if (wallpaperPlayback != null && wallpaperPlayback.texture == surface) {
                        releaseWallpaperPlayback(wallpaperPlayback);
                    }
                    surface.release();
                });
                // The player must detach before its texture is destroyed, also when a wallpaper
                // rotation has already replaced wallpaperVideoView with another view.
                return false;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        root.addView(video, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (video.isAvailable()) startWallpaperVideo(video.getSurfaceTexture());
    }

    private void startWallpaperVideo(SurfaceTexture texture) {
        TextureView video = wallpaperVideoView;
        File file = wallpaperVideoFile;
        Handler playerHandler = wallpaperPlayerHandler;
        if (!resumed || !hasWindowFocus() || sourceHandoffPending || wallpaperPlayerRequested
                || file == null || video == null
                || video.getVisibility() != View.VISIBLE || playerHandler == null) return;
        wallpaperPlayerRequested = true;
        long generation = ++wallpaperVideoGeneration;
        boolean fadeIn = wallpaperFadeIn;
        playerHandler.post(() -> {
            if (generation != wallpaperVideoGeneration) return;
            MediaPlayer player = new MediaPlayer();
            Surface surface = new Surface(texture);
            WallpaperPlayback playback = new WallpaperPlayback(player, surface, texture);
            // Publish on the same queue that releases it. onPause/source handoff can run before
            // a main-thread callback, and must still be able to release this preparing decoder.
            wallpaperPlayback = playback;
            try {
                player.setDataSource(file.getAbsolutePath());
                player.setSurface(surface);
                player.setVolume(0f, 0f);
                player.setOnPreparedListener(mp -> {
                    if (generation != wallpaperVideoGeneration) {
                        releaseWallpaperPlayback(playback);
                        return;
                    }
                    mp.setLooping(true);
                    if (resumed) mp.start();
                    handler.post(() -> {
                        if (generation == wallpaperVideoGeneration && video == wallpaperVideoView
                                && fadeIn && !isDestroyed()) revealWallpaperLayer();
                    });
                });
                player.setOnErrorListener((mp, what, extra) -> {
                    if (generation == wallpaperVideoGeneration) {
                        handler.post(() -> failWallpaperVideo(generation,
                                new IOException("MediaPlayer error " + what + "/" + extra)));
                    } else {
                        releaseWallpaperPlayback(playback);
                    }
                    return true;
                });
                if (generation != wallpaperVideoGeneration) {
                    releaseWallpaperPlayback(playback);
                    return;
                }
                player.prepareAsync();
            } catch (IOException | IllegalArgumentException | IllegalStateException e) {
                releaseWallpaperPlayback(playback);
                handler.post(() -> failWallpaperVideo(generation, e));
            }
        });
    }

    /** Called only on the media queue. A late callback must not clear a newer player's slot. */
    private void releaseWallpaperPlayback(WallpaperPlayback playback) {
        if (wallpaperPlayback == playback) wallpaperPlayback = null;
        playback.release();
    }

    private void failWallpaperVideo(long generation, Exception error) {
        if (generation != wallpaperVideoGeneration) return;
        android.util.Log.w("TvHome", "Could not play wallpaper video", error);
        releaseWallpaperVideo();
        if (wallpaperVideoView != null) wallpaperVideoView.setVisibility(View.GONE);
        updateAmbientVisibility();
        wallpaperLocationOverlay.setVisibility(View.GONE);
        wallpaperHeaderShade.setVisibility(View.GONE);
    }

    private void releaseWallpaperVideo() {
        releaseWallpaperVideo(null);
    }

    private void scheduleWallpaperVideoResume() {
        handler.removeCallbacks(resumeWallpaperVideo);
        if (!resumed || sourceHandoffPending) return;
        // Xiaomi's source popup can briefly return focus before the source Activity resumes.
        // Wait for that transition to settle instead of allocating another decoder mid-switch.
        handler.postDelayed(resumeWallpaperVideo, 300L);
    }

    private void releaseWallpaperVideo(Runnable afterRelease) {
        wallpaperVideoGeneration++;
        wallpaperPlayerRequested = false;
        Handler playerHandler = wallpaperPlayerHandler;
        if (playerHandler == null) return;
        playerHandler.post(() -> {
            WallpaperPlayback playback = wallpaperPlayback;
            if (playback != null) releaseWallpaperPlayback(playback);
            if (afterRelease != null) {
                handler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) afterRelease.run();
                });
            }
        });
    }

    private void revealWallpaperLayer() {
        View layer = wallpaperLayer;
        if (layer == null) return;
        layer.animate().cancel();
        layer.animate().alpha(1f).setDuration(720L).start();
        wallpaperFadeIn = false;
    }

    private void clearWallpaperLayer() {
        View layer = wallpaperLayer;
        if (layer == null) return;
        layer.animate().cancel();
        if (layer == wallpaperVideoView) releaseWallpaperVideo();
        if (layer instanceof android.widget.ImageView) {
            android.widget.ImageView image = (android.widget.ImageView) layer;
            Drawable drawable = image.getDrawable();
            if (drawable instanceof BitmapDrawable) {
                Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                image.setImageDrawable(null);
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
        }
        root.removeView(layer);
        wallpaperLayer = null;
        wallpaperVideoView = null;
        wallpaperVideoFile = null;
    }

    private int randomLocalWallpaperIndex() {
        SharedPreferences settings = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        String previous = settings.getString(LAST_LOCAL_WALLPAPER_KEY, "");
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < wallpaperItems.size(); i++) {
            if (!wallpaperItems.get(i).file.getAbsolutePath().equals(previous)) candidates.add(i);
        }
        // A single wallpaper still plays normally; otherwise avoid the last one, even after restart.
        return candidates.isEmpty() ? 0 : candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }

    private void showLocalWallpaper(int index, boolean fadeIn) {
        Config.WallpaperItem item = wallpaperItems.get(index);
        showWallpaperItem(item, fadeIn);
        getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE).edit()
                .putString(LAST_LOCAL_WALLPAPER_KEY, item.file.getAbsolutePath()).apply();
    }

    private void scheduleWallpaperSwitch() {
        handler.removeCallbacks(wallpaperSwitchTask);
        if (!resumed || sourceHandoffPending || (unsplashWallpapers == null && wallpaperItems.size() < 2)) return;
        int minutes = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE).getInt(
                Config.WALLPAPER_SWITCH_INTERVAL_KEY, Config.WALLPAPER_SWITCH_INTERVAL_DEFAULT_MINUTES);
        handler.postDelayed(wallpaperSwitchTask, Math.max(1, minutes) * 60_000L);
    }

    private void switchToNextWallpaper() {
        if (unsplashWallpapers != null) {
            requestUnsplashWallpaper();
            return;
        }
        if (!resumed || sourceHandoffPending || wallpaperItems.size() < 2 || wallpaperLayer == null) return;
        int next = randomLocalWallpaperIndex();
        View outgoing = wallpaperLayer;
        outgoing.animate().cancel();
        Runnable fadeAndReplace = () -> {
            if (!resumed || sourceHandoffPending || wallpaperLayer != outgoing) return;
            outgoing.animate().alpha(0f).setDuration(520L).withEndAction(() -> {
                if (!resumed || sourceHandoffPending || wallpaperLayer != outgoing) {
                    outgoing.setAlpha(1f);
                    return;
                }
                clearWallpaperLayer();
                showLocalWallpaper(next, true);
                scheduleWallpaperSwitch();
            }).start();
        };
        // Keep the texture attached AND visible until Xiaomi's decoder disconnects.
        // Hiding/removing it first can block release() while no surface consumes its frames.
        if (outgoing == wallpaperVideoView) releaseWallpaperVideo(fadeAndReplace);
        else fadeAndReplace.run();
    }

    private void requestUnsplashWallpaper() {
        if (!resumed) return;
        File current = unsplashWallpaper == null ? null : unsplashWallpaper.file;
        unsplashWallpapers.next(current, item -> {
            if (resumed && item == null && current == null) {
                android.widget.Toast.makeText(this, R.string.unsplash_load_failed, android.widget.Toast.LENGTH_LONG).show();
            }
            if (!resumed || item == null || item.file.equals(current)) {
                scheduleWallpaperSwitch();
                return;
            }
            Runnable show = () -> {
                if (!resumed) return;
                clearWallpaperLayer();
                unsplashWallpaper = item;
                showWallpaperItem(item, true);
                scheduleWallpaperSwitch();
            };
            if (wallpaperLayer == null) show.run();
            else wallpaperLayer.animate().alpha(0f).setDuration(520L).withEndAction(show).start();
        });
    }

    /** Home keeps the current app and scroll position, including repeated Home presses. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (openLauncherSettingsIfAsked(intent)) return;
        if (intent == null || !intent.hasCategory(Intent.CATEGORY_HOME)) return;
        if (reordering) endReorder();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, packageFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(packageReceiver, packageFilter);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (UnsplashWallpapers.selected(this) != (unsplashWallpapers != null)) {
            recreate();
            return;
        }
        resumed = true;
        if (unsplashWallpapers != null && unsplashWallpaper == null) requestUnsplashWallpaper();
        scheduleWallpaperSwitch();
        scheduleWallpaperVideoResume();
        // A festival that started or ended while Home was in the background: rebuild with or without it.
        if (festive != festival.active(LocalDate.now())) {
            recreate();
            return;
        }
        promptsPaused = false;
        if (rebuildOnResume) {
            tilesReady = false;
            reloadApps(true);
        }
        rebuildOnResume = false;
        updateGreeting();
        updateWifiLabel();
        updateInputsButton();
        if (showStats) startStats();
        sky.update();
        handler.postDelayed(minuteTick, MINUTE_MS);
        if (festive && diya != null) {
            diya.start();
            LocalDate today = LocalDate.now();
            if (!reducedMotion && !today.equals(lastPetalShower)) {
                lastPetalShower = today;
                handler.postDelayed(this::playPetalShower, 450);
            }
        }
        scheduleIdleTimeout();
        runPendingSettingsAction();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != LAUNCHER_SETTINGS_REQUEST || resultCode != RESULT_OK) return;
        pendingSettingsAction = data == null ? null : data.getStringExtra(LauncherSettingsActivity.EXTRA_MENU_ACTION);
        if (data != null && data.getBooleanExtra(LauncherSettingsActivity.EXTRA_LAYOUT_CHANGED, false)) {
            recreate();
        } else {
            scheduleWallpaperSwitch();
            scheduleIdleTimeout();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString(LauncherSettingsActivity.EXTRA_MENU_ACTION, pendingSettingsAction);
        super.onSaveInstanceState(state);
    }

    private void runPendingSettingsAction() {
        if (pendingSettingsAction == null || !resumed || !hasWindowFocus()) return;
        String action = pendingSettingsAction;
        pendingSettingsAction = null;
        // Wait for the resumed/recreated grid to finish restoring its focus before opening a tool.
        grid.post(() -> {
            switch (action) {
                case LauncherSettingsActivity.MENU_TV_SETTINGS: openSystemSettingsFromPanel(); break;
                case LauncherSettingsActivity.MENU_MODULE_CARDS: showModuleCards(); break;
                case LauncherSettingsActivity.MENU_REORDER: toggleReorder(); break;
            }
        });
    }

    /** Rebuilds the tiles (and the module cards), then puts focus back where it was. */
    private void reloadApps(boolean animate) {
        cancelPendingFocusScroll();
        RecyclerView.ViewHolder footer = grid.findViewHolderForAdapterPosition(adapter.appCount());
        final boolean restoreLibrary = adapter.isLibraryAt(adapter.appCount()) && footer != null
                && footer.itemView.findViewById(R.id.btnLibrary) != null
                && footer.itemView.findViewById(R.id.btnLibrary).hasFocus();
        // Capture the app before rebinding can move focus and overwrite its key.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        final boolean restoreFocus = appLibrary == null && (animate || grid.hasFocus());
        if (restoreFocus) {
            glassShown = false;
            glass.setAlpha(0f);
            heroShown = false;
            heroName.setAlpha(0f);
            ambient.setAlpha(0f);
        }
        reloadTiles();
        if (animate && animations && !reducedMotion) grid.scheduleLayoutAnimation();

        if (restoreFocus) {
            // Keep a focused footer at the end even when the app count changes.
            if (restoreLibrary) grid.post(this::focusLibrary);
            else restoreFocus();
        } else {
            // A package change must not steal focus from a top button or the Inputs popup.
            int pos = adapter.positionOf(returnKey);
            lastFocused = Math.max(0, Math.min(pos >= 0 ? pos : returnSlot, adapter.appCount() - 1));
            lastFocusedKey = adapter.keyAt(lastFocused);
            if (pos < 0) hideHero();
            // A newly installed app may have brought a card with it.
            tilesReady = true;
            showCardPrompt();
        }
    }

    /**
     * Rebuilds the tiles; the module cards the owner chose to show stand in for their app's tile.
     * Every step into the card code runs under CardFeature: if it fails, the tiles are the ordinary
     * ones and cards stay off for this process.
     */
    private void reloadTiles() {
        if (reordering) endReorder();   // an app installed or removed while reordering: keep the order so far
        // Read these before reload(): rebinding can move focus to the first tile and overwrite them.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        final List<Cards.Card> none = Collections.emptyList();
        cards = moduleCards ? CardFeature.run(() -> Cards.discover(this, hiddenApps, Cards.load(Cards.storeFile(this))), none) : none;
        adapter.reload(cards.isEmpty() ? none : CardFeature.run(() -> Cards.shown(cards), none));
        lastFocusedKey = returnKey;
        lastFocused = returnSlot;
    }

    /**
     * Return to the app we left from, or the same slot if that app is gone. Always refocus: after
     * reload() the view that holds focus may no longer show the app it had.
     */
    private void restoreFocus() {
        final boolean returnToLibrary = libraryFocusPending;
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        grid.post(() -> {
            int pos = adapter.positionOf(returnKey);
            if (returnToLibrary || libraryFocusPending) focusLibrary();
            else if (pendingDesktopScroll != null) {
                int scroll = pendingDesktopScroll;
                pendingDesktopScroll = null;
                ((GridLayoutManager) grid.getLayoutManager()).scrollToPositionWithOffset(0, -scroll);
                refocusAfterLayout(pos >= 0 ? pos : returnSlot);
            } else focusTile(pos >= 0 ? pos : returnSlot);
            tilesReady = true;
            showCardPrompt();
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        sourceHandoffPending = false;
        sourceHandoffLostFocus = false;
        stopHdmiSignalMonitor();
        handler.removeCallbacks(resumeWallpaperVideo);
        handler.removeCallbacks(wallpaperSwitchTask);
        if (wallpaperLayer != null) {
            wallpaperLayer.animate().cancel();
            wallpaperLayer.setAlpha(1f);
        }
        handler.removeCallbacks(idleTimeout);
        leaveIdleMode(false);
        releaseWallpaperVideo();
        endReorder();   // Home or another app while reordering keeps the order so far
        stopAmbientAnimation();
        heroName.animate().cancel();
        ambient.animate().cancel();
        handler.removeCallbacks(minuteTick);
        stopStats();
        if (diya != null) diya.stop();
        cancelPendingFocusScroll();
        // Nothing of ours stays on screen over another app; an undecided prompt simply returns next time.
        if (cardPrompt != null) cardPrompt.dismiss();
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (idleMode) leaveIdleMode(true);
        scheduleIdleTimeout();
    }

    private void scheduleIdleTimeout() {
        handler.removeCallbacks(idleTimeout);
        if (!resumed) return;
        int seconds = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE)
                .getInt(Config.IDLE_TIMEOUT_KEY, Config.IDLE_TIMEOUT_DEFAULT_SECONDS);
        if (seconds > 0) handler.postDelayed(idleTimeout, seconds * 1000L);
    }

    private void enterIdleMode() {
        if (idleMode || !resumed) return;
        idleMode = true;
        wallpaperLocationOverlay.setClipBounds(null);
        idlePositionIndex = -1;
        allowIdleClockOverflow(true);
        for (int i = 0; i < idleFadeViews.length; i++) {
            View view = idleFadeViews[i];
            idleFadeAlphas[i] = view.getAlpha();
            view.animate().cancel();
            view.animate().alpha(0f).setDuration(600).start();
        }
        idlePositionIndex = 0;
        boolean[] corners = IDLE_CORNERS[idlePositionIndex];
        animateIdlePosition(corners[0], corners[1], corners[2], corners[3]);
        handler.postDelayed(idleShift, IDLE_SHIFT_MS);
    }

    private void leaveIdleMode(boolean animate) {
        if (!idleMode) return;
        idleMode = false;
        idlePositionIndex = -1;
        handler.removeCallbacks(idleShift);
        for (int i = 0; i < idleFadeViews.length; i++) {
            View view = idleFadeViews[i];
            view.animate().cancel();
            if (animate) view.animate().alpha(idleFadeAlphas[i]).setDuration(420).start();
            else view.setAlpha(idleFadeAlphas[i]);
        }
        for (int i = 0; i < idleClockViews.length; i++) {
            View view = idleClockViews[i];
            view.animate().cancel();
            if (animate) {
                if (i == idleClockViews.length - 1) {
                    view.animate().translationX(idleClockBaseX[i]).translationY(idleClockBaseY[i])
                            .setDuration(420).withEndAction(this::allowIdleClockOverflowAfterRestore).start();
                } else {
                    view.animate().translationX(idleClockBaseX[i]).translationY(idleClockBaseY[i])
                            .setDuration(420).start();
                }
            } else {
                view.setTranslationX(idleClockBaseX[i]);
                view.setTranslationY(idleClockBaseY[i]);
            }
        }
        wallpaperLocationOverlay.animate().cancel();
        wallpaperLocationZh.setGravity(wallpaperLocationZhBaseGravity);
        wallpaperLocationEn.setGravity(wallpaperLocationEnBaseGravity);
        wallpaperCredit.setGravity(wallpaperLocationEnBaseGravity);
        wallpaperLocationOverlay.setTranslationX(wallpaperLocationBaseX);
        updateWallpaperLocationPosition();
        if (!animate) allowIdleClockOverflow(false);
    }

    private void saveDesktopScroll() {
        getSharedPreferences("desktop_position", MODE_PRIVATE).edit()
                .putInt("scroll", wallpaperScrollOffset).apply();
    }

    /** Caption and apps share a content origin; scrolling preserves their measured gap. */
    private void updateWallpaperLocationPosition() {
        if (grid == null) return;
        GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
        View first = lm.findViewByPosition(0);
        if (first != null) wallpaperScrollOffset = grid.getPaddingTop() - lm.getDecoratedTop(first);
        if (wallpaperLocationOverlay.getVisibility() != View.VISIBLE) return;
        Rect viewport = new Rect(0, 0, grid.getWidth(), grid.getHeight());
        root.offsetDescendantRectToMyCoords(grid, viewport);
        float contentTop = viewport.top + grid.getPaddingTop() - wallpaperScrollOffset;
        wallpaperLocationBaseY = contentTop - wallpaperLocationOverlay.getTop()
                - wallpaperLocationOverlay.getHeight() - Math.round(24 * density)
                - (heroName != null && heroName.getVisibility() != View.GONE && dockRow
                   ? heroName.getMeasuredHeight() + Math.round(40 * density) : 0);
        if (idleMode) return;
        wallpaperLocationOverlay.animate().cancel();
        wallpaperLocationOverlay.setTranslationY(wallpaperLocationBaseY);
        int clippedTop = Math.max(0, Math.min(wallpaperLocationOverlay.getHeight(),
                Math.round(viewport.top - wallpaperLocationOverlay.getY())));
        wallpaperLocationOverlay.setClipBounds(new Rect(0, clippedTop,
                wallpaperLocationOverlay.getWidth(), wallpaperLocationOverlay.getHeight()));
    }

    private void animateIdlePosition(boolean clockRight, boolean clockBottom,
                                     boolean placeRight, boolean placeBottom) {
        Rect clockBounds = idleClockBounds();
        if (clockBounds == null || root.getWidth() == 0 || root.getHeight() == 0) return;
        int margin = Math.round(48 * density);
        float clockX = clockRight ? root.getWidth() - margin - clockBounds.width() : margin;
        float clockY = clockBottom ? root.getHeight() - margin - clockBounds.height() : margin;
        animateViewsBy(idleClockViews, clockX - clockBounds.left, clockY - clockBounds.top, 1200);

        if (wallpaperLocationOverlay.getVisibility() != View.VISIBLE
                || wallpaperLocationOverlay.getWidth() == 0 || wallpaperLocationOverlay.getHeight() == 0) return;
        int locationGravity = placeRight ? Gravity.RIGHT : wallpaperLocationZhBaseGravity;
        wallpaperLocationZh.setGravity(locationGravity);
        wallpaperLocationEn.setGravity(placeRight ? Gravity.RIGHT : wallpaperLocationEnBaseGravity);
        wallpaperCredit.setGravity(placeRight ? Gravity.RIGHT : wallpaperLocationEnBaseGravity);
        Rect placeBounds = viewBoundsInRoot(wallpaperLocationOverlay);
        float placeX = placeRight ? root.getWidth() - margin - placeBounds.width() : margin;
        float placeY = placeBottom ? root.getHeight() - margin - placeBounds.height() : margin;
        wallpaperLocationOverlay.animate().cancel();
        wallpaperLocationOverlay.animate()
                .translationX(wallpaperLocationOverlay.getTranslationX() + placeX - placeBounds.left)
                .translationY(wallpaperLocationOverlay.getTranslationY() + placeY - placeBounds.top)
                .setDuration(1200).start();
    }

    private void animateViewsBy(View[] views, float dx, float dy, long duration) {
        for (View view : views) {
            view.animate().cancel();
            view.animate().translationX(view.getTranslationX() + dx)
                    .translationY(view.getTranslationY() + dy).setDuration(duration).start();
        }
    }

    private Rect idleClockBounds() {
        Rect bounds = new Rect();
        boolean found = false;
        for (View view : idleClockViews) {
            if (view.getVisibility() != View.VISIBLE || view.getWidth() == 0 || view.getHeight() == 0) continue;
            Rect part = view instanceof TextView ? textBoundsInRoot((TextView) view) : viewBoundsInRoot(view);
            if (part == null || part.isEmpty()) continue;
            if (found) bounds.union(part);
            else {
                bounds.set(part);
                found = true;
            }
        }
        return found ? bounds : null;
    }

    private Rect textBoundsInRoot(TextView view) {
        Layout layout = view.getLayout();
        if (layout == null || view.getText().length() == 0) return null;
        int[] viewLocation = new int[2];
        int[] rootLocation = new int[2];
        view.getLocationOnScreen(viewLocation);
        root.getLocationOnScreen(rootLocation);
        float left = Float.MAX_VALUE;
        float right = Float.MIN_VALUE;
        for (int line = 0; line < layout.getLineCount(); line++) {
            left = Math.min(left, viewLocation[0] + view.getCompoundPaddingLeft() + layout.getLineLeft(line));
            right = Math.max(right, viewLocation[0] + view.getCompoundPaddingLeft() + layout.getLineRight(line));
        }
        int top = viewLocation[1] + view.getCompoundPaddingTop() + layout.getLineTop(0);
        int bottom = viewLocation[1] + view.getCompoundPaddingTop() + layout.getLineBottom(layout.getLineCount() - 1);
        return new Rect(Math.round(left - rootLocation[0]), top - rootLocation[1],
                Math.round(right - rootLocation[0]), bottom - rootLocation[1]);
    }

    private Rect viewBoundsInRoot(View view) {
        int[] viewLocation = new int[2];
        int[] rootLocation = new int[2];
        view.getLocationOnScreen(viewLocation);
        root.getLocationOnScreen(rootLocation);
        int left = viewLocation[0] - rootLocation[0];
        int top = viewLocation[1] - rootLocation[1];
        return new Rect(left, top, left + view.getWidth(), top + view.getHeight());
    }

    private void allowIdleClockOverflow(boolean allow) {
        if (allow) {
            idleClipGroups.clear();
            idleClipChildrenDefaults.clear();
            idleClipToPaddingDefaults.clear();
            for (View view : idleClockViews) {
                ViewParent parent = view.getParent();
                while (parent instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) parent;
                    if (!idleClipGroups.contains(group)) {
                        idleClipGroups.add(group);
                        idleClipChildrenDefaults.add(group.getClipChildren());
                        idleClipToPaddingDefaults.add(group.getClipToPadding());
                        group.setClipChildren(false);
                        group.setClipToPadding(false);
                    }
                    if (group == root) break;
                    parent = group.getParent();
                }
            }
        } else {
            for (int i = 0; i < idleClipGroups.size(); i++) {
                idleClipGroups.get(i).setClipChildren(idleClipChildrenDefaults.get(i));
                idleClipGroups.get(i).setClipToPadding(idleClipToPaddingDefaults.get(i));
            }
            idleClipGroups.clear();
            idleClipChildrenDefaults.clear();
            idleClipToPaddingDefaults.clear();
        }
    }

    private void allowIdleClockOverflowAfterRestore() {
        allowIdleClockOverflow(false);
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(packageReceiver);
        rebuildOnResume = true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        handler.removeCallbacks(resumeWallpaperVideo);
        if (!hasFocus && sourceHandoffPending) sourceHandoffLostFocus = true;
        if (hasFocus) {
            if (sourceHandoffPending && sourceHandoffLostFocus) finishSourceHandoff();
            else scheduleWallpaperVideoResume();
            startHdmiSignalMonitor();
            runPendingSettingsAction();
            if (libraryFocusPending && appLibrary == null) focusLibrary();
            showCardPrompt();
        }
    }

    @Override
    protected void onDestroy() {
        getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(layoutChoicesListener);
        if (unsplashWallpapers != null) unsplashWallpapers.close();
        handler.removeCallbacks(wallpaperSwitchTask);
        handler.removeCallbacks(resumeWallpaperVideo);
        stopHdmiSignalMonitor();
        releaseWallpaperVideo();
        super.onDestroy();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim != null) tim.unregisterCallback(inputCallback);
        if (cm != null) {
            cm.unregisterNetworkCallback(networkCallback);
            cm.unregisterNetworkCallback(vpnCallback);
        }
    }

    /**
     * A Settings button sent as a keycode (settings_key_keycodes, e.g. 83 on TCL Google TV remotes) opens the same
     * thing HomeKeyService would. While that service runs it consumes the key first; without it (not enabled,
     * or switched off by a force-stop) the stock launcher that used to handle the key is gone, and the button did
     * nothing even on Home.
     */
    private boolean handleSettingsKey(KeyEvent event) {
        boolean settingsKey = event.getKeyCode() == KeyEvent.KEYCODE_SETTINGS;
        for (int code : settingsKeycodes) {
            if (event.getKeyCode() == code) settingsKey = true;
        }
        if (!settingsKey) return false;
        // Xiaomi marks delivered MENU events as canceled. Open on the first press instead
        // of discarding the release; repeats and key-up are consumed without opening twice.
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (settingsKeyPanel) openLauncherSettingsMenu();
            else open(systemIntent(Settings.ACTION_SETTINGS));
        }
        return true;
    }

    // ---- reorder ---------------------------------------------------------------------------------

    /** Blue the glass turns while reorder mode is on. */
    private static final int REORDER_ACCENT = 0xFF6EC1FF;

    /**
     * Reorder mode (top-bar button). While it is on, every key comes here first:
     * - nothing carried: arrows move focus as usual; OK on a tile picks it up instead of opening the app;
     *   Back ends the mode and saves the order.
     * - a tile carried: arrows move it; Back (or OK) puts it down and the mode stays on for the next one.
     * Other keys (volume, Home) pass through; leaving the launcher ends the mode and saves.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (handleSettingsKey(event)) return true;
        if (!reordering) return super.dispatchKeyEvent(event);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        if (movingKey != null) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) moveBy(code);
                    return true;
                default:
                    if (ok || back) {
                        if (!down) drop();
                        return true;
                    }
                    return super.dispatchKeyEvent(event);
            }
        }
        if (back) {
            if (!down) endReorder();
            return true;
        }
        int pos = focusedTilePosition();
        if (ok && pos >= 0) {
            if (!down) pickUp(pos);
            return true;   // never opens the app while reordering
        }
        return super.dispatchKeyEvent(event);   // arrows navigate; OK on a top-bar pill works as usual
    }

    /** Adapter position of the focused tile, or -1 when focus is not on a tile. */
    private int focusedTilePosition() {
        View f = getCurrentFocus();
        if (f == null || f.getId() != R.id.card || !(f.getParent() instanceof View)) return -1;
        return grid.getChildAdapterPosition((View) f.getParent());
    }

    /** The reorder button: turns the mode on (focus goes back to the last tile), or off again. */
    private void toggleReorder() {
        if (reordering) {
            endReorder();
            return;
        }
        if (adapter.movableCount() < 2) return;
        adapter.setReordering(true);
        if (adapter.hasEmptySlots()) reloadTiles();   // every position must hold a tile that can move
        reordering = true;
        orderAtStart = adapter.movableKeys();
        glass.setAccent(REORDER_ACCENT);
        btnReorder.setActivated(true);
        focusTile(Math.max(0, Math.min(lastFocused, adapter.movableCount() - 1)));
        Toast.makeText(this, R.string.reorder_hint, Toast.LENGTH_LONG).show();
    }

    private void pickUp(int pos) {
        if (pos >= adapter.movableCount()) return;   // the "Default home" tile stays put
        movingKey = adapter.keyAt(pos);
        dimOthers();
    }

    /** Puts the carried tile down where it is; the mode stays on. */
    private void drop() {
        movingKey = null;
        dimOthers();
    }

    /** While a tile is carried, every other tile is dimmed so the carried one stands out; otherwise all are full. */
    private void dimOthers() {
        for (int i = 0; i < grid.getChildCount(); i++) {
            View item = grid.getChildAt(i);
            int pos = grid.getChildAdapterPosition(item);
            boolean carried = movingKey != null && movingKey.equals(adapter.keyAt(pos));
            item.setAlpha(movingKey == null || carried ? 1f : 0.45f);
        }
    }

    /** Ends the mode and saves the order if it changed since the mode started. */
    private void endReorder() {
        if (!reordering) return;
        drop();
        reordering = false;
        adapter.setReordering(false);
        glass.setAccent(festive ? festival.accentColor() : 0);
        btnReorder.setActivated(false);
        List<String> keys = adapter.movableKeys();
        List<String> before = orderAtStart;
        orderAtStart = null;
        if (!keys.equals(before)) {
            Order order = new Order(Order.dockKey(dockApps), keys);
            if (Order.save(Order.file(this), order)) {
                adapter.setSavedOrder(Order.ranks(order, dockApps));
            } else {
                Toast.makeText(this, R.string.reorder_not_saved, Toast.LENGTH_SHORT).show();
            }
        }
        if (fillDockLeavesSlots) reloadTiles();   // the empty dock slots left out while reordering come back
    }

    /**
     * Moves the carried tile one step. Left and Right wrap across rows, like a list; Up and Down move a whole row,
     * and Down into a short last row lands on its last tile. Nothing moves past either end or up into the top bar.
     */
    private void moveBy(int keyCode) {
        int from = adapter.positionOf(movingKey);
        int n = adapter.movableCount();
        if (from < 0 || from >= n) {
            drop();
            return;
        }
        int to;
        // rtl_app_grid (Hebrew) mirrors the grid: position 0 is on the right, so Left moves towards the end.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) to = rtlAppGrid ? from + 1 : from - 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) to = rtlAppGrid ? from - 1 : from + 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) to = from - COLUMNS;
        else if (from + COLUMNS < n) to = from + COLUMNS;
        else to = from / COLUMNS < (n - 1) / COLUMNS ? n - 1 : from;
        if (to < 0 || to >= n || to == from) return;
        keepScroll(() -> adapter.move(from, to));
        refocusAfterLayout(to);
    }

    /**
     * Applies an adapter change without the grid jumping. After a move the layout manager anchors on the focused
     * tile, keeping it at its old place on screen and shifting every other row; pinning the first visible row at its
     * current offset as the next layout's anchor keeps the scroll where it was. onTileFocused still scrolls
     * afterwards if the moved tile itself ends up off screen.
     */
    private void keepScroll(Runnable change) {
        GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
        int first = lm.findFirstVisibleItemPosition();
        View firstView = first != RecyclerView.NO_POSITION ? lm.findViewByPosition(first) : null;
        int offset = firstView != null ? lm.getDecoratedTop(firstView) - grid.getPaddingTop() : 0;
        change.run();
        if (firstView != null) lm.scrollToPositionWithOffset(first, offset);
    }

    /**
     * Once the grid has applied the change, put the glass (and focus, if the move dropped it) on the tile at pos.
     * The grid has a fixed size, so it applies adapter changes on the next animation frame rather than in a layout
     * pass; until then it cannot find the tile by position. Wait frame by frame (at most 10) for that. No focus
     * change fires for a moved tile, so focusTile's already-focused path calls onTileFocused itself.
     */
    private void refocusAfterLayout(int pos) {
        grid.postOnAnimation(new Runnable() {
            int frames;

            @Override
            public void run() {
                if ((grid.hasPendingAdapterUpdates() || grid.isLayoutRequested()) && ++frames < 10) {
                    grid.postOnAnimation(this);
                    return;
                }
                focusTile(pos);
                dimOthers();   // views that came into view or were rebound during the move
            }
        });
    }

    @Override
    public void onBackPressed() {
        // Home screen: Back goes nowhere.
    }

    // ---- glass highlight -------------------------------------------------------------------------

    @Override
    public void onLibraryRequested() {
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
        libraryFocusPending = false;
        appLibrary = new AppLibraryDialog(this, animations, reducedMotion, adapter::containsPackage, () -> reloadApps(false), () -> {
            appLibrary = null;
            openPopup = null;
            libraryFocusPending = true;
            grid.post(() -> {
                if (libraryFocusPending && appLibrary == null && hasWindowFocus() && !isFinishing()) focusLibrary();
            });
        });
        openPopup = appLibrary.popup;
        appLibrary.show();
    }

    @Override
    public void onTileFocused(int position, View card) {
        lastFocused = position;
        lastFocusedKey = adapter.keyAt(position);
        // Save when focus settles on an app: a TV may kill Home without calling onPause.
        getSharedPreferences("desktop_position", MODE_PRIVATE).edit()
                .putString("app", lastFocusedKey).putInt("slot", lastFocused).apply();
        // Tile rect in root coordinates, using layout positions (ignores the scale animation).
        Rect r = new Rect(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        float pad = 6f * density;        // matches GlassView's rim inset
        float scale = adapter.focusScale();
        float w = card.getWidth() * scale + 2 * pad;
        float h = card.getHeight() * scale + 2 * pad;
        float x = r.exactCenterX() - w / 2f;
        float y = r.exactCenterY() - h / 2f - (advancedEffects ? 4f * density : 0f);

        ViewGroup.LayoutParams lp = glass.getLayoutParams();
        if (lp.width != (int) w || lp.height != (int) h) {
            lp.width = (int) w;
            lp.height = (int) h;
            glass.setLayoutParams(lp);
            // GlassView draws its slab inset by pad, i.e. exactly over the zoomed tile: same corners as the tile.
            glass.setRadius(AppAdapter.cornerRadius(card.getWidth(), density) * scale);
        }
        glassTargetX = x;
        glassTargetY = y;
        if (!glassShown) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
            if (animations) glass.animate().alpha(1f).setDuration(reducedMotion ? 100 : 180).start();
            else glass.setAlpha(1f);
            glassShown = true;
        } else if (!animations) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
        } else {
            springX.animateToFinalPosition(x);
            springY.animateToFinalPosition(y - glassScrollShift);
        }
        View item = (View) card.getParent();
        if (position < COLUMNS) {
            // Returning to the first row restores the background showcase space in either layout.
            int decoratedTop = item.getTop() - (dockRow ? (int) (6 * density) : 0);
            int dy = decoratedTop - grid.getPaddingTop();
            // A 1px mismatch used to start a scroll on every dock move. Only scroll when the row is
            // actually off; reduced motion does it in one jump so it does not fight the highlight.
            boolean scroll = Math.abs(dy) > (int) (8 * density);
            if (scroll) {
                if (!animations || reducedMotion) grid.scrollBy(0, dy);
                else grid.smoothScrollBy(0, dy);
            }
            if (dockRow) showHero(position, scroll ? r.top - dy : r.top);
            else showGlowOnly(position);
        } else {
            // A plain grid (dock_row false) has no dock to carry the glow, so it follows every tile there.
            if (dockRow) hideHero();
            else showGlowOnly(position);
            // Scroll just enough so the whole glass (not only the tile) is visible.
            Rect want = new Rect(0, -(int) pad * 2, item.getWidth(), item.getHeight() + (int) pad);
            grid.requestChildRectangleOnScreen(item, want, reducedMotion);
        }
    }

    // ---- top shelf -------------------------------------------------------------------------------

    private void showHero(int position, float dockTopInRoot) {
        String label = adapter.labelAt(position);
        int color = adapter.ambientColorAt(position);
        float y = dockTopInRoot - 14 * density - 26 * density - heroName.getHeight();
        boolean changed = !label.contentEquals(heroName.getText());

        if (!animations || reducedMotion) {
            // Snap the shelf instead of sliding and fading it: each of those frames repaints the
            // full-screen panel, and this switch exists for the GPUs that cannot afford it.
            heroName.animate().cancel();
            ambient.animate().cancel();
            heroName.setText(label);
            heroName.setY(y);
            heroName.setTranslationX(0f);
            heroName.setAlpha(1f);
            setAmbient(color);
            if (!animations) {
                ambient.setAlpha(1f);
                heroShown = true;
            } else if (!heroShown) {
                ambient.setAlpha(0f);
                ambient.animate().alpha(1f).setDuration(160).start();
                heroShown = true;
            }
            return;
        }

        if (!heroShown) {
            stopAmbientAnimation();
            heroName.animate().cancel();
            ambient.animate().cancel();
            heroName.setText(label);
            heroName.setY(y);
            heroName.setTranslationX(0f);
            heroName.animate().alpha(1f).setDuration(260).start();
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(600).start();
            heroShown = true;
        } else if (changed) {
            if (advancedEffects) heroName.animate().cancel();
            heroName.animate().alpha(0f).translationX(-12 * density).setDuration(120).withEndAction(() -> {
                heroName.setText(label);
                heroName.setY(y);
                heroName.setTranslationX(12 * density);
                heroName.animate().alpha(1f).translationX(0f).setDuration(200).start();
            }).start();
            if (advancedEffects) {
                transitionAmbient(color);
            } else if (color != ambientColor) {
                ambient.animate().alpha(0.35f).setDuration(200).withEndAction(() -> {
                    setAmbient(color);
                    ambient.animate().alpha(1f).setDuration(500).start();
                }).start();
            }
        } else {
            heroName.setY(y);
        }
    }

    /** The app-coloured backdrop belongs only to the plain desktop, never over wallpaper. */
    private void updateAmbientVisibility() {
        // Wallpapers are loaded before the ambient view is bound during onCreate.
        if (ambient == null) return;
        boolean hasWallpaper = wallpaperLayer != null && wallpaperLayer.getVisibility() == View.VISIBLE;
        if (hasWallpaper) {
            stopAmbientAnimation();
            ambient.animate().cancel();
        }
        ambient.setVisibility(hasWallpaper ? View.GONE : View.VISIBLE);
    }

    /**
     * The glow used to be a full-screen radial GradientDrawable. On Android 10 that drawable is
     * drawn on the CPU, so fading it for half a second redrew 1920×1080 every frame and the
     * highlight looked like it was running at a few frames per second. A small bitmap stretched
     * over the screen is one texture. It is painted once in white and tinted with the app's colour,
     * so changing apps neither repaints it on the CPU (about 11 ms) nor uploads it again.
     */
    private void setAmbient(int color) {
        if (ambient.getVisibility() != View.VISIBLE) return;
        if (color == ambientColor && ambient.getBackground() != null) return;
        ambientColor = color;
        BitmapDrawable glow = (BitmapDrawable) ambient.getBackground();
        if (glow == null) {
            int w = 480;
            int h = 270;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new RadialGradient(
                    w * 0.32f, h * 0.42f, w * 0.62f,
                    new int[]{0x5CFFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            glow = new BitmapDrawable(getResources(), bmp);
            glow.setGravity(Gravity.FILL);
            ambient.setBackground(glow);
        }
        // The default tint mode, SRC_IN, keeps the mask's alpha and takes the colour from the tint.
        glow.setTint(0xFF000000 | color);
    }

    private void transitionAmbient(int color) {
        // A rapid focus change continues from the colour actually displayed on screen.
        stopAmbientAnimation();
        ambient.animate().cancel();
        if (color == ambientColor) {
            ambient.animate().alpha(1f).setDuration(180).start();
            return;
        }
        ambient.animate().alpha(1f).setDuration(180).start();
        ambientAnimator = ValueAnimator.ofObject(new ArgbEvaluator(), ambientColor, color);
        ambientAnimator.setDuration(360);
        ambientAnimator.addUpdateListener(animation -> setAmbient((int) animation.getAnimatedValue()));
        ambientAnimator.start();
    }

    private void stopAmbientAnimation() {
        if (ambientAnimator != null) {
            ambientAnimator.cancel();
            ambientAnimator = null;
        }
    }

    /**
     * dock_row false: the glow behind the grid takes the focused tile's colour; the big name above the dock does not
     * show (every tile has its name underneath).
     */
    private void showGlowOnly(int position) {
        int color = adapter.ambientColorAt(position);
        stopAmbientAnimation();
        heroName.animate().cancel();
        ambient.animate().cancel();
        heroName.setAlpha(0f);
        heroShown = false;
        if (!animations || reducedMotion) {
            setAmbient(color);
            ambient.setAlpha(1f);
            return;
        }
        if (color == ambientColor && ambient.getBackground() != null) {
            ambient.animate().alpha(1f).setDuration(300).start();
            return;
        }
        // The same dip-and-swap as the dock's top shelf.
        ambient.animate().alpha(0.35f).setDuration(ambient.getAlpha() > 0.35f ? 200 : 0).withEndAction(() -> {
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(500).start();
        }).start();
    }

    private void hideHero() {
        if (!heroShown) return;
        stopAmbientAnimation();
        heroName.animate().cancel();
        ambient.animate().cancel();
        heroShown = false;
        if (animations) {
            heroName.animate().alpha(0f).setDuration(reducedMotion ? 100 : 160).start();
            ambient.animate().alpha(0f).setDuration(reducedMotion ? 140 : 300).start();
        } else {
            heroName.setAlpha(0f);
            ambient.setAlpha(0f);
        }
    }

    private void hideGlass() {
        if (!glassShown) return;
        glassShown = false;
        glass.animate().cancel();
        if (animations) glass.animate().alpha(0f).setDuration(160).start();
        else glass.setAlpha(0f);
    }

    // ---- optional system stats (config.xml show_stats) --------------------------------------------

    /** Background reader. Started only while Home is resumed and show_stats is on. */
    private HandlerThread statsThread;
    /** The current run's handler; a run whose handler is no longer this one stops (volatile: read off-thread). */
    private volatile Handler statsBg;

    private void startStats() {
        if (statsThread != null) return;
        stats.setVisibility(View.VISIBLE);
        cpuTotalPrev = -1;
        idlePrev = -1;
        procStatDead = false;
        statsThread = new HandlerThread("stats");
        statsThread.start();
        // Each start gets its own handler, held by its task: stopStats on the main thread can clear the field
        // at any moment without the reader tripping over it.
        Handler bg = new Handler(statsThread.getLooper());
        statsBg = bg;
        bg.post(new Runnable() {
            @Override
            public void run() {
                if (statsBg != bg) return;
                String line = readStatsLine();
                handler.post(() -> {
                    if (showStats && stats != null && statsBg == bg) stats.setText(line);
                });
                if (statsBg == bg) bg.postDelayed(this, STATS_MS);
            }
        });
    }

    private void stopStats() {
        if (statsThread == null) return;
        statsBg.removeCallbacksAndMessages(null);
        statsThread.quit();
        statsThread = null;
        statsBg = null;
        stats.setVisibility(View.GONE);
    }

    /** One quiet line, e.g. "CPU 8%  ·  Memory 430 MB free  ·  Storage 3.1 GB free". Runs off the main thread. */
    private String readStatsLine() {
        int cpu = cpuPercent();
        if (cpu < 0) {
            try {
                Thread.sleep(200);             // second sample, so the first line already has a CPU figure
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "";
            }
            cpu = cpuPercent();
        }
        StringBuilder line = new StringBuilder(cpu >= 0
                ? getString(R.string.stats_cpu, cpu) : getString(R.string.stats_cpu_unknown));
        long mem = memAvailableMb();
        if (mem >= 0) line.append("  ·  ").append(getString(R.string.stats_memory, mem));
        String free = formatGb(Environment.getDataDirectory().getFreeSpace());
        if (!free.isEmpty()) line.append("  ·  ").append(getString(R.string.stats_storage, free));
        return line.toString();
    }

    // -1: need another sample. -2: this source cannot be read (Android 9 hides /proc/stat from apps).
    private static final int CPU_UNREADABLE = -2;
    private long cpuTotalPrev = -1, cpuIdlePrev = -1;
    private boolean procStatDead;
    private long idlePrev = -1, wallPrev = -1;

    private int cpuPercent() {
        if (!procStatDead) {
            int fromStat = cpuFromProcStat();
            if (fromStat != CPU_UNREADABLE) return fromStat;
            procStatDead = true;
            idlePrev = -1;
        }
        return cpuFromIdle();
    }

    private int cpuFromProcStat() {
        String s = readFirstLine("/proc/stat");
        if (s == null || !s.startsWith("cpu")) return CPU_UNREADABLE;
        String[] t = s.trim().split("\\s+");
        if (t.length < 5) return CPU_UNREADABLE;
        try {
            long user = Long.parseLong(t[1]), nice = Long.parseLong(t[2]), sys = Long.parseLong(t[3]);
            long idle = Long.parseLong(t[4]);
            long iowait = t.length > 5 ? Long.parseLong(t[5]) : 0;
            long irq = t.length > 6 ? Long.parseLong(t[6]) : 0;
            long soft = t.length > 7 ? Long.parseLong(t[7]) : 0;
            long total = user + nice + sys + idle + iowait + irq + soft;
            long idleAll = idle + iowait;
            if (cpuTotalPrev < 0) {
                cpuTotalPrev = total;
                cpuIdlePrev = idleAll;
                return -1;
            }
            long dt = total - cpuTotalPrev, di = idleAll - cpuIdlePrev;
            cpuTotalPrev = total;
            cpuIdlePrev = idleAll;
            if (dt <= 0) return -1;
            int busy = (int) Math.round((dt - di) * 100.0 / dt);
            return Math.max(0, Math.min(100, busy));
        } catch (NumberFormatException e) {
            return CPU_UNREADABLE;
        }
    }

    /** Busy percent from cpuidle time (microseconds) across the cores. -1 until the second sample. */
    private int cpuFromIdle() {
        long idle = 0;
        int cores = 0;
        for (int i = 0; i < 8; i++) {
            boolean any = false;
            for (int state = 0; state < 8; state++) {
                String t = readFirstLine("/sys/devices/system/cpu/cpu" + i
                        + "/cpuidle/state" + state + "/time");
                if (t == null) break;
                try {
                    idle += Long.parseLong(t.trim());
                    any = true;
                } catch (NumberFormatException e) {
                    break;
                }
            }
            if (!any) break;
            cores++;
        }
        if (cores == 0) return -1;
        long wall = SystemClock.elapsedRealtime() * 1000L;
        if (idlePrev < 0) {
            idlePrev = idle;
            wallPrev = wall;
            return -1;
        }
        long di = idle - idlePrev;
        long dw = (wall - wallPrev) * cores;
        idlePrev = idle;
        wallPrev = wall;
        if (dw <= 0) return -1;
        int busy = (int) Math.round((dw - di) * 100.0 / dw);
        return Math.max(0, Math.min(100, busy));
    }

    private long memAvailableMb() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("MemAvailable:")) {
                    String[] t = line.split("\\s+");
                    return t.length >= 2 ? Long.parseLong(t[1]) / 1024 : -1;
                }
            }
        } catch (IOException | NumberFormatException ignored) {
        }
        return -1;
    }

    private static String readFirstLine(String path) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(path))) {
            return r.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    private static String formatGb(long bytes) {
        if (bytes <= 0) return "";
        double gb = bytes / (1024.0 * 1024 * 1024);
        return gb >= 10 ? String.format(Locale.US, "%.0f GB", gb)
                : String.format(Locale.US, "%.1f GB", gb);
    }

    // ---- navigation ------------------------------------------------------------------------------

    @Override
    public boolean onTileVerticalKey(int position, int keyCode) {
        int count = adapter.appCount();
        int target;
        // Horizontal: swallow the key at a row's ends so focus never wraps to the next row or
        // escapes up into the top bar. Mid-row moves fall through to the default focus search.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean forward = rtlAppGrid ? keyCode == KeyEvent.KEYCODE_DPAD_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (forward && position == adapter.focusablePosition(count - 1) && adapter.isLibraryAt(count)) {
                focusLibrary();
                return true;
            }
            // In the dock, the last app is the row's end: the empty slots after it take no focus.
            int rowCount = position < COLUMNS ? Math.min(count, adapter.dockFilled()) : count;
            return GridNavigation.atHorizontalEdge(position, rowCount, COLUMNS,
                    rtlAppGrid, keyCode == KeyEvent.KEYCODE_DPAD_LEFT);
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (position < COLUMNS) return false;          // dock row: let focus move to the top bar
            target = position - COLUMNS;
        } else {
            int lastRowStart = ((count - 1) / COLUMNS) * COLUMNS;
            if (position >= lastRowStart) {
                if (adapter.isLibraryAt(count)) focusLibrary();
                return true;
            }
            target = Math.min(position + COLUMNS, count - 1);
        }
        focusTile(target);
        // The default focus search clicks for Left/Right; Up/Down are handled here, so click for them too.
        grid.playSoundEffect(keyCode == KeyEvent.KEYCODE_DPAD_UP
                ? SoundEffectConstants.NAVIGATION_UP : SoundEffectConstants.NAVIGATION_DOWN);
        return true;
    }

    @Override public void onLibraryFocused() {
        libraryFocusPending = false;
        hideGlass();
        hideHero();
    }

    @Override public void onLibraryUp() {
        if (adapter.appCount() == 0) { findViewById(R.id.btnSettings).requestFocus(); return; }
        int lastRow = ((adapter.appCount() - 1) / COLUMNS) * COLUMNS;
        focusTile(Math.min(lastRow + lastFocused % COLUMNS, adapter.appCount() - 1));
    }

    private void focusLibrary() {
        cancelPendingFocusScroll();
        int position = adapter.appCount();
        if (!adapter.isLibraryAt(position)) return;
        RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(position);
        if (holder != null) {
            View button = holder.itemView.findViewById(R.id.btnLibrary);
            Rect visible = new Rect();
            if (button.getGlobalVisibleRect(visible) && visible.height() >= button.getHeight()) {
                if (button.requestFocus()) libraryFocusPending = false;
                return;
            }
        }
        if (!animations) {
            grid.scrollToPosition(position);
            grid.post(() -> {
                if (appLibrary != null || !hasWindowFocus()) return;
                RecyclerView.ViewHolder footer = grid.findViewHolderForAdapterPosition(adapter.appCount());
                if (footer != null && adapter.isLibraryAt(adapter.appCount())
                        && footer.itemView.findViewById(R.id.btnLibrary).requestFocus()) libraryFocusPending = false;
            });
            return;
        }
        pendingFocusScroll = new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(@NonNull RecyclerView rv, int state) {
                if (state != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                if (pendingFocusScroll != this) return;
                pendingFocusScroll = null;
                RecyclerView.ViewHolder footer = rv.findViewHolderForAdapterPosition(position);
                if (footer != null && footer.itemView.findViewById(R.id.btnLibrary).requestFocus())
                    libraryFocusPending = false;
            }
        };
        grid.addOnScrollListener(pendingFocusScroll);
        grid.smoothScrollToPosition(position);
    }

    private void cancelPendingFocusScroll() {
        if (pendingFocusScroll != null) {
            grid.removeOnScrollListener(pendingFocusScroll);
            pendingFocusScroll = null;
            grid.stopScroll();
        }
    }

    private void focusTile(int position) {
        libraryFocusPending = false;
        cancelPendingFocusScroll();
        if (adapter.appCount() == 0) {
            if (adapter.isLibraryAt(0)) focusLibrary();
            else findViewById(R.id.btnSettings).requestFocus();
            return;
        }
        final int pos = adapter.focusablePosition(Math.max(0, Math.min(position, adapter.appCount() - 1)));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        if (vh != null) {
            View card = vh.itemView.findViewById(R.id.card);
            // Already focused (e.g. back from an app): no focus change fires, so restore the glass by hand.
            if (card.isFocused()) onTileFocused(pos, card);
            else card.requestFocus();
            return;
        }
        // Not laid out yet: scroll there, then focus once the scroll settles.
        if (!animations) {
            grid.scrollToPosition(pos);
            grid.post(() -> {
                RecyclerView.ViewHolder h = grid.findViewHolderForAdapterPosition(pos);
                if (h != null) h.itemView.findViewById(R.id.card).requestFocus();
            });
            return;
        }
        pendingFocusScroll = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                if (pendingFocusScroll != this) return;
                pendingFocusScroll = null;
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                View target = h != null ? h.itemView.findViewById(R.id.card) : rv.getChildAt(0);
                if (target != null) target.requestFocus();
            }
        };
        grid.addOnScrollListener(pendingFocusScroll);
        grid.smoothScrollToPosition(pos);
    }

    // ---- top bar ---------------------------------------------------------------------------------

    private void updateGreeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int res;
        if (hour < 5) res = R.string.good_night;
        else if (hour < 12) res = R.string.good_morning;
        else if (hour < 17) res = R.string.good_afternoon;
        else if (hour < 22) res = R.string.good_evening;
        else res = R.string.good_night;
        String festiveGreeting = festive ? festival.greetingText() : "";
        if (!festiveGreeting.isEmpty()) {
            greeting.setText(festiveGreeting);
            greeting.setTextColor(liftTowardsWhite(festival.accentColor(), 0.25f));
        } else {
            greeting.setText(greetingName.isEmpty() ? getString(res)
                    : getString(R.string.greeting_with_name, getString(res), greetingName));
            greeting.setTextColor(greetingColor);
        }
        if (shamsi) shamsiDate.setText(Shamsi.today());
    }

    /** Keeps the current network name and status available to accessibility while the button shows only its icon. */
    private void updateWifiLabel() {
        String text = getString(R.string.wifi);
        boolean vpn = false, online = false;
        int icon = R.drawable.ic_wifi;
        // The diya's flame: 0 is out (offline), 1 to 4 follow the Wi-Fi signal, Ethernet burns steady at 4.
        int flame = 0;
        boolean steady = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            boolean wifi = false, ethernet = false;
            // All networks, not just the active one: with a VPN up the active network is the VPN itself.
            for (Network net : cm != null ? cm.getAllNetworks() : new Network[0]) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                if (caps == null) continue;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    vpn = true;
                    continue;
                }
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                online = true;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethernet = true;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
            }
            if (!online) {
                text = getString(R.string.offline);
                vpn = false;
            } else if (ethernet) {
                text = getString(R.string.ethernet);
                icon = R.drawable.ic_ethernet;
                flame = 4;
                steady = true;
            } else if (wifi) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
                String ssid = info != null ? info.getSSID() : null;
                flame = info != null ? Math.max(1, Math.min(4, WifiManager.calculateSignalLevel(info.getRssi(), 5))) : 3;
                if (ssid != null) {
                    ssid = ssid.replace("\"", "").trim();
                    if (!ssid.isEmpty() && !ssid.contains("unknown") && !ssid.equals("0x")) text = ssid;
                }
            }
        } catch (Exception ignored) {
        }
        // With a VPN app configured, a VPN that is down matters too: show a red "VPN off" capsule then.
        boolean vpnDown = !vpn && online && !vpnApp.isEmpty();
        String description = text;
        if (vpn || vpnDown) {
            String badge = getString(vpn ? R.string.vpn : R.string.vpn_off);
            description += ", " + badge;
        }
        btnWifi.setContentDescription(description);
        btnWifi.setText("");
        if (festive && diya != null) {
            if (online && flame == 0) flame = 3;   // online some other way (cellular, USB tethering)
            diya.setSteady(steady);
            diya.setFlame(flame);
        } else {
            btnWifi.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        }
    }

    // ---- festive skin ------------------------------------------------------------------------------

    /**
     * Swaps the pill icons for the festival's: a bell for Inputs that swings when focused, a diya for the
     * network whose flame follows the connection, and a marigold for Settings that turns when focused.
     */
    private void applyFestiveSkin(TextView inputs, TextView settings) {
        bell = new BellDrawable(density);
        marigold = new MarigoldDrawable(density);
        diya = new DiyaDrawable(density);
        bell.setReducedMotion(reducedMotion);
        marigold.setReducedMotion(reducedMotion);
        diya.setReducedMotion(reducedMotion);
        setFestiveIcon(inputs, bell);
        setFestiveIcon(btnWifi, diya);
        setFestiveIcon(settings, marigold);
        addFocusAction(inputs, bell::ring);
        addFocusAction(settings, marigold::turn);
    }

    private static void setFestiveIcon(TextView pill, Drawable icon) {
        // The pills tint their icons to follow focus; the festive ones keep their own colours.
        pill.setCompoundDrawableTintList(null);
        pill.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
    }

    /** Runs {@code action} when the view gains focus, keeping any focus listener it already had. */
    private static void addFocusAction(View view, Runnable action) {
        View.OnFocusChangeListener previous = view.getOnFocusChangeListener();
        view.setOnFocusChangeListener((v, focused) -> {
            if (previous != null) previous.onFocusChange(v, focused);
            if (focused) action.run();
        });
    }

    private void playPetalShower() {
        if (isFinishing() || isDestroyed()) return;
        PetalShowerView shower = new PetalShowerView(this);
        root.addView(shower, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        shower.play(60, 2200, () -> root.removeView(shower));
    }

    private static int liftTowardsWhite(int argb, float amount) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        r += (int) ((255 - r) * amount);
        g += (int) ((255 - g) * amount);
        b += (int) ((255 - b) * amount);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** The network pill opens the VPN app when one is configured and installed, otherwise Wi-Fi settings. */
    private void openNetworkPill() {
        Intent i = vpnApp.isEmpty() ? null : getPackageManager().getLeanbackLaunchIntentForPackage(vpnApp);
        if (i == null && !vpnApp.isEmpty()) i = getPackageManager().getLaunchIntentForPackage(vpnApp);
        open(i != null ? i : systemIntent(Settings.ACTION_WIFI_SETTINGS));
    }


    /**
     * China-market MIUI TV firmware answers no standard Settings intents at all; open Xiaomi's own
     * settings app (com.xiaomi.mitv.settings) there, so the Settings and Wi-Fi pills keep working.
     * On firmware with a standard settings handler the behaviour is unchanged.
     */
    private Intent systemIntent(String standardAction) {
        Intent i = new Intent(standardAction);
        if (i.resolveActivity(getPackageManager()) != null) return i;
        i = new Intent().setComponent(new ComponentName(
                "com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.entry.MainActivity"));
        if (i.resolveActivity(getPackageManager()) != null) return i;
        return new Intent(standardAction);   // nothing found: let open() show the can't-open toast
    }

    /** Hides the Inputs pill when it would have nothing to list: streaming boxes have no HDMI-in, AV or tuner. */
    private void updateInputsButton() {
        boolean any = liveTvIntent() != null || !sourcePanelService.isEmpty();
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (!any && tim != null) {
            for (TvInputInfo info : tim.getTvInputList()) {
                // Inputs hidden in Settings > Inputs are left out of the menu, so they don't count here either.
                if (info.isPassthroughInput() && !info.isHidden(this)) {
                    any = true;
                    break;
                }
            }
        }
        btnInputs.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    /** The Live TV app's launch intent: its leanback entry point, or the configured action if it has none. */
    private Intent liveTvIntent() {
        if (liveTvPkg.isEmpty()) return null;
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(liveTvPkg);
        if (i != null || liveTvAction.isEmpty()) return i;
        Intent byAction = new Intent(liveTvAction).setPackage(liveTvPkg);
        return getPackageManager().resolveActivity(byAction, 0) != null ? byAction : null;
    }

    /** The TV's own source-selection panel, for TVs that have no TvInputManager (TCL Android TV 9). */
    private void openSourcePanel() {
        Intent i = new Intent(sourcePanelAction);
        ComponentName c = ComponentName.unflattenFromString(sourcePanelService);
        if (c != null) i.setComponent(c);
        try {
            startService(i);
        } catch (Exception e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private void open(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private void openSystemSettingsFromPanel() {
        try {
            startActivity(systemIntent(Settings.ACTION_SETTINGS));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    /** Switches to a passthrough input (HDMI, AV). The standard way is ACTION_VIEW on its channel URI,
     *  which the Live TV app handles; where nothing takes that, the configured `input_action` is sent
     *  with the same URI instead (XGIMI's HDMI player only answers com.xgimi.action.hdmiPlayer). */
    private void openInput(String inputId) {
        Uri uri = TvContract.buildChannelUriForPassthroughInput(inputId);
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.cursor.item/channel")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(view);
            return;
        } catch (ActivityNotFoundException e) {
            if (inputAction.isEmpty()) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        open(new Intent(inputAction).setDataAndType(uri, "vnd.android.cursor.item/channel"));
    }

    /** Release the wallpaper decoder before handing the video pipeline to the TV's source UI. */
    private void handoffToSource(Runnable launch) {
        if (sourceHandoffPending) return;
        sourceHandoffPending = true;
        sourceHandoffLostFocus = false;
        stopHdmiSignalMonitor();
        handler.removeCallbacks(resumeWallpaperVideo);
        handler.removeCallbacks(wallpaperSwitchTask);
        if (wallpaperLayer != null) {
            wallpaperLayer.animate().cancel();
            wallpaperLayer.setAlpha(1f);
        }
        long handoffGeneration = wallpaperVideoGeneration + 1;
        releaseWallpaperVideo(() -> {
            if (handoffGeneration != wallpaperVideoGeneration || !sourceHandoffPending) return;
            if (!resumed || !hasWindowFocus()) {
                finishSourceHandoff();
                return;
            }
            try {
                launch.run();
            } catch (ActivityNotFoundException | SecurityException e) {
                android.util.Log.w("TvHome", "Could not open TV source", e);
                finishSourceHandoff();
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void finishSourceHandoff() {
        sourceHandoffPending = false;
        sourceHandoffLostFocus = false;
        scheduleWallpaperVideoResume();
        scheduleWallpaperSwitch();
        handler.post(this::startHdmiSignalMonitor);
    }

    /** Dropdown menu under the Inputs pill: HDMI ports (with connection state), AV and Live TV. */
    private void showInputs() {
        if (!inputSourceBroadcastAction.isEmpty()) {
            Intent intent = new Intent(inputSourceBroadcastAction);
            if (!inputSourceBroadcastPackage.isEmpty()) intent.setPackage(inputSourceBroadcastPackage);
            handoffToSource(() -> sendBroadcast(intent));
            return;
        }
        View anchor = findViewById(R.id.btnInputs);
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);

        // Compact: as wide as the Inputs pill (a touch wider so "HDMI 1" fits), hanging right below it.
        int width = Math.max(anchor.getWidth(), (int) (150 * density));
        final PopupWindow popup = glassPopup(panel, width);

        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        boolean sawNonHdmi = false;
        String tunerId = null;
        boolean tunerIsHw = false;
        if (tim != null) {
            List<TvInputInfo> inputs = new ArrayList<>(tim.getTvInputList());
            // HDMI ports first in port order, then AV and the rest.
            Collections.sort(inputs, (a, b) -> {
                boolean ha = a.getType() == TvInputInfo.TYPE_HDMI, hb = b.getType() == TvInputInfo.TYPE_HDMI;
                if (ha != hb) return ha ? -1 : 1;
                return String.valueOf(a.loadLabel(this)).compareToIgnoreCase(String.valueOf(b.loadLabel(this)));
            });
            // Some TVs (Sony) report every HDMI port as connected whether or not anything is plugged in,
            // so drop the HDMI status then. A TV with every port really in use loses it too.
            int hdmiPorts = 0, hdmiConnected = 0;
            for (TvInputInfo info : inputs) {
                if (!info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_HDMI) continue;
                hdmiPorts++;
                if (tim.getInputState(info.getId()) == TvInputManager.INPUT_STATE_CONNECTED) hdmiConnected++;
            }
            boolean hdmiStateBogus = hdmiPorts > 1 && hdmiConnected == hdmiPorts;
            for (TvInputInfo info : inputs) {
                if (info.getType() == TvInputInfo.TYPE_TUNER
                        && (info.getServiceInfo().applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                    // Prefer a hardware tuner: the framework names those ".../HW<n>". System apps such as
                    // AirPlay also register software inputs of type TUNER and may sort first (seen on TCL G05).
                    boolean hw = info.getId().matches(".*/HW\\d+$");
                    if (tunerId == null || (hw && !tunerIsHw) || (hw == tunerIsHw && info.getId().compareTo(tunerId) < 0)) {
                        tunerId = info.getId();
                        tunerIsHw = hw;
                    }
                }
                // Inputs hidden in the TV's Settings > Inputs stay out of the menu too.
                if (!info.isPassthroughInput() || info.isHidden(this)) continue;
                CharSequence l = info.loadLabel(this);
                String label = l == null ? info.getId() : l.toString();
                boolean hdmi = info.getType() == TvInputInfo.TYPE_HDMI;
                if (hdmi && !label.toUpperCase(Locale.ROOT).contains("HDMI")) label = "HDMI " + label;
                // The name given in Settings > Inputs (e.g. "MacBook Pro") goes first, the port after it.
                CharSequence custom = info.loadCustomLabel(this);
                if (custom != null && custom.length() > 0 && !custom.toString().equals(label)) {
                    label = custom + " \u00B7 " + label;
                }
                final String id = info.getId();
                int state = hdmi && hdmiStateBogus ? -1 : tim.getInputState(id);
                if (!hdmi && rows.getChildCount() > 0 && !sawNonHdmi) addSeparator(rows);
                if (!hdmi) sawNonHdmi = true;
                addInputRow(rows, popup, hdmi ? R.drawable.ic_input : R.drawable.ic_av, label, state,
                        () -> openInput(id));
            }
        }
        // Nothing to list where there is no TvInputManager: the TV's own source panel switches inputs.
        if (rows.getChildCount() == 0 && !sourcePanelService.isEmpty()) {
            addInputRow(rows, popup, R.drawable.ic_input, getString(R.string.inputs), -1, this::openSourcePanel);
        }
        Intent liveTv = liveTvIntent();
        if (liveTv != null && tunerId != null) {
            liveTv = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(TvContract.buildChannelUriForPassthroughInput(tunerId), "vnd.android.cursor.item/channel")
                    .setPackage(liveTvPkg);
        }
        if (liveTv != null) {
            if (rows.getChildCount() > 0) addSeparator(rows);
            final Intent liveTvIntent = liveTv;
            addInputRow(rows, popup, R.drawable.ic_livetv, getString(R.string.live_tv), -1, () -> open(liveTvIntent));
        }
        if (rows.getChildCount() == 0) {
            Toast.makeText(this, R.string.no_inputs, Toast.LENGTH_SHORT).show();
            return;
        }

        // Fit the widest row: TVs that report a status on every port (Sony) would otherwise squeeze the names out.
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max(width, Math.min(panel.getMeasuredWidth(), (int) (360 * density))));

        int alignment = getResources().getBoolean(R.bool.rtl_menu_bar) ? Gravity.END : Gravity.START;
        dropIn(popup, panel, anchor, alignment);
        rows.getChildAt(0).requestFocus();
    }

    private PopupWindow glassPopup(View panel, int width) {
        final PopupWindow popup = new PopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));   // needed for Back to dismiss
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setElevation(0f);
        popup.setOnDismissListener(() -> {
            if (openPopup == popup) openPopup = null;
        });
        openPopup = popup;
        return popup;
    }

    /** Drop in: fade and unfold from the top edge, hanging under the anchor pill. */
    private void dropIn(PopupWindow popup, View panel, View anchor, int gravity) {
        panel.setAlpha(0f);
        panel.setPivotY(0f);
        panel.setScaleY(0.92f);
        panel.setTranslationY(-8 * density);
        popup.showAsDropDown(anchor, 0, (int) (10 * density), gravity);
        panel.animate().alpha(1f).scaleY(1f).translationY(0f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }

    private void addSeparator(LinearLayout rows) {
        View line = new View(this);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) density);
        int m = (int) (6 * density), h = (int) (12 * density);
        lp.setMargins(h, m, h, m);
        rows.addView(line, lp);
    }

    private void addInputRow(LinearLayout rows, PopupWindow popup, int iconRes, String title, int state, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(iconRes);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        TextView status = row.findViewById(R.id.status);
        View dot = row.findViewById(R.id.dot);
        // This TV reports "standby" for every port whether or not something is plugged in, so only
        // definite states are shown.
        if (state == TvInputManager.INPUT_STATE_CONNECTED) {
            status.setText(R.string.connected);
            dot.setVisibility(View.VISIBLE);
        } else if (state == TvInputManager.INPUT_STATE_DISCONNECTED) {
            status.setText(R.string.not_connected);
            dot.setVisibility(View.GONE);
        } else {
            status.setVisibility(View.GONE);
            dot.setVisibility(View.GONE);
        }
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        rows.addView(row);
    }

    // ---- launcher settings and module cards -------------------------------------------------------

    /**
     * Asks about the next card that has no decision for its current signing key. One prompt at a
     * time, only over a laid out grid with window focus (not under a popup or another app), and
     * the next one follows as soon as this one is answered. Nothing is shown until the owner says Show.
     */
    private void showCardPrompt() {
        if (!moduleCards || !tilesReady || promptsPaused || cardPrompt != null || !hasWindowFocus() || isFinishing()
                || reordering) return;
        if (cards.isEmpty() || !CardFeature.working()) return;
        CardFeature.run(() -> {
            showCardPromptNow();
            return null;
        }, null);
    }

    private void showCardPromptNow() {
        final Cards.Card card = Cards.firstPending(cards);
        if (card == null) return;

        View panel = getLayoutInflater().inflate(R.layout.dialog_card_prompt, root, false);
        ((TextView) panel.findViewById(R.id.title)).setText(getString(R.string.card_prompt_title, card.appLabel));
        ((TextView) panel.findViewById(R.id.body)).setText(card.state == Cards.State.RESIGNED
                ? getString(R.string.card_prompt_resigned, card.appLabel)
                : card.state == Cards.State.RELABELLED
                ? getString(R.string.card_prompt_relabelled, card.appLabel)
                : getString(R.string.card_prompt_body, card.appLabel));
        TextView names = panel.findViewById(R.id.names);
        if (Cards.fold(card.label).equals(Cards.fold(card.appLabel))) names.setVisibility(View.GONE);
        else names.setText(getString(R.string.card_prompt_names, card.label, card.appLabel));
        ((TextView) panel.findViewById(R.id.identity)).setText(
                getString(R.string.card_prompt_identity, card.pkg, Cards.shortDigest(card.digest)));
        TextView keep = panel.findViewById(R.id.btnKeep);
        TextView show = panel.findViewById(R.id.btnShow);

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(false);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (440 * density), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.6f);
        }
        // One decision per prompt: the buttons and Back (cancel) all end here.
        final boolean[] decided = {false};
        View.OnClickListener choose = v -> {
            if (decided[0]) return;
            decided[0] = true;
            cardPrompt = null;
            dialog.dismiss();
            decideCard(card, v.getId() == R.id.btnShow);   // guards its own card calls; the tile reload stays outside
            restoreFocus();   // the tiles changed under the prompt; this also chains the next prompt
        };
        keep.setOnClickListener(choose);
        show.setOnClickListener(choose);
        dialog.setOnCancelListener(d -> choose.onClick(keep));
        dialog.setOnDismissListener(d -> {
            if (cardPrompt == dialog) cardPrompt = null;
        });
        // Left and Right move between the two buttons; Up and Down stay put; the ends don't wrap.
        View.OnKeyListener keys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return v.getId() == R.id.btnKeep;
            return keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == R.id.btnShow;
        };
        keep.setOnKeyListener(keys);
        show.setOnKeyListener(keys);
        cardPrompt = dialog;
        dialog.show();
        keep.requestFocus();
    }

    /** Writes the owner's decision and rebuilds the tiles; focus is left where it is. */
    private void decideCard(Cards.Card card, boolean show) {
        boolean saved = CardFeature.run(() -> Cards.decide(Cards.storeFile(this), card, show), false);
        if (!saved) {
            Toast.makeText(this, R.string.card_not_saved, Toast.LENGTH_SHORT).show();
            promptsPaused = true;
        }
        reloadTiles();
    }

    /** Module manager opened from launcher settings; OK toggles Shown and Hidden. */
    private void showModuleCards() {
        if (cards.isEmpty() || !CardFeature.working()) {
            Toast.makeText(this, R.string.no_module_cards, Toast.LENGTH_SHORT).show();
            return;
        }
        CardFeature.run(() -> {
            showModuleCardsNow();
            return null;
        }, null);
    }

    private void showModuleCardsNow() {
        View anchor = findViewById(R.id.btnSettings);
        View panel = getLayoutInflater().inflate(R.layout.popup_cards, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        final PopupWindow popup = glassPopup(panel, (int) (400 * density));
        List<Cards.Card> listed = new ArrayList<>(cards);
        Collections.sort(listed, Cards::byLabel);
        for (Cards.Card card : listed) {
            View row = getLayoutInflater().inflate(R.layout.item_card_row, rows, false);
            row.setTag(card.pkg);
            ((TextView) row.findViewById(R.id.title)).setText(card.label);
            TextView app = row.findViewById(R.id.app);
            if (Cards.fold(card.label).equals(Cards.fold(card.appLabel))) app.setVisibility(View.GONE);
            else app.setText(getString(R.string.card_app_name, card.appLabel));
            ((TextView) row.findViewById(R.id.pkg)).setText(card.pkg);
            ((TextView) row.findViewById(R.id.digest)).setText(Cards.longDigest(card.digest));
            final String pkg = card.pkg;
            row.setOnClickListener(v -> CardFeature.run(() -> {
                // The list stays open; the decision is for the card as it is now, not as it was listed.
                Cards.Card now = cardFor(pkg);
                if (now == null) return null;
                decideCard(now, now.state != Cards.State.SHOWN);
                // Every row, not only this one: a toggle can move another card across the limit of 8.
                updateCardStates(rows);
                return null;
            }, null));
            rows.addView(row);
        }
        updateCardStates(rows);
        // Scroll inside the panel instead of running off the bottom of a 720p screen.
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] at = new int[2];
        anchor.getLocationInWindow(at);
        int room = root.getHeight() - (at[1] + anchor.getHeight()) - (int) (34 * density);
        popup.setHeight(Math.min(panel.getMeasuredHeight(), Math.max(room, (int) (120 * density))));
        dropIn(popup, panel, anchor, Gravity.END);
        rows.getChildAt(0).requestFocus();
    }

    private Cards.Card cardFor(String pkg) {
        for (Cards.Card c : cards) if (c.pkg.equals(pkg)) return c;
        return null;
    }

    /** Writes the state of every row in the Module cards list from the current card list. */
    private void updateCardStates(LinearLayout rows) {
        List<Cards.Card> drawn = Cards.shown(cards);
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            Cards.Card card = row.getTag() instanceof String ? cardFor((String) row.getTag()) : null;
            ((TextView) row.findViewById(R.id.state)).setText(card != null ? stateText(card, drawn.contains(card)) : "");
        }
    }

    /** The row's state: a card the owner set to Shown but which is beyond the eight drawn says so. */
    private String stateText(Cards.Card card, boolean drawn) {
        switch (card.state) {
            case SHOWN:
                return getString(drawn ? R.string.card_state_shown : R.string.card_state_over_limit);
            case HIDDEN:
                return getString(R.string.card_state_hidden);
            case RESIGNED:
                return getString(R.string.card_state_new_key);
            case RELABELLED:
                return getString(R.string.card_state_new_label);
            default:
                return getString(R.string.card_state_new);
        }
    }
}
