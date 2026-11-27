package com.brextreme.port;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Liquid Glass Launcher for Bloody Roar: Extreme (USA).
 * Auto-detects the ISO in /storage/emulated/0/Project/, requests storage permission if needed,
 * and allows opening the Console Settings & Log Overlay before starting the game.
 */
public class LauncherActivity extends Activity {
    private static final int REQ_PICK_ISO = 701;

    private SettingsStore settings;
    private TextView isoStatusView;
    private TextView logPathView;
    private TextView permBanner;
    private TextView playBtn;
    private ConsoleOverlayMenu overlayMenu;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hideSystemUi();

        settings = SettingsStore.load(this);

        FrameLayout root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF0A0D16, 0xFF280A14, 0xFF06080F});
        root.setBackground(bg);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(28), dp(22), dp(28), dp(22));
        card.setBackground(LiquidGlassTheme.makeGlassPanel(dp(26), false));

        TextView title = makeText("BLOODY ROAR: EXTREME", 26, Color.WHITE, true);
        TextView subtitle = makeText("Original Xbox Static Recomp  \u2022  XDK 5233  \u2022  Vulkan 1.1", 11, 0xCC93C5FD, false);
        isoStatusView = makeText("", 13, 0xFFE2E8F0, false);
        logPathView = makeText("", 11, 0xAA94A3B8, false);

        permBanner = makePill("GRANT INTERNAL STORAGE ACCESS (/Project)", false);
        permBanner.setOnClickListener(v -> ProjectStorage.requestAllFilesAccess(this));

        playBtn = makePill("PLAY GAME", true);
        playBtn.setOnClickListener(v -> {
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
        });

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView settingsBtn = makePill("SETTINGS & LOGS", false);
        settingsBtn.setOnClickListener(v -> openOverlay(0));
        TextView pickIsoBtn = makePill("CHOOSE ISO", false);
        pickIsoBtn.setOnClickListener(v -> pickCustomIso());

        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half.leftMargin = dp(4);
        half.rightMargin = dp(4);
        actionRow.addView(settingsBtn, half);
        actionRow.addView(pickIsoBtn, half);

        card.addView(title);
        card.addView(subtitle, marginTop(dp(4)));
        card.addView(isoStatusView, marginTop(dp(12)));
        card.addView(logPathView, marginTop(dp(3)));
        card.addView(permBanner, marginTop(dp(12)));
        card.addView(playBtn, marginTop(dp(16)));
        card.addView(actionRow, marginTop(dp(10)));

        int cardW = Math.min(dp(460), Math.round(getResources().getDisplayMetrics().widthPixels * 0.78f));
        root.addView(card, new FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        overlayMenu = new ConsoleOverlayMenu(this, settings, false, new ConsoleOverlayMenu.Callbacks() {
            @Override
            public void onSettingsChanged(SettingsStore updated) {
                settings = updated;
            }
            @Override
            public void onStartLayoutEditor() {}
            @Override
            public void onCloseOverlay() {
                overlayMenu.setVisibility(View.GONE);
            }
            @Override
            public void onExitToLauncher() {
                overlayMenu.setVisibility(View.GONE);
            }
        });
        overlayMenu.setVisibility(View.GONE);
        root.addView(overlayMenu, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        refreshStatus();
    }

    private void openOverlay(int tab) {
        overlayMenu.selectTab(tab);
        overlayMenu.setVisibility(View.VISIBLE);
    }

    private void refreshStatus() {
        boolean hasPerm = ProjectStorage.hasAllFilesAccess();
        permBanner.setVisibility(hasPerm ? View.GONE : View.VISIBLE);
        if (hasPerm) ProjectStorage.ensureSubfolders(this);

        boolean ready = ProjectStorage.hasUsableIso(this);
        isoStatusView.setText(ProjectStorage.describeActiveIso(this));
        isoStatusView.setTextColor(ready ? 0xFF86EFAC : 0xFFFCA5A5);
        logPathView.setText("Logs: " + ProjectStorage.logFile(this).getAbsolutePath());
        playBtn.setAlpha(ready && hasPerm ? 1.0f : 0.65f);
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
        if (event.getAction() == KeyEvent.ACTION_DOWN && overlayMenu != null && overlayMenu.getVisibility() == View.VISIBLE) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP: overlayMenu.handleGamepadNav(NativeEngine.NAV_UP); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: overlayMenu.handleGamepadNav(NativeEngine.NAV_DOWN); return true;
                case KeyEvent.KEYCODE_DPAD_LEFT: overlayMenu.handleGamepadNav(NativeEngine.NAV_LEFT); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: overlayMenu.handleGamepadNav(NativeEngine.NAV_RIGHT); return true;
                case KeyEvent.KEYCODE_BUTTON_A:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_DPAD_CENTER: overlayMenu.handleGamepadNav(NativeEngine.NAV_CONFIRM); return true;
                case KeyEvent.KEYCODE_BUTTON_B:
                case KeyEvent.KEYCODE_BACK: overlayMenu.handleGamepadNav(NativeEngine.NAV_BACK); return true;
                case KeyEvent.KEYCODE_BUTTON_L1: overlayMenu.handleGamepadNav(NativeEngine.NAV_TAB_PREV); return true;
                case KeyEvent.KEYCODE_BUTTON_R1: overlayMenu.handleGamepadNav(NativeEngine.NAV_TAB_NEXT); return true;
                default: break;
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

    private TextView makeText(String txt, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setGravity(Gravity.CENTER);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makePill(String txt, boolean primary) {
        TextView tv = makeText(txt, primary ? 16 : 12, Color.WHITE, true);
        tv.setPadding(dp(18), dp(12), dp(18), dp(12));
        tv.setBackground(LiquidGlassTheme.makeGlassPanel(dp(24), primary));
        return tv;
    }

    private LinearLayout.LayoutParams marginTop(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
