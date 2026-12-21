package com.brextreme.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimalist dark frosted-glass virtual gamepad overlay matching reference UI:
 *  - Left & right stacked shoulder pills ([LT] Guard, [LB] Beast, [RT] Attack, [RB] Special)
 *  - Minimalist analog stick (LS Move) + unified cross D-Pad side-by-side
 *  - Minimalist bottom-center split capsule ([Menu | Start])
 *  - Clean circular face button diamond (Y / X / B / A) with optional subtle action labels
 *  - Optional Right Stick (RS Camera) & Fighting Macros
 *  - Built-in drag & resize Layout Editor persisted to /storage/emulated/0/BloodyRoar/config/layout.json
 */
public class LiquidGlassPadView extends View {
    // Xbox bitmasks matching sdk/runtime/core/input.h
    private static final int DPAD_UP = 1 << 0;
    private static final int DPAD_DOWN = 1 << 1;
    private static final int DPAD_LEFT = 1 << 2;
    private static final int DPAD_RIGHT = 1 << 3;
    private static final int BTN_START = 1 << 4;
    private static final int BTN_BACK = 1 << 5;

    private static final int AN_A = 1 << 0;
    private static final int AN_B = 1 << 1;
    private static final int AN_X = 1 << 2;
    private static final int AN_Y = 1 << 3;
    private static final int AN_BLACK = 1 << 4;
    private static final int AN_WHITE = 1 << 5;
    private static final int AN_LT = 1 << 6;
    private static final int AN_RT = 1 << 7;
    private static final int STICK_MAX = 32767;

    public interface HostCallbacks {
        void onOpenMenu();
        void onEditModeChanged(boolean editing, String selectedLabel);
    }

    private static final class Control {
        final String id;
        final String badge;     // For shoulder pills: "L2","L1","R2","R1"; for circles: "A","B","X","Y"
        final int iconType;     // Minimalist vector fighting icon for face buttons
        final int psSymbol;     // Minimalist vector PS4 geometric symbol (△ □ ○ ×)
        final String hint;      // Subtle action label (empty for L/R shoulder buttons)
        final int hintSide;     // -1 left, 0 top, 1 right, 2 bottom (for circle face buttons)
        final int btnMask;
        final int analogMask;
        final boolean shoulderPill;
        final boolean isTrigger;
        final boolean isRightSide;
        final boolean isBlackWhite;
        final boolean isMacro;
        final float defX, defY, defR;
        float fx, fy, fr;
        int pointerId = -1;
        boolean macroPulsing;

        Control(String id, String badge, int iconType, int psSymbol, String hint, int hintSide,
                int btnMask, int analogMask,
                float fx, float fy, float fr,
                boolean shoulderPill, boolean isTrigger, boolean isRightSide,
                boolean isBlackWhite, boolean isMacro) {
            this.id = id;
            this.badge = badge;
            this.iconType = iconType;
            this.psSymbol = psSymbol;
            this.hint = hint;
            this.hintSide = hintSide;
            this.btnMask = btnMask;
            this.analogMask = analogMask;
            this.defX = this.fx = fx;
            this.defY = this.fy = fy;
            this.defR = this.fr = fr;
            this.shoulderPill = shoulderPill;
            this.isTrigger = isTrigger;
            this.isRightSide = isRightSide;
            this.isBlackWhite = isBlackWhite;
            this.isMacro = isMacro;
        }
    }

    private final List<Control> controls = new ArrayList<>();
    private final RectF rect = new RectF();

    private SettingsStore settings;
    private final HostCallbacks callbacks;
    private final IwakButtonAtlas iwakAtlas = new IwakButtonAtlas();
    private final BrInkButtonAtlas inkAtlas = new BrInkButtonAtlas();

    // Left Analog Stick (LS) — ergonomic lower-left position matching PS4/Dolphin minimalist reference
    private float stickDefX = 0.215f, stickDefY = 0.740f, stickDefR = 0.132f;
    private float stickFx = stickDefX, stickFy = stickDefY, stickFr = stickDefR;
    private int stickPointer = -1;
    private float stickWellX = -1, stickWellY = -1;
    private float stickTiltX = 0f, stickTiltY = 0f;

    // Optional Right Analog Stick (RS) — positioned cleanly left of X button matching reference layout
    private float rstickDefX = 0.635f, rstickDefY = 0.770f, rstickDefR = 0.115f;
    private float rstickFx = rstickDefX, rstickFy = rstickDefY, rstickFr = rstickDefR;
    private int rstickPointer = -1;
    private float rstickTiltX = 0f, rstickTiltY = 0f;

    // Minimalist PS4 Split-Petal D-Pad (cleanly positioned above-left of LS, matching reference)
    private float dpadDefX = 0.135f, dpadDefY = 0.425f, dpadDefR = 0.125f;
    private float dpadFx = dpadDefX, dpadFy = dpadDefY, dpadFr = dpadDefR;
    private int dpadPointer = -1;
    private int dpadDirMask = 0;

    // Bottom-center minimalist circular icon trio: [ — Select ] [ ⚙ Menu ] [ ▸ Start ]
    private float barDefX = 0.500f, barDefY = 0.915f, barDefR = 0.044f;
    private float barFx = barDefX, barFy = barDefY, barFr = barDefR;
    private int backHalfPointer = -1;
    private int menuHalfPointer = -1;
    private int startHalfPointer = -1;

    // Layout editor state
    private boolean editMode = false;
    private String selectedId = null;
    private int dragPointer = -1;
    private float dragOffX = 0f, dragOffY = 0f;

    private int lastButtons = -1, lastAnalog = -1, lastLx = 0, lastLy = 0, lastRx = 0, lastRy = 0;

    private static final long MACRO_PULSE_MS = 55;
    private final Handler macroHandler = new Handler(Looper.getMainLooper());
    private final List<MacroPulse> macroPulses = new ArrayList<>();

    private static final class MacroPulse {
        final Control control;
        final int count;
        int taps;
        boolean active = true;
        Runnable step;

        MacroPulse(Control control, int count) {
            this.control = control;
            this.count = count;
        }
    }

    public LiquidGlassPadView(Context ctx, SettingsStore settings, HostCallbacks callbacks) {
        super(ctx);
        this.settings = settings;
        this.callbacks = callbacks;
        setLayerType(LAYER_TYPE_HARDWARE, null);

        buildDefaultControls();
        loadLayout();
        if (settings != null && settings.buttonStyle == SettingsStore.STYLE_IWAK) {
            iwakAtlas.ensureLoaded(ctx);
        } else {
            inkAtlas.ensureLoaded(ctx);
        }
    }

    private void buildDefaultControls() {
        controls.clear();

        // Top-Left PS4 Shoulder Buttons (IDs kept as LT/LB for saved layout.json compatibility)
        controls.add(new Control("LT", "L2", LiquidGlassTheme.ICON_NONE, LiquidGlassTheme.PS_NONE, "", 0, 0, AN_LT,
                0.058f, 0.125f, 0.048f, true, true, false, false, false));
        controls.add(new Control("LB", "L1", LiquidGlassTheme.ICON_NONE, LiquidGlassTheme.PS_NONE, "", 0, 0, AN_WHITE,
                0.145f, 0.125f, 0.042f, true, false, false, true, false));

        // Top-Right PS4 Shoulder Buttons (IDs kept as RT/RB for saved layout.json compatibility)
        controls.add(new Control("RT", "R2", LiquidGlassTheme.ICON_NONE, LiquidGlassTheme.PS_NONE, "", 0, 0, AN_RT,
                0.942f, 0.125f, 0.048f, true, true, true, false, false));
        controls.add(new Control("RB", "R1", LiquidGlassTheme.ICON_NONE, LiquidGlassTheme.PS_NONE, "", 0, 0, AN_BLACK,
                0.855f, 0.125f, 0.042f, true, false, true, true, false));

        // Bottom-Right PS4 Minimalist Fighting Face Diamond:
        //   Y / △ (Top) = Shield / Guard, X / □ (Left) = Fist / Pukul, B / ○ (Right) = Paw / Beast, A / × (Bottom) = Kick / Tendang
        controls.add(new Control("Y", "Y", LiquidGlassTheme.ICON_SHIELD, LiquidGlassTheme.PS_TRIANGLE, "Guard", 0, 0, AN_Y,
                0.845f, 0.485f, 0.072f, false, false, true, false, false));
        controls.add(new Control("X", "X", LiquidGlassTheme.ICON_PUNCH, LiquidGlassTheme.PS_SQUARE, "Punch", -1, 0, AN_X,
                0.772f, 0.635f, 0.072f, false, false, true, false, false));
        controls.add(new Control("B", "B", LiquidGlassTheme.ICON_BEAST, LiquidGlassTheme.PS_CIRCLE, "Beast", 1, 0, AN_B,
                0.918f, 0.635f, 0.072f, false, false, true, false, false));
        controls.add(new Control("A", "A", LiquidGlassTheme.ICON_KICK, LiquidGlassTheme.PS_CROSS, "Kick", 2, 0, AN_A,
                0.845f, 0.785f, 0.072f, false, false, true, false, false));

        // Optional Fighting Macros (hidden by default for pure minimalist look)
        controls.add(new Control("MACRO_B", "B+", LiquidGlassTheme.ICON_NONE, LiquidGlassTheme.PS_NONE, "Beast+", 0, 0, AN_B | AN_X,
                0.705f, 0.395f, 0.040f, true, false, true, false, true));
        controls.add(new Control("MACRO_T", "TH", LiquidGlassTheme.ICON_NONE, LiquidGlassTheme.PS_NONE, "Throw", 0, 0, AN_A | AN_X,
                0.705f, 0.495f, 0.040f, true, false, true, false, true));
    }

    public void applySettings(SettingsStore s) {
        this.settings = s;
        if (s != null && s.buttonStyle == SettingsStore.STYLE_IWAK) {
            iwakAtlas.ensureLoaded(getContext());
        } else {
            inkAtlas.ensureLoaded(getContext());
        }
        if (!editMode && s != null && !s.touchControls) {
            releaseAllInputs();
        }
        invalidate();
    }

    public void setEditMode(boolean enabled) {
        this.editMode = enabled;
        if (!enabled) {
            selectedId = null;
            dragPointer = -1;
            saveLayout();
        }
        releaseAllInputs();
        if (callbacks != null) callbacks.onEditModeChanged(editMode, selectedId);
        invalidate();
    }

    public boolean isEditMode() {
        return editMode;
    }

    public void adjustSelectedScale(float delta) {
        if (!editMode || selectedId == null) return;
        if ("STICK".equals(selectedId)) {
            stickFr = clamp(stickFr + delta, 0.08f, 0.22f);
        } else if ("RSTICK".equals(selectedId)) {
            rstickFr = clamp(rstickFr + delta, 0.08f, 0.20f);
        } else if ("DPAD".equals(selectedId)) {
            dpadFr = clamp(dpadFr + delta, 0.07f, 0.20f);
        } else if ("BAR".equals(selectedId)) {
            barFr = clamp(barFr + delta, 0.030f, 0.080f);
        } else {
            for (Control k : controls) {
                if (k.id.equals(selectedId)) {
                    k.fr = clamp(k.fr + delta, 0.032f, 0.12f);
                    break;
                }
            }
        }
        invalidate();
    }

    public void resetDefaultLayout() {
        stickFx = stickDefX; stickFy = stickDefY; stickFr = stickDefR;
        rstickFx = rstickDefX; rstickFy = rstickDefY; rstickFr = rstickDefR;
        dpadFx = dpadDefX; dpadFy = dpadDefY; dpadFr = dpadDefR;
        barFx = barDefX; barFy = barDefY; barFr = barDefR;
        for (Control k : controls) {
            k.fx = k.defX; k.fy = k.defY; k.fr = k.defR;
        }
        saveLayout();
        invalidate();
    }

    private boolean isControlVisible(Control k) {
        if (k.isBlackWhite && !settings.showBlackWhite) return false;
        if (k.isMacro && !settings.showFightingMacros) return false;
        return true;
    }

    private boolean showStick() {
        return settings.stickMode == 0 || settings.stickMode == 1;
    }

    private boolean showDpad() {
        return settings.stickMode == 0 || settings.stickMode == 2;
    }

    // -------------------------------------------------------- Geometry helpers

    private void getControlBounds(Control k, RectF out) {
        float cx = k.fx * getWidth(), cy = k.fy * getHeight();
        float r = k.fr * getHeight();
        if (k.shoulderPill) {
            boolean hasText = settings.showButtonHints && k.hint != null && !k.hint.isEmpty();
            float halfH = r * 0.84f;
            float halfW = r * (hasText ? 2.45f : 1.48f);
            out.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH);
        } else {
            out.set(cx - r, cy - r, cx + r, cy + r);
        }
    }

    private void getBarBounds(RectF out) {
        float cx = barFx * getWidth(), cy = barFy * getHeight();
        float h = barFr * getHeight() * 1.68f;
        float w = h * 3.85f;
        out.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);
    }

    // -------------------------------------------------------- Touch handling

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (editMode) return handleEditTouch(e);
        if (settings != null && !settings.touchControls) return false;

        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                onDown(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    onMove(e.getPointerId(i), e.getX(i), e.getY(i));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                onUp(e.getPointerId(idx));
                break;
            case MotionEvent.ACTION_CANCEL:
                releaseAllInputs();
                break;
        }
        pushToNative();
        invalidate();
        return true;
    }

    private boolean handleEditTouch(MotionEvent e) {
        int action = e.getActionMasked();
        float x = e.getX(), y = e.getY();
        float w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                selectedId = hitAnyForEdit(x, y);
                if (selectedId != null) {
                    dragPointer = e.getPointerId(0);
                    float cx = getControlX(selectedId) * w;
                    float cy = getControlY(selectedId) * h;
                    dragOffX = cx - x;
                    dragOffY = cy - y;
                }
                if (callbacks != null) callbacks.onEditModeChanged(true, selectedId);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (selectedId != null && dragPointer == e.getPointerId(0)) {
                    float nx = clamp((x + dragOffX) / w, 0.05f, 0.95f);
                    float ny = clamp((y + dragOffY) / h, 0.07f, 0.93f);
                    setControlPos(selectedId, nx, ny);
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragPointer = -1;
                return true;
        }
        return true;
    }

    private String hitAnyForEdit(float x, float y) {
        getBarBounds(rect);
        if (rect.contains(x, y)) return "BAR";
        for (Control k : controls) {
            if (!isControlVisible(k)) continue;
            if (hitControl(k, x, y)) return k.id;
        }
        if (showStick() && Math.hypot(x - stickFx * getWidth(), y - stickFy * getHeight()) <= stickFr * getHeight() * 1.15f) {
            return "STICK";
        }
        if (settings.showRightStick && Math.hypot(x - rstickFx * getWidth(), y - rstickFy * getHeight()) <= rstickFr * getHeight() * 1.15f) {
            return "RSTICK";
        }
        if (showDpad() && Math.hypot(x - dpadFx * getWidth(), y - dpadFy * getHeight()) <= dpadFr * getHeight() * 1.15f) {
            return "DPAD";
        }
        return null;
    }

    private float getControlX(String id) {
        if ("STICK".equals(id)) return stickFx;
        if ("RSTICK".equals(id)) return rstickFx;
        if ("DPAD".equals(id)) return dpadFx;
        if ("BAR".equals(id)) return barFx;
        for (Control k : controls) if (k.id.equals(id)) return k.fx;
        return 0.5f;
    }

    private float getControlY(String id) {
        if ("STICK".equals(id)) return stickFy;
        if ("RSTICK".equals(id)) return rstickFy;
        if ("DPAD".equals(id)) return dpadFy;
        if ("BAR".equals(id)) return barFy;
        for (Control k : controls) if (k.id.equals(id)) return k.fy;
        return 0.5f;
    }

    private void setControlPos(String id, float fx, float fy) {
        if ("STICK".equals(id)) { stickFx = fx; stickFy = fy; return; }
        if ("RSTICK".equals(id)) { rstickFx = fx; rstickFy = fy; return; }
        if ("DPAD".equals(id)) { dpadFx = fx; dpadFy = fy; return; }
        if ("BAR".equals(id)) { barFx = fx; barFy = fy; return; }
        for (Control k : controls) {
            if (k.id.equals(id)) { k.fx = fx; k.fy = fy; return; }
        }
    }

    private void onDown(int pid, float x, float y) {
        // Bottom-center minimalist circular icon trio: [ — Select ] [ ⚙ Menu ] [ ▸ Start ]
        getBarBounds(rect);
        if (x >= rect.left - 14 && x <= rect.right + 14 && y >= rect.top - 14 && y <= rect.bottom + 14) {
            if (settings.hapticTouch) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            float third = rect.width() / 3f;
            if (x < rect.left + third) {
                backHalfPointer = pid;
            } else if (x < rect.left + third * 2f) {
                menuHalfPointer = pid;
                if (callbacks != null) callbacks.onOpenMenu();
            } else {
                startHalfPointer = pid;
            }
            return;
        }

        // Face & shoulder controls
        for (Control k : controls) {
            if (!isControlVisible(k)) continue;
            if (k.pointerId == -1 && !k.macroPulsing && hitControl(k, x, y)) {
                int repeats = settings.macroCountForButton(k.id);
                if (repeats > 1) {
                    if (!isMacroPlaying(k)) startMacro(k, repeats);
                } else {
                    k.pointerId = pid;
                }
                if (settings.hapticTouch) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                return;
            }
        }

        // D-Pad
        if (showDpad() && dpadPointer == -1) {
            float dx = x - dpadFx * getWidth(), dy = y - dpadFy * getHeight();
            if (Math.hypot(dx, dy) <= dpadFr * getHeight() * 1.25f) {
                dpadPointer = pid;
                updateDpadMask(dx, dy);
                if (settings.hapticTouch) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                return;
            }
        }

        // Optional Right Stick
        if (settings.showRightStick && rstickPointer == -1) {
            float rx = rstickFx * getWidth(), ry = rstickFy * getHeight();
            float r = rstickFr * getHeight();
            if (Math.hypot(x - rx, y - ry) <= r * 1.25f) {
                rstickPointer = pid;
                updateRightStickTilt(x, y);
                return;
            }
        }

        // Left Stick
        if (showStick() && stickPointer == -1) {
            float sx = stickFx * getWidth(), sy = stickFy * getHeight();
            float r = stickFr * getHeight();
            boolean inZone = settings.floatingStick ? (x < getWidth() * 0.42f)
                                                    : (Math.hypot(x - sx, y - sy) <= r * 1.35f);
            if (inZone) {
                stickPointer = pid;
                stickWellX = settings.floatingStick ? x : sx;
                stickWellY = settings.floatingStick ? y : sy;
                updateStickTilt(x, y);
            }
        }
    }

    private void onMove(int pid, float x, float y) {
        if (pid == stickPointer) {
            updateStickTilt(x, y);
        } else if (pid == rstickPointer) {
            updateRightStickTilt(x, y);
        } else if (pid == dpadPointer) {
            updateDpadMask(x - dpadFx * getWidth(), y - dpadFy * getHeight());
        }
    }

    private void onUp(int pid) {
        if (pid == backHalfPointer) backHalfPointer = -1;
        if (pid == menuHalfPointer) menuHalfPointer = -1;
        if (pid == startHalfPointer) startHalfPointer = -1;
        for (Control k : controls) {
            if (k.pointerId == pid) k.pointerId = -1;
        }
        if (pid == stickPointer) {
            stickPointer = -1;
            stickTiltX = stickTiltY = 0f;
            stickWellX = stickWellY = -1f;
        }
        if (pid == rstickPointer) {
            rstickPointer = -1;
            rstickTiltX = rstickTiltY = 0f;
        }
        if (pid == dpadPointer) {
            dpadPointer = -1;
            dpadDirMask = 0;
        }
    }

    public void releaseAllInputs() {
        cancelMacros();
        backHalfPointer = -1;
        menuHalfPointer = -1;
        startHalfPointer = -1;
        for (Control k : controls) k.pointerId = -1;
        stickPointer = -1;
        stickTiltX = stickTiltY = 0f;
        stickWellX = stickWellY = -1f;
        rstickPointer = -1;
        rstickTiltX = rstickTiltY = 0f;
        dpadPointer = -1;
        dpadDirMask = 0;
        pushToNative();
    }

    private void updateStickTilt(float x, float y) {
        float r = Math.max(1f, stickFr * getHeight());
        float dx = (x - stickWellX) / r;
        float dy = (y - stickWellY) / r;
        float len = (float) Math.hypot(dx, dy);
        if (len > 1f) { dx /= len; dy /= len; }
        stickTiltX = dx;
        stickTiltY = dy;
    }

    private void updateRightStickTilt(float x, float y) {
        float r = Math.max(1f, rstickFr * getHeight());
        float dx = (x - rstickFx * getWidth()) / r;
        float dy = (y - rstickFy * getHeight()) / r;
        float len = (float) Math.hypot(dx, dy);
        if (len > 1f) { dx /= len; dy /= len; }
        rstickTiltX = dx;
        rstickTiltY = dy;
    }

    private void updateDpadMask(float dx, float dy) {
        float r = dpadFr * getHeight();
        if (Math.hypot(dx, dy) < r * 0.18f) {
            dpadDirMask = 0;
            return;
        }
        double angle = Math.toDegrees(Math.atan2(dy, dx));
        int m = 0;
        if (angle > -67.5 && angle < 67.5) m |= DPAD_RIGHT;
        if (angle > 112.5 || angle < -112.5) m |= DPAD_LEFT;
        if (angle > 22.5 && angle < 157.5) m |= DPAD_DOWN;
        if (angle < -22.5 && angle > -157.5) m |= DPAD_UP;
        dpadDirMask = m;
    }

    private boolean hitControl(Control k, float x, float y) {
        getControlBounds(k, rect);
        if (k.shoulderPill) {
            float pad = rect.height() * 0.25f;
            return x >= rect.left - pad && x <= rect.right + pad && y >= rect.top - pad && y <= rect.bottom + pad;
        }
        float cx = rect.centerX(), cy = rect.centerY(), r = rect.width() * 0.5f * 1.24f;
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    private boolean isMacroPlaying(Control k) {
        for (MacroPulse p : macroPulses) if (p.control == k) return true;
        return false;
    }

    private void startMacro(Control k, int count) {
        MacroPulse p = new MacroPulse(k, count);
        macroPulses.add(p);
        scheduleMacroStep(p, true, 0);
    }

    private void scheduleMacroStep(MacroPulse p, boolean press, long delay) {
        p.step = () -> {
            if (!p.active || !macroPulses.contains(p)) return;
            p.control.macroPulsing = press;
            pushToNative();
            invalidate();
            if (press) {
                scheduleMacroStep(p, false, MACRO_PULSE_MS);
            } else {
                p.taps++;
                if (p.taps < p.count) {
                    scheduleMacroStep(p, true, MACRO_PULSE_MS);
                } else {
                    p.active = false;
                    macroPulses.remove(p);
                    p.control.macroPulsing = false;
                    pushToNative();
                    invalidate();
                }
            }
        };
        if (delay == 0) macroHandler.post(p.step);
        else macroHandler.postDelayed(p.step, delay);
    }

    private void cancelMacros() {
        for (MacroPulse p : macroPulses) {
            p.active = false;
            p.control.macroPulsing = false;
            if (p.step != null) macroHandler.removeCallbacks(p.step);
        }
        macroPulses.clear();
    }

    private void pushToNative() {
        int buttons = dpadDirMask
                | (startHalfPointer != -1 ? BTN_START : 0)
                | (backHalfPointer != -1 ? BTN_BACK : 0);
        int analog = 0;
        for (Control k : controls) {
            if (k.pointerId != -1 || k.macroPulsing) {
                buttons |= k.btnMask;
                analog |= k.analogMask;
            }
        }
        int lx = 0, ly = 0, rx = 0, ry = 0;
        float mag = (float) Math.hypot(stickTiltX, stickTiltY);
        if (mag > 0.10f) {
            float scale = (mag - 0.10f) / 0.90f / mag;
            lx = Math.round(stickTiltX * scale * STICK_MAX);
            ly = Math.round(-stickTiltY * scale * STICK_MAX);
        }
        float rmag = (float) Math.hypot(rstickTiltX, rstickTiltY);
        if (rmag > 0.10f) {
            float scale = (rmag - 0.10f) / 0.90f / rmag;
            rx = Math.round(rstickTiltX * scale * STICK_MAX);
            ry = Math.round(-rstickTiltY * scale * STICK_MAX);
        }
        if (buttons == lastButtons && analog == lastAnalog && lx == lastLx && ly == lastLy && rx == lastRx && ry == lastRy) {
            return;
        }
        lastButtons = buttons;
        lastAnalog = analog;
        lastLx = lx; lastLy = ly;
        lastRx = rx; lastRy = ry;
        try {
            NativeEngine.nativeSetTouchPad(buttons, analog, lx, ly, rx, ry);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    // -------------------------------------------------------- Minimalist Rendering (0 allocs/frame)

    @Override
    protected void onDraw(Canvas c) {
        if (!editMode && settings != null && !settings.touchControls) return;
        float opacity = clamp(settings.buttonOpacity / 100f, 0.10f, 1.0f);
        float w = getWidth(), h = getHeight();
        boolean useIwak = settings.buttonStyle == SettingsStore.STYLE_IWAK;
        if (useIwak) iwakAtlas.ensureLoaded(getContext());
        else inkAtlas.ensureLoaded(getContext());

        // 1. Left Analog Stick (LS Move)
        if (showStick()) {
            boolean active = stickPointer != -1;
            float cx = active ? stickWellX : stickFx * w;
            float cy = active ? stickWellY : stickFy * h;
            float r = stickFr * h;
            if (useIwak) {
                iwakAtlas.drawStick(c, cx, cy, r, stickTiltX, stickTiltY,
                        active, editMode && "STICK".equals(selectedId), opacity);
            } else {
                LiquidGlassTheme.drawMinimalStick(c, cx, cy, r, stickTiltX, stickTiltY,
                        "LS", settings.showButtonHints ? "Move" : null,
                        active, editMode && "STICK".equals(selectedId), opacity);
            }
        }

        // 2. D-Pad
        if (showDpad()) {
            if (useIwak) {
                iwakAtlas.drawDpad(c, dpadFx * w, dpadFy * h, dpadFr * h, dpadDirMask,
                        editMode && "DPAD".equals(selectedId), opacity);
            } else {
                LiquidGlassTheme.drawMinimalDpad(c, dpadFx * w, dpadFy * h, dpadFr * h, dpadDirMask,
                        editMode && "DPAD".equals(selectedId), opacity);
            }
        }

        // 3. Optional Right Stick (RS Camera)
        if (settings.showRightStick) {
            if (useIwak) {
                iwakAtlas.drawStick(c, rstickFx * w, rstickFy * h, rstickFr * h,
                        rstickTiltX, rstickTiltY, rstickPointer != -1,
                        editMode && "RSTICK".equals(selectedId), opacity);
            } else {
                LiquidGlassTheme.drawMinimalStick(c, rstickFx * w, rstickFy * h, rstickFr * h,
                        rstickTiltX, rstickTiltY, "RS", settings.showButtonHints ? "Camera" : null,
                        rstickPointer != -1, editMode && "RSTICK".equals(selectedId), opacity);
            }
        }

        // 4. Bottom-center trio: [ Select ] [ Menu ] [ Start ]
        getBarBounds(rect);
        if (useIwak) {
            iwakAtlas.drawBottomBar(c, rect,
                    backHalfPointer != -1, menuHalfPointer != -1, startHalfPointer != -1,
                    editMode && "BAR".equals(selectedId), opacity);
        } else {
            LiquidGlassTheme.drawMinimalBottomBar(c, rect,
                    backHalfPointer != -1, menuHalfPointer != -1, startHalfPointer != -1,
                    editMode && "BAR".equals(selectedId), opacity);
        }

        // 5. Shoulder triggers/pills & face buttons
        for (Control k : controls) {
            if (!isControlVisible(k)) continue;
            boolean pressed = k.pointerId != -1 || k.macroPulsing;
            boolean sel = editMode && k.id.equals(selectedId);
            getControlBounds(k, rect);
            if (k.shoulderPill) {
                String hint = (settings.showButtonHints && !k.hint.isEmpty()) ? k.hint : "";
                if (useIwak) {
                    iwakAtlas.drawShoulder(c, rect, k.id, k.badge, hint, pressed, sel, opacity);
                } else {
                    LiquidGlassTheme.drawMinimalShoulderPill(c, rect, k.badge, hint,
                            k.isTrigger, k.isRightSide, pressed, sel, opacity);
                }
            } else {
                String hint = settings.showButtonHints ? k.hint : null;
                if (useIwak) {
                    iwakAtlas.drawFaceButton(c, rect.centerX(), rect.centerY(), rect.width() * 0.5f,
                            k.id, hint, k.hintSide, pressed, sel, opacity);
                } else if (!inkAtlas.drawFaceButton(c, rect.centerX(), rect.centerY(), rect.width() * 0.5f,
                            k.id, hint, k.hintSide, pressed, sel, opacity)) {
                    float r = rect.width() * 0.5f * (pressed ? 0.94f : 1.0f);
                    LiquidGlassTheme.drawMinimalCircle(c, rect.centerX(), rect.centerY(), r,
                            k.badge, k.iconType, k.psSymbol, hint, k.hintSide,
                            pressed, sel, opacity);
                }
            }
        }
    }

    // -------------------------------------------------------- Layout persistence

    private void saveLayout() {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 5);
            root.put("STICK", pack(stickFx, stickFy, stickFr));
            root.put("RSTICK", pack(rstickFx, rstickFy, rstickFr));
            root.put("DPAD", pack(dpadFx, dpadFy, dpadFr));
            root.put("BAR", pack(barFx, barFy, barFr));
            for (Control k : controls) {
                root.put(k.id, pack(k.fx, k.fy, k.fr));
            }
            File f = ProjectStorage.layoutFile(getContext());
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private void loadLayout() {
        try {
            File f = ProjectStorage.layoutFile(getContext());
            if (!f.exists()) return;
            byte[] data;
            try (FileInputStream fis = new FileInputStream(f)) {
                data = new byte[(int) f.length()];
                int off = 0;
                while (off < data.length) {
                    int n = fis.read(data, off, data.length - off);
                    if (n <= 0) break;
                    off += n;
                }
            }
            JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
            // Only apply layout v2 (minimalist layout); v1 old layout auto-migrates to new minimalist positions
            if (root.optInt("version", 1) < 5) return;
            if (root.has("STICK")) {
                JSONObject o = root.getJSONObject("STICK");
                stickFx = (float) o.optDouble("x", stickDefX);
                stickFy = (float) o.optDouble("y", stickDefY);
                stickFr = (float) o.optDouble("r", stickDefR);
            }
            if (root.has("RSTICK")) {
                JSONObject o = root.getJSONObject("RSTICK");
                rstickFx = (float) o.optDouble("x", rstickDefX);
                rstickFy = (float) o.optDouble("y", rstickDefY);
                rstickFr = (float) o.optDouble("r", rstickDefR);
            }
            if (root.has("DPAD")) {
                JSONObject o = root.getJSONObject("DPAD");
                dpadFx = (float) o.optDouble("x", dpadDefX);
                dpadFy = (float) o.optDouble("y", dpadDefY);
                dpadFr = (float) o.optDouble("r", dpadDefR);
            }
            if (root.has("BAR")) {
                JSONObject o = root.getJSONObject("BAR");
                barFx = (float) o.optDouble("x", barDefX);
                barFy = (float) o.optDouble("y", barDefY);
                barFr = (float) o.optDouble("r", barDefR);
            }
            for (Control k : controls) {
                if (root.has(k.id)) {
                    JSONObject o = root.getJSONObject(k.id);
                    k.fx = (float) o.optDouble("x", k.defX);
                    k.fy = (float) o.optDouble("y", k.defY);
                    k.fr = (float) o.optDouble("r", k.defR);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static JSONObject pack(float x, float y, float r) throws Exception {
        JSONObject o = new JSONObject();
        o.put("x", x);
        o.put("y", y);
        o.put("r", r);
        return o;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
