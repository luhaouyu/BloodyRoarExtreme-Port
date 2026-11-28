package com.brextreme.port;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persistent user settings model shared between LauncherActivity, ConsoleOverlayMenu,
 * LiquidGlassPadView, and native libbrextreme.so.
 */
public final class SettingsStore {
    private static final String PREFS = "brextreme_settings";

    public static final int PRESET_LOW_END = 0;   // 75% scale, 30fps Full Speed, Auto Skip ON
    public static final int PRESET_BALANCED = 1;  // 100% (480p), 60fps + Auto No-Slow-Mo Skip ON
    public static final int PRESET_HIGH_END = 2;  // 150% (720p), 60fps smooth, Aniso 8x
    public static final int PRESET_CUSTOM = 3;

    // Video & Performance
    public int perfPreset = PRESET_BALANCED;
    public int renderScale = 100;       // 50, 75, 100 (native 480p), 125, 150 (720p), 200 (960p)
    public int aspectMode = 1;          // 0=4:3 Original, 1=16:9 Widescreen, 2=Fill Screen
    public int fpsLimit = 60;           // 60=60 FPS, 30=30 FPS Full Speed, 0=Unlimited
    public boolean vsync = false;       // Off by default to prevent FIFO 60->30fps cliff
    public boolean frameSkip = true;    // Auto render frameskip to eliminate slow-mo on low-end GPUs
    public int anisotropy = 2;          // 0, 2, 4, 8, 16
    public int postFilter = 0;          // 0=Off, 1=Sharpen, 2=Vivid, 3=CRT
    public boolean fxaa = false;

    // Controls & Minimalist Overlay
    public int stickMode = 0;           // 0=Stick + D-Pad, 1=Stick Only, 2=D-Pad Only
    public boolean floatingStick = false;
    public int buttonOpacity = 78;      // 30..100%
    public boolean hapticTouch = true;
    public boolean gamepadRumble = true;
    public boolean showBlackWhite = true;      // LB / RB shoulder pills
    public boolean showFightingMacros = false; // Optional BEAST+ / THROW pills
    public boolean showRightStick = false;     // Optional RS Camera stick
    public boolean showButtonHints = true;     // Clean minimalist action labels (Guard, Beast, Attack, etc.)

    // Audio
    public int masterVolume = 100;      // 0..100
    public boolean muted = false;
    public int audioLatency = 1;        // 0=Low, 1=Balanced, 2=Safe

    // System & Logs
    public int consoleLanguage = 1;     // 1=EN, 2=JA, 3=DE, 4=FR, 5=ES, 6=IT
    public boolean showFpsHud = true;
    public boolean verboseLog = false;

    public void applyPreset(int preset) {
        this.perfPreset = preset;
        if (preset == PRESET_LOW_END) {
            renderScale = 75;
            fpsLimit = 30;
            frameSkip = true;
            vsync = false;
            anisotropy = 0;
            postFilter = 0;
            fxaa = false;
        } else if (preset == PRESET_BALANCED) {
            renderScale = 100;
            fpsLimit = 60;
            frameSkip = true;
            vsync = false;
            anisotropy = 2;
            postFilter = 0;
            fxaa = false;
        } else if (preset == PRESET_HIGH_END) {
            renderScale = 150;
            fpsLimit = 60;
            frameSkip = false;
            vsync = false;
            anisotropy = 8;
            postFilter = 0;
            fxaa = true;
        }
    }

    public static SettingsStore load(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SettingsStore s = new SettingsStore();
        s.perfPreset = p.getInt("perfPreset", PRESET_BALANCED);
        s.renderScale = p.getInt("renderScale", 100);
        s.aspectMode = p.getInt("aspectMode", 1);
        s.fpsLimit = p.getInt("fpsLimit", 60);
        s.vsync = p.getBoolean("vsync", false);
        s.frameSkip = p.getBoolean("frameSkip", true);
        s.anisotropy = p.getInt("anisotropy", 2);
        s.postFilter = p.getInt("postFilter", 0);
        s.fxaa = p.getBoolean("fxaa", false);

        s.stickMode = p.getInt("stickMode", 0);
        s.floatingStick = p.getBoolean("floatingStick", false);
        s.buttonOpacity = p.getInt("buttonOpacity", 78);
        s.hapticTouch = p.getBoolean("hapticTouch", true);
        s.gamepadRumble = p.getBoolean("gamepadRumble", true);
        s.showBlackWhite = p.getBoolean("showBlackWhite", true);
        s.showFightingMacros = p.getBoolean("showFightingMacros", false);
        s.showRightStick = p.getBoolean("showRightStick", false);
        s.showButtonHints = p.getBoolean("showButtonHints", true);

        s.masterVolume = p.getInt("masterVolume", 100);
        s.muted = p.getBoolean("muted", false);
        s.audioLatency = p.getInt("audioLatency", 1);

        s.consoleLanguage = p.getInt("consoleLanguage", 1);
        s.showFpsHud = p.getBoolean("showFpsHud", true);
        s.verboseLog = p.getBoolean("verboseLog", false);
        return s;
    }

    public void save(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("perfPreset", perfPreset)
                .putInt("renderScale", renderScale)
                .putInt("aspectMode", aspectMode)
                .putInt("fpsLimit", fpsLimit)
                .putBoolean("vsync", vsync)
                .putBoolean("frameSkip", frameSkip)
                .putInt("anisotropy", anisotropy)
                .putInt("postFilter", postFilter)
                .putBoolean("fxaa", fxaa)
                .putInt("stickMode", stickMode)
                .putBoolean("floatingStick", floatingStick)
                .putInt("buttonOpacity", buttonOpacity)
                .putBoolean("hapticTouch", hapticTouch)
                .putBoolean("gamepadRumble", gamepadRumble)
                .putBoolean("showBlackWhite", showBlackWhite)
                .putBoolean("showFightingMacros", showFightingMacros)
                .putBoolean("showRightStick", showRightStick)
                .putBoolean("showButtonHints", showButtonHints)
                .putInt("masterVolume", masterVolume)
                .putBoolean("muted", muted)
                .putInt("audioLatency", audioLatency)
                .putInt("consoleLanguage", consoleLanguage)
                .putBoolean("showFpsHud", showFpsHud)
                .putBoolean("verboseLog", verboseLog)
                .apply();
    }

    public void pushToNative() {
        try {
            NativeEngine.nativeApplyConfig(
                    renderScale, aspectMode, fpsLimit, vsync, frameSkip,
                    anisotropy, postFilter, fxaa,
                    masterVolume, muted, audioLatency,
                    hapticTouch, gamepadRumble, consoleLanguage,
                    showFpsHud, verboseLog);
        } catch (UnsatisfiedLinkError ignored) {
            // LauncherActivity may modify settings before libbrextreme.so is loaded
        }
    }
}
