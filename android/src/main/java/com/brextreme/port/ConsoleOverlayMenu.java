package com.brextreme.port;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight Console / Arcade center modal overlay rendered in Liquid Glass style.
 * Supports BOTH touch taps AND physical gamepad navigation (D-Pad/Stick/A/B/LB/RB).
 */
public class ConsoleOverlayMenu extends FrameLayout {

    public interface Callbacks {
        void onSettingsChanged(SettingsStore updated);
        void onStartLayoutEditor();
        void onCloseOverlay();
        void onExitToLauncher();
    }

    private static final String[] TABS = {"VIDEO", "CONTROLS", "AUDIO", "SYSTEM", "LOGS"};

    private final SettingsStore settings;
    private final Callbacks callbacks;
    private final boolean inGame;

    private final LinearLayout tabBar;
    private final LinearLayout listContainer;
    private final TextView footerHint;
    private final List<TextView> tabViews = new ArrayList<>();
    private final List<RowItem> rows = new ArrayList<>();

    private int currentTab = 0;
    private int focusedRow = 0;

    private interface RowAdjust {
        void adjust(int dir); // -1 left, +1 right, 0 confirm
    }

    private static final class RowItem {
        final View root;
        final TextView valueText;
        final RowAdjust action;
        final Runnable refresh;

        RowItem(View root, TextView valueText, RowAdjust action, Runnable refresh) {
            this.root = root;
            this.valueText = valueText;
            this.action = action;
            this.refresh = refresh;
        }
    }

    public ConsoleOverlayMenu(Context ctx, SettingsStore settings, boolean inGame, Callbacks callbacks) {
        super(ctx);
        this.settings = settings;
        this.inGame = inGame;
        this.callbacks = callbacks;

        setBackgroundColor(0xA6050810);
        setClickable(true);
        setFocusable(true);

        // Centered arcade/console Liquid Glass panel
        LinearLayout modal = new LinearLayout(ctx);
        modal.setOrientation(LinearLayout.VERTICAL);
        modal.setPadding(dp(18), dp(14), dp(18), dp(14));
        modal.setBackground(LiquidGlassTheme.makeGlassPanel(dp(20), false));

        // Header bar
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(ctx);
        title.setText("BLOODY ROAR EXTREME  \u2022  CONSOLE MENU");
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF8FAFC);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText(inGame ? "RESUME (B)" : "CLOSE");
        closeBtn.setTextSize(12);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        closeBtn.setBackground(LiquidGlassTheme.makeGlassPanel(dp(14), true));
        closeBtn.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onCloseOverlay();
        });
        header.addView(closeBtn);
        modal.addView(header);

        // Tabs row
        tabBar = new LinearLayout(ctx);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tabBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabBarLp.topMargin = dp(10);
        tabBarLp.bottomMargin = dp(10);
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(TABS[i]);
            tv.setTextSize(12);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(10), dp(8), dp(10), dp(8));
            tv.setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = dp(3);
            tlp.rightMargin = dp(3);
            tabBar.addView(tv, tlp);
            tabViews.add(tv);
        }
        modal.addView(tabBar, tabBarLp);

        // Scrollable option list
        ScrollView scroll = new ScrollView(ctx);
        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        modal.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Gamepad / Touch navigation hint bar
        footerHint = new TextView(ctx);
        footerHint.setText("D-Pad: Move   \u2022   Left/Right: Change   \u2022   A: Select   \u2022   LB/RB: Tabs   \u2022   B: Resume");
        footerHint.setTextSize(11);
        footerHint.setTextColor(0xAA94A3B8);
        footerHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(8);
        modal.addView(footerHint, flp);

        int modalW = Math.min(dp(640), Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.84f));
        int modalH = Math.min(dp(380), Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.86f));
        addView(modal, new LayoutParams(modalW, modalH, Gravity.CENTER));

        selectTab(0);
    }

    public void selectTab(int idx) {
        currentTab = (idx + TABS.length) % TABS.length;
        focusedRow = 0;
        for (int i = 0; i < tabViews.size(); i++) {
            boolean sel = (i == currentTab);
            tabViews.get(i).setBackground(LiquidGlassTheme.makeGlassChip(dp(12), sel));
            tabViews.get(i).setTextColor(sel ? Color.WHITE : 0xCC94A3B8);
        }
        rebuildTabContent();
    }

    public void handleGamepadNav(int action) {
        if (getVisibility() != VISIBLE) return;
        switch (action) {
            case NativeEngine.NAV_UP:
                if (!rows.isEmpty()) {
                    focusedRow = (focusedRow - 1 + rows.size()) % rows.size();
                    updateRowFocusVisuals();
                }
                break;
            case NativeEngine.NAV_DOWN:
                if (!rows.isEmpty()) {
                    focusedRow = (focusedRow + 1) % rows.size();
                    updateRowFocusVisuals();
                }
                break;
            case NativeEngine.NAV_LEFT:
                triggerFocused(-1);
                break;
            case NativeEngine.NAV_RIGHT:
                triggerFocused(1);
                break;
            case NativeEngine.NAV_CONFIRM:
                triggerFocused(0);
                break;
            case NativeEngine.NAV_TAB_PREV:
                selectTab(currentTab - 1);
                break;
            case NativeEngine.NAV_TAB_NEXT:
                selectTab(currentTab + 1);
                break;
            case NativeEngine.NAV_BACK:
            case NativeEngine.NAV_TOGGLE_MENU:
                if (callbacks != null) callbacks.onCloseOverlay();
                break;
        }
    }

    private void triggerFocused(int dir) {
        if (focusedRow >= 0 && focusedRow < rows.size()) {
            RowItem item = rows.get(focusedRow);
            if (item.action != null) {
                item.action.adjust(dir);
                commitSettings();
                if (item.refresh != null) item.refresh.run();
            }
        }
    }

    private void commitSettings() {
        settings.save(getContext());
        settings.pushToNative();
        if (callbacks != null) callbacks.onSettingsChanged(settings);
    }

    private void rebuildTabContent() {
        listContainer.removeAllViews();
        rows.clear();

        if (currentTab == 0) {
            // VIDEO
            final int[] scales = {50, 75, 100, 125, 150, 200};
            addOptionRow("Resolution Scale", () -> settings.renderScale + "%", dir -> {
                int pos = indexOf(scales, settings.renderScale, 2);
                settings.renderScale = scales[(pos + (dir == 0 ? 1 : dir) + scales.length) % scales.length];
            });
            final String[] aspects = {"4:3 Original", "16:9 Widescreen", "Fill Screen"};
            addOptionRow("Aspect Ratio", () -> aspects[settings.aspectMode % aspects.length], dir -> {
                settings.aspectMode = (settings.aspectMode + (dir == 0 ? 1 : dir) + aspects.length) % aspects.length;
            });
            final int[] fpsVals = {30, 60, 0};
            addOptionRow("FPS Limit", () -> settings.fpsLimit == 0 ? "Unlimited" : settings.fpsLimit + " FPS", dir -> {
                int pos = indexOf(fpsVals, settings.fpsLimit, 1);
                settings.fpsLimit = fpsVals[(pos + (dir == 0 ? 1 : dir) + fpsVals.length) % fpsVals.length];
            });
            addToggleRow("VSync", () -> settings.vsync, v -> settings.vsync = v);
            addToggleRow("Frame Skip", () -> settings.frameSkip, v -> settings.frameSkip = v);
            final int[] anisoVals = {0, 2, 4, 8, 16};
            addOptionRow("Anisotropic Filtering", () -> settings.anisotropy == 0 ? "Off" : settings.anisotropy + "x", dir -> {
                int pos = indexOf(anisoVals, settings.anisotropy, 2);
                settings.anisotropy = anisoVals[(pos + (dir == 0 ? 1 : dir) + anisoVals.length) % anisoVals.length];
            });
            final String[] filters = {"None", "Sharpen", "Vivid", "CRT Scanlines"};
            addOptionRow("Screen Filter", () -> filters[settings.postFilter % filters.length], dir -> {
                settings.postFilter = (settings.postFilter + (dir == 0 ? 1 : dir) + filters.length) % filters.length;
            });
            addToggleRow("FXAA Anti-Aliasing", () -> settings.fxaa, v -> settings.fxaa = v);

        } else if (currentTab == 1) {
            // CONTROLS
            if (inGame) {
                addActionRow("Edit Touch Button Layout (Drag & Resize)", "OPEN EDITOR", () -> {
                    if (callbacks != null) callbacks.onStartLayoutEditor();
                });
            }
            final String[] stickModes = {"3D Stick + D-Pad", "3D Stick Only", "D-Pad Only"};
            addOptionRow("Left Control Mode", () -> stickModes[settings.stickMode % stickModes.length], dir -> {
                settings.stickMode = (settings.stickMode + (dir == 0 ? 1 : dir) + stickModes.length) % stickModes.length;
            });
            addToggleRow("Floating 3D Analog Stick", () -> settings.floatingStick, v -> settings.floatingStick = v);
            addOptionRow("Button Opacity", () -> settings.buttonOpacity + "%", dir -> {
                int step = (dir < 0) ? -10 : 10;
                settings.buttonOpacity = Math.max(30, Math.min(100, settings.buttonOpacity + step));
            });
            addToggleRow("Show Black & White Glass Buttons", () -> settings.showBlackWhite, v -> settings.showBlackWhite = v);
            addToggleRow("Show Fighting Macros (BEAST+ / THROW)", () -> settings.showFightingMacros, v -> settings.showFightingMacros = v);
            addToggleRow("Touch Haptic Feedback", () -> settings.hapticTouch, v -> settings.hapticTouch = v);
            addToggleRow("Gamepad / Phone Rumble", () -> settings.gamepadRumble, v -> settings.gamepadRumble = v);

        } else if (currentTab == 2) {
            // AUDIO
            addOptionRow("Master Volume", () -> settings.masterVolume + "%", dir -> {
                int step = (dir < 0) ? -10 : 10;
                settings.masterVolume = Math.max(0, Math.min(100, settings.masterVolume + step));
            });
            addToggleRow("Mute Audio", () -> settings.muted, v -> settings.muted = v);
            final String[] latNames = {"Low", "Balanced", "Safe"};
            addOptionRow("Audio Latency Buffer", () -> latNames[settings.audioLatency % latNames.length], dir -> {
                settings.audioLatency = (settings.audioLatency + (dir == 0 ? 1 : dir) + latNames.length) % latNames.length;
            });

        } else if (currentTab == 3) {
            // SYSTEM
            final String[] langs = {"", "English", "Japanese", "German", "French", "Spanish", "Italian"};
            addOptionRow("Xbox Console Language", () -> langs[Math.max(1, Math.min(6, settings.consoleLanguage))], dir -> {
                int next = settings.consoleLanguage + (dir == 0 ? 1 : dir);
                if (next < 1) next = 6;
                if (next > 6) next = 1;
                settings.consoleLanguage = next;
            });
            addToggleRow("Show FPS & Frame-Time HUD", () -> settings.showFpsHud, v -> settings.showFpsHud = v);
            addInfoRow("Internal Project Folder", ProjectStorage.projectDir(getContext()).getAbsolutePath());
            addInfoRow("Active Game ISO", ProjectStorage.describeActiveIso(getContext()));
            if (inGame) {
                addActionRow("Return to Launcher", "EXIT GAME", () -> {
                    if (callbacks != null) callbacks.onExitToLauncher();
                });
            }

        } else if (currentTab == 4) {
            // LOGS & DEBUG
            addToggleRow("Verbose Debug Logging", () -> settings.verboseLog, v -> settings.verboseLog = v);
            addInfoRow("Log File Location", ProjectStorage.logFile(getContext()).getAbsolutePath());
            addActionRow("Clear Internal Logs", "CLEAR", () -> {
                try { NativeEngine.nativeClearLogs(); } catch (UnsatisfiedLinkError ignored) {}
                File lf = ProjectStorage.logFile(getContext());
                if (lf.exists()) lf.delete();
                rebuildTabContent();
            });
            TextView logBox = new TextView(getContext());
            logBox.setTypeface(Typeface.MONOSPACE);
            logBox.setTextSize(10);
            logBox.setTextColor(0xFFD1FAE5);
            logBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            logBox.setBackground(LiquidGlassTheme.makeGlassChip(dp(10), false));
            logBox.setText(readLogPreview());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            listContainer.addView(logBox, lp);
        }

        updateRowFocusVisuals();
    }

    private String readLogPreview() {
        try {
            return NativeEngine.nativeReadLogTail(18);
        } catch (UnsatisfiedLinkError ignored) {
        }
        File f = ProjectStorage.logFile(getContext());
        if (!f.exists()) return "No log written yet. Launch the game to generate bloodyroar.log in /storage/emulated/0/Project/.";
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = raf.length();
            long start = Math.max(0, len - 2400);
            raf.seek(start);
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            return new String(buf, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "Unable to read log: " + e.getMessage();
        }
    }

    private interface StringSupplier { String get(); }
    private interface BoolSupplier { boolean get(); }
    private interface BoolConsumer { void accept(boolean v); }

    private void addToggleRow(String label, BoolSupplier getter, BoolConsumer setter) {
        addOptionRow(label, () -> getter.get() ? "ON" : "OFF", dir -> setter.accept(!getter.get()));
    }

    private void addOptionRow(String label, StringSupplier valueFn, RowAdjust adjuster) {
        LinearLayout row = makeRowContainer();
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextSize(13);
        name.setTextColor(0xFFE2E8F0);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(getContext());
        val.setText(valueFn.get());
        val.setTextSize(13);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setTextColor(0xFF93C5FD);
        val.setPadding(dp(12), dp(4), dp(12), dp(4));
        row.addView(val);

        final int idx = rows.size();
        Runnable refresh = () -> val.setText(valueFn.get());
        RowItem item = new RowItem(row, val, adjuster, refresh);
        rows.add(item);

        row.setOnClickListener(v -> {
            focusedRow = idx;
            adjuster.adjust(1);
            commitSettings();
            refresh.run();
            updateRowFocusVisuals();
        });
        listContainer.addView(row);
    }

    private void addActionRow(String label, String btnText, Runnable onRun) {
        LinearLayout row = makeRowContainer();
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextSize(13);
        name.setTextColor(0xFFF8FAFC);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btn = new TextView(getContext());
        btn.setText(btnText);
        btn.setTextSize(12);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setPadding(dp(12), dp(5), dp(12), dp(5));
        btn.setBackground(LiquidGlassTheme.makeGlassPanel(dp(10), true));
        row.addView(btn);

        final int idx = rows.size();
        RowItem item = new RowItem(row, btn, dir -> { if (dir == 0) onRun.run(); }, null);
        rows.add(item);

        row.setOnClickListener(v -> {
            focusedRow = idx;
            updateRowFocusVisuals();
            onRun.run();
        });
        listContainer.addView(row);
    }

    private void addInfoRow(String label, String value) {
        LinearLayout row = makeRowContainer();
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextSize(12);
        name.setTextColor(0xFF94A3B8);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f));

        TextView val = new TextView(getContext());
        val.setText(value);
        val.setTextSize(11);
        val.setTextColor(0xFFCBD5E1);
        val.setGravity(Gravity.END);
        row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f));
        listContainer.addView(row);
    }

    private LinearLayout makeRowContainer() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(5);
        row.setLayoutParams(lp);
        return row;
    }

    private void updateRowFocusVisuals() {
        for (int i = 0; i < rows.size(); i++) {
            boolean focused = (i == focusedRow);
            rows.get(i).root.setBackground(LiquidGlassTheme.makeGlassChip(dp(11), focused));
        }
    }

    private static int indexOf(int[] arr, int val, int fallback) {
        for (int i = 0; i < arr.length; i++) if (arr[i] == val) return i;
        return fallback;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
