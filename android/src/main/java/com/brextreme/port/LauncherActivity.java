package com.brextreme.port;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Minimalist Console-Style Launcher + Merged Settings Dashboard for Bloody Roar: Extreme (USA).
 * Layout inspired by clean handheld/console frontends:
 *  - Top bar: [L1] PLAY · SETTINGS · LOGS [R1] + live clock & battery status
 *  - Main Play view: clean title, white-bordered game cover card, metadata row (Release/Genre/Dev/Engine)
 *  - Merged Settings & Logs view embedded directly inside the same minimalist dashboard
 *  - Bottom legend bar: (B) Exit · (Y) Settings · (X) ISO   |   (A) Play
 */
public class LauncherActivity extends Activity {
    private static final int REQ_PICK_ISO = 701;
    private static final int MODE_PLAY = 0;
    private static final int MODE_SETTINGS = 1;
    private static final int MODE_LOGS = 2;

    private SettingsStore settings;
    private int currentMode = MODE_PLAY;

    private TextView tabPlay, tabSettings, tabLogs;
    private TextView clockBatteryView;
    private View playContainer;
    private VideoView backgroundVideo;
    private ConsoleOverlayMenu embeddedSettings;

    private TextView statusBadgeView;
    private TextView permBanner;
    private TextView isoMetaView;
    private TextView presetMetaView;
    private TextView actionRightText;

    private final Handler clockHandler = new Handler(Looper.getMainLooper());
    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            updateClockAndBattery();
            clockHandler.postDelayed(this, 15000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hideSystemUi();

        settings = SettingsStore.load(this);

        // Full-bleed dark minimalist atmospheric background
        FrameLayout root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF0A0C12, 0xFF171324, 0xFF07090E});
        root.setBackground(bg);
        backgroundVideo = new VideoView(this);
        backgroundVideo.setVideoURI(android.net.Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.launcher_background));
        backgroundVideo.setOnPreparedListener(player -> {
            player.setLooping(true);
            player.setVolume(0f, 0f);
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
            scaleLauncherVideo(player.getVideoWidth(), player.getVideoHeight());
            if (hasWindowFocus()) player.start();
        });
        backgroundVideo.setOnErrorListener((player, what, extra) -> true);
        root.addView(backgroundVideo, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View scrim = new View(this);
        scrim.setBackgroundColor(0x9907090E);
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(dp(26), dp(16), dp(26), dp(14));

        // -------------------- 1. TOP CONSOLE BAR ([L1] PLAY SETTINGS LOGS [R1] ... Clock · Battery)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        topBar.addView(makeShoulderBadge("L1"));
        tabPlay = makeTopTab("PLAY", MODE_PLAY);
        tabSettings = makeTopTab("SETTINGS", MODE_SETTINGS);
        tabLogs = makeTopTab("LOGS", MODE_LOGS);
        topBar.addView(tabPlay);
        topBar.addView(tabSettings);
        topBar.addView(tabLogs);
        topBar.addView(makeShoulderBadge("R1"));

        View spacer = new View(this);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        clockBatteryView = new TextView(this);
        clockBatteryView.setTextSize(12);
        clockBatteryView.setTextColor(0xCCE2E8F0);
        clockBatteryView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        topBar.addView(clockBatteryView);

        shell.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // -------------------- 2. CENTER CONTENT AREA (Switches cleanly between PLAY and Merged SETTINGS/LOGS)
        FrameLayout contentHost = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        contentLp.topMargin = dp(14);
        contentLp.bottomMargin = dp(10);

        playContainer = buildPlayView();
        contentHost.addView(playContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        embeddedSettings = new ConsoleOverlayMenu(this, settings, false, true, new ConsoleOverlayMenu.Callbacks() {
            @Override
            public void onSettingsChanged(SettingsStore updated) {
                settings = updated;
                refreshStatus();
            }

            @Override
            public void onStartLayoutEditor() {}

            @Override
            public void onCloseOverlay() {
                switchMode(MODE_PLAY);
            }

            @Override
            public void onExitToLauncher() {
                switchMode(MODE_PLAY);
            }
        });
        embeddedSettings.setVisibility(View.GONE);
        contentHost.addView(embeddedSettings, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        shell.addView(contentHost, contentLp);

        // -------------------- 3. BOTTOM CONSOLE ACTION LEGEND ((B) Exit  (Y) Settings  (X) ISO ... (A) Play)
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);

        bottomBar.addView(makeLegendItem("B", "Back", v -> {
            if (currentMode != MODE_PLAY) switchMode(MODE_PLAY);
            else finish();
        }));
        bottomBar.addView(makeLegendItem("Y", "Settings", v -> {
            switchMode(currentMode == MODE_SETTINGS ? MODE_PLAY : MODE_SETTINGS);
        }));
        bottomBar.addView(makeLegendItem("X", "Choose ISO", v -> pickCustomIso()));

        View bSpacer = new View(this);
        bottomBar.addView(bSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout playLegend = makeLegendItem("A", "Play", v -> launchOrPrepare());
        actionRightText = (TextView) playLegend.getChildAt(1);
        bottomBar.addView(playLegend);

        shell.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        switchMode(MODE_PLAY);
    }

    private View buildPlayView() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL);

        TextView gameTitle = new TextView(this);
        gameTitle.setText("Bloody Roar: Extreme");
        gameTitle.setTextSize(28);
        gameTitle.setTextColor(0xFFF8FAFC);
        gameTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(gameTitle);

        // Storage permission banner (hidden once granted)
        permBanner = new TextView(this);
        permBanner.setText("Grant storage access to find your game");
        permBanner.setTextSize(12);
        permBanner.setTextColor(0xFF0D1117);
        permBanner.setTypeface(Typeface.DEFAULT_BOLD);
        permBanner.setPadding(dp(14), dp(8), dp(14), dp(8));
        permBanner.setBackground(LiquidGlassTheme.makeGlassPanel(dp(12), true));
        permBanner.setOnClickListener(v -> ProjectStorage.requestAllFilesAccess(this));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.topMargin = dp(8);
        col.addView(permBanner, pLp);

        // Horizontal game tile row (primary game card + compact controls)
        LinearLayout tileRow = new LinearLayout(this);
        tileRow.setOrientation(LinearLayout.HORIZONTAL);
        tileRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(14);

        // Main selected game card with crisp white rounded focus frame
        int mainSz = dp(136);
        FrameLayout mainTile = new FrameLayout(this);
        mainTile.setBackground(LiquidGlassTheme.makeCoverFrame(dp(20), true));
        mainTile.setPadding(dp(6), dp(6), dp(6), dp(6));
        mainTile.setOnClickListener(v -> launchOrPrepare());

        ImageView coverImg = new ImageView(this);
        coverImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int iconRes = getResources().getIdentifier("ic_launcher", "mipmap", getPackageName());
        if (iconRes != 0) coverImg.setImageResource(iconRes);
        mainTile.addView(coverImg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Subtle status pill overlay at bottom of main card
        statusBadgeView = new TextView(this);
        statusBadgeView.setText("READY");
        statusBadgeView.setTextSize(10);
        statusBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        statusBadgeView.setTextColor(0xFFFFFFFF);
        statusBadgeView.setPadding(dp(8), dp(3), dp(8), dp(3));
        statusBadgeView.setBackground(LiquidGlassTheme.makeGlassPanel(dp(8), false));
        FrameLayout.LayoutParams sbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sbLp.bottomMargin = dp(6);
        mainTile.addView(statusBadgeView, sbLp);

        tileRow.addView(mainTile, new LinearLayout.LayoutParams(mainSz, mainSz));

        // Secondary compact tiles (Settings + ISO Picker) matching console carousel rhythm
        tileRow.addView(makeSecondaryTile("SETTINGS", "Optimize &\nControls", v -> switchMode(MODE_SETTINGS)));
        tileRow.addView(makeSecondaryTile("ISO", "Select\nGame Image", v -> pickCustomIso()));
        tileRow.addView(makeSecondaryTile("LOGS", "Perf &\nLogs", v -> switchMode(MODE_LOGS)));

        col.addView(tileRow, rowLp);

        // 4-Column Minimalist Metadata Row (exact match to reference bottom metadata strip)
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(18);

        metaRow.addView(makeMetaCol("Release date", "May 27, 2003"));
        metaRow.addView(makeMetaCol("Genre", "Fighting"));
        metaRow.addView(makeMetaCol("Backend", "VK"));
        LinearLayout isoCol = makeMetaCol("Profile", "Balanced");
        presetMetaView = (TextView) isoCol.getChildAt(1);
        metaRow.addView(isoCol);

        col.addView(metaRow, metaLp);

        isoMetaView = new TextView(this);
        isoMetaView.setTextSize(11);
        isoMetaView.setTextColor(0x9994A3B8);
        LinearLayout.LayoutParams imLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        imLp.topMargin = dp(6);
        col.addView(isoMetaView, imLp);

        return col;
    }

    private View makeSecondaryTile(String badge, String caption, View.OnClickListener click) {
        int sz = dp(94);
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(10), dp(10), dp(10), dp(10));
        tile.setBackground(LiquidGlassTheme.makeCoverFrame(dp(16), false));
        tile.setOnClickListener(click);

        TextView b = new TextView(this);
        b.setText(badge);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(0xFFF8FAFC);
        tile.addView(b);

        TextView c = new TextView(this);
        c.setText(caption);
        c.setTextSize(10);
        c.setTextColor(0x99CBD5E1);
        c.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(4);
        tile.addView(c, clp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.leftMargin = dp(14);
        tile.setLayoutParams(lp);
        return tile;
    }

    private LinearLayout makeMetaCol(String key, String value) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView k = new TextView(this);
        k.setText(key);
        k.setTextSize(10);
        k.setTextColor(0x8894A3B8);
        col.addView(k);

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(12);
        v.setTextColor(0xFFE2E8F0);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(v);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(26);
        col.setLayoutParams(lp);
        return col;
    }

    private TextView makeTopTab(String label, int mode) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(14), dp(5), dp(14), dp(5));
        tv.setOnClickListener(v -> switchMode(mode));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        lp.rightMargin = dp(2);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeShoulderBadge(String txt) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(10);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(0xFF0D1117);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(7), dp(3), dp(7), dp(3));
        tv.setBackground(LiquidGlassTheme.makeBadgeChip(dp(8)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout makeLegendItem(String key, String label, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(4), dp(12), dp(4));
        row.setOnClickListener(click);

        TextView badge = new TextView(this);
        badge.setText(key);
        badge.setTextSize(10);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(0xFF0D1117);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(LiquidGlassTheme.makeBadgeChip(dp(10)));
        int bsz = dp(20);
        row.addView(badge, new LinearLayout.LayoutParams(bsz, bsz));

        TextView txt = new TextView(this);
        txt.setText(label);
        txt.setTextSize(12);
        txt.setTextColor(0xFFE2E8F0);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        row.addView(txt, tlp);

        return row;
    }

    private void scaleLauncherVideo(int videoWidth, int videoHeight) {
        if (backgroundVideo == null || videoWidth <= 0 || videoHeight <= 0) return;
        backgroundVideo.post(() -> {
            int viewWidth = backgroundVideo.getWidth();
            int viewHeight = backgroundVideo.getHeight();
            if (viewWidth <= 0 || viewHeight <= 0) return;

            float scale = Math.max((float) viewWidth / videoWidth, (float) viewHeight / videoHeight);
            int scaledWidth = Math.round(videoWidth * scale);
            int scaledHeight = Math.round(videoHeight * scale);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(scaledWidth, scaledHeight, Gravity.CENTER);
            backgroundVideo.setLayoutParams(params);
        });
    }

    private void switchMode(int mode) {
        currentMode = (mode + 3) % 3;
        styleTopTab(tabPlay, currentMode == MODE_PLAY);
        styleTopTab(tabSettings, currentMode == MODE_SETTINGS);
        styleTopTab(tabLogs, currentMode == MODE_LOGS);

        if (currentMode == MODE_PLAY) {
            playContainer.setVisibility(View.VISIBLE);
            embeddedSettings.setVisibility(View.GONE);
            if (actionRightText != null) actionRightText.setText("Play");
        } else {
            playContainer.setVisibility(View.GONE);
            embeddedSettings.setVisibility(View.VISIBLE);
            embeddedSettings.selectTab(currentMode == MODE_LOGS ? ConsoleOverlayMenu.TAB_LOGS : ConsoleOverlayMenu.TAB_PERFORMANCE);
            if (actionRightText != null) actionRightText.setText("Play");
        }
    }

    private void styleTopTab(TextView tv, boolean active) {
        tv.setBackground(LiquidGlassTheme.makeTabPill(dp(14), active));
        tv.setTextColor(active ? 0xFF0D1117 : 0x99CBD5E1);
    }

    private void launchOrPrepare() {
        if (!ProjectStorage.hasAllFilesAccess()) {
            ProjectStorage.requestAllFilesAccess(this);
            return;
        }
        if (ProjectStorage.hasUsableIso(this)) {
            ProjectStorage.ensureSubfolders(this);
            startActivity(new Intent(this, GameActivity.class));
        } else {
            pickCustomIso();
        }
    }

    private void updateClockAndBattery() {
        String time = new SimpleDateFormat("h:mm a", Locale.US).format(new Date());
        int pct = -1;
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bi != null) {
            int level = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) pct = Math.round(level * 100f / scale);
        }
        String bat = pct >= 0 ? ("  \u00B7  " + pct + "%") : "";
        clockBatteryView.setText("VK  \u00B7  " + time + bat);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        refreshStatus();
        if (backgroundVideo != null && !backgroundVideo.isPlaying()) backgroundVideo.start();
        clockHandler.removeCallbacks(clockTick);
        clockHandler.post(clockTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        clockHandler.removeCallbacks(clockTick);
        if (backgroundVideo != null && backgroundVideo.isPlaying()) backgroundVideo.pause();
    }

    private void refreshStatus() {
        boolean hasPerm = ProjectStorage.hasAllFilesAccess();
        permBanner.setVisibility(hasPerm ? View.GONE : View.VISIBLE);
        if (hasPerm) ProjectStorage.ensureSubfolders(this);

        boolean ready = ProjectStorage.hasUsableIso(this);
        statusBadgeView.setText(ready ? "ISO READY" : "PICK ISO");
        statusBadgeView.setTextColor(ready ? 0xFF86EFAC : 0xFFFCA5A5);

        String fpsTxt = settings.fpsLimit == 0 ? "Unlimited"
                : (settings.fpsLimit <= 30 ? "30 FPS Full Speed" : "60 FPS");
        String skipTxt = settings.frameSkip ? "Auto Skip ON" : "Skip OFF";
        presetMetaView.setText(settings.renderScale + "% \u00B7 " + fpsTxt + " \u00B7 " + skipTxt);
        isoMetaView.setText(ProjectStorage.describeActiveIso(this));
    }

    private void pickCustomIso() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK_ISO);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_ISO && res == RESULT_OK && data != null && data.getData() != null) {
            ProjectStorage.saveCustomUri(this, data.getData());
            refreshStatus();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_BUTTON_L1) {
                if (currentMode != MODE_PLAY) embeddedSettings.handleGamepadNav(NativeEngine.NAV_TAB_PREV);
                else switchMode(currentMode - 1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_BUTTON_R1) {
                if (currentMode != MODE_PLAY) embeddedSettings.handleGamepadNav(NativeEngine.NAV_TAB_NEXT);
                else switchMode(currentMode + 1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_BUTTON_Y) {
                switchMode(currentMode == MODE_SETTINGS ? MODE_PLAY : MODE_SETTINGS);
                return true;
            }
            if (code == KeyEvent.KEYCODE_BUTTON_X) {
                pickCustomIso();
                return true;
            }
            if (currentMode != MODE_PLAY) {
                switch (code) {
                    case KeyEvent.KEYCODE_DPAD_UP: embeddedSettings.handleGamepadNav(NativeEngine.NAV_UP); return true;
                    case KeyEvent.KEYCODE_DPAD_DOWN: embeddedSettings.handleGamepadNav(NativeEngine.NAV_DOWN); return true;
                    case KeyEvent.KEYCODE_DPAD_LEFT: embeddedSettings.handleGamepadNav(NativeEngine.NAV_LEFT); return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT: embeddedSettings.handleGamepadNav(NativeEngine.NAV_RIGHT); return true;
                    case KeyEvent.KEYCODE_BUTTON_A:
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_DPAD_CENTER: embeddedSettings.handleGamepadNav(NativeEngine.NAV_CONFIRM); return true;
                    case KeyEvent.KEYCODE_BUTTON_B:
                    case KeyEvent.KEYCODE_BACK: switchMode(MODE_PLAY); return true;
                    default: break;
                }
            } else {
                if (code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER) {
                    launchOrPrepare();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
