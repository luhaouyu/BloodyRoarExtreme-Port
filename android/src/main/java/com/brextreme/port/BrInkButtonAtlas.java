package com.brextreme.port;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.io.InputStream;

/**
 * Lazy-loaded sprite atlas & zero-allocation renderer for the minimalist white-on-black
 * ink-sketch fighting face buttons (double-hairline translucent circle + crisp white ink icon).
 * Assets are bundled under android/src/main/assets/br_ink_buttons/.
 */
public final class BrInkButtonAtlas {
    private static final String ASSET_DIR = "br_ink_buttons/";

    private Bitmap btnA;
    private Bitmap btnB;
    private Bitmap btnX;
    private Bitmap btnY;

    private boolean loaded = false;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final ColorFilter pressedFilter = new LightingColorFilter(0xFFFFFFFF, 0x00444444);

    public BrInkButtonAtlas() {
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public void ensureLoaded(Context ctx) {
        if (loaded || ctx == null) return;
        loaded = true;
        AssetManager am = ctx.getAssets();
        btnA = loadBmp(am, "btn_a.png");
        btnB = loadBmp(am, "btn_b.png");
        btnX = loadBmp(am, "btn_x.png");
        btnY = loadBmp(am, "btn_y.png");
    }

    private static Bitmap loadBmp(AssetManager am, String name) {
        try (InputStream in = am.open(ASSET_DIR + name)) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, opts);
        } catch (Exception ignored) {
            return null;
        }
    }

    public boolean drawFaceButton(Canvas c, float cx, float cy, float r,
                                  String id, String subHint, int hintSide,
                                  boolean pressed, boolean selectedForEdit, float opacity) {
        Bitmap bmp = null;
        if ("A".equals(id)) bmp = btnA;
        else if ("B".equals(id)) bmp = btnB;
        else if ("X".equals(id)) bmp = btnX;
        else if ("Y".equals(id)) bmp = btnY;
        if (bmp == null || bmp.isRecycled()) return false;

        float drawR = r * (pressed ? 0.94f : 1.0f);

        // Subtle outer press halo
        if (pressed) {
            fillPaint.setColor(LiquidGlassTheme.withAlpha(0xFFFFFF, Math.round(0x26 * opacity)));
            c.drawCircle(cx, cy, drawR * 1.14f, fillPaint);
        }

        // Translucent dark circle body (matches contoh.jpg aesthetic)
        fillPaint.setColor(LiquidGlassTheme.withAlpha(pressed ? 0xFFFFFF : 0x090C12,
                Math.round((pressed ? 0x38 : 0x48) * opacity)));
        c.drawCircle(cx, cy, drawR, fillPaint);

        // Subtle inner hairline ring
        strokePaint.setStrokeWidth(Math.max(1.0f, drawR * 0.028f));
        strokePaint.setColor(LiquidGlassTheme.withAlpha(0xFFFFFF, Math.round((pressed ? 0x70 : 0x38) * opacity)));
        c.drawCircle(cx, cy, drawR * 0.87f, strokePaint);

        // Crisp outer hairline ring
        strokePaint.setStrokeWidth(Math.max(1.6f, drawR * (selectedForEdit ? 0.075f : 0.044f)));
        strokePaint.setColor(selectedForEdit ? 0xFFFFD43B
                : LiquidGlassTheme.withAlpha(0xFFFFFF, Math.round((pressed ? 0xFF : 0xBE) * opacity)));
        c.drawCircle(cx, cy, drawR, strokePaint);

        // Crisp white-ink icon centered inside the double ring
        float iconHalf = drawR * 0.72f;
        dst.set(cx - iconHalf, cy - iconHalf, cx + iconHalf, cy + iconHalf);
        bmpPaint.setAlpha(Math.max(18, Math.min(255, Math.round((pressed ? 255f : 238f) * opacity))));
        bmpPaint.setColorFilter(pressed ? pressedFilter : null);
        c.drawBitmap(bmp, null, dst, bmpPaint);
        bmpPaint.setColorFilter(null);

        // Clean outside action label (Guard / Punch / Beast / Kick)
        if (subHint != null && !subHint.isEmpty()) {
            float hs = r * 0.28f;
            textPaint.setTextSize(hs);
            textPaint.setColor(LiquidGlassTheme.withAlpha(0xF1F5F9, Math.round(0xCC * opacity)));
            if (hintSide < 0) {
                textPaint.setTextAlign(Paint.Align.RIGHT);
                c.drawText(subHint, cx - r * 1.16f, cy + hs * 0.35f, textPaint);
            } else if (hintSide == 1) {
                textPaint.setTextAlign(Paint.Align.LEFT);
                c.drawText(subHint, cx + r * 1.16f, cy + hs * 0.35f, textPaint);
            } else if (hintSide == 2) {
                textPaint.setTextAlign(Paint.Align.CENTER);
                c.drawText(subHint, cx, cy + r * 1.34f, textPaint);
            } else {
                textPaint.setTextAlign(Paint.Align.CENTER);
                c.drawText(subHint, cx, cy - r * 1.14f, textPaint);
            }
            textPaint.setTextAlign(Paint.Align.CENTER);
        }
        return true;
    }
}
