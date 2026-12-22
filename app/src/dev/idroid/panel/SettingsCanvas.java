// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.widget.LinearLayout;

/** One moving backdrop for the page and the glass in both activity and dialog windows. */
final class SettingsCanvas extends LinearLayout implements GlassSurface.Source {
    private final SilkMesh mesh;
    private final Paint navigationFade = new Paint();
    private int navigationHeight;
    private final Paint veil = new Paint();
    private final int paper;
    private boolean home;
    private float span;
    private SilkFrame frame;

    // Record the two mesh draws once per frame. Each lens reuses the same scene
    // with its own offset, including lenses in other windows.
    @android.annotation.TargetApi(33)
    private static final class SilkFrame {
        final android.graphics.RenderNode node = new android.graphics.RenderNode("Settings silk");

        void record(SettingsCanvas page) {
            node.setPosition(0, 0, page.getWidth(), page.getHeight());
            Canvas target = node.beginRecording();
            page.paintSilk(target);
            node.endRecording();
        }
    }

    SettingsCanvas(Context context, int background) {
        super(context);
        paper = background;
        mesh = new SilkMesh(context, 180);
        if (Color.luminance(paper) > .5) {
            mesh.setColorFilter(new ColorMatrixColorFilter(new float[] {
                    0, 0, -.62f, 0, Color.red(paper),
                    0, -.65f, 0, 0, Color.green(paper),
                    -.58f, 0, 0, 0, Color.blue(paper),
                    0, 0, 0, 1, 0
            }));
        }
        setOrientation(VERTICAL);
        setWillNotDraw(false);
    }

    void setHome(boolean home) {
        this.home = home;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w == 0 || h == 0) return;
        span = Math.min(w, getResources().getDisplayMetrics().density * 610);
        int rgb = paper & 0xFFFFFF;
        veil.setShader(new LinearGradient(0, 0, 0, h, new int[] {
                rgb | 0x77000000, rgb | 0x66000000, rgb | 0xD8000000,
                rgb | 0xE6000000, rgb | 0xDC000000
        }, new float[]{0, .09f, .22f, .72f, 1}, Shader.TileMode.CLAMP));
    }

    void setNavigationHeight(int height) {
        if (height == navigationHeight) return;
        navigationHeight = height;
        if (height > 0) navigationFade.setShader(new LinearGradient(0, 0, 0, height,
                new int[]{paper & 0xFFFFFF, (paper & 0xFFFFFF) | 0xCC000000, paper},
                new float[]{0, .48f, 1}, Shader.TileMode.CLAMP));
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (navigationHeight <= 0) return;
        int saved = canvas.save();
        canvas.translate(0, getHeight() - navigationHeight);
        canvas.drawRect(0, 0, getWidth(), navigationHeight, navigationFade);
        canvas.restoreToCount(saved);
    }

    @Override public int frameDelay() { return 40; }

    @Override public boolean isRunning() {
        return isShown() && getWindowVisibility() == VISIBLE && ValueAnimator.areAnimatorsEnabled();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (span <= 0) return;
        boolean moving = isRunning();
        mesh.update(span, span, moving ? getDrawingTime() * .0008 : 0);
        if (android.os.Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated()) {
            if (frame == null) frame = new SilkFrame();
            frame.record(this);
        }
        drawSilk(canvas);
        if (!home) canvas.drawColor((paper & 0xFFFFFF) | 0x38000000);
        canvas.drawRect(0, 0, getWidth(), getHeight(), veil);
        if (moving) postInvalidateDelayed(frameDelay());
    }

    @Override public void drawSilk(Canvas canvas) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && frame != null && canvas.isHardwareAccelerated()
                && frame.node.hasDisplayList()) {
            canvas.drawRenderNode(frame.node);
        } else paintSilk(canvas);
    }

    private void paintSilk(Canvas canvas) {
        canvas.drawColor(paper);
        if (span <= 0) return;
        int saved = canvas.save();
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) canvas.scale(-1, 1, getWidth() / 2f, 0);
        // Keep the crest under the status bar and search field. The softer lower
        // folds show through the lenses without competing with list labels.
        canvas.translate(getWidth() - span * .68f, -span * .1f);
        canvas.scale(.91f, .66f);
        mesh.draw(canvas);
        canvas.restoreToCount(saved);
        saved = canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() * .63f);
        canvas.scale(-1.32f, getHeight() * .92f / span);
        canvas.translate(-span / 2, -span / 2);
        mesh.draw(canvas);
        canvas.restoreToCount(saved);
    }
}
