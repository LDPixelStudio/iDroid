// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.LinearInterpolator;
import android.view.View;

/**
 * Inline logo view for the Welcome screen: shows the static app icon when idle,
 * and plays BootAnimation (Android catching and eating the Apple) in-place when
 * transitioning to the next step.
 */
final class BootTransitionView extends View {
    private final BootAnimation anim = new BootAnimation();
    private final Drawable staticLogo;
    private ValueAnimator intro;

    BootTransitionView(Context context) {
        super(context);
        staticLogo = context.getDrawable(R.drawable.ic_launcher_foreground);
    }

    void play(Runnable onDone) {
        cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            onDone.run();
            return;
        }
        intro = ValueAnimator.ofFloat(0, BootAnimation.INTRO);
        intro.setDuration(1800);
        intro.setInterpolator(new LinearInterpolator());
        intro.addUpdateListener(frame -> invalidate());
        intro.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (intro != animation) return;
                intro = null;
                onDone.run();
            }
        });
        intro.start();
    }

    void cancel() {
        ValueAnimator current = intro;
        intro = null;
        if (current != null) current.cancel();
    }

    @Override protected void onDetachedFromWindow() {
        cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (intro == null) {
            if (staticLogo != null) {
                staticLogo.setBounds(0, 0, w, h);
                staticLogo.draw(canvas);
            }
            return;
        }

        float t = (float) intro.getAnimatedValue();
        float unit = Math.min(w, h) * 0.58f / BootAnimation.WIDTH;
        float cx = w * 0.5f;
        float cy = h * 0.55f - (BootAnimation.TOP + BootAnimation.BOTTOM) * 0.5f * unit;
        anim.draw(canvas, cx, cy, unit, t);
    }
}
