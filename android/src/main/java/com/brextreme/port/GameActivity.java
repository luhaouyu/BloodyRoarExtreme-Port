package com.brextreme.port;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.util.Locale;

/**
 * SDL3 Vulkan GameActivity hosting:
 *  - libbrextreme.so (statically recompiled Bloody Roar: Extreme XDK 5233)
 *  - LiquidGlassPadView (Liquid Glass buttons + realistic 3D console thumbstick + Layout Editor)
 *  - ConsoleOverlayMenu (center arcade/console modal navigable via Touch & physical Gamepad)
 *  - Floating Liquid Glass FPS / Frame-Time HUD pill
 */
public class GameActivity extends SDLActivity {
    private ParcelFileDescriptor safIsoFd;
    private SettingsStore settings;
    private LiquidGlassPadView padView;
    private ConsoleOverlayMenu overlayMenu;
    private TextView fpsHudPill;
    private LinearLayout editToolbar;
    private TextView editLabelView;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean hudRunning = false;

    @Override
    protected String[] getLibraries() {
        return new String[] {"SDL3", "brextreme"};
    }

    @Override
    protected String getMainSharedObject() {
        return getContext().getApplicationInfo().nativeLibraryDir + "/libbrextreme.so";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ProjectStorage.ensureSubfolders(this);
        settings = SettingsStore.load(this);

        // Open custom SAF ISO fd if user picked one; otherwise native engine auto-scans /storage/emulated/0/Project/
        String customIsoPath = "";
        Uri customUri = ProjectStorage.savedCustomUri(this);
        if (customUri != null) {
            try {
                safIsoFd = getContentResolver().openFileDescriptor(customUri, "r");
                if (safIsoFd != null) customIsoPath = "/proc/self/fd/" + safIsoFd.getFd();
            } catch (Exception ignored) {
                customIsoPath = "";
            }
        } else {
            File autoIso = ProjectStorage.findIsoInProjectFolder(this);
            if (autoIso != null) customIsoPath = autoIso.getAbsolutePath();
        }

        // super.onCreate loads libSDL3.so and libbrextreme.so
        super.onCreate(savedInstanceState);

        String projectDir = ProjectStorage.projectDir(this).getAbsolutePath();
        String internalDir = getFilesDir().getAbsolutePath();
        try {
            NativeEngine.nativeInitBridge(projectDir, internalDir, customIsoPath);
            settings.pushToNative();
        } catch (UnsatisfiedLinkError ignored) {
        }

        buildOverlays();
        wireNativeCallbacks();
        startHudUpdater();
    }

    private void buildOverlays() {
        // 1. Liquid Glass Virtual Pad + 3D Analog Stick
        padView = new LiquidGlassPadView(this, settings, new LiquidGlassPadView.HostCallbacks() {
            @Override
            public void onOpenMenu() {
                toggleOverlay(true);
            }

            @Override
            public void onEditModeChanged(boolean editing, String selectedLabel) {
                editToolbar.setVisibility(editing ? View.VISIBLE : View.GONE);
                editLabelView.setText(selectedLabel == null ? "Drag any button or 3D stick" : "Selected: " + selectedLabel);
            }
        });
        addContentView(padView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Compact Liquid Glass FPS HUD pill (top-left)
        fpsHudPill = new TextView(this);
        fpsHudPill.setText("60.0 FPS  \u2022  16.6 ms");
        fpsHudPill.setTextSize(11);
        fpsHudPill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        fpsHudPill.setTextColor(0xFFDBEAFE);
        fpsHudPill.setPadding(dp(12), dp(5), dp(12), dp(5));
        fpsHudPill.setBackground(LiquidGlassTheme.makeGlassChip(dp(14), false));
        fpsHudPill.setVisibility(settings.showFpsHud ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        hudLp.leftMargin = dp(16);
        hudLp.topMargin = dp(12);
        addContentView(fpsHudPill, hudLp);

        // 3. Layout Editor Floating Liquid Glass Toolbar (top-center)
        editToolbar = new LinearLayout(this);
        editToolbar.setOrientation(LinearLayout.HORIZONTAL);
        editToolbar.setGravity(Gravity.CENTER_VERTICAL);
        editToolbar.setPadding(dp(12), dp(8), dp(12), dp(8));
        editToolbar.setBackground(LiquidGlassTheme.makeGlassPanel(dp(18), false));
        editToolbar.setVisibility(View.GONE);

        editLabelView = new TextView(this);
        editLabelView.setText("Drag any button or 3D stick");
        editLabelView.setTextSize(12);
        editLabelView.setTypeface(Typeface.DEFAULT_BOLD);
        editLabelView.setTextColor(Color.WHITE);
        editLabelView.setPadding(dp(6), 0, dp(10), 0);
        editToolbar.addView(editLabelView);

        editToolbar.addView(makeToolChip("SIZE -", v -> padView.adjustSelectedScale(-0.008f)));
        editToolbar.addView(makeToolChip("SIZE +", v -> padView.adjustSelectedScale(0.008f)));
        editToolbar.addView(makeToolChip("RESET", v -> padView.resetDefaultLayout()));
        editToolbar.addView(makeToolChip("SAVE & DONE", v -> {
            padView.setEditMode(false);
            NativeEngine.nativeSetOverlayOpen(false);
        }));

        FrameLayout.LayoutParams editLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        editLp.topMargin = dp(14);
        addContentView(editToolbar, editLp);

        // 4. Center Arcade / Console Overlay Menu
        overlayMenu = new ConsoleOverlayMenu(this, settings, true, new ConsoleOverlayMenu.Callbacks() {
            @Override
            public void onSettingsChanged(SettingsStore updated) {
                settings = updated;
                padView.applySettings(updated);
                fpsHudPill.setVisibility(updated.showFpsHud ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onStartLayoutEditor() {
                overlayMenu.setVisibility(View.GONE);
                padView.setEditMode(true);
            }

            @Override
            public void onCloseOverlay() {
                toggleOverlay(false);
            }

            @Override
            public void onExitToLauncher() {
                finish();
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        });
        overlayMenu.setVisibility(View.GONE);
        addContentView(overlayMenu, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView makeToolChip(String label, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.WHITE);
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        tv.setBackground(LiquidGlassTheme.makeGlassChip(dp(12), "SAVE & DONE".equals(label)));
        tv.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void toggleOverlay(boolean open) {
        overlayMenu.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) padView.releaseAllInputs();
        try {
            NativeEngine.nativeSetOverlayOpen(open);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    private void wireNativeCallbacks() {
        NativeEngine.setMenuNavListener(action -> uiHandler.post(() -> {
            if (action == NativeEngine.NAV_TOGGLE_MENU) {
                toggleOverlay(overlayMenu.getVisibility() != View.VISIBLE);
            } else {
                overlayMenu.handleGamepadNav(action);
            }
        }));

        NativeEngine.setRumbleListener((left, right) -> {
            if (!settings.gamepadRumble) return;
            int strength = Math.min(255, Math.max(left, right) >> 8);
            if (strength < 20) return;
            Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(45, strength));
                } else {
                    vib.vibrate(45);
                }
            }
        });
    }

    private void startHudUpdater() {
        hudRunning = true;
        uiHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!hudRunning) return;
                if (settings.showFpsHud && fpsHudPill.getVisibility() == View.VISIBLE) {
                    try {
                        float[] t = NativeEngine.nativeGetTelemetry();
                        if (t != null && t.length >= 2) {
                            fpsHudPill.setText(String.format(Locale.US, "%.1f FPS  \u2022  %.1f ms", t[0], t[1]));
                        }
                    } catch (UnsatisfiedLinkError ignored) {
                    }
                }
                uiHandler.postDelayed(this, 400);
            }
        }, 400);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (padView.isEditMode()) {
                padView.setEditMode(false);
                NativeEngine.nativeSetOverlayOpen(false);
            } else {
                toggleOverlay(overlayMenu.getVisibility() != View.VISIBLE);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        hudRunning = false;
        NativeEngine.setMenuNavListener(null);
        NativeEngine.setRumbleListener(null);
        super.onDestroy();
        try {
            if (safIsoFd != null) safIsoFd.close();
        } catch (Exception ignored) {
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
