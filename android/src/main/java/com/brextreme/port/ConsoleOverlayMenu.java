package com.brextreme.port;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimalist Black & Red Console Settings, Cheats & Logs Panel.
 * Rendered as a centered modal overlay inside GameActivity.
 * Supports Touch + Physical Gamepad navigation.
 */
public class ConsoleOverlayMenu extends FrameLayout {

    public interface Callbacks {
        void onSettingsChanged(SettingsStore updated);
        void onStartLayoutEditor();
        void onPickHumanModel(String charCode, String charName, int costumeSlot, int rotYDeg, int scalePct, int rigMode);
        void onCloseOverlay();
        void onExitToLauncher();
    }

    public static final int TAB_PERFORMANCE = 0;
    public static final int TAB_CONTROLS = 1;
    public static final int TAB_AUDIO = 2;
    public static final int TAB_MODS = 3;
    public static final int TAB_SYSTEM = 4;
    public static final int TAB_LOGS = 5;

    private static final String[] TABS = {"PERFORMANCE", "CONTROLS", "AUDIO", "MODS", "SYSTEM", "LOGS"};

    private static final String[] MOD_CHAR_CODES = {
        "yug", "ali", "bak", "lon", "she", "gad", "mar", "jen",
        "stu", "bus", "uli", "xio", "koh", "ura", "chr", "gan", "fan"
    };
    private static final String[] MOD_CHAR_NAMES = {
        "Yugo", "Alice", "Bakuryu", "Long", "Shenlong", "Gado", "Shina (Marvel)", "Jenny",
        "Stun", "Busuzima", "Uriko", "Xion", "Kohryu", "Uranus", "Chronos", "Ganesha", "Fang"
    };

    private int modCharIndex = 0;
    private int modCostumeSlot = 0;  // 0=P1 (0000), 1=P2 (0100), 2=Both
    private int modRigMode = 0;      // 0=Auto-Rig (Beta), 1=Manual Rig (GLB skin/weights)
    private int modRotDeg = 0;       // 0, 90, 180, 270
    private int modScalePct = 100;   // 80..120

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
            setBackgroundColor(0xCC040406);
        }
        setClickable(true);
        setFocusable(true);

        LinearLayout modal = new LinearLayout(ctx);
        modal.setOrientation(LinearLayout.VERTICAL);
        modal.setPadding(dp(embedded ? 14 : 18), dp(embedded ? 12 : 14), dp(embedded ? 14 : 18), dp(embedded ? 10 : 14));
        modal.setBackground(LiquidGlassTheme.makeGlassPanel(dp(14), false));

        // Minimalist Black & Red header bar
        if (!embedded) {
            LinearLayout header = new LinearLayout(ctx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            // Subtle vertical crimson accent indicator
            View accentBar = new View(ctx);
            accentBar.setBackgroundColor(0xFFDC2626);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), dp(18));
            barLp.rightMargin = dp(10);
            header.addView(accentBar, barLp);

            TextView title = new TextView(ctx);
            title.setText("BLOODY ROAR");
            title.setTextSize(14);
            title.setLetterSpacing(0.08f);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            title.setTextColor(0xFFF5F5F7);
            header.addView(title);

            TextView subtitle = new TextView(ctx);
            subtitle.setText("  EXTREME");
            subtitle.setTextSize(14);
            subtitle.setLetterSpacing(0.08f);
            subtitle.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            subtitle.setTextColor(0xFFEF4444);
            header.addView(subtitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView closeBtn = new TextView(ctx);
            closeBtn.setText(inGame ? "RESUME" : "CLOSE");
            closeBtn.setTextSize(11);
            closeBtn.setLetterSpacing(0.06f);
            closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
            closeBtn.setBackground(LiquidGlassTheme.makeGlassPanel(dp(8), true));
            closeBtn.setOnClickListener(v -> {
                if (callbacks != null) callbacks.onCloseOverlay();
            });
            header.addView(closeBtn);
            modal.addView(header);

            // Hairline crimson divider
            View divider = new View(ctx);
            divider.setBackgroundColor(0x38DC2626);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
            dlp.topMargin = dp(10);
            modal.addView(divider, dlp);
        }

        // Scrollable minimalist pill tabs (fits cleanly on any landscape screen)
        HorizontalScrollView tabScroll = new HorizontalScrollView(ctx);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(ctx);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(TABS[i]);
            tv.setTextSize(10);
            tv.setLetterSpacing(0.06f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(11), dp(6), dp(11), dp(6));
            tv.setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.rightMargin = dp(6);
            tabBar.addView(tv, tlp);
            tabViews.add(tv);
        }
        tabScroll.addView(tabBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams tabScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabScrollLp.topMargin = dp(embedded ? 0 : 10);
        tabScrollLp.bottomMargin = dp(10);
        modal.addView(tabScroll, tabScrollLp);

        // Scrollable option list
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        modal.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Minimalist footer legend
        if (!embedded) {
            TextView footerHint = new TextView(ctx);
            footerHint.setText("D-Pad Move   \u00B7   Left/Right Adjust   \u00B7   LB/RB Tab   \u00B7   B Resume");
            footerHint.setTextSize(10);
            footerHint.setTextColor(0x889CA3AF);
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
            tabViews.get(i).setBackground(LiquidGlassTheme.makeTabPill(dp(8), sel));
            tabViews.get(i).setTextColor(sel ? Color.WHITE : 0xFF9CA3AF);
        }
        rebuildTabContent();
    }

    public int getCurrentTab() {
        return currentTab;
    }

    public void refreshCurrentTab() {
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

        if (currentTab == TAB_PERFORMANCE) {
            final String[] presets = {"Low-End (30 FPS)", "Balanced", "High-End (60 FPS)", "Custom"};
            addOptionRow("Preset", () -> presets[Math.max(0, Math.min(3, settings.perfPreset))], dir -> {
                int cur = settings.perfPreset > 2 ? 0 : settings.perfPreset;
                int next = (cur + (dir < 0 ? -1 : 1) + 3) % 3;
                settings.applyPreset(next);
                rebuildTabContent();
            });

            final int[] fpsVals = {60, 90, 30, 0};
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

            addInfoRow("Backend", "Vulkan");

        } else if (currentTab == TAB_CONTROLS) {
            addToggleRow("Touch Controls", () -> settings.touchControls, v -> settings.touchControls = v);
            addInfoRow("Menu Shortcut", "Back / Guide / L3+R3");
            if (inGame) {
                addActionRow("Edit Touch Layout", "EDITOR", () -> {
                    if (callbacks != null) callbacks.onStartLayoutEditor();
                });
            }
            final String[] buttonStyles = {"Ink Sketch", "Iwak"};
            addOptionRow("Button Style", () -> buttonStyles[settings.buttonStyle % buttonStyles.length], dir -> {
                settings.buttonStyle = (settings.buttonStyle + (dir == 0 ? 1 : dir) + buttonStyles.length) % buttonStyles.length;
            });
            final String[] stickModes = {"Stick + D-Pad", "Stick Only", "D-Pad Only"};
            addOptionRow("Left Control Mode", () -> stickModes[settings.stickMode % stickModes.length], dir -> {
                settings.stickMode = (settings.stickMode + (dir == 0 ? 1 : dir) + stickModes.length) % stickModes.length;
            });
            addToggleRow("Floating Left Stick", () -> settings.floatingStick, v -> settings.floatingStick = v);
            addToggleRow("Show Right Stick (RS)", () -> settings.showRightStick, v -> settings.showRightStick = v);
            addToggleRow("Show Action Labels", () -> settings.showButtonHints, v -> settings.showButtonHints = v);
            addToggleRow("Show L1 / R1 Shoulders", () -> settings.showBlackWhite, v -> settings.showBlackWhite = v);
            addToggleRow("Fighting Macros (B+ / Throw)", () -> settings.showFightingMacros, v -> settings.showFightingMacros = v);

            addOptionRow("Macro A (Kick)", () -> macroLabel(settings.macroA), dir -> settings.macroA = cycleMacro(settings.macroA, dir));
            addOptionRow("Macro B (Beast)", () -> macroLabel(settings.macroB), dir -> settings.macroB = cycleMacro(settings.macroB, dir));
            addOptionRow("Macro X (Punch)", () -> macroLabel(settings.macroX), dir -> settings.macroX = cycleMacro(settings.macroX, dir));
            addOptionRow("Macro Y (Guard)", () -> macroLabel(settings.macroY), dir -> settings.macroY = cycleMacro(settings.macroY, dir));

            addOptionRow("Overlay Opacity", () -> settings.buttonOpacity + "%", dir -> {
                int step = (dir < 0) ? -10 : 10;
                settings.buttonOpacity = Math.max(10, Math.min(100, settings.buttonOpacity + step));
            });
            addToggleRow("Touch Haptic", () -> settings.hapticTouch, v -> settings.hapticTouch = v);
            addToggleRow("Gamepad Rumble", () -> settings.gamepadRumble, v -> settings.gamepadRumble = v);

        } else if (currentTab == TAB_AUDIO) {
            addOptionRow("Master Volume", () -> settings.masterVolume + "%", dir -> {
                int step = (dir < 0) ? -10 : 10;
                settings.masterVolume = Math.max(0, Math.min(100, settings.masterVolume + step));
            });
            addToggleRow("Mute Audio", () -> settings.muted, v -> settings.muted = v);
            final String[] latNames = {"Low", "Balanced", "Safe"};
            addOptionRow("Latency Buffer", () -> latNames[settings.audioLatency % latNames.length], dir -> {
                settings.audioLatency = (settings.audioLatency + (dir == 0 ? 1 : dir) + latNames.length) % latNames.length;
            });

        } else if (currentTab == TAB_MODS) {
            addOptionRow("Fighter (Human)", () -> MOD_CHAR_NAMES[modCharIndex], dir -> {
                modCharIndex = (modCharIndex + (dir < 0 ? -1 : 1) + MOD_CHAR_CODES.length) % MOD_CHAR_CODES.length;
                rebuildTabContent();
            });
            final String[] rigModes = {"Auto-Rig (Beta)", "Manual Rig (GLB)"};
            addOptionRow("Rig Mode", () -> rigModes[modRigMode % rigModes.length], dir -> {
                modRigMode = (modRigMode + (dir < 0 ? -1 : 1) + rigModes.length) % rigModes.length;
                rebuildTabContent();
            });
            // Prominent mode banner: warns clearly when Auto-Rig is selected, or confirms Manual Rig GLB mode
            TextView rigBanner = new TextView(getContext());
            rigBanner.setTextSize(10.5f);
            rigBanner.setPadding(dp(10), dp(7), dp(10), dp(7));
            rigBanner.setBackground(LiquidGlassTheme.makeGlassChip(dp(8), false));
            if (modRigMode == 0) {
                rigBanner.setTextColor(0xFFFBBF24);
                rigBanner.setText("\u26A0 Auto-Rig (Beta): Beberapa model mungkin masih ada bug rig/pose. Untuk hasil paling rapi, rig manual di Blender (.GLB) lalu pilih Manual Rig.");
            } else {
                rigBanner.setTextColor(0xFF34D399);
                rigBanner.setText("\u2713 Manual Rig: Menggunakan tulang & weight asli dari file .GLB (Blender / Mixamo) tanpa auto-rig.");
            }
            LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerLp.bottomMargin = dp(6);
            listContainer.addView(rigBanner, bannerLp);

            final String[] slots = {"P1 (0000)", "P2 (0100)", "Both"};
            addOptionRow("Costume Slot", () -> slots[modCostumeSlot % slots.length], dir -> {
                modCostumeSlot = (modCostumeSlot + (dir < 0 ? -1 : 1) + slots.length) % slots.length;
                rebuildTabContent();
            });
            final int[] rots = {0, 90, 180, 270};
            addOptionRow("Model Rotation", () -> modRotDeg + "\u00B0", dir -> {
                int pos = indexOf(rots, modRotDeg, 0);
                modRotDeg = rots[(pos + (dir < 0 ? -1 : 1) + rots.length) % rots.length];
            });
            final int[] mscales = {80, 90, 100, 110, 120};
            addOptionRow("Scale Adjust", () -> modScalePct + "%", dir -> {
                int pos = indexOf(mscales, modScalePct, 2);
                modScalePct = mscales[(pos + (dir < 0 ? -1 : 1) + mscales.length) % mscales.length];
            });
            boolean hasMod = false;
            try {
                hasMod = NativeEngine.nativeHasHumanMod(MOD_CHAR_CODES[modCharIndex], modCostumeSlot);
            } catch (UnsatisfiedLinkError ignored) {}
            addInfoRow("Status (" + MOD_CHAR_NAMES[modCharIndex] + ")", hasMod ? "CUSTOM 3D MOD ACTIVE" : "Original");
            String importLabel = (modRigMode == 1)
                    ? "Import Rigged Model (.GLB)"
                    : "Import 3D Model (.GLB / .OBJ)";
            addActionRow(importLabel, "IMPORT", () -> {
                if (callbacks != null) {
                    callbacks.onPickHumanModel(MOD_CHAR_CODES[modCharIndex], MOD_CHAR_NAMES[modCharIndex],
                            modCostumeSlot, modRotDeg, modScalePct, modRigMode);
                }
            });
            addActionRow("Reset " + MOD_CHAR_NAMES[modCharIndex] + " to Original", "RESET", () -> {
                try {
                    NativeEngine.nativeResetHumanModel(MOD_CHAR_CODES[modCharIndex], modCostumeSlot);
                } catch (UnsatisfiedLinkError ignored) {}
                rebuildTabContent();
            });
            addActionRow("Reset All Human Mods", "CLEAR ALL", () -> {
                try {
                    NativeEngine.nativeResetAllHumanModels();
                } catch (UnsatisfiedLinkError ignored) {}
                rebuildTabContent();
            });
            addInfoRow("Tip", modRigMode == 1
                    ? "Export .GLB with Armature + Skinning from Blender/Mixamo. Beast stays original!"
                    : "Use T-Pose/A-Pose .glb (Sketchfab). Beast stays original!");

        } else if (currentTab == TAB_SYSTEM) {
            addToggleRow("FPS & Speed HUD", () -> settings.showFpsHud, v -> settings.showFpsHud = v);
            final String[] langs = {"", "English", "Japanese", "German", "French", "Spanish", "Italian"};
            addOptionRow("Console Language", () -> langs[Math.max(1, Math.min(6, settings.consoleLanguage))], dir -> {
                int next = settings.consoleLanguage + (dir == 0 ? 1 : dir);
                if (next < 1) next = 6;
                if (next > 6) next = 1;
                settings.consoleLanguage = next;
            });
            addInfoRow("Backend", "Vulkan");
            addInfoRow("Project Folder", ProjectStorage.projectDir(getContext()).getAbsolutePath());
            addInfoRow("Mods Folder", new File(ProjectStorage.projectDir(getContext()), "mods").getAbsolutePath());
            addInfoRow("Active Game ISO", ProjectStorage.describeActiveIso(getContext()));
            if (inGame) {
                addActionRow("Exit Game", "EXIT", () -> {
                    if (callbacks != null) callbacks.onExitToLauncher();
                });
            }

        } else if (currentTab == TAB_LOGS) {
            addToggleRow("Verbose Logging", () -> settings.verboseLog, v -> settings.verboseLog = v);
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
            logBox.setTextColor(0xFFD1D5DB);
            logBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            logBox.setBackground(LiquidGlassTheme.makeGlassChip(dp(8), false));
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
        LinearLayout row = makeRowContainer();
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextSize(12.5f);
        name.setTextColor(0xFFE5E7EB);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(getContext());
        val.setTextSize(11);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setPadding(dp(12), dp(4), dp(12), dp(4));
        applyValueStyle(val, getter.get() ? "ON" : "OFF");
        row.addView(val);

        final int idx = rows.size();
        RowAdjust adjuster = dir -> setter.accept(!getter.get());
        Runnable refresh = () -> applyValueStyle(val, getter.get() ? "ON" : "OFF");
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

    private void applyValueStyle(TextView val, String text) {
        val.setText(text);
        boolean isOn = "ON".equals(text);
        boolean isOff = "OFF".equals(text) || "OFF (1x)".equals(text) || "Off".equals(text) || "None".equals(text);
        val.setBackground(LiquidGlassTheme.makeValueBadge(dp(6), isOn));
        if (isOn) {
            val.setTextColor(0xFFEF4444);
        } else if (isOff) {
            val.setTextColor(0xFF71717A);
        } else {
            val.setTextColor(0xFFF8FAFC);
        }
    }

    private TextView makeStepArrow(String symbol) {
        TextView btn = new TextView(getContext());
        btn.setText(symbol);
        btn.setTextSize(12);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(0xFFE5E7EB);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(10), dp(4), dp(10), dp(4));
        btn.setBackground(LiquidGlassTheme.makeValueBadge(dp(6), false));
        return btn;
    }

    private void addOptionRow(String label, StringSupplier valueFn, RowAdjust adjuster) {
        LinearLayout row = makeRowContainer();
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextSize(12.5f);
        name.setTextColor(0xFFE5E7EB);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout stepper = new LinearLayout(getContext());
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);

        TextView prevBtn = makeStepArrow("<");
        TextView val = new TextView(getContext());
        val.setTextSize(11);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setGravity(Gravity.CENTER);
        val.setMinWidth(dp(62));
        val.setPadding(dp(10), dp(4), dp(10), dp(4));
        applyValueStyle(val, valueFn.get());
        TextView nextBtn = makeStepArrow(">");

        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valLp.leftMargin = dp(5);
        valLp.rightMargin = dp(5);
        stepper.addView(prevBtn);
        stepper.addView(val, valLp);
        stepper.addView(nextBtn);
        row.addView(stepper);

        final int idx = rows.size();
        Runnable refresh = () -> applyValueStyle(val, valueFn.get());
        RowItem item = new RowItem(row, val, adjuster, refresh);
        rows.add(item);

        prevBtn.setOnClickListener(v -> {
            focusedRow = idx;
            adjuster.adjust(-1);
            commitSettings();
            if (idx < rows.size()) refresh.run();
            updateRowFocusVisuals();
        });
        nextBtn.setOnClickListener(v -> {
            focusedRow = idx;
            adjuster.adjust(1);
            commitSettings();
            if (idx < rows.size()) refresh.run();
            updateRowFocusVisuals();
        });
        val.setOnClickListener(v -> {
            focusedRow = idx;
            adjuster.adjust(1);
            commitSettings();
            if (idx < rows.size()) refresh.run();
            updateRowFocusVisuals();
        });
        row.setOnClickListener(v -> {
            focusedRow = idx;
            updateRowFocusVisuals();
        });
        listContainer.addView(row);
    }

    private void addActionRow(String label, String btnText, Runnable onRun) {
        LinearLayout row = makeRowContainer();
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextSize(12.5f);
        name.setTextColor(0xFFF3F4F6);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btn = new TextView(getContext());
        btn.setText(btnText);
        btn.setTextSize(10.5f);
        btn.setLetterSpacing(0.05f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setPadding(dp(12), dp(5), dp(12), dp(5));
        btn.setBackground(LiquidGlassTheme.makeGlassPanel(dp(7), true));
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
        name.setTextSize(11.5f);
        name.setTextColor(0xFF9CA3AF);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.36f));

        TextView val = new TextView(getContext());
        val.setText(value);
        val.setTextSize(11);
        val.setTextColor(0xFFD1D5DB);
        val.setGravity(Gravity.END);
        row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.64f));
        listContainer.addView(row);
    }

    private LinearLayout makeRowContainer() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(5);
        row.setLayoutParams(lp);
        return row;
    }

    private void updateRowFocusVisuals() {
        for (int i = 0; i < rows.size(); i++) {
            boolean focused = (i == focusedRow);
            rows.get(i).root.setBackground(LiquidGlassTheme.makeGlassChip(dp(8), focused));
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
