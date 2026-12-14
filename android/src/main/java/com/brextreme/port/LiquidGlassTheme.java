package com.brextreme.port;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;

/**
 * Minimalist PS4 Translucent Wireframe + Liquid Glass visual theme engine.
 * Designed for zero per-frame object allocations during touch overlay drawing so low-end
 * devices incur zero GC pressure while the Vulkan game runs underneath.
 */
public final class LiquidGlassTheme {
    private static final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint badgeFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF tmp = new RectF();
    private static final Path path = new Path();

    static {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
        badgeText.setTextAlign(Paint.Align.CENTER);
        badgeText.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private LiquidGlassTheme() {}

    public static int withAlpha(int rgb, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (rgb & 0x00FFFFFF) | (a << 24);
    }

    // Fighting action icons
    public static final int ICON_NONE = 0;
    public static final int ICON_SHIELD = 1; // Y / △ = Guard (Tameng)
    public static final int ICON_PUNCH = 2;  // X / □ = Punch (Pukul)
    public static final int ICON_KICK = 3;   // A / × = Kick (Tendang)
    public static final int ICON_BEAST = 4;  // B / ○ = Beast

    // PS4 geometric face symbols (drawn with crisp vector primitives, zero font variance)
    public static final int PS_NONE = 0;
    public static final int PS_TRIANGLE = 1; // Top (Y)
    public static final int PS_SQUARE = 2;   // Left (X)
    public static final int PS_CIRCLE = 3;   // Right (B)
    public static final int PS_CROSS = 4;    // Bottom (A)

    /**
     * Minimalist hollow translucent PS4 circular face button with double-hairline rim,
     * crisp fighting icon (Pukul / Tendang / Guard / Beast), and vector PS4 symbol (△ □ ○ ×).
     */
    public static void drawMinimalCircle(Canvas c, float cx, float cy, float r,
                                         String mainText, int iconType, int psSymbol,
                                         String subHint, int hintSide,
                                         boolean pressed, boolean selectedForEdit, float opacity) {
        // Subtle outer glow halo when pressed
        if (pressed) {
            fill.setColor(withAlpha(0xFFFFFF, Math.round(0x22 * opacity)));
            c.drawCircle(cx, cy, r * 1.12f, fill);
        }

        // Ultra-translucent hollow body (lets gameplay shine cleanly through)
        fill.setColor(withAlpha(pressed ? 0xFFFFFF : 0x090C12, Math.round((pressed ? 0x3A : 0x26) * opacity)));
        c.drawCircle(cx, cy, r, fill);

        // Subtle inner double-ring wireframe accent (matching minimalist reference UI)
        stroke.setStrokeWidth(Math.max(1.0f, r * 0.028f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0x62 : 0x2C) * opacity)));
        c.drawCircle(cx, cy, r * 0.87f, stroke);

        // Crisp outer hairline border
        stroke.setStrokeWidth(Math.max(1.5f, r * (selectedForEdit ? 0.075f : 0.044f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B
                : withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xA8) * opacity)));
        c.drawCircle(cx, cy, r, stroke);

        int fg = withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xEA) * opacity));
        if (iconType != ICON_NONE) {
            // Fighting icon centered slightly above midpoint, vector PS4 symbol neatly below
            float iconCy = psSymbol != PS_NONE ? (cy - r * 0.14f) : cy;
            drawActionIcon(c, cx, iconCy, r * 0.40f, iconType, fg);

            if (psSymbol != PS_NONE) {
                int symColor = withAlpha(0xE2E8F0, Math.round((pressed ? 0xFF : 0xB8) * opacity));
                drawPsSymbol(c, cx, cy + r * 0.54f, r * 0.165f, psSymbol, symColor);
            } else if (mainText != null && !mainText.isEmpty()) {
                text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                text.setTextAlign(Paint.Align.CENTER);
                float lts = r * 0.28f;
                text.setTextSize(lts);
                text.setColor(withAlpha(0xE2E8F0, Math.round((pressed ? 0xFF : 0xB8) * opacity)));
                c.drawText(mainText, cx, cy + r * 0.66f, text);
            }
        } else {
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextAlign(Paint.Align.CENTER);
            float ts = r * (mainText.length() > 2 ? 0.52f : 0.72f);
            text.setTextSize(ts);
            text.setColor(fg);
            c.drawText(mainText, cx, cy + ts * 0.35f, text);
        }

        // Optional subtle action label outside the button (-1 left, 0 top, 1 right, 2 bottom)
        if (subHint != null && !subHint.isEmpty()) {
            text.setTypeface(Typeface.DEFAULT);
            float hs = r * 0.28f;
            text.setTextSize(hs);
            text.setColor(withAlpha(0xF1F5F9, Math.round(0xB4 * opacity)));
            if (hintSide < 0) {
                text.setTextAlign(Paint.Align.RIGHT);
                c.drawText(subHint, cx - r * 1.16f, cy + hs * 0.35f, text);
            } else if (hintSide == 1) {
                text.setTextAlign(Paint.Align.LEFT);
                c.drawText(subHint, cx + r * 1.16f, cy + hs * 0.35f, text);
            } else if (hintSide == 2) {
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(subHint, cx, cy + r * 1.34f, text);
            } else {
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(subHint, cx, cy - r * 1.14f, text);
            }
            text.setTextAlign(Paint.Align.CENTER);
        }
    }

    /**
     * Crisp vector PS4 geometric symbol (Triangle, Square, Circle, Cross).
     */
    private static void drawPsSymbol(Canvas c, float cx, float cy, float r, int psSymbol, int color) {
        stroke.setColor(color);
        stroke.setStrokeWidth(Math.max(1.5f, r * 0.24f));
        if (psSymbol == PS_TRIANGLE) {
            path.reset();
            path.moveTo(cx, cy - r * 0.92f);
            path.lineTo(cx + r * 0.96f, cy + r * 0.78f);
            path.lineTo(cx - r * 0.96f, cy + r * 0.78f);
            path.close();
            c.drawPath(path, stroke);
        } else if (psSymbol == PS_SQUARE) {
            float hs = r * 0.80f;
            c.drawRect(cx - hs, cy - hs, cx + hs, cy + hs, stroke);
        } else if (psSymbol == PS_CIRCLE) {
            c.drawCircle(cx, cy, r * 0.86f, stroke);
        } else if (psSymbol == PS_CROSS) {
            float d = r * 0.76f;
            c.drawLine(cx - d, cy - d, cx + d, cy + d, stroke);
            c.drawLine(cx + d, cy - d, cx - d, cy + d, stroke);
        }
    }

    /**
     * Minimalist vector fighting icons (outlined wireframe aesthetic matching PS4 minimalist overlay):
     *  - ICON_SHIELD: Tameng / Guard
     *  - ICON_PUNCH:  Tinju / Pukul
     *  - ICON_KICK:   Tendangan / Kick
     *  - ICON_BEAST:  Cakar / Beast
     */
    private static void drawActionIcon(Canvas c, float cx, float cy, float s, int iconType, int color) {
        fill.setColor(color);
        stroke.setColor(color);
        if (iconType == ICON_SHIELD) {
            // Minimalist Shield (Guard / Tameng)
            path.reset();
            path.moveTo(cx, cy - s * 0.92f);
            path.lineTo(cx + s * 0.80f, cy - s * 0.58f);
            path.lineTo(cx + s * 0.74f, cy + s * 0.08f);
            path.quadTo(cx + s * 0.58f, cy + s * 0.70f, cx, cy + s * 0.96f);
            path.quadTo(cx - s * 0.58f, cy + s * 0.70f, cx - s * 0.74f, cy + s * 0.08f);
            path.lineTo(cx - s * 0.80f, cy - s * 0.58f);
            path.close();
            stroke.setStrokeWidth(Math.max(1.8f, s * 0.16f));
            c.drawPath(path, stroke);
            stroke.setStrokeWidth(Math.max(1.2f, s * 0.10f));
            c.drawLine(cx, cy - s * 0.66f, cx, cy + s * 0.68f, stroke);
        } else if (iconType == ICON_PUNCH) {
            // Minimalist Wireframe Fist (Pukul / Punch)
            stroke.setStrokeWidth(Math.max(1.8f, s * 0.15f));
            // Main fist body outline
            tmp.set(cx - s * 0.72f, cy - s * 0.56f, cx + s * 0.72f, cy + s * 0.62f);
            c.drawRoundRect(tmp, s * 0.28f, s * 0.28f, stroke);
            // Knuckle finger dividers
            stroke.setStrokeWidth(Math.max(1.3f, s * 0.11f));
            c.drawLine(cx - s * 0.26f, cy - s * 0.54f, cx - s * 0.26f, cy - s * 0.04f, stroke);
            c.drawLine(cx + s * 0.04f, cy - s * 0.54f, cx + s * 0.04f, cy - s * 0.04f, stroke);
            c.drawLine(cx + s * 0.34f, cy - s * 0.54f, cx + s * 0.34f, cy - s * 0.04f, stroke);
            // Folded thumb bar across lower knuckles
            c.drawLine(cx - s * 0.54f, cy + s * 0.10f, cx + s * 0.32f, cy + s * 0.10f, stroke);
            c.drawLine(cx + s * 0.32f, cy + s * 0.10f, cx + s * 0.32f, cy + s * 0.36f, stroke);
        } else if (iconType == ICON_KICK) {
            // Minimalist Martial-Arts Kick (Tendang / Kick)
            stroke.setStrokeWidth(Math.max(2.2f, s * 0.22f));
            path.reset();
            // Leg & boot striking diagonally up-right
            path.moveTo(cx - s * 0.74f, cy + s * 0.58f);
            path.lineTo(cx - s * 0.08f, cy + s * 0.06f);
            path.lineTo(cx + s * 0.72f, cy - s * 0.28f);
            path.lineTo(cx + s * 0.54f, cy - s * 0.62f);
            c.drawPath(path, stroke);
            // Sleek motion impact lines
            stroke.setStrokeWidth(Math.max(1.3f, s * 0.11f));
            c.drawLine(cx - s * 0.56f, cy - s * 0.28f, cx - s * 0.14f, cy - s * 0.42f, stroke);
            c.drawLine(cx - s * 0.30f, cy - s * 0.62f, cx + s * 0.06f, cy - s * 0.68f, stroke);
        } else if (iconType == ICON_BEAST) {
            // Minimalist Outlined Beast Paw (Beast Transform / Attack)
            stroke.setStrokeWidth(Math.max(1.6f, s * 0.14f));
            tmp.set(cx - s * 0.44f, cy + s * 0.02f, cx + s * 0.44f, cy + s * 0.74f);
            c.drawOval(tmp, stroke);
            float tr = s * 0.16f;
            c.drawCircle(cx - s * 0.56f, cy - s * 0.14f, tr, stroke);
            c.drawCircle(cx - s * 0.21f, cy - s * 0.48f, tr * 1.05f, stroke);
            c.drawCircle(cx + s * 0.21f, cy - s * 0.48f, tr * 1.05f, stroke);
            c.drawCircle(cx + s * 0.56f, cy - s * 0.14f, tr, stroke);
        }
    }

    /**
     * Minimalist PS4 translucent outlined shoulder/trigger button (L2 / L1 / R2 / R1).
     * Matches the clean wireframe trigger look from the reference screenshot.
     */
    public static void drawMinimalShoulderPill(Canvas c, RectF bounds, String badge, String label,
                                               boolean isTrigger, boolean isRightSide,
                                               boolean pressed, boolean selectedForEdit, float opacity) {
        float h = bounds.height();
        float corner = h * 0.5f;

        if (isTrigger && (label == null || label.isEmpty())) {
            // Ergonomic translucent trigger contour (matching reference L / R shape)
            float l = bounds.left, t = bounds.top, r = bounds.right, b = bounds.bottom;
            float w = r - l;
            path.reset();
            if (!isRightSide) {
                // L2: slightly taller outer-left, sleekly tapered inner-right
                path.moveTo(l + h * 0.45f, t);
                path.lineTo(r - h * 0.42f, t + h * 0.10f);
                path.quadTo(r, t + h * 0.15f, r, t + h * 0.52f);
                path.quadTo(r, b - h * 0.06f, r - h * 0.44f, b - h * 0.04f);
                path.lineTo(l + h * 0.48f, b);
                path.quadTo(l, b, l, t + h * 0.50f);
                path.quadTo(l, t, l + h * 0.45f, t);
            } else {
                // R2: mirrored cleanly
                path.moveTo(r - h * 0.45f, t);
                path.lineTo(l + h * 0.42f, t + h * 0.10f);
                path.quadTo(l, t + h * 0.15f, l, t + h * 0.52f);
                path.quadTo(l, b - h * 0.06f, l + h * 0.44f, b - h * 0.04f);
                path.lineTo(r - h * 0.48f, b);
                path.quadTo(r, b, r, t + h * 0.50f);
                path.quadTo(r, t, r - h * 0.45f, t);
            }
            path.close();

            fill.setColor(withAlpha(pressed ? 0xFFFFFF : 0x090C12, Math.round((pressed ? 0x3A : 0x22) * opacity)));
            c.drawPath(path, fill);

            stroke.setStrokeWidth(Math.max(1.5f, h * (selectedForEdit ? 0.08f : 0.045f)));
            stroke.setColor(selectedForEdit ? 0xFFFFD43B
                    : withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xA2) * opacity)));
            c.drawPath(path, stroke);

            float ts = Math.min(h * 0.46f, w * 0.34f);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(ts);
            text.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xE6) * opacity)));
            c.drawText(badge, bounds.centerX(), bounds.centerY() + ts * 0.35f, text);
            return;
        }

        // Compact translucent outlined pill (L1 / R1 or optional macro pills)
        fill.setColor(withAlpha(pressed ? 0xFFFFFF : 0x090C12, Math.round((pressed ? 0x3A : 0x22) * opacity)));
        c.drawRoundRect(bounds, corner, corner, fill);

        stroke.setStrokeWidth(Math.max(1.4f, h * (selectedForEdit ? 0.08f : 0.045f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B
                : withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0x98) * opacity)));
        c.drawRoundRect(bounds, corner, corner, stroke);

        if (label == null || label.isEmpty()) {
            float ts = h * 0.44f;
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(ts);
            text.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xE2) * opacity)));
            c.drawText(badge, bounds.centerX(), bounds.centerY() + ts * 0.35f, text);
            return;
        }

        // Optional macro pill with badge + label
        float pad = h * 0.16f;
        float bw = Math.max(h * 0.86f, h * 0.40f * badge.length());
        float bh = h - pad * 2f;
        tmp.set(bounds.left + pad, bounds.top + pad, bounds.left + pad + bw, bounds.bottom - pad);
        badgeFill.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0xEE : 0xC8) * opacity)));
        c.drawRoundRect(tmp, bh * 0.38f, bh * 0.38f, badgeFill);

        float bts = bh * 0.54f;
        badgeText.setTextSize(bts);
        badgeText.setColor(withAlpha(0x0D1117, Math.round(0xF5 * opacity)));
        c.drawText(badge, tmp.centerX(), tmp.centerY() + bts * 0.36f, badgeText);

        text.setTypeface(Typeface.DEFAULT);
        text.setTextAlign(Paint.Align.LEFT);
        float lts = h * 0.38f;
        text.setTextSize(lts);
        text.setColor(withAlpha(0xF1F5F9, Math.round((pressed ? 0xFF : 0xD8) * opacity)));
        c.drawText(label, tmp.right + h * 0.24f, bounds.centerY() + lts * 0.35f, text);
        text.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * Minimalist bottom-center trio of translucent circular icon buttons matching reference UI:
     *   [ — (Select/Back) ]   [ ⚙ (Menu/Settings) ]   [ ▸ (Start) ]
     */
    public static void drawMinimalBottomBar(Canvas c, RectF bounds,
                                            boolean backPressed, boolean menuPressed, boolean startPressed,
                                            boolean selectedForEdit, float opacity) {
        float h = bounds.height();
        float r = h * 0.48f;
        float cy = bounds.centerY();
        float cxMenu = bounds.centerX();
        float gap = r * 2.65f;
        float cxBack = cxMenu - gap;
        float cxStart = cxMenu + gap;

        if (selectedForEdit) {
            stroke.setStrokeWidth(Math.max(1.5f, h * 0.055f));
            stroke.setColor(0xFFFFD43B);
            c.drawRoundRect(bounds, h * 0.5f, h * 0.5f, stroke);
        }

        // 1. Left circle: Back / Select (—)
        drawMiniIconButton(c, cxBack, cy, r, backPressed, opacity);
        stroke.setStrokeWidth(Math.max(1.8f, r * 0.14f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((backPressed ? 0xFF : 0xDC) * opacity)));
        c.drawLine(cxBack - r * 0.34f, cy, cxBack + r * 0.34f, cy, stroke);

        // 2. Center circle: Settings / Menu (⚙ minimalist gear)
        drawMiniIconButton(c, cxMenu, cy, r, menuPressed, opacity);
        drawGearIcon(c, cxMenu, cy, r * 0.44f, withAlpha(0xFFFFFF, Math.round((menuPressed ? 0xFF : 0xE6) * opacity)));

        // 3. Right circle: Start (▸ minimalist play triangle)
        drawMiniIconButton(c, cxStart, cy, r, startPressed, opacity);
        path.reset();
        path.moveTo(cxStart - r * 0.22f, cy - r * 0.32f);
        path.lineTo(cxStart + r * 0.34f, cy);
        path.lineTo(cxStart - r * 0.22f, cy + r * 0.32f);
        path.close();
        stroke.setStrokeWidth(Math.max(1.6f, r * 0.12f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((startPressed ? 0xFF : 0xE6) * opacity)));
        c.drawPath(path, stroke);
    }

    private static void drawMiniIconButton(Canvas c, float cx, float cy, float r, boolean pressed, float opacity) {
        fill.setColor(withAlpha(pressed ? 0xFFFFFF : 0x090C12, Math.round((pressed ? 0x3C : 0x26) * opacity)));
        c.drawCircle(cx, cy, r, fill);
        stroke.setStrokeWidth(Math.max(1.3f, r * 0.08f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0x8E) * opacity)));
        c.drawCircle(cx, cy, r, stroke);
    }

    private static void drawGearIcon(Canvas c, float cx, float cy, float r, int color) {
        stroke.setColor(color);
        stroke.setStrokeWidth(Math.max(1.5f, r * 0.24f));
        c.drawCircle(cx, cy, r * 0.56f, stroke);
        // 6 crisp minimalist radial gear teeth
        for (int i = 0; i < 6; i++) {
            double ang = i * Math.PI / 3.0;
            float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
            c.drawLine(cx + cos * r * 0.66f, cy + sin * r * 0.66f,
                       cx + cos * r * 1.04f, cy + sin * r * 1.04f, stroke);
        }
    }

    /**
     * Minimalist PS4 Split-Petal D-Pad matching reference screenshot:
     * 4 clean translucent outlined rounded directional petals around an open center gap.
     */
    public static void drawMinimalDpad(Canvas c, float cx, float cy, float r, int dirMask,
                                       boolean selectedForEdit, float opacity) {
        if (selectedForEdit) {
            stroke.setStrokeWidth(Math.max(1.6f, r * 0.045f));
            stroke.setColor(0xFFFFD43B);
            c.drawCircle(cx, cy, r * 1.05f, stroke);
        }
        float sw = Math.max(1.5f, r * 0.036f);
        drawDpadPetal(c, cx, cy, r, 0, (dirMask & 1) != 0, sw, opacity); // UP
        drawDpadPetal(c, cx, cy, r, 1, (dirMask & 2) != 0, sw, opacity); // DOWN
        drawDpadPetal(c, cx, cy, r, 2, (dirMask & 4) != 0, sw, opacity); // LEFT
        drawDpadPetal(c, cx, cy, r, 3, (dirMask & 8) != 0, sw, opacity); // RIGHT
    }

    private static void drawDpadPetal(Canvas c, float cx, float cy, float r, int dir,
                                      boolean active, float sw, float opacity) {
        // Classic PS4/Dolphin rounded-tapered directional petal pointing toward center
        float gap = r * 0.22f;     // inner open gap from center
        float tip = r * 0.34f;     // inner tapered shoulder
        float outer = r * 0.98f;   // outer edge
        float halfW = r * 0.26f;   // petal half-width
        float cr = r * 0.14f;      // outer corner roundness

        path.reset();
        if (dir == 0) { // UP
            path.moveTo(cx, cy - gap);
            path.lineTo(cx + halfW, cy - tip);
            path.lineTo(cx + halfW, cy - outer + cr);
            path.quadTo(cx + halfW, cy - outer, cx + halfW - cr, cy - outer);
            path.lineTo(cx - halfW + cr, cy - outer);
            path.quadTo(cx - halfW, cy - outer, cx - halfW, cy - outer + cr);
            path.lineTo(cx - halfW, cy - tip);
        } else if (dir == 1) { // DOWN
            path.moveTo(cx, cy + gap);
            path.lineTo(cx + halfW, cy + tip);
            path.lineTo(cx + halfW, cy + outer - cr);
            path.quadTo(cx + halfW, cy + outer, cx + halfW - cr, cy + outer);
            path.lineTo(cx - halfW + cr, cy + outer);
            path.quadTo(cx - halfW, cy + outer, cx - halfW, cy + outer - cr);
            path.lineTo(cx - halfW, cy + tip);
        } else if (dir == 2) { // LEFT
            path.moveTo(cx - gap, cy);
            path.lineTo(cx - tip, cy - halfW);
            path.lineTo(cx - outer + cr, cy - halfW);
            path.quadTo(cx - outer, cy - halfW, cx - outer, cy - halfW + cr);
            path.lineTo(cx - outer, cy + halfW - cr);
            path.quadTo(cx - outer, cy + halfW, cx - outer + cr, cy + halfW);
            path.lineTo(cx - tip, cy + halfW);
        } else { // RIGHT
            path.moveTo(cx + gap, cy);
            path.lineTo(cx + tip, cy - halfW);
            path.lineTo(cx + outer - cr, cy - halfW);
            path.quadTo(cx + outer, cy - halfW, cx + outer, cy - halfW + cr);
            path.lineTo(cx + outer, cy + halfW - cr);
            path.quadTo(cx + outer, cy + halfW, cx + outer - cr, cy + halfW);
            path.lineTo(cx + tip, cy + halfW);
        }
        path.close();

        fill.setColor(withAlpha(active ? 0xFFFFFF : 0x090C12, Math.round((active ? 0x42 : 0x22) * opacity)));
        c.drawPath(path, fill);

        stroke.setStrokeWidth(sw);
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((active ? 0xFF : 0xA6) * opacity)));
        c.drawPath(path, stroke);
    }

    /**
     * Minimalist hollow translucent analog stick matching reference screenshot:
     * Clean thin outer boundary ring + simple soft translucent white thumb circle.
     */
    public static void drawMinimalStick(Canvas c, float cx, float cy, float wellR,
                                        float tiltX, float tiltY, String badge, String hint,
                                        boolean active, boolean selectedForEdit, float opacity) {
        // Ultra-subtle outer well tint
        fill.setColor(withAlpha(0x090C12, Math.round((active ? 0x28 : 0x16) * opacity)));
        c.drawCircle(cx, cy, wellR, fill);

        // Clean thin outer ring
        stroke.setStrokeWidth(Math.max(1.5f, wellR * (selectedForEdit ? 0.055f : 0.028f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B
                : withAlpha(0xFFFFFF, Math.round((active ? 0xCC : 0x7A) * opacity)));
        c.drawCircle(cx, cy, wellR, stroke);

        // Simple frosted translucent white thumb circle (matching reference stick knob)
        float capR = wellR * 0.30f;
        float capX = cx + tiltX * wellR * 0.62f;
        float capY = cy + tiltY * wellR * 0.62f;

        fill.setColor(withAlpha(0xFFFFFF, Math.round((active ? 0xB8 : 0x72) * opacity)));
        c.drawCircle(capX, capY, capR, fill);

        stroke.setStrokeWidth(Math.max(1.2f, capR * 0.08f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((active ? 0xFF : 0x9E) * opacity)));
        c.drawCircle(capX, capY, capR, stroke);
    }

    // ---- Minimalist Black & Red Android View Drawables (Settings, HUD, Layout Editor)

    public static GradientDrawable makeGlassPanel(float cornerPx, boolean accent) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(accent ? 0xFFDC2626 : 0xF20A0A0D);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(accent ? 0 : 2, accent ? Color.TRANSPARENT : 0x44DC2626);
        return gd;
    }

    public static GradientDrawable makeGlassChip(float cornerPx, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(selected ? 0x29DC2626 : 0xE6121216);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(selected ? 2 : 1, selected ? 0xE6EF4444 : 0x1AFFFFFF);
        return gd;
    }

    public static GradientDrawable makeTabPill(float cornerPx, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(active ? 0xFFDC2626 : 0xCC121216);
        gd.setCornerRadius(cornerPx);
        if (!active) gd.setStroke(1, 0x22FFFFFF);
        return gd;
    }

    public static GradientDrawable makeValueBadge(float cornerPx, boolean activeOn) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(activeOn ? 0x2ADC2626 : 0x14FFFFFF);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(1, activeOn ? 0x88EF4444 : 0x1EFFFFFF);
        return gd;
    }

    public static GradientDrawable makeCoverFrame(float cornerPx, boolean focused) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFF0E0E12);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(focused ? 4 : 2, focused ? 0xFFEF4444 : 0x2EFFFFFF);
        return gd;
    }

    public static GradientDrawable makeBadgeChip(float cornerPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFFDC2626);
        gd.setCornerRadius(cornerPx);
        return gd;
    }
}
