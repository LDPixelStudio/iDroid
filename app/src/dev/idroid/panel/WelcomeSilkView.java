// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

final class WelcomeSilkView extends View implements GlassSurface.Source {
    private final SilkMesh mesh;
    private final Paint fade = new Paint();
    private long started = SystemClock.uptimeMillis(), elapsed;
    private boolean running = true;

    WelcomeSilkView(Context context) {
        super(context);
        mesh = new SilkMesh(context, 174);
    }

    void setRunning(boolean active) {
        if (running == active) return;
        if (active) {
            started = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        } else {
            elapsed += SystemClock.uptimeMillis() - started;
        }
        running = active;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        fade.setShader(new LinearGradient(0, h * .5f, 0, h * .68f,
                Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        float w = getWidth(), h = getHeight();
        double t = (elapsed + (running ? SystemClock.uptimeMillis() - started : 0)) * .00125;
        mesh.update(w, h, t);
        drawSilk(canvas);
        if (running && isShown()) postInvalidateOnAnimation();
    }

    @Override public boolean isRunning() { return running; }

    @Override public void drawSilk(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        mesh.draw(canvas);
        canvas.drawRect(0, h * .5f, w, h, fade);
    }
}
