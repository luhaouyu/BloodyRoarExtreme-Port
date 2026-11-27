package com.brextreme.port;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persistent user settings model shared between LauncherActivity, ConsoleOverlayMenu, LiquidGlassPadView,
 * and native libbrextreme.so.
 */
public final class SettingsStore {
    private static final String PREFS = "brextreme_settings";

    // Video
    public int renderScale = 100;       // 50, 75, 100, 125, 150, 200
    public int aspectMode = 1;          // 0=4:3 Original, 1=16:9 Widescreen, 2=Fill Screen
    public int fpsLimit = 60;           // 30, 60, 0=Unlimited
    public boolean vsync = true;
    public boolean frameSkip = false;
    public int anisotropy = 4;          // 0, 2, 4, 8, 16
    public int postFilter = 0;          // 0=Off, 1=Sharpen, 2=Vivid, 3=CRT
    public boolean fxaa = false;

    // Controls & Virtual Pad
    public int stickMode = 0;           // 0=3D Stick + D-Pad, 1=3D Stick Only, 2=D-Pad Only
    public boolean floatingStick = false;
    public int buttonOpacity = 88;      // 30..100%
    public boolean hapticTouch = true;
    public boolean gamepadRumble = true;
    public boolean showBlackWhite = true;
    public boolean showFightingMacros = true;

    // Audio
    public int masterVolume = 100;      // 0..100
    public boolean muted = false;
    public int audioLatency = 1;        // 0=Low, 1=Balanced, 2=Safe

    // System & Logs
    public int consoleLanguage = 1;     // 1=EN, 2=JA, 3=DE, 4=FR, 5=ES, 6=IT
    public boolean showFpsHud = true;
    public boolean verboseLog = true;

    public static SettingsStore load(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SettingsStore s = new SettingsStore();
        s.renderScale = p.getInt("renderScale", 100);
        s.aspectMode = p.getInt("aspectMode", 1);
        s.fpsLimit = p.getInt("fpsLimit", 60);
        s.vsync = p.getBoolean("vsync", true);
        s.frameSkip = p.getBoolean("frameSkip", false);
        s.anisotropy = p.getInt("anisotropy", 4);
        s.postFilter = p.getInt("postFilter", 0);
        s.fxaa = p.getBoolean("fxaa", false);

        s.stickMode = p.getInt("stickMode", 0);
        s.floatingStick = p.getBoolean("floatingStick", false);
        s.buttonOpacity = p.getInt("buttonOpacity", 88);
        s.hapticTouch = p.getBoolean("hapticTouch", true);
        s.gamepadRumble = p.getBoolean("gamepadRumble", true);
        s.showBlackWhite = p.getBoolean("showBlackWhite", true);
        s.showFightingMacros = p.getBoolean("showFightingMacros", true);

        s.masterVolume = p.getInt("masterVolume", 100);
        s.muted = p.getBoolean("muted", false);
        s.audioLatency = p.getInt("audioLatency", 1);

        s.consoleLanguage = p.getInt("consoleLanguage", 1);
        s.showFpsHud = p.getBoolean("showFpsHud", true);
        s.verboseLog = p.getBoolean("verboseLog", true);
        return s;
    }

    public void save(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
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
