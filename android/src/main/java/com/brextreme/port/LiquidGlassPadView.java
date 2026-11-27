package com.brextreme.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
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
 * Full-screen virtual gamepad overlay:
 *  - EVERY button rendered as Liquid Glass (A/B/X/Y, Obsidian Dark Liquid Glass Black/D-Pad/LT/RT/Start/Back/Menu,
 *    Frosted Pearl White, and Fighting Macros).
 *  - Left Analog Stick rendered as a realistic 3D physical console thumbstick (NOT liquid glass).
 *  - Includes an interactive drag-and-drop + resize Layout Editor saved to /storage/emulated/0/Project/config/layout.json.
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
        final String label;
        final int btnMask;
        final int analogMask;
        final int tintRgb;
        final boolean darkGlass;
        final boolean widePill;
        final boolean isMenuButton;
        final boolean isBlackWhite;
        final boolean isMacro;
        final float defX, defY, defR;
        float fx, fy, fr;
        int pointerId = -1;

        Control(String id, String label, int btnMask, int analogMask,
                float fx, float fy, float fr, int tintRgb,
                boolean darkGlass, boolean widePill, boolean isMenuButton,
                boolean isBlackWhite, boolean isMacro) {
            this.id = id;
            this.label = label;
            this.btnMask = btnMask;
            this.analogMask = analogMask;
            this.defX = this.fx = fx;
            this.defY = this.fy = fy;
            this.defR = this.fr = fr;
            this.tintRgb = tintRgb;
            this.darkGlass = darkGlass;
            this.widePill = widePill;
            this.isMenuButton = isMenuButton;
            this.isBlackWhite = isBlackWhite;
            this.isMacro = isMacro;
        }
    }

    private final List<Control> controls = new ArrayList<>();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private SettingsStore settings;
    private HostCallbacks callbacks;

    // Realistic 3D Analog Stick state
    private float stickDefX = 0.14f, stickDefY = 0.72f, stickDefR = 0.155f;
    private float stickFx = stickDefX, stickFy = stickDefY, stickFr = stickDefR;
    private int stickPointer = -1;
    private float stickWellX = -1, stickWellY = -1;
    private float stickTiltX = 0f, stickTiltY = 0f;

    // 8-Way Liquid Glass D-Pad cluster state
    private float dpadDefX = 0.14f, dpadDefY = 0.36f, dpadDefR = 0.135f;
    private float dpadFx = dpadDefX, dpadFy = dpadDefY, dpadFr = dpadDefR;
    private int dpadPointer = -1;
    private int dpadDirMask = 0;

    // Layout editor state
    private boolean editMode = false;
    private String selectedId = null;
    private int dragPointer = -1;
    private float dragOffX = 0f, dragOffY = 0f;

    private int lastButtons = -1, lastAnalog = -1, lastLx = 0, lastLy = 0;

    public LiquidGlassPadView(Context ctx, SettingsStore settings, HostCallbacks callbacks) {
        super(ctx);
        this.settings = settings;
        this.callbacks = callbacks;
        setLayerType(LAYER_TYPE_HARDWARE, null);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(0xF5FFFFFF);
        textPaint.setShadowLayer(4f, 0f, 2f, 0xAA000000);

        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTypeface(Typeface.DEFAULT_BOLD);
        subPaint.setColor(0xCCDBEAFE);

        buildDefaultControls();
        loadLayout();
    }

    private void buildDefaultControls() {
        controls.clear();
        // Fighting face diamond (Bloody Roar Extreme: X=Punch, Y=Kick, B=Beast, A=Guard)
        controls.add(new Control("A", "A", 0, AN_A, 0.875f, 0.81f, 0.082f, 0xFF34D399, false, false, false, false, false));
        controls.add(new Control("B", "B", 0, AN_B, 0.945f, 0.65f, 0.082f, 0xFFF43F5E, false, false, false, false, false));
        controls.add(new Control("X", "X", 0, AN_X, 0.805f, 0.64f, 0.082f, 0xFF3B82F6, false, false, false, false, false));
        controls.add(new Control("Y", "Y", 0, AN_Y, 0.875f, 0.48f, 0.082f, 0xFFFACC15, false, false, false, false, false));

        // Black & White buttons — BOTH in Liquid Glass (Black = Obsidian Dark Liquid Glass!)
        controls.add(new Control("BLK", "BLK", 0, AN_BLACK, 0.72f, 0.84f, 0.062f, 0xFF181E2B, true, false, false, true, false));
        controls.add(new Control("WHT", "WHT", 0, AN_WHITE, 0.72f, 0.67f, 0.062f, 0xFFE2E8F0, false, false, false, true, false));

        // Fighting Macros (Bloody Roar Extreme quick combos)
        controls.add(new Control("MACRO_B", "BEAST+", 0, AN_B | AN_X, 0.935f, 0.31f, 0.060f, 0xFFEC4899, false, true, false, false, true));
        controls.add(new Control("MACRO_T", "THROW", 0, AN_A | AN_X, 0.82f, 0.31f, 0.060f, 0xFF8B5CF6, false, true, false, false, true));

        // Shoulders & Triggers — Obsidian Dark Liquid Glass pills
        controls.add(new Control("LT", "LT", 0, AN_LT, 0.095f, 0.11f, 0.066f, 0xFF1A202E, true, true, false, false, false));
        controls.add(new Control("RT", "RT", 0, AN_RT, 0.905f, 0.11f, 0.066f, 0xFF1A202E, true, true, false, false, false));

        // System capsules — Obsidian Dark Liquid Glass
        controls.add(new Control("BACK", "BACK", BTN_BACK, 0, 0.40f, 0.91f, 0.052f, 0xFF161B26, true, true, false, false, false));
        controls.add(new Control("START", "START", BTN_START, 0, 0.60f, 0.91f, 0.052f, 0xFF161B26, true, true, false, false, false));
        controls.add(new Control("MENU", "MENU", 0, 0, 0.50f, 0.09f, 0.052f, 0xFF161B26, true, true, true, false, false));
    }

    public void applySettings(SettingsStore s) {
        this.settings = s;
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
            stickFr = clamp(stickFr + delta, 0.09f, 0.24f);
        } else if ("DPAD".equals(selectedId)) {
            dpadFr = clamp(dpadFr + delta, 0.08f, 0.22f);
        } else {
            for (Control k : controls) {
                if (k.id.equals(selectedId)) {
                    k.fr = clamp(k.fr + delta, 0.038f, 0.14f);
                    break;
                }
            }
        }
        invalidate();
    }

    public void resetDefaultLayout() {
        stickFx = stickDefX;
        stickFy = stickDefY;
        stickFr = stickDefR;
        dpadFx = dpadDefX;
        dpadFy = dpadDefY;
        dpadFr = dpadDefR;
        for (Control k : controls) {
            k.fx = k.defX;
            k.fy = k.defY;
            k.fr = k.defR;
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

    // -------------------------------------------------------- Touch handling

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (editMode) return handleEditTouch(e);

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
        for (Control k : controls) {
            if (!isControlVisible(k)) continue;
            if (hitControl(k, x, y)) return k.id;
        }
        if (showStick() && Math.hypot(x - stickFx * getWidth(), y - stickFy * getHeight()) <= stickFr * getHeight() * 1.15f) {
            return "STICK";
        }
        if (showDpad() && Math.hypot(x - dpadFx * getWidth(), y - dpadFy * getHeight()) <= dpadFr * getHeight() * 1.15f) {
            return "DPAD";
        }
        return null;
    }

    private float getControlX(String id) {
        if ("STICK".equals(id)) return stickFx;
        if ("DPAD".equals(id)) return dpadFx;
        for (Control k : controls) if (k.id.equals(id)) return k.fx;
        return 0.5f;
    }

    private float getControlY(String id) {
        if ("STICK".equals(id)) return stickFy;
        if ("DPAD".equals(id)) return dpadFy;
        for (Control k : controls) if (k.id.equals(id)) return k.fy;
        return 0.5f;
    }

    private void setControlPos(String id, float fx, float fy) {
        if ("STICK".equals(id)) { stickFx = fx; stickFy = fy; return; }
        if ("DPAD".equals(id)) { dpadFx = fx; dpadFy = fy; return; }
        for (Control k : controls) {
            if (k.id.equals(id)) { k.fx = fx; k.fy = fy; return; }
        }
    }

    private void onDown(int pid, float x, float y) {
        for (Control k : controls) {
            if (!isControlVisible(k)) continue;
            if (k.pointerId == -1 && hitControl(k, x, y)) {
                if (k.isMenuButton) {
                    if (settings.hapticTouch) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (callbacks != null) callbacks.onOpenMenu();
                    return;
                }
                k.pointerId = pid;
                if (settings.hapticTouch) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                return;
            }
        }
        if (showDpad() && dpadPointer == -1) {
            float dx = x - dpadFx * getWidth(), dy = y - dpadFy * getHeight();
            if (Math.hypot(dx, dy) <= dpadFr * getHeight() * 1.25f) {
                dpadPointer = pid;
                updateDpadMask(dx, dy);
                if (settings.hapticTouch) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                return;
            }
        }
        if (showStick() && stickPointer == -1) {
            float sx = stickFx * getWidth(), sy = stickFy * getHeight();
            float r = stickFr * getHeight();
            boolean inZone = settings.floatingStick ? (x < getWidth() * 0.45f)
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
        } else if (pid == dpadPointer) {
            updateDpadMask(x - dpadFx * getWidth(), y - dpadFy * getHeight());
        }
    }

    private void onUp(int pid) {
        for (Control k : controls) {
            if (k.pointerId == pid) k.pointerId = -1;
        }
        if (pid == stickPointer) {
            stickPointer = -1;
            stickTiltX = stickTiltY = 0f;
            stickWellX = stickWellY = -1f;
        }
        if (pid == dpadPointer) {
            dpadPointer = -1;
            dpadDirMask = 0;
        }
    }

    public void releaseAllInputs() {
        for (Control k : controls) k.pointerId = -1;
        stickPointer = -1;
        stickTiltX = stickTiltY = 0f;
        stickWellX = stickWellY = -1f;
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

    private void updateDpadMask(float dx, float dy) {
        float r = dpadFr * getHeight();
        if (Math.hypot(dx, dy) < r * 0.18f) {
            dpadDirMask = 0;
            return;
        }
        double angle = Math.toDegrees(Math.atan2(dy, dx)); // -180..180, 0=right, -90=up
        int m = 0;
        if (angle > -67.5 && angle < 67.5) m |= DPAD_RIGHT;
        if (angle > 112.5 || angle < -112.5) m |= DPAD_LEFT;
        if (angle > 22.5 && angle < 157.5) m |= DPAD_DOWN;
        if (angle < -22.5 && angle > -157.5) m |= DPAD_UP;
        dpadDirMask = m;
    }

    private boolean hitControl(Control k, float x, float y) {
        float cx = k.fx * getWidth(), cy = k.fy * getHeight();
        float r = k.fr * getHeight();
        float rx = k.widePill ? r * 1.48f : r;
        float ry = k.widePill ? r * 0.85f : r;
        float nx = (x - cx) / (rx * 1.22f);
        float ny = (y - cy) / (ry * 1.22f);
        return nx * nx + ny * ny <= 1.0f;
    }

    private void pushToNative() {
        int buttons = dpadDirMask;
        int analog = 0;
        for (Control k : controls) {
            if (k.pointerId != -1) {
                buttons |= k.btnMask;
                analog |= k.analogMask;
            }
        }
        int lx = 0, ly = 0;
        float mag = (float) Math.hypot(stickTiltX, stickTiltY);
        if (mag > 0.10f) {
            float scale = (mag - 0.10f) / 0.90f / mag;
            lx = Math.round(stickTiltX * scale * STICK_MAX);
            ly = Math.round(-stickTiltY * scale * STICK_MAX);
        }
        if (buttons == lastButtons && analog == lastAnalog && lx == lastLx && ly == lastLy) return;
        lastButtons = buttons;
        lastAnalog = analog;
        lastLx = lx;
        lastLy = ly;
        try {
            NativeEngine.nativeSetTouchPad(buttons, analog, lx, ly, 0, 0);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    // -------------------------------------------------------- Rendering

    @Override
    protected void onDraw(Canvas c) {
        float opacity = clamp(settings.buttonOpacity / 100f, 0.25f, 1.0f);
        float w = getWidth(), h = getHeight();

        // 1. Realistic 3D Console Thumbstick (NOT liquid glass!)
        if (showStick()) {
            boolean active = stickPointer != -1;
            float cx = active ? stickWellX : stickFx * w;
            float cy = active ? stickWellY : stickFy * h;
            float r = stickFr * h;
            LiquidGlassTheme.drawRealistic3DStick(c, cx, cy, r, stickTiltX, stickTiltY, active,
                    editMode && "STICK".equals(selectedId), opacity);
        }

        // 2. 8-Way Liquid Glass D-Pad (Obsidian Dark Liquid Glass)
        if (showDpad()) {
            drawLiquidDpad(c, dpadFx * w, dpadFy * h, dpadFr * h, opacity);
        }

        // 3. All Liquid Glass buttons (A/B/X/Y, Black/White, Macros, LT/RT, Start/Back/Menu)
        for (Control k : controls) {
            if (!isControlVisible(k)) continue;
            boolean pressed = k.pointerId != -1;
            float cx = k.fx * w, cy = k.fy * h;
            float r = k.fr * h * (pressed ? 0.94f : 1.0f);
            float rx = k.widePill ? r * 1.45f : r;
            float ry = k.widePill ? r * 0.78f : r;
            rect.set(cx - rx, cy - ry, cx + rx, cy + ry);

            float corner = k.widePill ? ry : rx;
            LiquidGlassTheme.drawLiquidButton(c, rect, corner, k.tintRgb, k.darkGlass, pressed,
                    editMode && k.id.equals(selectedId), opacity);

            float ts = (k.widePill ? ry : r) * (k.label.length() > 3 ? 0.56f : (k.label.length() > 1 ? 0.66f : 0.88f));
            textPaint.setTextSize(ts);
            textPaint.setColor(LiquidGlassTheme.withAlpha(
                    "WHT".equals(k.id) ? 0x1E293B : Color.WHITE, Math.round(0xF5 * opacity)));
            c.drawText(k.label, cx, cy + ts * 0.35f, textPaint);
        }
    }

    private void drawLiquidDpad(Canvas c, float cx, float cy, float r, float opacity) {
        float armW = r * 0.60f;
        float armLen = r * 0.68f;
        float corner = armW * 0.35f;
        boolean sel = editMode && "DPAD".equals(selectedId);

        // Up petal
        rect.set(cx - armW * 0.5f, cy - r, cx + armW * 0.5f, cy - r + armLen);
        LiquidGlassTheme.drawLiquidButton(c, rect, corner, 0x161B26, true, (dpadDirMask & DPAD_UP) != 0, sel, opacity);
        drawDpadArrow(c, rect.centerX(), rect.centerY(), "\u25B2", armW * 0.48f, opacity);

        // Down petal
        rect.set(cx - armW * 0.5f, cy + r - armLen, cx + armW * 0.5f, cy + r);
        LiquidGlassTheme.drawLiquidButton(c, rect, corner, 0x161B26, true, (dpadDirMask & DPAD_DOWN) != 0, sel, opacity);
        drawDpadArrow(c, rect.centerX(), rect.centerY(), "\u25BC", armW * 0.48f, opacity);

        // Left petal
        rect.set(cx - r, cy - armW * 0.5f, cx - r + armLen, cy + armW * 0.5f);
        LiquidGlassTheme.drawLiquidButton(c, rect, corner, 0x161B26, true, (dpadDirMask & DPAD_LEFT) != 0, sel, opacity);
        drawDpadArrow(c, rect.centerX(), rect.centerY(), "\u25C0", armW * 0.48f, opacity);

        // Right petal
        rect.set(cx + r - armLen, cy - armW * 0.5f, cx + r, cy + armW * 0.5f);
        LiquidGlassTheme.drawLiquidButton(c, rect, corner, 0x161B26, true, (dpadDirMask & DPAD_RIGHT) != 0, sel, opacity);
        drawDpadArrow(c, rect.centerX(), rect.centerY(), "\u25B6", armW * 0.48f, opacity);

        // Center liquid glass pivot dot
        float hub = armW * 0.36f;
        rect.set(cx - hub, cy - hub, cx + hub, cy + hub);
        LiquidGlassTheme.drawLiquidButton(c, rect, hub, 0x1E2636, true, dpadDirMask != 0, sel, opacity * 0.9f);
    }

    private void drawDpadArrow(Canvas c, float x, float y, String glyph, float sz, float opacity) {
        subPaint.setTextSize(sz);
        subPaint.setColor(LiquidGlassTheme.withAlpha(0xE2E8F0, Math.round(0xCC * opacity)));
        c.drawText(glyph, x, y + sz * 0.35f, subPaint);
    }

    // -------------------------------------------------------- Layout persistence

    private void saveLayout() {
        try {
            JSONObject root = new JSONObject();
            root.put("STICK", pack(stickFx, stickFy, stickFr));
            root.put("DPAD", pack(dpadFx, dpadFy, dpadFr));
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
            if (root.has("STICK")) {
                JSONObject o = root.getJSONObject("STICK");
                stickFx = (float) o.optDouble("x", stickDefX);
                stickFy = (float) o.optDouble("y", stickDefY);
                stickFr = (float) o.optDouble("r", stickDefR);
            }
            if (root.has("DPAD")) {
                JSONObject o = root.getJSONObject("DPAD");
                dpadFx = (float) o.optDouble("x", dpadDefX);
                dpadFy = (float) o.optDouble("y", dpadDefY);
                dpadFr = (float) o.optDouble("r", dpadDefR);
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
