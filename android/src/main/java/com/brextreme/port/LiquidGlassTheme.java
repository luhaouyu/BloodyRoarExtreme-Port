package com.brextreme.port;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;

/**
 * Minimalist Dark Frosted-Glass visual theme engine.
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
        text.setTextAlign(Paint.Align.CENTER);
        badgeText.setTextAlign(Paint.Align.CENTER);
        badgeText.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private LiquidGlassTheme() {}

    public static int withAlpha(int rgb, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (rgb & 0x00FFFFFF) | (a << 24);
    }

    public static final int ICON_NONE = 0;
    public static final int ICON_SHIELD = 1; // Y = Guard (Tameng)
    public static final int ICON_PUNCH = 2;  // X = Punch
    public static final int ICON_KICK = 3;   // A = Kick (Tendang)
    public static final int ICON_BEAST = 4;  // B = Beast

    /**
     * Minimalist dark translucent circular button with crisp hairline rim & vector icon (A/B/X/Y).
     */
    public static void drawMinimalCircle(Canvas c, float cx, float cy, float r,
                                         String mainText, int iconType, String subHint, int hintSide,
                                         boolean pressed, boolean selectedForEdit, float opacity) {
        // Outer soft halo when pressed
        if (pressed) {
            fill.setColor(withAlpha(0xFFFFFF, Math.round(0x28 * opacity)));
            c.drawCircle(cx, cy, r * 1.12f, fill);
        }

        // Frosted obsidian body
        fill.setColor(withAlpha(pressed ? 0x262B36 : 0x0E1117, Math.round((pressed ? 0xCC : 0x8E) * opacity)));
        c.drawCircle(cx, cy, r, fill);

        // Subtle inner ring highlight
        stroke.setStrokeWidth(Math.max(1.2f, r * 0.045f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0x35 : 0x16) * opacity)));
        c.drawCircle(cx, cy, r * 0.86f, stroke);

        // Crisp hairline border
        stroke.setStrokeWidth(Math.max(1.5f, r * (selectedForEdit ? 0.08f : 0.055f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B
                : withAlpha(0xFFFFFF, Math.round((pressed ? 0xEE : 0x62) * opacity)));
        c.drawCircle(cx, cy, r, stroke);

        // Center vector icon + subtle Xbox letter tag (makes menus & fights both crystal clear)
        int fg = withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xEA) * opacity));
        if (iconType != ICON_NONE) {
            drawActionIcon(c, cx, cy - r * 0.10f, r * 0.42f, iconType, fg);
            if (mainText != null && !mainText.isEmpty()) {
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setTextAlign(Paint.Align.CENTER);
                float lts = r * 0.30f;
                text.setTextSize(lts);
                text.setColor(withAlpha(0xCBD5E1, Math.round((pressed ? 0xFF : 0xB8) * opacity)));
                c.drawText(mainText, cx, cy + r * 0.68f, text);
            }
        } else {
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextAlign(Paint.Align.CENTER);
            float ts = r * (mainText.length() > 2 ? 0.56f : 0.78f);
            text.setTextSize(ts);
            text.setColor(fg);
            c.drawText(mainText, cx, cy + ts * 0.35f, text);
        }

        // Optional minimalist action label: -1 left, 0 top, 1 right, 2 bottom
        if (subHint != null && !subHint.isEmpty()) {
            text.setTypeface(Typeface.DEFAULT);
            float hs = r * 0.32f;
            text.setTextSize(hs);
            text.setColor(withAlpha(0xE2E8F0, Math.round(0xB8 * opacity)));
            if (hintSide < 0) {
                text.setTextAlign(Paint.Align.RIGHT);
                c.drawText(subHint, cx - r * 1.18f, cy + hs * 0.35f, text);
            } else if (hintSide == 1) {
                text.setTextAlign(Paint.Align.LEFT);
                c.drawText(subHint, cx + r * 1.18f, cy + hs * 0.35f, text);
            } else if (hintSide == 2) {
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(subHint, cx, cy + r * 1.38f, text);
            } else {
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(subHint, cx, cy - r * 1.18f, text);
            }
            text.setTextAlign(Paint.Align.CENTER);
        }
    }

    private static void drawActionIcon(Canvas c, float cx, float cy, float s, int iconType, int color) {
        fill.setColor(color);
        stroke.setColor(color);
        if (iconType == ICON_SHIELD) {
            // Minimalist Shield (Logo Tameng)
            path.reset();
            path.moveTo(cx, cy - s * 0.96f);
            path.lineTo(cx + s * 0.84f, cy - s * 0.62f);
            path.lineTo(cx + s * 0.78f, cy + s * 0.10f);
            path.quadTo(cx + s * 0.62f, cy + s * 0.72f, cx, cy + s * 1.00f);
            path.quadTo(cx - s * 0.62f, cy + s * 0.72f, cx - s * 0.78f, cy + s * 0.10f);
            path.lineTo(cx - s * 0.84f, cy - s * 0.62f);
            path.close();
            stroke.setStrokeWidth(Math.max(2f, s * 0.18f));
            c.drawPath(path, stroke);
            // Subtle inner vertical shield ridge
            stroke.setStrokeWidth(Math.max(1.4f, s * 0.11f));
            c.drawLine(cx, cy - s * 0.74f, cx, cy + s * 0.76f, stroke);
        } else if (iconType == ICON_PUNCH) {
            // Minimalist Fist / Punch silhouette
            tmp.set(cx - s * 0.72f, cy - s * 0.56f, cx + s * 0.72f, cy + s * 0.62f);
            c.drawRoundRect(tmp, s * 0.30f, s * 0.30f, fill);
            // Knuckle divider lines (carved in dark)
            stroke.setColor(0xCC0E1117);
            stroke.setStrokeWidth(Math.max(1.5f, s * 0.13f));
            c.drawLine(cx - s * 0.28f, cy - s * 0.58f, cx - s * 0.28f, cy - s * 0.04f, stroke);
            c.drawLine(cx + s * 0.02f, cy - s * 0.58f, cx + s * 0.02f, cy - s * 0.04f, stroke);
            c.drawLine(cx + s * 0.32f, cy - s * 0.58f, cx + s * 0.32f, cy - s * 0.04f, stroke);
            // Thumb tuck crease
            c.drawLine(cx - s * 0.42f, cy + s * 0.10f, cx + s * 0.34f, cy + s * 0.10f, stroke);
        } else if (iconType == ICON_KICK) {
            // Minimalist Martial-Arts Kick / Foot Strike
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(Math.max(2.6f, s * 0.28f));
            path.reset();
            // Leg sweeping up-right into kick
            path.moveTo(cx - s * 0.72f, cy + s * 0.62f);
            path.lineTo(cx - s * 0.10f, cy + s * 0.08f);
            path.lineTo(cx + s * 0.72f, cy - s * 0.30f);
            // Foot tip
            path.lineTo(cx + s * 0.52f, cy - s * 0.64f);
            c.drawPath(path, stroke);
            // Crisp impact motion lines
            stroke.setStrokeWidth(Math.max(1.4f, s * 0.12f));
            c.drawLine(cx - s * 0.58f, cy - s * 0.34f, cx - s * 0.16f, cy - s * 0.46f, stroke);
            c.drawLine(cx - s * 0.34f, cy - s * 0.68f, cx + s * 0.02f, cy - s * 0.74f, stroke);
            stroke.setStrokeCap(Paint.Cap.BUTT);
            stroke.setStrokeJoin(Paint.Join.MITER);
        } else if (iconType == ICON_BEAST) {
            // Minimalist Beast Paw (matching reference UI paw icon)
            // Main paw pad
            tmp.set(cx - s * 0.48f, cy - s * 0.02f, cx + s * 0.48f, cy + s * 0.76f);
            c.drawOval(tmp, fill);
            // 4 toe pads in arc
            float tr = s * 0.19f;
            c.drawCircle(cx - s * 0.56f, cy - s * 0.16f, tr, fill);
            c.drawCircle(cx - s * 0.22f, cy - s * 0.52f, tr * 1.05f, fill);
            c.drawCircle(cx + s * 0.22f, cy - s * 0.52f, tr * 1.05f, fill);
            c.drawCircle(cx + s * 0.56f, cy - s * 0.16f, tr, fill);
        }
    }

    /**
     * Minimalist horizontal shoulder/trigger pill.
     * When label is empty (LT / LB / RT / RB), draws a sleek compact badge-only pill with zero description text.
     */
    public static void drawMinimalShoulderPill(Canvas c, RectF bounds, String badge, String label,
                                               boolean pressed, boolean selectedForEdit, float opacity) {
        float h = bounds.height();
        float corner = h * 0.5f;

        // Translucent dark capsule body
        fill.setColor(withAlpha(pressed ? 0x262C38 : 0x0C1016, Math.round((pressed ? 0xCE : 0x86) * opacity)));
        c.drawRoundRect(bounds, corner, corner, fill);

        // Crisp hairline border
        stroke.setStrokeWidth(Math.max(1.4f, h * (selectedForEdit ? 0.08f : 0.045f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B
                : withAlpha(0xFFFFFF, Math.round((pressed ? 0xEE : 0x4C) * opacity)));
        c.drawRoundRect(bounds, corner, corner, stroke);

        if (label == null || label.isEmpty()) {
            // Pure minimalist pill with centered badge text only (no description)
            float ts = h * 0.46f;
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(ts);
            text.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xE6) * opacity)));
            c.drawText(badge, bounds.centerX(), bounds.centerY() + ts * 0.35f, text);
            return;
        }

        // Optional badge + label layout (used only for optional macro pills)
        float pad = h * 0.16f;
        float bw = Math.max(h * 0.88f, h * 0.42f * badge.length());
        float bh = h - pad * 2f;
        tmp.set(bounds.left + pad, bounds.top + pad, bounds.left + pad + bw, bounds.bottom - pad);
        badgeFill.setColor(withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xE8) * opacity)));
        c.drawRoundRect(tmp, bh * 0.35f, bh * 0.35f, badgeFill);

        float bts = bh * 0.56f;
        badgeText.setTextSize(bts);
        badgeText.setColor(withAlpha(0x0D1117, Math.round(0xF5 * opacity)));
        c.drawText(badge, tmp.centerX(), tmp.centerY() + bts * 0.36f, badgeText);

        text.setTypeface(Typeface.DEFAULT);
        text.setTextAlign(Paint.Align.LEFT);
        float lts = h * 0.40f;
        text.setTextSize(lts);
        text.setColor(withAlpha(0xF1F5F9, Math.round((pressed ? 0xFF : 0xD8) * opacity)));
        c.drawText(label, tmp.right + h * 0.28f, bounds.centerY() + lts * 0.35f, text);
        text.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * Minimalist bottom-center split bar matching reference UI:
     *   [ ≡ Menu  |  ❐ Start ]
     */
    public static void drawMinimalSplitPill(Canvas c, RectF bounds, String leftLabel, String rightLabel,
                                            boolean leftPressed, boolean rightPressed,
                                            boolean selectedForEdit, float opacity) {
        float h = bounds.height();
        float corner = h * 0.5f;
        float midX = bounds.centerX();

        // Main capsule background
        fill.setColor(withAlpha(0x0C1016, Math.round(0x8A * opacity)));
        c.drawRoundRect(bounds, corner, corner, fill);

        // Active half highlight
        if (leftPressed) {
            tmp.set(bounds.left, bounds.top, midX, bounds.bottom);
            fill.setColor(withAlpha(0xFFFFFF, Math.round(0x28 * opacity)));
            c.drawRoundRect(tmp, corner, corner, fill);
        } else if (rightPressed) {
            tmp.set(midX, bounds.top, bounds.right, bounds.bottom);
            fill.setColor(withAlpha(0xFFFFFF, Math.round(0x28 * opacity)));
            c.drawRoundRect(tmp, corner, corner, fill);
        }

        // Hairline outer border
        stroke.setStrokeWidth(Math.max(1.4f, h * (selectedForEdit ? 0.08f : 0.045f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B : withAlpha(0xFFFFFF, Math.round(0x4C * opacity)));
        c.drawRoundRect(bounds, corner, corner, stroke);

        // Center divider hairline
        stroke.setStrokeWidth(Math.max(1.2f, h * 0.035f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round(0x38 * opacity)));
        c.drawLine(midX, bounds.top + h * 0.24f, midX, bounds.bottom - h * 0.24f, stroke);

        // Left & right labels
        text.setTypeface(Typeface.DEFAULT);
        text.setTextAlign(Paint.Align.CENTER);
        float ts = h * 0.39f;
        text.setTextSize(ts);
        text.setColor(withAlpha(0xF8FAFC, Math.round((leftPressed ? 0xFF : 0xDC) * opacity)));
        c.drawText(leftLabel, (bounds.left + midX) * 0.5f, bounds.centerY() + ts * 0.35f, text);

        text.setColor(withAlpha(0xF8FAFC, Math.round((rightPressed ? 0xFF : 0xDC) * opacity)));
        c.drawText(rightLabel, (midX + bounds.right) * 0.5f, bounds.centerY() + ts * 0.35f, text);
    }

    /**
     * Minimalist unified cross D-Pad matching reference UI:
     * Clean dark translucent cross with crisp hairline outline and 4 directional white triangles.
     */
    public static void drawMinimalDpad(Canvas c, float cx, float cy, float r, int dirMask,
                                       boolean selectedForEdit, float opacity) {
        float arm = r * 0.34f;
        float corner = r * 0.14f;

        // Build clean rounded cross outline (horizontal + vertical rounded bars)
        fill.setColor(withAlpha(0x0E1218, Math.round(0x94 * opacity)));
        tmp.set(cx - arm, cy - r, cx + arm, cy + r);
        c.drawRoundRect(tmp, corner, corner, fill);
        tmp.set(cx - r, cy - arm, cx + r, cy + arm);
        c.drawRoundRect(tmp, corner, corner, fill);

        // Subtle pressed direction highlight
        fill.setColor(withAlpha(0xFFFFFF, Math.round(0x34 * opacity)));
        if ((dirMask & 1) != 0) { // UP
            tmp.set(cx - arm, cy - r, cx + arm, cy - arm * 0.6f);
            c.drawRoundRect(tmp, corner, corner, fill);
        }
        if ((dirMask & 2) != 0) { // DOWN
            tmp.set(cx - arm, cy + arm * 0.6f, cx + arm, cy + r);
            c.drawRoundRect(tmp, corner, corner, fill);
        }
        if ((dirMask & 4) != 0) { // LEFT
            tmp.set(cx - r, cy - arm, cx - arm * 0.6f, cy + arm);
            c.drawRoundRect(tmp, corner, corner, fill);
        }
        if ((dirMask & 8) != 0) { // RIGHT
            tmp.set(cx + arm * 0.6f, cy - arm, cx + r, cy + arm);
            c.drawRoundRect(tmp, corner, corner, fill);
        }

        // Crisp hairline cross border
        stroke.setStrokeWidth(Math.max(1.4f, r * (selectedForEdit ? 0.055f : 0.032f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B : withAlpha(0xFFFFFF, Math.round(0x4E * opacity)));
        tmp.set(cx - arm, cy - r, cx + arm, cy + r);
        c.drawRoundRect(tmp, corner, corner, stroke);
        tmp.set(cx - r, cy - arm, cx + r, cy + arm);
        c.drawRoundRect(tmp, corner, corner, stroke);

        // Re-fill center hub cleanly so internal stroke lines disappear
        fill.setColor(withAlpha(0x0E1218, Math.round(0xCC * opacity)));
        c.drawRect(cx - arm + 2f, cy - arm + 2f, cx + arm - 2f, cy + arm - 2f, fill);

        // 4 crisp directional triangles
        float triOff = r * 0.68f;
        float triSz = r * 0.14f;
        drawTriangle(c, cx, cy - triOff, triSz, 0, (dirMask & 1) != 0, opacity);
        drawTriangle(c, cx, cy + triOff, triSz, 1, (dirMask & 2) != 0, opacity);
        drawTriangle(c, cx - triOff, cy, triSz, 2, (dirMask & 4) != 0, opacity);
        drawTriangle(c, cx + triOff, cy, triSz, 3, (dirMask & 8) != 0, opacity);
    }

    private static void drawTriangle(Canvas c, float x, float y, float s, int dir, boolean active, float opacity) {
        path.reset();
        if (dir == 0) { // Up
            path.moveTo(x, y - s);
            path.lineTo(x - s * 0.85f, y + s * 0.7f);
            path.lineTo(x + s * 0.85f, y + s * 0.7f);
        } else if (dir == 1) { // Down
            path.moveTo(x, y + s);
            path.lineTo(x - s * 0.85f, y - s * 0.7f);
            path.lineTo(x + s * 0.85f, y - s * 0.7f);
        } else if (dir == 2) { // Left
            path.moveTo(x - s, y);
            path.lineTo(x + s * 0.7f, y - s * 0.85f);
            path.lineTo(x + s * 0.7f, y + s * 0.85f);
        } else { // Right
            path.moveTo(x + s, y);
            path.lineTo(x - s * 0.7f, y - s * 0.85f);
            path.lineTo(x - s * 0.7f, y + s * 0.85f);
        }
        path.close();
        fill.setColor(withAlpha(0xFFFFFF, Math.round((active ? 0xFF : 0xBB) * opacity)));
        c.drawPath(path, fill);
    }

    /**
     * Minimalist dark frosted analog stick matching reference UI (zero allocations per frame).
     */
    public static void drawMinimalStick(Canvas c, float cx, float cy, float wellR,
                                        float tiltX, float tiltY, String badge, String hint,
                                        boolean active, boolean selectedForEdit, float opacity) {
        // Outer translucent socket ring
        fill.setColor(withAlpha(0x0B0E14, Math.round((active ? 0xA8 : 0x7C) * opacity)));
        c.drawCircle(cx, cy, wellR, fill);

        // Subtle inner guide ring
        stroke.setStrokeWidth(Math.max(1.2f, wellR * 0.025f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round(0x20 * opacity)));
        c.drawCircle(cx, cy, wellR * 0.66f, stroke);

        // Crisp outer hairline ring
        stroke.setStrokeWidth(Math.max(1.6f, wellR * (selectedForEdit ? 0.055f : 0.032f)));
        stroke.setColor(selectedForEdit ? 0xFFFFD43B
                : withAlpha(0xFFFFFF, Math.round((active ? 0xB8 : 0x52) * opacity)));
        c.drawCircle(cx, cy, wellR, stroke);

        // Minimalist thumb cap
        float capR = wellR * 0.42f;
        float capX = cx + tiltX * wellR * 0.52f;
        float capY = cy + tiltY * wellR * 0.52f;

        // Soft shadow ring
        fill.setColor(withAlpha(0x000000, Math.round(0x70 * opacity)));
        c.drawCircle(capX, capY + capR * 0.10f, capR * 1.05f, fill);

        // Frosted dark cap
        fill.setColor(withAlpha(active ? 0x2A3140 : 0x1A1F29, Math.round((active ? 0xEE : 0xCC) * opacity)));
        c.drawCircle(capX, capY, capR, fill);

        // Cap rim
        stroke.setStrokeWidth(Math.max(1.5f, capR * 0.075f));
        stroke.setColor(withAlpha(0xFFFFFF, Math.round((active ? 0xEE : 0x88) * opacity)));
        c.drawCircle(capX, capY, capR, stroke);

        // Center dot
        fill.setColor(withAlpha(0xFFFFFF, Math.round((active ? 0xF0 : 0xAA) * opacity)));
        c.drawCircle(capX, capY, capR * 0.24f, fill);

        // Optional clean hint below stick (e.g. "(LS) Move" / "(RS) Camera")
        if (hint != null && !hint.isEmpty() && badge != null) {
            float hy = cy + wellR + wellR * 0.28f;
            float br = wellR * 0.16f;
            float bx = cx - wellR * 0.36f;

            stroke.setStrokeWidth(Math.max(1.2f, br * 0.14f));
            stroke.setColor(withAlpha(0xFFFFFF, Math.round(0x70 * opacity)));
            c.drawCircle(bx, hy, br, stroke);

            badgeText.setTextSize(br * 0.95f);
            badgeText.setColor(withAlpha(0xFFFFFF, Math.round(0xCC * opacity)));
            c.drawText(badge, bx, hy + br * 0.36f, badgeText);

            text.setTypeface(Typeface.DEFAULT);
            text.setTextAlign(Paint.Align.LEFT);
            float hs = wellR * 0.21f;
            text.setTextSize(hs);
            text.setColor(withAlpha(0xCBD5E1, Math.round(0xB8 * opacity)));
            c.drawText(hint, bx + br * 1.55f, hy + hs * 0.34f, text);
            text.setTextAlign(Paint.Align.CENTER);
        }
    }

    // ---- Minimalist Android View Drawables (Launcher, Merged Settings, HUD)

    public static GradientDrawable makeGlassPanel(float cornerPx, boolean accent) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(accent ? 0xFFF8FAFC : 0xE80D1117);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(accent ? 0 : 2, accent ? Color.TRANSPARENT : 0x2EFFFFFF);
        return gd;
    }

    public static GradientDrawable makeGlassChip(float cornerPx, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(selected ? 0x28FFFFFF : 0x12FFFFFF);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(selected ? 2 : 1, selected ? 0xE6FFFFFF : 0x26FFFFFF);
        return gd;
    }

    public static GradientDrawable makeTabPill(float cornerPx, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(active ? 0xF2FFFFFF : 0x00000000);
        gd.setCornerRadius(cornerPx);
        if (!active) gd.setStroke(1, 0x24FFFFFF);
        return gd;
    }

    public static GradientDrawable makeCoverFrame(float cornerPx, boolean focused) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFF141821);
        gd.setCornerRadius(cornerPx);
        gd.setStroke(focused ? 5 : 2, focused ? 0xFFFFFFFF : 0x33FFFFFF);
        return gd;
    }

    public static GradientDrawable makeBadgeChip(float cornerPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xE8FFFFFF);
        gd.setCornerRadius(cornerPx);
        return gd;
    }
}
