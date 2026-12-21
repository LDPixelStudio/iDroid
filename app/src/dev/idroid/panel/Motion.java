// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.PathInterpolator;

final class Motion {
    private static final PathInterpolator EASE = new PathInterpolator(.18f, .8f, .24f, 1f);

    private Motion() {}

    static void enter(View view, int offsetDp) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        view.animate().cancel();
        boolean animate = ValueAnimator.areAnimatorsEnabled();
        view.setAlpha(animate ? 0f : 1f);
        view.setTranslationY(animate ? offsetDp * view.getResources().getDisplayMetrics().density : 0f);
        if (animate) view.animate().alpha(1f).translationY(0f)
                .setDuration(offsetDp > 8 ? 285 : 220).setInterpolator(EASE).start();
    }
}
