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
 * Minimalist Console Settings & Logs Panel.
 * Rendered as a centered frosted modal overlay inside GameActivity.
 * Supports Touch + Physical Gamepad navigation.
 */
public class ConsoleOverlayMenu extends FrameLayout {

    public interface Callbacks {
        void onSettingsChanged(SettingsStore updated);
        void onStartLayoutEditor();
        void onCloseOverlay();
        void onExitToLauncher();
    }

    public static final int TAB_PERFORMANCE = 0;
    public static final int TAB_CONTROLS = 1;
    public static final int TAB_AUDIO = 2;
    public static final int TAB_SYSTEM = 3;
    public static final int TAB_LOGS = 4;

    private static final String[] TABS = {"PERFORMANCE", "CONTROLS", "AUDIO", "SYSTEM", "LOGS"};

    private final SettingsStore settings;
    private final Callbacks callbacks;
    private final boolean inGame;
    private final boolean embedded;

    private final LinearLayout tabBar;
    private final LinearLayout listContainer;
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
        this(ctx, settings, inGame, false, callbacks);
    }

    public ConsoleOverlayMenu(Context ctx, SettingsStore settings, boolean inGame, boolean embedded, Callbacks callbacks) {
        super(ctx);
        this.settings = settings;
        this.inGame = inGame;
        this.embedded = embedded;
        this.callbacks = callbacks;

        if (!embedded) {
            setBackgroundColor(0xB805070B);
        }
        setClickable(true);
        setFocusable(true);

        LinearLayout modal = new LinearLayout(ctx);
        modal.setOrientation(LinearLayout.VERTICAL);
        modal.setPadding(dp(embedded ? 16 : 20), dp(embedded ? 12 : 16), dp(embedded ? 16 : 20), dp(embedded ? 12 : 16));
        modal.setBackground(LiquidGlassTheme.makeGlassPanel(dp(18), false));

        // Header bar (compact in modal mode, omitted when embedded inside Launcher top-bar)
        if (!embedded) {
            LinearLayout header = new LinearLayout(ctx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            TextView title = new TextView(ctx);
            title.setText("Bloody Roar: Extreme");
            title.setTextSize(16);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setTextColor(0xFFF8FAFC);
            header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView closeBtn = new TextView(ctx);
            closeBtn.setText(inGame ? "Resume" : "Close");
            closeBtn.setTextSize(12);
            closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
            closeBtn.setTextColor(0xFF0D1117);
            closeBtn.setPadding(dp(16), dp(6), dp(16), dp(6));
            closeBtn.setBackground(LiquidGlassTheme.makeGlassPanel(dp(16), true));
            closeBtn.setOnClickListener(v -> {
                if (callbacks != null) callbacks.onCloseOverlay();
            });
            header.addView(closeBtn);
            modal.addView(header);
        }

        // Minimalist category pill tabs
        tabBar = new LinearLayout(ctx);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tabBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabBarLp.topMargin = dp(embedded ? 0 : 12);
        tabBarLp.bottomMargin = dp(10);
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(TABS[i]);
            tv.setTextSize(11);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(12), dp(6), dp(12), dp(6));
            tv.setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.rightMargin = dp(6);
            tabBar.addView(tv, tlp);
            tabViews.add(tv);
        }
        modal.addView(tabBar, tabBarLp);

        // Scrollable option list
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        modal.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Minimalist footer legend (only in modal mode; Launcher renders its own console bottom bar)
        if (!embedded) {
            TextView footerHint = new TextView(ctx);
            footerHint.setText("D-Pad Move   \u00B7   Left/Right Adjust   \u00B7   LB/RB Category   \u00B7   B Resume");
            footerHint.setTextSize(10);
            footerHint.setTextColor(0x9994A3B8);
            footerHint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = dp(8);
            modal.addView(footerHint, flp);
        }

        if (embedded) {
            addView(modal, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            int modalW = Math.min(dp(620), Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.84f));
            int modalH = Math.min(dp(370), Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.84f));
            addView(modal, new LayoutParams(modalW, modalH, Gravity.CENTER));
        }

        selectTab(0);
    }

    public void selectTab(int idx) {
        currentTab = (idx + TABS.length) % TABS.length;
        focusedRow = 0;
        for (int i = 0; i < tabViews.size(); i++) {
            boolean sel = (i == currentTab);
            tabViews.get(i).setBackground(LiquidGlassTheme.makeTabPill(dp(14), sel));
            tabViews.get(i).setTextColor(sel ? 0xFF0D1117 : 0xAA94A3B8);
        }
        rebuildTabContent();
    }

    public int getCurrentTab() {
        return currentTab;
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

        if (currentTab == TAB_PERFORMANCE) {
            // Merged Video + Performance Optimization (concise minimalist labels)
            final String[] presets = {"Low-End (30 FPS)", "Balanced", "High-End (60 FPS)", "Custom"};
            addOptionRow("Preset", () -> presets[Math.max(0, Math.min(3, settings.perfPreset))], dir -> {
                int cur = settings.perfPreset > 2 ? 0 : settings.perfPreset;
                int next = (cur + (dir < 0 ? -1 : 1) + 3) % 3;
                settings.applyPreset(next);
                rebuildTabContent();
            });

            final int[] fpsVals = {60, 30, 0};
            addOptionRow("FPS Limit", () -> {
                if (settings.fpsLimit == 0) return "Unlimited";
                return settings.fpsLimit + " FPS";
            }, dir -> {
                int pos = indexOf(fpsVals, settings.fpsLimit, 0);
                settings.fpsLimit = fpsVals[(pos + (dir == 0 ? 1 : dir) + fpsVals.length) % fpsVals.length];
                settings.perfPreset = SettingsStore.PRESET_CUSTOM;
            });

            addToggleRow("Auto Frame Skip", () -> settings.frameSkip, v -> {
                settings.frameSkip = v;
                settings.perfPreset = SettingsStore.PRESET_CUSTOM;
            });

            final int[] scales = {50, 75, 100, 125, 150, 200};
            addOptionRow("Resolution", () -> settings.renderScale + "%", dir -> {
                int pos = indexOf(scales, settings.renderScale, 2);
                settings.renderScale = scales[(pos + (dir == 0 ? 1 : dir) + scales.length) % scales.length];
                settings.perfPreset = SettingsStore.PRESET_CUSTOM;
            });

            final String[] aspects = {"4:3", "16:9", "Fill"};
            addOptionRow("Aspect Ratio", () -> aspects[settings.aspectMode % aspects.length], dir -> {
                settings.aspectMode = (settings.aspectMode + (dir == 0 ? 1 : dir) + aspects.length) % aspects.length;
            });

            addToggleRow("VSync", () -> settings.vsync, v -> {
                settings.vsync = v;
                settings.perfPreset = SettingsStore.PRESET_CUSTOM;
            });

            final int[] anisoVals = {0, 2, 4, 8, 16};
            addOptionRow("Anisotropic", () -> settings.anisotropy == 0 ? "Off" : settings.anisotropy + "x", dir -> {
                int pos = indexOf(anisoVals, settings.anisotropy, 1);
                settings.anisotropy = anisoVals[(pos + (dir == 0 ? 1 : dir) + anisoVals.length) % anisoVals.length];
                settings.perfPreset = SettingsStore.PRESET_CUSTOM;
            });

            final String[] filters = {"None", "Sharpen", "Vivid", "CRT"};
            addOptionRow("Filter", () -> filters[settings.postFilter % filters.length], dir -> {
                settings.postFilter = (settings.postFilter + (dir == 0 ? 1 : dir) + filters.length) % filters.length;
            });

            addToggleRow("FXAA", () -> settings.fxaa, v -> {
                settings.fxaa = v;
                settings.perfPreset = SettingsStore.PRESET_CUSTOM;
            });

            addInfoRow("Backend", "VK");

        } else if (currentTab == TAB_CONTROLS) {
            if (inGame) {
                addActionRow("Edit Touch Layout (Drag & Resize)", "OPEN EDITOR", () -> {
                    if (callbacks != null) callbacks.onStartLayoutEditor();
                });
            }
            final String[] stickModes = {"Stick + D-Pad", "Stick Only", "D-Pad Only"};
            addOptionRow("Left Control Mode", () -> stickModes[settings.stickMode % stickModes.length], dir -> {
                settings.stickMode = (settings.stickMode + (dir == 0 ? 1 : dir) + stickModes.length) % stickModes.length;
            });
            addToggleRow("Floating Left Stick", () -> settings.floatingStick, v -> settings.floatingStick = v);
            addToggleRow("Show Right Stick (RS)", () -> settings.showRightStick, v -> settings.showRightStick = v);
            addToggleRow("Show Action Labels", () -> settings.showButtonHints, v -> settings.showButtonHints = v);
            addToggleRow("Show L1 / R1 Shoulder Buttons", () -> settings.showBlackWhite, v -> settings.showBlackWhite = v);
            addToggleRow("Show Fighting Macros (B+ / Throw)", () -> settings.showFightingMacros, v -> settings.showFightingMacros = v);

            // Per-button press macros: one tap becomes 2..5 quick presses
            addOptionRow("Macro A (Kick)", () -> macroLabel(settings.macroA), dir -> settings.macroA = cycleMacro(settings.macroA, dir));
            addOptionRow("Macro B (Beast)", () -> macroLabel(settings.macroB), dir -> settings.macroB = cycleMacro(settings.macroB, dir));
            addOptionRow("Macro X (Punch)", () -> macroLabel(settings.macroX), dir -> settings.macroX = cycleMacro(settings.macroX, dir));
            addOptionRow("Macro Y (Guard)", () -> macroLabel(settings.macroY), dir -> settings.macroY = cycleMacro(settings.macroY, dir));

            addOptionRow("Overlay Opacity", () -> settings.buttonOpacity + "%", dir -> {
                int step = (dir < 0) ? -10 : 10;
                settings.buttonOpacity = Math.max(30, Math.min(100, settings.buttonOpacity + step));
            });
            addToggleRow("Touch Haptic Feedback", () -> settings.hapticTouch, v -> settings.hapticTouch = v);
            addToggleRow("Controller / Phone Rumble", () -> settings.gamepadRumble, v -> settings.gamepadRumble = v);

        } else if (currentTab == TAB_AUDIO) {
            addOptionRow("Master Volume", () -> settings.masterVolume + "%", dir -> {
                int step = (dir < 0) ? -10 : 10;
                settings.masterVolume = Math.max(0, Math.min(100, settings.masterVolume + step));
            });
            addToggleRow("Mute Audio", () -> settings.muted, v -> settings.muted = v);
            final String[] latNames = {"Low", "Balanced", "Safe"};
            addOptionRow("Audio Latency Buffer", () -> latNames[settings.audioLatency % latNames.length], dir -> {
                settings.audioLatency = (settings.audioLatency + (dir == 0 ? 1 : dir) + latNames.length) % latNames.length;
            });

        } else if (currentTab == TAB_SYSTEM) {
            addOptionRow("Cheat Mode \uD83D\uDE02", () -> settings.cheatMode ? "ON \uD83D\uDE02" : "OFF", v -> {
                settings.cheatMode = !settings.cheatMode;
            });
            addToggleRow("Show Minimal FPS & Speed HUD", () -> settings.showFpsHud, v -> settings.showFpsHud = v);
            final String[] langs = {"", "English", "Japanese", "German", "French", "Spanish", "Italian"};
            addOptionRow("Console Language", () -> langs[Math.max(1, Math.min(6, settings.consoleLanguage))], dir -> {
                int next = settings.consoleLanguage + (dir == 0 ? 1 : dir);
                if (next < 1) next = 6;
                if (next > 6) next = 1;
                settings.consoleLanguage = next;
            });
            addInfoRow("Backend", "VK");
            addInfoRow("Project Folder", ProjectStorage.projectDir(getContext()).getAbsolutePath());
            addInfoRow("Active Game ISO", ProjectStorage.describeActiveIso(getContext()));
            if (inGame) {
                addActionRow("Return to Launcher", "EXIT GAME", () -> {
                    if (callbacks != null) callbacks.onExitToLauncher();
                });
            }

        } else if (currentTab == TAB_LOGS) {
            addToggleRow("Verbose Debug Logging", () -> settings.verboseLog, v -> settings.verboseLog = v);
            addInfoRow("Log Path", ProjectStorage.logFile(getContext()).getAbsolutePath());
            addActionRow("Clear Log File", "CLEAR", () -> {
                try { NativeEngine.nativeClearLogs(); } catch (UnsatisfiedLinkError ignored) {}
                File lf = ProjectStorage.logFile(getContext());
                if (lf.exists()) lf.delete();
                rebuildTabContent();
            });
            TextView logBox = new TextView(getContext());
            logBox.setTypeface(Typeface.MONOSPACE);
            logBox.setTextSize(10);
            logBox.setTextColor(0xFFCBD5E1);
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
        if (!f.exists()) return "No log written yet. Launch the game to create bloodyroar.log in /storage/emulated/0/BloodyRoar/.";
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
        val.setTextSize(12);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setTextColor(0xFFFFFFFF);
        val.setPadding(dp(10), dp(4), dp(10), dp(4));
        row.addView(val);

        final int idx = rows.size();
        Runnable refresh = () -> val.setText(valueFn.get());
        RowItem item = new RowItem(row, val, adjuster, refresh);
        rows.add(item);

        row.setOnClickListener(v -> {
            focusedRow = idx;
            adjuster.adjust(1);
            commitSettings();
            if (idx < rows.size()) refresh.run();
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
        btn.setTextSize(11);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(0xFF0D1117);
        btn.setPadding(dp(12), dp(5), dp(12), dp(5));
        btn.setBackground(LiquidGlassTheme.makeGlassPanel(dp(12), true));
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
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f));

        TextView val = new TextView(getContext());
        val.setText(value);
        val.setTextSize(11);
        val.setTextColor(0xFFE2E8F0);
        val.setGravity(Gravity.END);
        row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f));
        listContainer.addView(row);
    }

    private LinearLayout makeRowContainer() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(9), dp(14), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(5);
        row.setLayoutParams(lp);
        return row;
    }

    private void updateRowFocusVisuals() {
        for (int i = 0; i < rows.size(); i++) {
            boolean focused = (i == focusedRow);
            rows.get(i).root.setBackground(LiquidGlassTheme.makeGlassChip(dp(10), focused));
        }
    }

    private static String macroLabel(int count) {
        return count <= 1 ? "OFF (1x)" : count + "x";
    }

    private static int cycleMacro(int current, int dir) {
        int next = current + (dir == 0 ? 1 : dir);
        if (next < 1) next = 5;
        if (next > 5) next = 1;
        return next;
    }

    private static int indexOf(int[] arr, int val, int fallback) {
        for (int i = 0; i < arr.length; i++) if (arr[i] == val) return i;
        return fallback;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
