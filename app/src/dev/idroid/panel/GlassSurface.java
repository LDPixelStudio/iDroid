// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;

/** Glass finish over the control's own semantic color and outline. */
final class GlassSurface extends GradientDrawable {
    interface Source {
        void drawSilk(Canvas canvas);
        boolean isRunning();
        default int frameDelay() { return 0; }
        boolean isShown();
        void getLocationOnScreen(int[] xy);
    }

    interface Host {
        Source glassSource();
        default boolean forceDarkGlass() { return false; }
    }

    // Corner radius in dp, tint in dark and light mode, reflection strength, lens opacity.
    enum Style {
        PANEL(28, 0xAC171717, 0xB8FAFAFA, .78f, 1f),
        SEARCH(24, 0x59191919, 0x65FFFFFF, .68f, .84f),
        ACTION(24, 0x24FFFFFF, 0x16000000, .68f, .48f),
        PRIMARY(24, 0x48FFFFFF, 0x26000000, .95f, .56f),
        DANGER(24, 0x36FF453A, 0x20FF453A, .76f, .42f),
        SELECTED(17, 0x24FFFFFF, 0x1B000000, .65f, .48f),
        FIELD(14, 0x55191919, 0x55FFFFFF, .55f, .65f),
        SEGMENT(15, 0x22FFFFFF, 0x16000000, .36f, .35f),
        ROW(16, 0, 0, .025f, .075f),
        INFO(22, 0x0FFFFFFF, 0x0C000000, .38f, .25f),
        ICON(10, 0x00000000, 0x00000000, .46f, .28f);

        final int dp, dark, light;
        final float shine, transmission;

        Style(int dp, int dark, int light, float shine, float transmission) {
            this.dp = dp;
            this.dark = dark;
            this.light = light;
            this.shine = shine;
            this.transmission = transmission;
        }
    }

    private static Host host(Context context) {
        Context owner = context;
        while (!(owner instanceof Host) && owner instanceof ContextWrapper)
            owner = ((ContextWrapper) owner).getBaseContext();
        return owner instanceof Host ? (Host) owner : null;
    }

    static int ink(Context context) {
        Host host = host(context);
        return host != null && host.forceDarkGlass() ? Color.WHITE : context.getColor(R.color.text_primary);
    }

    static GlassSurface of(Context context, Style style) {
        Host host = host(context);
        boolean light = (host == null || !host.forceDarkGlass()) && Color.luminance(context.getColor(R.color.bg)) > .5;
        GlassSurface glass = rounded(light ? style.light : style.dark,
                style.dp * context.getResources().getDisplayMetrics().density);
        glass.shine = style.shine;
        Source source = host == null ? null : host.glassSource();
        if (source != null && Build.VERSION.SDK_INT >= 33) {
            glass.lens = new SilkLens(source, style.transmission, light);
        } else if (style == Style.PANEL) {
            glass.setColor(light ? 0xF5FAFAFA : 0xF51A1A1A);
        }
        return glass;
    }

    static void apply(View view, Style style) {
        view.setBackgroundTintList(null);
        view.setBackground(of(view.getContext(), style));
    }

    private float shine = 1f;
    private final Paint face = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clip = new Path();
    private boolean pressed;
    private SilkLens lens;

    GlassSurface() {}

    GlassSurface(Orientation orientation, int[] colors) {
        super(orientation, colors);
    }

    static GlassSurface rounded(int color, float radius) {
        GlassSurface glass = new GlassSurface();
        glass.setColor(color);
        glass.setCornerRadius(radius);
        return glass;
    }

    @Override public boolean isStateful() { return true; }

    @Override protected boolean onStateChange(int[] states) {
        boolean down = false;
        for (int state : states) {
            if (state == android.R.attr.state_pressed || state == android.R.attr.state_focused) down = true;
        }
        boolean changed = down != pressed;
        pressed = down;
        return super.onStateChange(states) || changed;
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        if (bounds.isEmpty()) return;
        rect.set(bounds);
        float width = Math.min(3f, Math.max(1f, rect.height() * .014f));
        rect.inset(width / 2, width / 2);
        face.setShader(new LinearGradient(0, rect.top, 0, rect.bottom,
                new int[]{0x42FFFFFF, 0x10FFFFFF, 0x04000000, 0x1BFFFFFF},
                new float[]{0, .28f, .73f, 1}, Shader.TileMode.CLAMP));
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(width);
        edge.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                new int[]{0xEEFFFFFF, 0x64FFFFFF, 0x22FFFFFF, 0x56FFFFFF, 0xD6FFFFFF},
                new float[]{0, .21f, .56f, .79f, 1}, Shader.TileMode.CLAMP));
        clip.reset();
        clip.addRoundRect(rect, radius(), radius(), Path.Direction.CW);
    }

    private float radius() {
        float limit = Math.min(rect.width(), rect.height()) / 2;
        return getShape() == OVAL ? limit : Math.min(getCornerRadius(), limit);
    }

    @Override public void draw(Canvas canvas) {
        if (getBounds().isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33 && lens != null && canvas.isHardwareAccelerated()
                && getCallback() instanceof View) {
            canvas.save();
            canvas.clipPath(clip);
            lens.draw(canvas, (View) getCallback());
            canvas.restore();
        }
        super.draw(canvas);
        float r = radius();
        int intensity = Math.round(getAlpha() * shine);
        face.setAlpha(intensity);
        edge.setAlpha(shine < .05f && !pressed ? 0 : intensity);
        canvas.drawRoundRect(rect, r, r, face);
        canvas.drawRoundRect(rect, r, r, edge);
        if (pressed) {
            edge.setStyle(Paint.Style.FILL);
            edge.setAlpha(getAlpha() / 5);
            canvas.drawRoundRect(rect, r, r, edge);
            edge.setStyle(Paint.Style.STROKE);
        }
    }

    /** Reuse the moving mesh in local coordinates. No screen readback or text capture. */
    @android.annotation.TargetApi(33)
    private static final class SilkLens {
        // Independent horizontal and vertical optical profiles bend a narrow strip
        // of the silk towards the centre of each axis, leaving the middle undistorted.
        private static final String OPTICS =
                "uniform shader silk; uniform float2 extent; uniform float depth; uniform float exposure;" +
                "half4 main(float2 p) {" +
                "  float2 axis = p / extent * 2.0 - 1.0;" +
                "  float2 band = smoothstep(float2(0.0), float2(depth), min(p, extent-p));" +
                "  float2 shift = depth * axis * (1.0-band);" +
                "  float2 uv = p - shift;" +
                "  half4 c = silk.eval(uv);" +
                "  c.r = silk.eval(uv - shift*.055).r;" +
                "  c.b = silk.eval(uv + shift*.055).b;" +
                "  return half4(c.rgb * exposure, 1.0);" +
                "}";
        private final Source silk;
        private final boolean light;
        private final RenderNode node = new RenderNode("Silk lens");
        private final int[] origin = new int[2], position = new int[2];

        SilkLens(Source silk, float transmission, boolean light) {
            this.silk = silk;
            this.light = light;
            node.setAlpha(transmission);
        }

        void draw(Canvas canvas, View view) {
            int w = view.getWidth(), h = view.getHeight();
            if (w == 0 || h == 0 || !silk.isShown()) return;
            silk.getLocationOnScreen(origin);
            view.getLocationOnScreen(position);
            if (node.setPosition(0, 0, w, h)) {
                RuntimeShader optics = new RuntimeShader(OPTICS);
                optics.setFloatUniform("extent", w, h);
                optics.setFloatUniform("exposure", light ? 1f : .82f);
                optics.setFloatUniform("depth", Math.min(w, h) * .19f);
                float blur = Math.max(1f, Math.min(w, h) * .026f);
                node.setRenderEffect(RenderEffect.createChainEffect(
                        RenderEffect.createRuntimeShaderEffect(optics, "silk"),
                        RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)));
            }
            Canvas layer = node.beginRecording();
            layer.translate(origin[0] - position[0], origin[1] - position[1]);
            silk.drawSilk(layer);
            node.endRecording();
            canvas.drawRenderNode(node);
            if (silk.isRunning()) {
                if (silk.frameDelay() > 0) view.postInvalidateDelayed(silk.frameDelay());
                else view.postInvalidateOnAnimation();
            }
        }
    }
}
