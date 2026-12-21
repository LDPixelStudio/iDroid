// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.text.NumberFormat;

/** A single status surface for transfers, preparation and temporary-file cleanup. */
final class TransferPanel extends LinearLayout {
    private final TextView label, percent, detail;
    private final Meter meter;
    private final NumberFormat format = NumberFormat.getPercentInstance();

    TransferPanel(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setPadding(dp(18), dp(16), dp(18), dp(16));
        setBackground(GlassSurface.rounded(0xCB141414, dp(22)));
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        label = line(15, Color.WHITE);
        percent = line(17, Color.WHITE);
        percent.setTypeface(Typeface.DEFAULT_BOLD);
        percent.setFontFeatureSettings("tnum");
        percent.setPaddingRelative(dp(8), 0, 0, 0);
        row.addView(label, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        row.addView(percent);
        addView(row, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        meter = new Meter(context);
        LayoutParams bar = new LayoutParams(LayoutParams.MATCH_PARENT, dp(7));
        bar.topMargin = dp(13);
        addView(meter, bar);
        detail = line(13, 0xCFFFFFFF);
        detail.setPadding(0, dp(10), 0, 0);
        addView(detail);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView line(int size, int color) {
        TextView text = new TextView(getContext());
        text.setTextSize(size);
        text.setTextColor(color);
        return text;
    }

    // Negative progress means no reliable total. Never extrapolate a completion time.
    void update(String title, int permille, String message, int color) {
        label.setText(title);
        percent.setVisibility(permille < 0 ? GONE : VISIBLE);
        if (permille >= 0) percent.setText(format.format(Math.min(100, permille / 10) / 100.0));
        detail.setVisibility(message.isEmpty() ? GONE : VISIBLE);
        detail.setText(message);
        detail.setTextColor(color);
        meter.update(Math.min(1000, permille));
    }

    private static final class Meter extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator sweep = ValueAnimator.ofFloat(0, 1);
        private ValueAnimator advance;
        private int target = -2;
        private float fraction;
        private boolean visible;

        Meter(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            sweep.setDuration(1900);
            sweep.setRepeatCount(ValueAnimator.INFINITE);
            sweep.setInterpolator(new LinearInterpolator());
            sweep.addUpdateListener(a -> invalidate());
        }

        void update(int value) {
            if (value == target) return;
            boolean interpolate = target >= 0 && value > target && visible;
            target = value;
            if (advance != null) advance.cancel();
            syncSweep();
            if (interpolate && ValueAnimator.areAnimatorsEnabled()) {
                advance = ValueAnimator.ofFloat(fraction, value / 1000f);
                advance.setDuration(390);
                advance.addUpdateListener(a -> {
                    fraction = (float) a.getAnimatedValue();
                    invalidate();
                });
                advance.start();
            } else {
                fraction = Math.max(0, value) / 1000f;
                invalidate();
            }
        }

        private void syncSweep() {
            if (visible && target == -1 && ValueAnimator.areAnimatorsEnabled()) {
                if (!sweep.isStarted()) sweep.start();
            } else sweep.cancel();
        }

        @Override public void onVisibilityAggregated(boolean shown) {
            super.onVisibilityAggregated(shown);
            visible = shown;
            syncSweep();
            if (!shown && advance != null) advance.end();
        }

        @Override protected void onDetachedFromWindow() {
            visible = false;
            sweep.cancel();
            if (advance != null) advance.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            paint.setColor(0x38FFFFFF);
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            float x = 0, length = w * fraction;
            if (target == -1) {
                double phase = sweep.isRunning() ? sweep.getAnimatedFraction() * Math.PI * 2 : Math.PI / 2;
                length = w * (.24f + .18f * (float) Math.abs(Math.sin(phase)));
                x = (w - length) * (.5f - .5f * (float) Math.cos(phase));
            }
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) x = w - x - length;
            paint.setColor(0xFFF9F9F9);
            canvas.drawRoundRect(x, 0, x + length, h, r, r, paint);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(ProgressBar.class.getName());
            if (target >= 0) info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                    AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, 1000, target));
        }
    }
}
