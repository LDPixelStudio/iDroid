// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;

/** Ribbon geometry shared by the welcome view and the boot surface. */
final class SilkMesh {
    private static final int COLS = 64, ROWS = 40;
    // Sampled fold heights across the original 1344 x 756 artwork.
    // Shared vertices keep the translucent intersections seamless.
    private static final int[][] FOLDS = {
        {320, 280, 270, 254, 165, 115, 207, 142, 110},
        {290, 224, 204, 307, 332, 237, 241, 252, 180},
        {420, 355, 392, 455, 408, 350, 425, 480, 390},
        {610, 588, 541, 648, 593, 480, 476, 520, 450}
    };
    private final Bitmap silk;
    private final Paint texture = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float[] vertices = new float[(COLS + 1) * (ROWS + 1) * 2];
    private final float[][] weights = new float[FOLDS.length][vertices.length / 2];

    SilkMesh(Context context, int alpha) {
        silk = BitmapFactory.decodeResource(context.getResources(), R.raw.welcome_silk);
        texture.setAlpha(alpha);
        for (int x = 0; x <= COLS; x++) {
            for (int y = 0; y <= ROWS; y++) {
                int i = y * (COLS + 1) + x;
                float sum = 0.18f;
                for (int k = 0; k < FOLDS.length; k++) {
                    int[] fold = FOLDS[k];
                    int j = Math.min(7, x / 8);
                    float v = x / 8f - j;
                    float center = fold[j] + v * (fold[j + 1] - fold[j]);
                    float d = (756f * y / ROWS - center) / 118f;
                    sum += weights[k][i] = (float) Math.exp(-d * d);
                }
                for (float[] row : weights) row[i] /= sum;
            }
        }
    }

    void update(float w, float h, double t) {
        float width = Math.min(w * 1.24f, h * 1.95f);
        float height = Math.min(width * .72f, h * .78f);
        float top = (h - height) * .5f;
        for (int x = 0; x <= COLS; x++) {
            float u = (float) x / COLS;
            for (int y = 0; y <= ROWS; y++) {
                int i = (y * (COLS + 1) + x) * 2;
                vertices[i] = (w - width) * .5f + u * width;
                vertices[i + 1] = top + height * y / ROWS;
            }
            for (int k = 0; k < FOLDS.length; k++) {
                double phase = t * (.235 + k * .031) + k * 1.62 - u * (4.8 + k * .6);
                float dx = width * .018f * (float) Math.cos(phase * .81);
                float dy = height * .044f * (float) Math.sin(phase);
                for (int y = 0; y <= ROWS; y++) {
                    int i = y * (COLS + 1) + x;
                    vertices[2 * i] += weights[k][i] * dx;
                    vertices[2 * i + 1] += weights[k][i] * dy;
                }
            }
        }
    }

    void setColorFilter(android.graphics.ColorFilter filter) {
        texture.setColorFilter(filter);
    }

    void draw(Canvas canvas) {
        canvas.drawBitmapMesh(silk, COLS, ROWS, vertices, 0, null, 0, texture);
    }
}
