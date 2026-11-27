package com.brextreme.port;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;

/**
 * Visual theme engine:
 *  - Pure Liquid Glass shaders for EVERY button (including Obsidian Dark Liquid Glass for Black/D-Pad/Shoulders/System)
 *  - Realistic 3D Console Thumbstick renderer (matte concave rubber dome, 3D tilting shaft, tactile grip ring,
 *    recessed socket well, and dynamic shadow/specular shift — NOT liquid glass).
 */
public final class LiquidGlassTheme {
    private static final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path clipPath = new Path();
    private static final RectF tmpRect = new RectF();

    static {
        stroke.setStyle(Paint.Style.STROKE);
    }

    private LiquidGlassTheme() {}

    public static int withAlpha(int rgb, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (rgb & 0x00FFFFFF) | (a << 24);
    }

    /**
     * Draws a rounded-pill or circular Liquid Glass button.
     * Supports both vibrant tinted glass (A/B/X/Y/Macros) and Obsidian Dark Liquid Glass (Black/D-Pad/LT/RT/Start/Back).
     */
    public static void drawLiquidButton(Canvas c, RectF bounds, float cornerRadius,
                                        int tintRgb, boolean darkGlass, boolean pressed,
                                        boolean selectedForEdit, float opacity) {
        float w = bounds.width();
        float h = bounds.height();
        float cx = bounds.centerX();
        float cy = bounds.centerY();

        // 1. Soft ambient drop shadow beneath the glass
        tmpRect.set(bounds.left, bounds.top + h * 0.06f, bounds.right, bounds.bottom + h * 0.12f);
        fill.setShader(null);
        fill.setColor(withAlpha(0x000000, Math.round((pressed ? 0x55 : 0x70) * opacity)));
        c.drawRoundRect(tmpRect, cornerRadius, cornerRadius, fill);

        // 2. Main translucent glass body gradient
        int topColor;
        int bottomColor;
        if (darkGlass) {
            // Obsidian / smoked liquid glass for dark/black controls
            topColor = withAlpha(pressed ? 0x2A3242 : 0x161B26, Math.round((pressed ? 0xC8 : 0x9E) * opacity));
            bottomColor = withAlpha(pressed ? 0x10141C : 0x080B10, Math.round((pressed ? 0xE0 : 0xBA) * opacity));
        } else {
            topColor = withAlpha(tintRgb, Math.round((pressed ? 0x8E : 0x42) * opacity));
            bottomColor = withAlpha(tintRgb, Math.round((pressed ? 0xCC : 0x7E) * opacity));
        }
        fill.setShader(new LinearGradient(0, bounds.top, 0, bounds.bottom,
                topColor, bottomColor, Shader.TileMode.CLAMP));
        c.drawRoundRect(bounds, cornerRadius, cornerRadius, fill);

        // 3. Internal bottom refraction caustic glow (clipped inside glass silhouette)
        clipPath.reset();
        clipPath.addRoundRect(bounds, cornerRadius, cornerRadius, Path.Direction.CW);
        c.save();
        c.clipPath(clipPath);

        int glowTint = darkGlass ? (pressed ? 0x99C8FF : 0x6088B8) : Color.WHITE;
        int glowAlpha = Math.round((darkGlass ? (pressed ? 0x66 : 0x36) : (pressed ? 0x88 : 0x58)) * opacity);
        fill.setShader(new RadialGradient(cx, bounds.bottom, Math.max(w, h) * 0.72f,
                withAlpha(glowTint, glowAlpha), 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(bounds, fill);

        // 4. Liquid glass top specular crescent highlight
        float specW = w * 0.68f;
        float specH = h * 0.28f;
        tmpRect.set(cx - specW * 0.5f, bounds.top + h * 0.08f, cx + specW * 0.5f, bounds.top + h * 0.08f + specH);
        int specAlpha = Math.round((darkGlass ? (pressed ? 0xA5 : 0x88) : (pressed ? 0xD0 : 0xB8)) * opacity);
        fill.setShader(new LinearGradient(0, tmpRect.top, 0, tmpRect.bottom,
                withAlpha(Color.WHITE, specAlpha), 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawOval(tmpRect, fill);

        c.restore();
        fill.setShader(null);

        // 5. Crisp directional liquid glass bevel rim light
        stroke.setStrokeWidth(Math.max(2f, Math.min(w, h) * (selectedForEdit ? 0.06f : 0.036f)));
        if (selectedForEdit) {
            stroke.setShader(null);
            stroke.setColor(0xFFFFD43B);
        } else {
            int rimTop = withAlpha(Color.WHITE, Math.round((pressed ? 0xF5 : 0xD8) * opacity));
            int rimBot = withAlpha(darkGlass ? 0x88A8CC : tintRgb, Math.round((pressed ? 0x99 : 0x48) * opacity));
            stroke.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                    rimTop, rimBot, Shader.TileMode.CLAMP));
        }
        c.drawRoundRect(bounds, cornerRadius, cornerRadius, stroke);
        stroke.setShader(null);
    }

    /**
     * Draws a realistic 3D physical console analog thumbstick (matte rubber dome, concave top dish,
     * raised tactile grip ring, foreshortened 3D shaft, recessed socket well, and dynamic shadows).
     */
    public static void drawRealistic3DStick(Canvas c, float cx, float cy, float wellR,
                                            float tiltX, float tiltY, boolean active,
                                            boolean selectedForEdit, float opacity) {
        float mag = (float) Math.hypot(tiltX, tiltY);

        // 1. Outer rubberized controller collar & recessed dark socket housing
        fill.setShader(new RadialGradient(cx, cy - wellR * 0.12f, wellR * 1.08f,
                new int[] {
                        withAlpha(0x050608, Math.round(0xE8 * opacity)),
                        withAlpha(0x101218, Math.round(0xD8 * opacity)),
                        withAlpha(0x232730, Math.round(0xC8 * opacity)),
                        withAlpha(0x3B404E, Math.round(0xA8 * opacity))
                },
                new float[] {0f, 0.62f, 0.88f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, wellR, fill);

        // Recessed inner gate ring (classic Xbox circular gate shadow)
        fill.setShader(new RadialGradient(cx, cy + wellR * 0.15f, wellR * 0.88f,
                new int[] {
                        withAlpha(0x030305, Math.round(0xEE * opacity)),
                        withAlpha(0x0A0B0F, Math.round(0xDD * opacity)),
                        withAlpha(0x1B1E26, Math.round(0x90 * opacity))
                },
                new float[] {0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, wellR * 0.86f, fill);
        fill.setShader(null);

        // Outer metallic/matte bevel rim around socket
        stroke.setStrokeWidth(Math.max(2f, wellR * 0.045f));
        if (selectedForEdit) {
            stroke.setShader(null);
            stroke.setColor(0xFFFFD43B);
        } else {
            stroke.setShader(new LinearGradient(cx - wellR, cy - wellR, cx + wellR, cy + wellR,
                    withAlpha(0x646B7A, Math.round(0xCC * opacity)),
                    withAlpha(0x12141A, Math.round(0xCC * opacity)), Shader.TileMode.CLAMP));
        }
        c.drawCircle(cx, cy, wellR, stroke);
        stroke.setShader(null);

        // 2. Cap kinematics: cap travels up to 58% of well radius and lifts slightly toward camera
        float capBaseR = wellR * 0.54f * (1f + 0.055f * mag);
        float capX = cx + tiltX * wellR * 0.56f;
        float capY = cy + tiltY * wellR * 0.56f;

        // 3. Cast shadow on socket floor (shifts down-right away from overhead light)
        float shX = capX + capBaseR * (0.18f + 0.12f * tiltX);
        float shY = capY + capBaseR * (0.30f + 0.12f * tiltY);
        fill.setShader(new RadialGradient(shX, shY, capBaseR * 1.15f,
                withAlpha(0x000000, Math.round(0xB8 * opacity)), 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(shX, shY, capBaseR * 1.15f, fill);

        // 4. 3D cylindrical neck/shaft connecting socket center to underside of tilted cap
        if (mag > 0.04f) {
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeWidth(capBaseR * 0.56f);
            stroke.setShader(new LinearGradient(cx, cy, capX, capY,
                    withAlpha(0x0B0C10, Math.round(0xEE * opacity)),
                    withAlpha(0x2D313B, Math.round(0xEE * opacity)), Shader.TileMode.CLAMP));
            c.drawLine(cx, cy, capX, capY, stroke);
            stroke.setShader(null);
            stroke.setStrokeCap(Paint.Cap.BUTT);
        }

        // 5. Realistic 3D Rubber Cap (slightly foreshortened ellipse perpendicular to tilt direction)
        c.save();
        c.translate(capX, capY);
        float angleDeg = (float) Math.toDegrees(Math.atan2(tiltY, tiltX));
        c.rotate(angleDeg);
        // Perspective squeeze along tilt axis (real tilted disc looks slightly elliptical)
        float scaleAlong = 1f - 0.10f * mag;
        c.scale(scaleAlong, 1f);
        c.rotate(-angleDeg);

        // 5a. Outer textured rubber skirt of the thumbstick cap
        float litX = -capBaseR * (0.30f + 0.18f * tiltX);
        float litY = -capBaseR * (0.35f + 0.18f * tiltY);
        fill.setShader(new RadialGradient(litX, litY, capBaseR * 1.45f,
                new int[] {
                        withAlpha(active ? 0x5A6170 : 0x4E5462, Math.round(0xF8 * opacity)),
                        withAlpha(0x2A2D36, Math.round(0xFA * opacity)),
                        withAlpha(0x16181E, Math.round(0xFC * opacity)),
                        withAlpha(0x0A0B0F, Math.round(0xFF * opacity))
                },
                new float[] {0f, 0.38f, 0.78f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, capBaseR, fill);

        // 5b. Knurled tactile outer rim ring
        stroke.setStrokeWidth(Math.max(2f, capBaseR * 0.09f));
        stroke.setShader(new LinearGradient(-capBaseR, -capBaseR, capBaseR, capBaseR,
                withAlpha(0x747C8E, Math.round(0xD8 * opacity)),
                withAlpha(0x12141A, Math.round(0xD8 * opacity)), Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, capBaseR * 0.90f, stroke);
        stroke.setShader(null);

        // 5c. Concave thumb dish (INVERTED light direction: darker top-left, lighter bottom-right inside cup!)
        float dishR = capBaseR * 0.72f;
        fill.setShader(new RadialGradient(dishR * 0.28f, dishR * 0.32f, dishR * 1.25f,
                new int[] {
                        withAlpha(0x3B404C, Math.round(0xF5 * opacity)),
                        withAlpha(0x1F222A, Math.round(0xF8 * opacity)),
                        withAlpha(0x0E1015, Math.round(0xFA * opacity))
                },
                new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, dishR, fill);
        fill.setShader(null);

        // 5d. Subtle concentric grip grooves + 4 Xbox tactile rubber nubs on rim
        stroke.setStrokeWidth(Math.max(1.2f, capBaseR * 0.03f));
        stroke.setColor(withAlpha(0x08090C, Math.round(0x99 * opacity)));
        c.drawCircle(0, 0, dishR * 0.72f, stroke);
        c.drawCircle(0, 0, dishR * 0.44f, stroke);

        fill.setColor(withAlpha(0x6D7588, Math.round(0xCC * opacity)));
        float nubDist = capBaseR * 0.81f;
        float nubR = Math.max(2f, capBaseR * 0.055f);
        c.drawCircle(0, -nubDist, nubR, fill);
        c.drawCircle(0, nubDist, nubR, fill);
        c.drawCircle(-nubDist, 0, nubR, fill);
        c.drawCircle(nubDist, 0, nubR, fill);

        // 5e. Subtle matte rubber rim catchlight
        stroke.setStrokeWidth(Math.max(1.5f, capBaseR * 0.04f));
        stroke.setShader(new LinearGradient(-capBaseR, -capBaseR, capBaseR, capBaseR,
                withAlpha(0x98A2B8, Math.round((active ? 0xAA : 0x77) * opacity)),
                0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, capBaseR * 0.98f, stroke);
        stroke.setShader(null);

        c.restore();
    }

    /** Creates a Liquid Glass drawable for Android Views (Launcher cards, Console Overlay modal, pills). */
    public static GradientDrawable makeGlassPanel(float cornerPx, boolean accent) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                accent ? new int[] {0xE6FF4D3D, 0xE6A8111E}
                       : new int[] {0xCC1B2232, 0xDD0D111A});
        gd.setCornerRadius(cornerPx);
        gd.setStroke(Math.max(2, Math.round(cornerPx * 0.05f)), accent ? 0xCCFFB3AA : 0x66B8D4FF);
        return gd;
    }

    public static GradientDrawable makeGlassChip(float cornerPx, boolean selected) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                selected ? new int[] {0xCC3B82F6, 0xCC1D4ED8}
                         : new int[] {0x88242E42, 0x99121826});
        gd.setCornerRadius(cornerPx);
        gd.setStroke(2, selected ? 0xEE93C5FD : 0x5588A8CC);
        return gd;
    }
}
