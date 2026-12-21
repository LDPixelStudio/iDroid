// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.SeekBar;
import android.widget.Switch;

/** Android owns dragging, keyboard navigation, accessibility and checked state. */
final class GlassControls {
    private GlassControls() {}

    private static GradientDrawable spacer(int width, int height) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.TRANSPARENT);
        shape.setSize(width, height);
        return shape;
    }

    private static void thumb(Canvas c, Paint paint, float x, float y, float radius, float stretch) {
        float half = radius * stretch;
        paint.setColor(0x28000000);
        c.drawRoundRect(x - half, y - radius * .9f, x + half, y + radius * 1.12f, radius, radius, paint);
        paint.setColor(Color.WHITE);
        c.drawRoundRect(x - half, y - radius, x + half, y + radius, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, radius * .04f));
        paint.setColor(0x24000000);
        c.drawRoundRect(x - half, y - radius, x + half, y + radius, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    static class Toggle extends Switch {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ArgbEvaluator mix = new ArgbEvaluator();
        private final boolean light;
        private final float dp;

        Toggle(Context context) {
            super(context);
            dp = getResources().getDisplayMetrics().density;
            light = Color.luminance(context.getColor(R.color.bg)) > .5;
            setBackground(null);
            setShowText(false);
            setText(null);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(0, 0, 0, 0);
            setSwitchMinWidth(Math.round(54 * dp));
            setMinHeight(Math.round(48 * dp));
            setThumbTintList(null);
            setTrackTintList(null);
            setThumbDrawable(spacer(Math.round(26 * dp), Math.round(30 * dp)));
            setTrackDrawable(spacer(Math.round(54 * dp), Math.round(30 * dp)));
        }

        @Override protected void onDraw(Canvas c) {
            // Switch.draw has already positioned both drawables, including mid-drag and RTL.
            Rect track = getTrackDrawable().getBounds();
            Rect knob = getThumbDrawable().getBounds();
            float left = track.left, right = track.right, y = track.exactCenterY();
            float radius = track.height() / 2f;
            float travel = Math.max(1, track.width() - knob.width());
            float p = Math.max(0, Math.min(1, (knob.left - left) / travel));
            float on = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1 - p : p;
            float x = left + radius + (right - left - 2 * radius) * p;
            int off = light ? 0xFFD8D8DD : 0xFF353537;
            int active = light ? 0xFF262627 : 0xFFECECEE;
            paint.setColor((int) mix.evaluate(on, off, active));
            c.drawRoundRect(left, y - radius, right, y + radius, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, dp * .65f));
            paint.setColor(isFocused() ? active : light ? 0x14000000 : 0x40FFFFFF);
            c.drawRoundRect(left, y - radius, right, y + radius, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            float r = radius - dp * 2.6f;
            float stretch = 1 + .18f * 4 * p * (1 - p);
            thumb(c, paint, x, y, r, stretch);
            if (!light && on > 0) {
                paint.setColor(0xFF191919);
                paint.setAlpha(Math.round(255 * on));
                c.drawRoundRect(x - r * stretch, y - r, x + r * stretch, y + r, r, r, paint);
            }
        }

        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1 : .45f);
        }
    }

    static final class Slider extends SeekBar {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp;
        private final boolean light;

        Slider(Context context) {
            super(context);
            dp = getResources().getDisplayMetrics().density;
            light = Color.luminance(context.getColor(R.color.bg)) > .5;
            setBackground(null);
            int pad = Math.round(16 * dp);
            setPadding(pad, 0, pad, 0);
            setMinimumHeight(Math.round(48 * dp));
            setThumb(spacer(2 * pad, 2 * pad));
            setThumbOffset(pad);
            setSplitTrack(false);
        }

        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            float alpha = enabled ? 1 : .38f;
            if (isLaidOut()) animate().alpha(alpha).setDuration(180).start();
            else setAlpha(alpha);
        }

        @Override public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            if (isLaidOut()) animate().scaleY(pressed ? 1.12f : 1f).setDuration(135).start();
        }

        @Override protected synchronized void onDraw(Canvas c) {
            float left = getPaddingLeft(), right = getWidth() - getPaddingRight();
            float y = getHeight() / 2f, r = dp * 3.5f;
            float x = getThumb().getBounds().exactCenterX() + left - getThumbOffset();
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            paint.setColor(light ? 0xFFD0D0D5 : 0xFF3B3B3D);
            c.drawRoundRect(left - r, y - r, right + r, y + r, r, r, paint);
            paint.setColor(light ? 0xFF242425 : 0xFFF4F4F4);
            c.drawRoundRect((rtl ? x : left) - r, y - r, (rtl ? right : x) + r, y + r, r, r, paint);
            thumb(c, paint, x, y, dp * 11, 1.3f);
            if (isFocused()) {
                paint.setColor(0xFF666666);
                c.drawCircle(x, y, dp * 2, paint);
            }
        }
    }
}
