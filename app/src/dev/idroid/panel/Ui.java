// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The one card-and-row kit the settings and the first-run guide are built from, so that a
 * new setting or a new step looks like every other. Colours come from res/values/colors.xml
 * and the sizes below; nothing here draws a colour of its own.
 *
 * The pieces the two screens share: a card of rows ({@link #card}), a row ({@link #row}),
 * a line of a check ({@link #check}), a block of code ({@link #code}), a button
 * ({@link #button}), and a bar of progress ({@link #progress}). The first-run guide's own
 * layout helpers ({@link #text}, {@link #paragraph}, {@link #label}) ride along, because the
 * guide is nothing but these.
 */
final class Ui {
    final Activity a;
    final int bg, card, line, textPrimary, textSecondary, accent, ok, info, warn, error;
    /** The card's corner, and how tall a row stands. */
    private final int radius, rowHeight;
    private final boolean settings;

    Ui(Activity a) {
        this.a = a;
        settings = a instanceof SettingsActivity;
        bg = a.getColor(R.color.bg);
        card = a.getColor(R.color.card);
        line = a.getColor(R.color.line);
        textPrimary = a.getColor(R.color.text_primary);
        textSecondary = a.getColor(R.color.text_secondary);
        accent = a.getColor(R.color.accent);
        ok = a instanceof SetupActivity ? Color.WHITE : a.getColor(R.color.ok);
        info = a.getColor(R.color.info);
        warn = a.getColor(R.color.warn);
        error = a.getColor(R.color.error);
        radius = dp(22);
        rowHeight = dp(settings ? 53 : 58);
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()));
    }

    /** Draw under the system bars. Only interactive content needs safe insets. */
    @SuppressWarnings("deprecation")
    void edgeToEdge(SettingsCanvas root, ScrollView scroll) {
        android.view.Window window = a.getWindow();
        int sdk = android.os.Build.VERSION.SDK_INT;
        if (sdk >= 30) window.setDecorFitsSystemWindows(false);
        else window.getDecorView().setSystemUiVisibility(window.getDecorView().getSystemUiVisibility()
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (sdk >= 29) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
        if (sdk >= 28) {
            android.view.WindowManager.LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode = sdk >= 30
                    ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(params);
        }
        scroll.setClipToPadding(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left, top, right, bottom, navigation;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                navigation = bars.bottom;
                bottom = Math.max(bars.bottom, insets.getInsets(android.view.WindowInsets.Type.ime()).bottom);
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
                navigation = Math.min(bottom, insets.getStableInsetBottom());
            }
            view.setPadding(left, top, right, 0);
            scroll.setPadding(0, 0, 0, bottom);
            root.setNavigationHeight(bottom > navigation ? 0 : navigation);
            // Some three-button devices still draw a tinted window decoration.
            // Leave navigation icons and gestures to SystemUI.
            View decoration = window.findViewById(android.R.id.navigationBarBackground);
            if (decoration != null) decoration.setAlpha(0f);
            return insets;
        });
    }

    private static int shade(int color, float blackRatio) {
        int a = Color.alpha(color);
        int r = (int) (Color.red(color) * (1f - blackRatio));
        int g = (int) (Color.green(color) * (1f - blackRatio));
        int b = (int) (Color.blue(color) * (1f - blackRatio));
        return Color.argb(a, r, g, b);
    }

    private static int tint(int color, float whiteRatio) {
        int a = Color.alpha(color);
        int r = (int) (Color.red(color) + (255 - Color.red(color)) * whiteRatio);
        int g = (int) (Color.green(color) + (255 - Color.green(color)) * whiteRatio);
        int b = (int) (Color.blue(color) + (255 - Color.blue(color)) * whiteRatio);
        return Color.argb(a, r, g, b);
    }

    /**
     * Keeps a page's single column to a comfortable width on a large screen: a list stretched
     * over a tablet reads worse than one with margins. Below that width nothing changes.
     */
    void column(LinearLayout body) {
        if (a.getResources().getConfiguration().screenWidthDp <= 600) return;
        int width = dp(600);
        ViewGroup.LayoutParams existing = body.getLayoutParams();
        if (existing instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) existing;
            p.width = width;
            p.gravity = Gravity.CENTER_HORIZONTAL;
            body.setLayoutParams(p);
        } else if (existing instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) existing;
            p.width = width;
            p.gravity = Gravity.CENTER_HORIZONTAL;
            body.setLayoutParams(p);
        } else {
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                    width, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.gravity = Gravity.CENTER_HORIZONTAL;
            body.setLayoutParams(p);
        }
    }

    /** The guide's words, for the device the app is now (Device.words). */
    CharSequence words(CharSequence s) {
        return Device.current(a).words(s);
    }

    // ---- text ----

    /** A plain label in the given size and colour. */
    TextView label(LinearLayout parent, CharSequence s, float sp, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        parent.addView(t);
        return t;
    }

    /** A line of the guide's prose, spaced from what is above it by {@code top}. */
    TextView text(LinearLayout parent, CharSequence s, float sp, int color, int top) {
        TextView t = new TextView(a);
        t.setText(words(s));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.2f);
        parent.addView(t, wrap(top));
        return t;
    }

    /** A grey paragraph under a card (the about and license pages). */
    void paragraph(LinearLayout parent, CharSequence s) {
        TextView t = label(parent, s, 14, textSecondary);
        t.setPadding(dp(4), dp(16), dp(4), 0);
    }

    // ---- cards and rows ----

    LinearLayout section(LinearLayout body, String heading) {
        if (heading != null) {
            TextView h = label(body, heading, 14, textSecondary);
            h.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            h.setPadding(0, dp(20), 0, dp(5));
            h.setTag("setting:" + heading);
            if (android.os.Build.VERSION.SDK_INT >= 28) h.setAccessibilityHeading(true);
        }
        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        body.addView(rows, wrap(heading == null ? dp(10) : 0));
        return rows;
    }

    /** A card of rows, with a heading above it if one is given. Added to {@code body}. */
    LinearLayout card(LinearLayout body, String heading) {
        return card(body, heading, 0);
    }

    /**
     * The same card, its outline in {@code stroke} where that is not 0: the one the start
     * notice is framed with, so that the page reads as one warning rather than two cards.
     */
    LinearLayout card(LinearLayout body, String heading, int stroke) {
        if (heading != null) {
            TextView h = label(body, heading, 13, textSecondary);
            h.setPadding(dp(18), dp(14), dp(18), dp(2));
            h.setTag("setting:" + heading);
        }
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bgDrawable = new GlassSurface();
        bgDrawable.setColor(card);
        bgDrawable.setCornerRadius(radius);
        if (stroke != 0) bgDrawable.setStroke(dp(2), stroke);
        g.setBackground(bgDrawable);
        g.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(heading != null ? 6 : 12);
        body.addView(g, lp);
        return g;
    }

    /**
     * A row of a card: its label, a line under it if given (returned, to change), a chevron
     * and a tap. The separator above a row after the first is the card's own hairline.
     */
    TextView row(LinearLayout group, String label, String detail, View.OnClickListener click) {
        return row(group, label, detail, 0, click);
    }

    /** An optional help message, opened independently of the row's action. */
    TextView row(LinearLayout group, String label, String detail, int help, View.OnClickListener click) {
        separator(group);
        LinearLayout r = createRow(label, detail, chevron(), dp(12), dp(12), click);
        TextView d = detail != null ? (TextView) ((LinearLayout) r.getChildAt(0)).getChildAt(1) : null;
        if (help == 0) {
            group.addView(r);
        } else {
            // 说明按钮和主操作并排，查看说明时不会触发设置变更或日志收集。
            LinearLayout actions = new LinearLayout(a);
            actions.addView(r, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            ImageButton info = new ImageButton(a);
            GlassSurface.apply(info, GlassSurface.Style.INFO);
            info.setImageResource(R.drawable.ic_ui_info);
            info.setScaleType(ImageButton.ScaleType.CENTER_INSIDE);
            info.setColorFilter(settings ? textSecondary : accent);
            info.setContentDescription(a.getString(R.string.settings_help_button, label));
            info.setTooltipText(info.getContentDescription());
            info.setOnClickListener(v -> Dialogs.builder(a)
                    .setTitle(label).setMessage(help).setPositiveButton(android.R.string.ok, null).show());
            actions.setGravity(Gravity.CENTER_VERTICAL);
            actions.addView(info, new LinearLayout.LayoutParams(dp(44), dp(44)));
            group.addView(actions);
        }
        return d;
    }

    /**
     * A row that carries a view on its right instead of a chevron (a switch, a value): the
     * label on the left, the view on the right, the whole row tappable if asked.
     */
    void controlRow(LinearLayout group, String label, String detail, View control,
                    View.OnClickListener click) {
        separator(group);
        group.addView(createRow(label, detail, control, dp(8), dp(16), click));
    }

    /** Category and search results use the same inset and glyph treatment. */
    TextView leadingRow(LinearLayout group, int iconRes, int color,
                        String title, String detail, String value, View.OnClickListener click) {
        if (group.getChildCount() > 0) separator(group, dp(50));

        LinearLayout trailing = new LinearLayout(a);
        trailing.setGravity(Gravity.CENTER_VERTICAL);
        if (value != null && !value.isEmpty()) {
            TextView valueView = label(trailing, value, 15, textSecondary);
            valueView.setMaxWidth(dp(168));
            valueView.setSingleLine(true);
            valueView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        if (click != null) trailing.addView(chevron());

        LinearLayout row = createRow(title, detail, trailing, dp(10), 0, click);
        ImageView leading = new ImageView(a);
        leading.setImageResource(iconRes);
        boolean light = Color.luminance(this.bg) > .5;
        int tone = light ? shade(color, .26f) : tint(color, .38f);
        if (iconRes == R.drawable.ic_ui_home_vm) {
            tone = error;
            ((TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(0)).setTextColor(error);
        }
        leading.setColorFilter(tone);
        leading.setScaleType(ImageView.ScaleType.FIT_CENTER);
        leading.setPadding(dp(5), dp(5), dp(5), dp(5));
        GlassSurface tile = GlassSurface.of(a, GlassSurface.Style.ICON);
        tile.setColor((color & 0xFFFFFF) | (light ? 0x1A000000 : 0x32000000));
        leading.setBackground(tile);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(31), dp(31));
        iconParams.setMarginEnd(dp(13));
        row.addView(leading, 0, iconParams);
        group.addView(row);
        return detail != null
                ? (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(1)
                : null;
    }

    private LinearLayout createRow(String label, String detail, View trailing,
                                   int padV, int padRight, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(a);
        if (label != null) r.setTag("setting:" + label);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(settings ? dp(6) : dp(16), padV, settings ? dp(5) : padRight, padV);
        r.setMinimumHeight(rowHeight);
        if (click != null) {
            if (settings) GlassSurface.apply(r, GlassSurface.Style.ROW);
            else r.setBackground(ripple());
            r.setOnClickListener(click);
            r.setOnTouchListener((v, event) -> {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        v.animate().cancel();
                        v.animate().scaleX(0.985f).scaleY(0.985f).setDuration(70)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f)).start();
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.animate().cancel();
                        v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                                .start();
                        break;
                    default:
                        break;
                }
                return false;
            });
        }
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = label(texts, label, 17, textPrimary);
        if (settings) name.setLetterSpacing(-.014f);
        if (detail != null) {
            TextView sub = label(texts, detail, 13, textSecondary);
            if (settings) sub.setPadding(0, dp(2), 0, 0);
        }
        if (settings) texts.setPaddingRelative(0, 0, dp(8), 0);
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(trailing);
        return r;
    }

    /**
     * A row that is on or off: the label and its explanation on the left, a switch on the
     * right, and a tap anywhere on the row flipping it. What the settings use for a choice
     * with two states, instead of a row whose detail words change.
     */
    Switch switchRow(LinearLayout group, String label, String detail, boolean on,
                     CompoundButton.OnCheckedChangeListener changed) {
        Switch toggle = new GlassControls.Toggle(a);
        toggle.setContentDescription(label);
        toggle.setChecked(on);
        toggle.setOnCheckedChangeListener(changed);
        controlRow(group, label, detail, toggle, v -> { if (toggle.isEnabled()) toggle.toggle(); });
        return toggle;
    }

    /** A grey note at the foot of a card: what applies at the next boot, a default, a caveat. */
    void footer(LinearLayout card, CharSequence note) {
        TextView t = label(card, note, 13, textSecondary);
        t.setPadding(settings ? 0 : dp(16), dp(2), settings ? 0 : dp(16), dp(14));
    }

    /** A line of a check: a mark in the colour of the verdict, what was checked, the finding. */
    void check(LinearLayout body, CharSequence label, String finding, int color) {
        LinearLayout row = new LinearLayout(a);
        row.setTag("setting:" + label);
        ImageView mark = new ImageView(a);
        int icon = color == ok ? R.drawable.ic_ui_check_circle
                : color == error ? R.drawable.ic_ui_error
                : color == info ? R.drawable.ic_ui_info
                : R.drawable.ic_ui_warning;
        mark.setImageResource(icon);
        mark.setColorFilter(color);
        mark.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams markParams =
                new LinearLayout.LayoutParams(dp(26), dp(26));
        markParams.rightMargin = dp(10);
        row.addView(mark, markParams);
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView l = new TextView(a);
        l.setText(words(label));
        l.setTextColor(textPrimary);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        words.addView(l);
        TextView f = new TextView(a);
        f.setText(words(finding));
        if (a instanceof SetupActivity) {
            l.setTextColor(Color.WHITE);
            l.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
            f.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
            f.setTextColor(color == ok ? 0xDEFFFFFF : color);
        } else {
            f.setTextColor(color == ok ? textSecondary : color);
        }
        f.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        words.addView(f);
        row.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        body.addView(row, wrap(dp(16)));
    }

    /**
     * A row of a card that says something rather than going somewhere: its label and a line
     * under it, with no chevron and nothing to tap (the start notice's "what to expect").
     */
    void noteRow(LinearLayout group, CharSequence title, CharSequence detail) {
        separator(group);
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView l = label(r, title, 16, textPrimary);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        l.setText(words(title));
        if (detail != null) {
            TextView d = label(r, detail, 14, warn);
            d.setText(words(detail));
        }
        group.addView(r);
    }

    /** A block of code: monospaced, selectable, on the card's own colour. */
    TextView code(LinearLayout parent, String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(textPrimary);
        t.setLineSpacing(0, 1.2f);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        GlassSurface.apply(t, GlassSurface.Style.FIELD);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        parent.addView(t, wrap(dp(12)));
        return t;
    }

    /** A bar of progress, from 0 to 1000 (a permille), added to {@code parent}. */
    ProgressBar progress(LinearLayout parent, int top) {
        ProgressBar p = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(accent));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(line));
        parent.addView(p, wrap(top));
        return p;
    }

    // ---- buttons (the guide's own) ----

    /** A secondary button: the card's colour, the accent's words. */
    Button button(LinearLayout parent, String label, View.OnClickListener click) {
        Button b = new Button(a);
        b.setText(words(label));
        b.setAllCaps(false);
        b.setOnClickListener(click);
        GlassSurface.apply(b, GlassSurface.Style.ACTION);
        b.setTextColor(accent);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.rightMargin = dp(8);
        parent.addView(b, lp);
        return b;
    }

    /** The guide's forward button: filled with the accent. */
    void primary(Button b) {
        b.setAllCaps(false);
        GlassSurface.apply(b, GlassSurface.Style.PRIMARY);
        b.setTextColor(textPrimary);
        b.setMinWidth(dp(120));
    }

    /** The guide's back button: flat, in the secondary grey. */
    void flat(Button b) {
        b.setAllCaps(false);
        GlassSurface.apply(b, GlassSurface.Style.ACTION);
        b.setTextColor(textSecondary);
    }

    // ---- the pieces both screens reach for ----

    /** A full-width layout parameter with a top margin. */
    LinearLayout.LayoutParams wrap(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        return lp;
    }

    /** The hairline above a row, inset from the card's edge, when the card already has one. */
    private void separator(LinearLayout group) {
        separator(group, settings ? 0 : dp(16));
    }

    private void separator(LinearLayout group, int leftMarginPx) {
        if (group.getChildCount() == 0) return;
        View v = new View(a);
        v.setTag("home_separator");
        v.setBackgroundColor(settings ? (textPrimary & 0xFFFFFF) | 0x29000000 : line);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
        if (settings) lp.setMarginStart(leftMarginPx);
        else lp.leftMargin = leftMarginPx;
        group.addView(v, lp);
    }

    private ImageView chevron() {
        ImageView chevron = new ImageView(a);
        chevron.setImageResource(R.drawable.ic_ui_chevron);
        chevron.setColorFilter(textSecondary);
        if (settings) chevron.setAlpha(.65f);
        chevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        chevron.setPadding(dp(8), 0, 0, dp(2));
        // The row's own words say where it goes; the glyph itself is punctuation to a reader.
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return chevron;
    }

    private Drawable ripple() {
        int rippleColor = (textPrimary & 0x00FFFFFF) | 0x22000000;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null,
                new ColorDrawable(textPrimary));
    }

    // ---- the glass sheet (the install history, the guest quick actions) ----

    /**
     * The rounded sheet a dialog floats on: the palette's glass, a hairline round it. The
     * install history and the guest quick actions both use this one, so the two read alike.
     */
    GradientDrawable sheet(int radius) {
        return glass(radius, a.getColor(R.color.glass_top), a.getColor(R.color.glass_bottom),
                a.getColor(R.color.glass_line));
    }

    /**
     * A rounded sheet of the two colours (top then bottom): a tile, a card, a dialog's back.
     */
    static GradientDrawable glass(int radius, int top, int bottom) {
        return glass(radius, top, bottom, 0x77ffffff);
    }

    private static GradientDrawable glass(int radius, int top, int bottom, int stroke) {
        GradientDrawable bgDrawable = new GlassSurface(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {top, bottom});
        bgDrawable.setCornerRadius(radius);
        bgDrawable.setStroke(1, stroke);
        return bgDrawable;
    }

    /** Use the same centered, scrollable glass dialog as confirmations. */
    android.app.Dialog choose(CharSequence title, String[] labels, int checked, ChoiceChoice picked) {
        int choiceColor = GlassSurface.ink(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        Dialogs.Modal dialog = Dialogs.builder(a).setTitle(title).setView(list)
                .setNegativeButton(android.R.string.cancel, null).create();
        for (int i = 0; i < labels.length; i++) {
            final int which = i;
            boolean selected = i == checked;
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.setPadding(dp(16), dp(11), dp(14), dp(11));
            GlassSurface.apply(row, selected ? GlassSurface.Style.SELECTED : GlassSurface.Style.ROW);
            row.setContentDescription(labels[i]);
            row.setSelected(selected);
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName("android.widget.RadioButton");
                    info.setCheckable(true);
                    info.setChecked(selected);
                }

                @Override
                public void onInitializeAccessibilityEvent(View host, AccessibilityEvent event) {
                    super.onInitializeAccessibilityEvent(host, event);
                    event.setClassName("android.widget.RadioButton");
                    event.setChecked(selected);
                }
            });
            TextView label = new TextView(a);
            label.setText(labels[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            label.setTextColor(choiceColor);
            if (selected) {
                label.setTypeface(Typeface.DEFAULT_BOLD);
                label.setPaddingRelative(0, 0, dp(10), 0);
            }
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (selected) {
                ImageView mark = new ImageView(a);
                mark.setImageResource(R.drawable.ic_ui_check_circle);
                mark.setColorFilter(choiceColor);
                mark.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                row.addView(mark, new LinearLayout.LayoutParams(dp(22), dp(22)));
            }
            row.setOnClickListener(v -> {
                if (dialog.isShowing()) dialog.dismiss();
                picked.onChoice(which);
            });
            list.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        dialog.show();
        if (checked >= 0 && checked < list.getChildCount()) {
            View current = list.getChildAt(checked);
            current.post(() -> current.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, current.getWidth(), current.getHeight()), true));
        }
        return dialog;
    }

    interface ChoiceChoice {
        void onChoice(int which);
    }
}
