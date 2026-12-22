// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** Drawn under PanelView's draw lock, independently of the guest's frame source. */
final class BootSplash {
    private final Drawable logo;
    private final String system;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint caption = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Context app;
    private SilkMesh silk;
    private StaticLayout detail;
    private String previousDetail;
    private float previousSize;

    BootSplash(Context context, String system) {
        this.system = system;
        app = context.getApplicationContext();
        logo = context.getDrawable(R.drawable.ic_launcher_foreground).mutate();
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        caption.setColor(Color.WHITE);
    }

    void release() {
        silk = null;
        detail = null;
    }

    private static float ease(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    void draw(Canvas c, RectF bounds, float seconds, float finish, float opacity,
              String status, String explanation) {
        float w = bounds.width(), h = bounds.height();
        float s = Math.min(w, h);
        if (s < 1) return;
        int saved = opacity < 1 ? c.saveLayerAlpha(bounds, Math.round(255 * opacity)) : c.save();
        c.translate(bounds.left, bounds.top);
        c.clipRect(0, 0, w, h);
        c.drawColor(Color.BLACK);
        if (silk == null) silk = new SilkMesh(app, 94);
        silk.update(w, h, seconds * .85);
        silk.draw(c);
        float intro = ease(seconds / .65f);
        ink.setColor(Color.BLACK);
        ink.setAlpha(Math.round(255 * (1 - intro)));
        c.drawRect(0, 0, w, h, ink);

        float x = w / 2, y = h / 2;
        int side = Math.round(s * .38f);
        int left = Math.round(x - side / 2f);
        int top = Math.round(y - s * .122f - side / 2f);
        logo.setBounds(left, top, left + side, top + side);
        logo.draw(c);

        ink.setColor(Color.WHITE);
        ink.setTextSize(s * .059f);
        ink.setAlpha(Math.round(255 * intro));
        c.drawText(system, x, y + s * .065f, ink);

        // A travelling highlight signals activity. Only the guest-ready fade fills the rail.
        float span = s * .43f, r = Math.max(1, s * .005f);
        float cy = y + s * .155f;
        float reveal = ease((seconds - .18f) / .48f);
        ink.setAlpha(Math.round(68 * reveal));
        c.drawRoundRect(x - span / 2, cy - r, x + span / 2, cy + r, r, r, ink);
        double phase = seconds * Math.PI * .83;
        float half = span * (.115f + .07f * (float) Math.abs(Math.sin(phase)));
        float offset = (span / 2 - half) * (float) Math.cos(phase);
        float end = ease(finish * 2.4f);
        half += (span / 2 - half) * end;
        float center = x - offset * (1 - end);
        ink.setAlpha(Math.round(244 * reveal));
        c.drawRoundRect(center - half, cy - r, center + half, cy + r, r, r, ink);

        if (!status.isEmpty() || !explanation.isEmpty()) {
            float show = ease((seconds - .65f) / .45f);
            ink.setTextSize(.039f * s);
            ink.setAlpha(Math.round(235 * show));
            c.drawText(status, x, y + .26f * s, ink);
            if (!explanation.isEmpty()) {
                int width = (int) (.79f * s);
                if (detail == null || !explanation.equals(previousDetail) || previousSize != s) {
                    previousSize = s;
                    previousDetail = explanation;
                    caption.setTextSize(.032f * s);
                    detail = StaticLayout.Builder.obtain(explanation, 0, explanation.length(), caption, width)
                            .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(3)
                            .setEllipsize(TextUtils.TruncateAt.END).build();
                }
                caption.setAlpha(Math.round(175 * show));
                c.translate(x - width / 2f, y + .28f * s);
                detail.draw(c);
            }
        }
        c.restoreToCount(saved);
    }
}
