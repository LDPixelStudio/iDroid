// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;

/** Four independent silk strips. Only the vertices change between frames. */
final class SilkMesh {
    private static final int COLS = 64;
    private static final int[] COLORS = {0x73C8E4, 0x8885DF, 0xFFD4AA, 0x649EC9};
    private final Bitmap[] strips = new Bitmap[COLORS.length];
    private final float[][] vertices = new float[COLORS.length][4 * (COLS + 1)];
    private final Paint texture = new Paint(Paint.FILTER_BITMAP_FLAG);

    SilkMesh(int alpha) {
        texture.setAlpha(alpha);
        Paint fade = new Paint();
        fade.setShader(new LinearGradient(0, 0, 256, 0,
                new int[] {0, 0xFFFFFFFF, 0xFFFFFFFF, 0},
                new float[] {0, .23f, .77f, 1}, Shader.TileMode.CLAMP));
        fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        Paint paint = new Paint();
        for (int k = 0; k < strips.length; k++) {
            int c = COLORS[k];
            Bitmap strip = Bitmap.createBitmap(256, 128, Bitmap.Config.ARGB_8888);
            paint.setShader(new LinearGradient(0, 0, 0, 128, new int[] {
                    0xE0000000 | c, 0x81000000 | c, 0x39000000 | c,
                    0x11000000 | c, 0x52000000 | c, 0xB0000000 | c
            }, new float[] {0, .018f, .15f, .57f, .96f, 1}, Shader.TileMode.CLAMP));
            Canvas canvas = new Canvas(strip);
            canvas.drawPaint(paint);
            canvas.drawPaint(fade);
            strips[k] = strip;
        }
    }

    void update(float w, float h, double t) {
        float width = Math.min(w * 1.24f, h * 1.95f);
        float height = Math.min(width * .72f, h * .78f);
        for (int k = 0; k < strips.length; k++) {
            float[] points = vertices[k];
            double time = t * (.235 + k * .031);
            for (int x = 0; x <= COLS; x++) {
                float u = (float) x / COLS;
                double phase = u * (6.4 + k * .72) + k * 1.74;
                float center = h * .5f + height * ((k - 1.5f) * .092f
                        + .144f * (float) Math.sin(phase + .36 * Math.sin(time + u * 3))
                        + .055f * (float) Math.cos(time - 5 * u + k));
                float radius = height * (.135f + .084f * (float) Math.cos(phase + time * .64));
                int i = x * 2;
                int j = i + 2 * (COLS + 1);
                points[i] = points[j] = w * .5f + (u - .5f) * width;
                points[i + 1] = center - radius;
                points[j + 1] = center + radius;
            }
        }
    }

    void setColorFilter(ColorFilter filter) {
        texture.setColorFilter(filter);
    }

    void draw(Canvas canvas) {
        for (int k = 0; k < strips.length; k++) {
            canvas.drawBitmapMesh(strips[k], COLS, 1, vertices[k], 0, null, 0, texture);
        }
    }
}
