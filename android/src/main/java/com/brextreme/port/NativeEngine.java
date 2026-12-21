package com.brextreme.port;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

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

    /** Invoked by native model_importer.cpp to decode PNG/JPEG/WEBP textures from .glb into RGBA8. */
    public static byte[] decodeImageToRgba(byte[] encoded, int targetDim) {
        if (encoded == null || encoded.length == 0 || targetDim <= 0) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = BitmapFactory.decodeByteArray(encoded, 0, encoded.length, opts);
            if (bmp == null) return null;
            Bitmap scaled = (bmp.getWidth() == targetDim && bmp.getHeight() == targetDim)
                    ? bmp : Bitmap.createScaledBitmap(bmp, targetDim, targetDim, true);
            if (scaled != bmp) bmp.recycle();
            int n = targetDim * targetDim;
            int[] px = new int[n];
            scaled.getPixels(px, 0, targetDim, 0, 0, targetDim, targetDim);
            scaled.recycle();
            byte[] rgba = new byte[n * 4];
            for (int i = 0; i < n; i++) {
                int c = px[i];
                int o = i * 4;
                rgba[o]     = (byte) ((c >> 16) & 0xFF);
                rgba[o + 1] = (byte) ((c >> 8) & 0xFF);
                rgba[o + 2] = (byte) (c & 0xFF);
                rgba[o + 3] = (byte) ((c >> 24) & 0xFF);
            }
            return rgba;
        } catch (Throwable ignored) {
            return null;
        }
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

    public static native String nativeImportHumanModel(
            String modelPath, String charCode, int costumeSlot, int rotYDeg, int scalePct, int rigMode);

    public static native boolean nativeResetHumanModel(String charCode, int costumeSlot);

    public static native boolean nativeResetAllHumanModels();

    public static native boolean nativeHasHumanMod(String charCode, int costumeSlot);
}
