package com.brextreme.port;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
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
 *  - libbrextreme.so (Native ARM64 statically recompiled Bloody Roar: Extreme on Vulkan 1.1+)
 *  - Minimalist dark frosted-glass virtual gamepad overlay + Layout Editor
 *  - Minimalist Console Settings Modal (Touch + Physical Gamepad)
 *  - Compact FPS & Speed % HUD pill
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
    private final Handler macroKeyHandler = new Handler(Looper.getMainLooper());
    private static final int REQUEST_PICK_ISO = 4401;
    private static final int REQUEST_PICK_MODEL = 4402;
    private static final long MACRO_TAP_DOWN_MS = 55;
    private static final long MACRO_TAP_INTERVAL_MS = 110;
    private boolean hudRunning = false;

    private String pendingModCharCode = "yug";
    private String pendingModCharName = "Yugo";
    private int pendingModCostumeSlot = 0;
    private int pendingModRotDeg = 0;
    private int pendingModScalePct = 100;
    private int pendingModRigMode = 0;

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
        boolean hasStorageAccess = ProjectStorage.hasAllFilesAccess();
        if (!hasStorageAccess) {
            ProjectStorage.requestAllFilesAccess(this);
            android.widget.Toast.makeText(this,
                    "Grant All files access for /storage/emulated/0/BloodyRoar/, then reopen the app",
                    android.widget.Toast.LENGTH_LONG).show();
        } else {
            ProjectStorage.migrateLegacyFolder(this);
        }
        boolean folderMissing = !ProjectStorage.projectDir(this).exists();
        boolean hasIso = ProjectStorage.hasUsableIso(this);
        ProjectStorage.ensureSubfolders(this);
        settings = SettingsStore.load(this);

        // Open custom SAF ISO fd if user picked one; otherwise native engine auto-scans /storage/emulated/0/BloodyRoar/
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
        applyDisplayRefreshRate(settings.fpsLimit);
        startHudUpdater();

        if (folderMissing || !hasIso) {
            final boolean missingFolder = folderMissing;
            uiHandler.post(() -> showSetupDialog(missingFolder));
        }
    }

    private void showSetupDialog(boolean missingFolder) {
        String path = ProjectStorage.projectDir(this).getAbsolutePath();
        String message = (missingFolder ? "Folder game belum ada. " : "ISO belum ditemukan. ")
                + "Letakkan \"Bloody Roar - Extreme (USA).iso\" di:\n" + path
                + "\n\nAtau tekan PILIH ISO untuk memilih file ISO dari penyimpanan.\n"
                + "Berikan izin All files access jika diminta, lalu buka ulang aplikasi.";
        new AlertDialog.Builder(this)
                .setTitle("Bloody Roar: Extreme \u2014 Instruksi ISO")
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("PILIH ISO", (dialog, which) -> pickIso())
                .setNegativeButton("MENGERTI", null)
                .setNeutralButton("KELUAR", (dialog, which) -> finish())
                .show();
    }

    private void pickIso() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_ISO);
        } catch (Exception ignored) {
            android.widget.Toast.makeText(this, "Tidak bisa membuka file picker", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void pickHumanModel(String charCode, String charName, int costumeSlot, int rotYDeg, int scalePct, int rigMode) {
        pendingModCharCode = charCode;
        pendingModCharName = charName;
        pendingModCostumeSlot = costumeSlot;
        pendingModRotDeg = rotYDeg;
        pendingModScalePct = scalePct;
        pendingModRigMode = rigMode;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_MODEL);
        } catch (Exception ignored) {
            android.widget.Toast.makeText(this, "Tidak bisa membuka file picker", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQUEST_PICK_MODEL) {
            handlePickedHumanModel(uri);
            return;
        }
        if (requestCode != REQUEST_PICK_ISO) return;
        ProjectStorage.saveCustomUri(this, uri);
        try {
            if (safIsoFd != null) safIsoFd.close();
            safIsoFd = getContentResolver().openFileDescriptor(uri, "r");
            if (safIsoFd == null) return;
            String fdPath = "/proc/self/fd/" + safIsoFd.getFd();
            try {
                NativeEngine.nativeSetIsoPath(fdPath);
            } catch (UnsatisfiedLinkError ignored) {
            }
            android.widget.Toast.makeText(this, "ISO dipilih, memulai game...", android.widget.Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "Gagal membuka ISO: " + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void handlePickedHumanModel(Uri uri) {
        final String charCode = pendingModCharCode;
        final String charName = pendingModCharName;
        final int slot = pendingModCostumeSlot;
        final int rot = pendingModRotDeg;
        final int scale = pendingModScalePct;
        final int rigMode = pendingModRigMode;
        final String modeLabel = (rigMode == 1)
                ? "Manual Rig (GLB) " + charName + "..."
                : "Auto-Rig (Beta) " + charName + " — beberapa model mungkin masih bug...";
        android.widget.Toast.makeText(this, modeLabel, android.widget.Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File tmp = new File(getCacheDir(), "import_model.tmp");
            String msg;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                if (in == null) throw new Exception("Unable to read selected file");
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } catch (Exception e) {
                final String err = "Failed reading model: " + e.getMessage();
                uiHandler.post(() -> android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show());
                return;
            }
            try {
                String res = NativeEngine.nativeImportHumanModel(
                        tmp.getAbsolutePath(), charCode, slot, rot, scale, rigMode);
                if (res != null && res.startsWith("OK|")) {
                    msg = charName + ": " + res.substring(3);
                } else if (res != null && res.startsWith("ERR|")) {
                    msg = "Import failed: " + res.substring(4);
                } else {
                    msg = "Import finished";
                }
            } catch (Throwable t) {
                msg = "Import error: " + t.getMessage();
            } finally {
                tmp.delete();
            }
            final String finalMsg = msg;
            uiHandler.post(() -> {
                android.widget.Toast.makeText(this, finalMsg, android.widget.Toast.LENGTH_LONG).show();
                if (overlayMenu != null) overlayMenu.refreshCurrentTab();
            });
        }, "ModelImporter").start();
    }

    private void buildOverlays() {
        // 1. Minimalist Virtual Pad + Layout Editor
        padView = new LiquidGlassPadView(this, settings, new LiquidGlassPadView.HostCallbacks() {
            @Override
            public void onOpenMenu() {
                toggleOverlay(true);
            }

            @Override
            public void onEditModeChanged(boolean editing, String selectedLabel) {
                editToolbar.setVisibility(editing ? View.VISIBLE : View.GONE);
                editLabelView.setText(selectedLabel == null ? "Drag any control" : "Selected: " + selectedLabel);
                updatePadVisibility();
            }
        });
        addContentView(padView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        updatePadVisibility();

        // 2. Compact Minimalist FPS & Game Speed HUD pill (top-center or top-left)
        fpsHudPill = new TextView(this);
        fpsHudPill.setText("60 FPS \u00B7 100%");
        fpsHudPill.setTextSize(10);
        fpsHudPill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        fpsHudPill.setTextColor(0xE6F8FAFC);
        fpsHudPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        fpsHudPill.setBackground(LiquidGlassTheme.makeGlassPanel(dp(12), false));
        fpsHudPill.setVisibility(settings.showFpsHud ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        hudLp.leftMargin = dp(14);
        hudLp.topMargin = dp(10);
        addContentView(fpsHudPill, hudLp);

        // 3. Layout Editor Minimalist Floating Toolbar (top-center)
        editToolbar = new LinearLayout(this);
        editToolbar.setOrientation(LinearLayout.HORIZONTAL);
        editToolbar.setGravity(Gravity.CENTER_VERTICAL);
        editToolbar.setPadding(dp(12), dp(7), dp(12), dp(7));
        editToolbar.setBackground(LiquidGlassTheme.makeGlassPanel(dp(16), false));
        editToolbar.setVisibility(View.GONE);

        editLabelView = new TextView(this);
        editLabelView.setText("Drag any control");
        editLabelView.setTextSize(11);
        editLabelView.setTypeface(Typeface.DEFAULT_BOLD);
        editLabelView.setTextColor(Color.WHITE);
        editLabelView.setPadding(dp(6), 0, dp(10), 0);
        editToolbar.addView(editLabelView);

        editToolbar.addView(makeToolChip("SIZE -", false, v -> padView.adjustSelectedScale(-0.008f)));
        editToolbar.addView(makeToolChip("SIZE +", false, v -> padView.adjustSelectedScale(0.008f)));
        editToolbar.addView(makeToolChip("RESET", false, v -> padView.resetDefaultLayout()));
        editToolbar.addView(makeToolChip("DONE", true, v -> {
            padView.setEditMode(false);
            NativeEngine.nativeSetOverlayOpen(false);
        }));

        FrameLayout.LayoutParams editLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        editLp.topMargin = dp(12);
        addContentView(editToolbar, editLp);

        // 4. Minimalist Center Overlay Menu
        overlayMenu = new ConsoleOverlayMenu(this, settings, true, false, new ConsoleOverlayMenu.Callbacks() {
            @Override
            public void onSettingsChanged(SettingsStore updated) {
                settings = updated;
                padView.applySettings(updated);
                updatePadVisibility();
                fpsHudPill.setVisibility(updated.showFpsHud ? View.VISIBLE : View.GONE);
                applyDisplayRefreshRate(updated.fpsLimit);
            }

            @Override
            public void onStartLayoutEditor() {
                overlayMenu.setVisibility(View.GONE);
                padView.setEditMode(true);
                updatePadVisibility();
            }

            @Override
            public void onPickHumanModel(String charCode, String charName, int costumeSlot, int rotYDeg, int scalePct, int rigMode) {
                pickHumanModel(charCode, charName, costumeSlot, rotYDeg, scalePct, rigMode);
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

    private TextView makeToolChip(String label, boolean primary, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.WHITE);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        tv.setBackground(primary ? LiquidGlassTheme.makeGlassPanel(dp(10), true)
                                 : LiquidGlassTheme.makeGlassChip(dp(10), false));
        tv.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void applyDisplayRefreshRate(int fpsLimit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        try {
            android.view.Window win = getWindow();
            if (win == null) return;
            android.view.Display display = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    ? getDisplay()
                    : getWindowManager().getDefaultDisplay();
            if (display == null) return;
            android.view.Display.Mode[] modes = display.getSupportedModes();
            if (modes == null || modes.length == 0) return;
            android.view.Display.Mode cur = display.getMode();
            float wantHz = (fpsLimit == 0) ? 120.0f : (fpsLimit > 60 ? (float) fpsLimit : 60.0f);
            android.view.Display.Mode best = cur;
            float bestDiff = Float.MAX_VALUE;
            for (android.view.Display.Mode m : modes) {
                if (m.getPhysicalWidth() != cur.getPhysicalWidth() || m.getPhysicalHeight() != cur.getPhysicalHeight()) {
                    continue;
                }
                float hz = m.getRefreshRate();
                if (fpsLimit == 0) {
                    if (hz > best.getRefreshRate()) best = m;
                } else {
                    float diff = Math.abs(hz - wantHz);
                    // For 90 FPS on 120Hz-only panels, prefer 120Hz over 60Hz so frames aren't clamped to 60Hz!
                    if (fpsLimit > 60 && hz < wantHz - 1.0f) diff += 200.0f;
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        best = m;
                    }
                }
            }
            android.view.WindowManager.LayoutParams lp = win.getAttributes();
            if (lp.preferredDisplayModeId != best.getModeId()) {
                lp.preferredDisplayModeId = best.getModeId();
                win.setAttributes(lp);
            }
        } catch (Throwable ignored) {
        }
    }

    private void updatePadVisibility() {
        if (padView == null) return;
        boolean visible = (settings == null || settings.touchControls) || padView.isEditMode();
        if (!visible) {
            padView.releaseAllInputs();
        }
        padView.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void toggleOverlay(boolean open) {
        macroKeyHandler.removeCallbacksAndMessages(null);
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
                        if (t != null && t.length >= 4) {
                            int speedPct = Math.round(t[3] * (100f / 60f));
                            fpsHudPill.setText(String.format(Locale.US, "%.0f FPS \u00B7 %d%%", t[0], speedPct));
                        } else if (t != null && t.length >= 2) {
                            fpsHudPill.setText(String.format(Locale.US, "%.0f FPS \u00B7 %.1f ms", t[0], t[1]));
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
        int code = event.getKeyCode();
        int action = event.getAction();

        // Physical face-button macros are disabled while the settings overlay is open so
        // the same buttons keep working as menu confirm / back controls.
        if (isMacroFaceKey(code) && overlayMenu != null && overlayMenu.getVisibility() != View.VISIBLE
                && (padView == null || !padView.isEditMode())) {
            int repeats = macroCountForFaceKey(code);
            if (repeats > 1) {
                if (action == KeyEvent.ACTION_DOWN) {
                    for (int i = 0; i < repeats; i++) {
                        final int tapIndex = i;
                        macroKeyHandler.postDelayed(() -> {
                            dispatchKeyToSuper(KeyEvent.changeAction(event, KeyEvent.ACTION_DOWN));
                            macroKeyHandler.postDelayed(() ->
                                    dispatchKeyToSuper(KeyEvent.changeAction(event, KeyEvent.ACTION_UP)),
                                    MACRO_TAP_DOWN_MS);
                        }, tapIndex * MACRO_TAP_INTERVAL_MS);
                    }
                }
                return true;
            }
        }

        if (action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_BACK) {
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

    private static boolean isMacroFaceKey(int code) {
        return code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_BUTTON_B
                || code == KeyEvent.KEYCODE_BUTTON_X || code == KeyEvent.KEYCODE_BUTTON_Y;
    }

    private int macroCountForFaceKey(int code) {
        if (settings == null) return 1;
        if (code == KeyEvent.KEYCODE_BUTTON_A) return settings.macroA;
        if (code == KeyEvent.KEYCODE_BUTTON_B) return settings.macroB;
        if (code == KeyEvent.KEYCODE_BUTTON_X) return settings.macroX;
        if (code == KeyEvent.KEYCODE_BUTTON_Y) return settings.macroY;
        return 1;
    }

    private void dispatchKeyToSuper(KeyEvent ev) {
        super.dispatchKeyEvent(ev);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ProjectStorage.hasAllFilesAccess()) ProjectStorage.migrateLegacyFolder(this);
    }

    @Override
    protected void onDestroy() {
        hudRunning = false;
        macroKeyHandler.removeCallbacksAndMessages(null);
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
