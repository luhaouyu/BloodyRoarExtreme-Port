package com.brextreme.port;

/**
 * Unified JNI gateway between the Android Liquid Glass frontend and libbrextreme.so.
 */
public final class NativeEngine {
    public static final int NAV_UP = 1;
    public static final int NAV_DOWN = 2;
    public static final int NAV_LEFT = 3;
    public static final int NAV_RIGHT = 4;
    public static final int NAV_CONFIRM = 5;
    public static final int NAV_BACK = 6;
    public static final int NAV_TAB_PREV = 7;
    public static final int NAV_TAB_NEXT = 8;
    public static final int NAV_TOGGLE_MENU = 9;

    public interface MenuNavListener {
        void onMenuNav(int action);
    }

    public interface RumbleListener {
        void onRumble(int left, int right);
    }

    private static volatile MenuNavListener menuNavListener;
    private static volatile RumbleListener rumbleListener;

    private NativeEngine() {}

    public static void setMenuNavListener(MenuNavListener l) {
        menuNavListener = l;
    }

    public static void setRumbleListener(RumbleListener l) {
        rumbleListener = l;
    }

    /** Invoked by native pad_hub.cpp when physical controller navigates the overlay menu. */
    public static void onNativeMenuNav(int action) {
        MenuNavListener l = menuNavListener;
        if (l != null) l.onMenuNav(action);
    }

    /** Invoked by native pad_hub.cpp when the game triggers Xbox controller rumble. */
    public static void onNativeRumble(int left, int right) {
        RumbleListener l = rumbleListener;
        if (l != null) l.onRumble(left, right);
    }

    public static native void nativeInitBridge(String projectDir, String internalDir, String customIsoPath);

    public static native void nativeSetIsoPath(String customIsoPath);

    public static native void nativeSetTouchPad(int buttons, int analogMask, int lx, int ly, int rx, int ry);

    public static native void nativeSetOverlayOpen(boolean open);

    public static native void nativeApplyConfig(
            int renderScale, int aspectMode, int fpsLimit, boolean vsync, boolean frameSkip,
            int anisotropy, int postFilter, boolean fxaa,
            int masterVolume, boolean muted, int audioLatency,
            boolean hapticTouch, boolean gamepadRumble, int consoleLang,
            boolean showFpsHud, boolean verboseLog,
            boolean unlimitedHealth, boolean unlimitedMana);

    /** Returns float[4]: { renderFps, frameMs, framesPresented, simFps } */
    public static native float[] nativeGetTelemetry();

    public static native String nativeGetLogPath();

    public static native String nativeReadLogTail(int maxLines);

    public static native void nativeClearLogs();
}
