// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * The first-run guide: what a user who has only this app needs before iOS starts. This
 * device (can it run iOS at all), its GPU, Android's limits on an app's processes, the
 * firmware (downloaded from Apple's servers, DownloadService) and what the first start is
 * like. MainActivity opens it while Setup.needed says so.
 */
public final class SetupActivity extends Activity implements GlassSurface.Host {
    @Override public boolean forceDarkGlass() { return true; }
    @Override public GlassSurface.Source glassSource() { return silkBg; }
    private enum Step { WELCOME, DEVICE, GPU, BACKGROUND, FIRMWARE, FIRST_BOOT }

    /** An extra: the guide starts at the firmware step (a device whose system Settings deleted). */
    static final String FIRMWARE_STEP = "dev.idroid.panel.setup.FIRMWARE";
    /** Opens at the GPU step after a host startup failure (Kernel.gpuRequired). */
    static final String GPU_STEP = "dev.idroid.panel.setup.GPU";

    private Ui ui;
    private int WHITE, GREY, GREEN, BLUE, AMBER, RED;  // the palette (Ui), under the names the code reads

    private Step step = Step.WELCOME;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView stepLabel, title;
    private LinearLayout body;
    private ScrollView scroll;
    private Button back, next;

    // A new guide after a failed boot must not reuse an earlier guide's verdict.
    private Gpu.Probe gpu;
    private Device gpuFor;
    private boolean probing;

    // The firmware step's moving parts, updated in place while a download runs.
    private TransferPanel progress;
    private Step displayedStep;
    private String firmwareShape;
    private boolean shownCleaning, shownStaging;
    private boolean wasDownloadRunning;
    /** A device chosen on the welcome step is being made the app's (Kernel.switchTo takes a moment). */
    private boolean switching;
    /** 向导页同样使用粘性全屏；null 仅在 attach 前。 */
    private ImmersiveMode immersive;
    private int appliedThemeMode = ThemePrefs.SYSTEM;
    private LinearLayout root;
    private WelcomeSilkView silkBg;
    private BootTransitionView bootTransition;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        appliedThemeMode = ThemePrefs.mode(base);
        super.attachBaseContext(AppLanguage.wrap(ThemePrefs.wrap(base)));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new Ui(this);
        silkBg = new WelcomeSilkView(this);
        WHITE = Color.WHITE;
        GREY = 0xB3FFFFFF;
        GREEN = ui.ok;
        BLUE = ui.info;
        AMBER = ui.warn;
        RED = ui.error;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ui.bg);
        int pad = dp(24);
        root.setPadding(pad, dp(32), pad, dp(16));

        stepLabel = text(root, "", 13, GREY);
        title = text(root, "", 28, WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(4), 0, dp(16));

        scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        ui.column(body);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(12), 0, 0);
        back = new Button(this);
        back.setText(R.string.back);
        back.setOnClickListener(v -> {
            java.util.List<Step> steps = steps();
            int at = steps.indexOf(step);
            if (at > 0) go(steps.get(at - 1));
        });
        flat(back);
        bar.addView(back);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        next = new Button(this);
        primary(next);
        bar.addView(next);
        root.addView(bar);
        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.addView(silkBg, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        container.addView(root, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(container);
        // 下载 / 初始化向导也隐藏状态栏与导航栏；root 自身的内边距会叠加刘海安全区。
        immersive = ImmersiveMode.attach(this, root);

        opened = Device.current(this);
        if (saved != null) {
            step = Step.valueOf(saved.getString("step", Step.WELCOME.name()));
            phantomCommands = saved.getBoolean("phantomCommands");
        }
        else if (DownloadService.cleaning())
            step = getIntent().getBooleanExtra(FIRMWARE_STEP, false) ? Step.FIRMWARE : Step.DEVICE;
        else if (DownloadService.running() || getIntent().getBooleanExtra(FIRMWARE_STEP, false)) step = Step.FIRMWARE;
        else if (Kernel.hasFirmware(this) && Setup.phantom(this) == Setup.Phantom.ON) step = Step.BACKGROUND;
        else if (bootRefused()) step = Step.GPU;
        else if (Setup.needsMacGuide(this)) step = Step.FIRST_BOOT;
        UpdateCheck.onLaunch(this);  // a newer release on GitHub: offered in a dialog
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("step", step.name());
        out.putBoolean("phantomCommands", phantomCommands);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isFinishing() && (AppLanguage.needsRefresh(this)
                || appliedThemeMode != ThemePrefs.mode(this))) {
            recreate();
            return;
        }
        if (immersive != null) immersive.apply();  // 从系统权限/设置页返回后重新隐藏系统栏
        render();  // what the user did elsewhere (Settings) shows on coming back
        main.post(tick);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (immersive == null) return;
        if (hasFocus) immersive.apply();
        else immersive.cancel();
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(tick);
        if (silkBg != null) silkBg.setRunning(false);
        if (bootTransition != null) bootTransition.cancel();
        if (immersive != null) immersive.cancel();
        super.onPause();
    }

    private int ticks;
    private Setup.Phantom shownPhantom;
    private PhantomGuide shownGuide;
    private boolean phantomCommands;  // the user asked for the way with a computer

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (shownCleaning != DownloadService.cleaning()
                    || (!shownCleaning && DownloadService.running() && step != Step.FIRMWARE)
                    || (!shownCleaning && step == Step.DEVICE && shownStaging != hasStaging())) {
                render();
            } else if (step == Step.FIRMWARE && !shownCleaning) {
                if (!firmwareShape().equals(firmwareShape)) render();
                else updateProgress();
            } else if (step == Step.BACKGROUND && ++ticks % 2 == 0) {
                // Lifted with ADB, or a step done beside the app (split screen), while the page
                // is open: it says so without a round trip.
                Setup.Phantom p = Setup.phantom(SetupActivity.this);
                if (p != shownPhantom || PhantomGuide.of(p == Setup.Phantom.ON,
                        Setup.developerOptions(SetupActivity.this), Build.VERSION.SDK_INT) != shownGuide) render();
            }
            main.postDelayed(this, 500);
        }
    };

    private void go(Step s) {
        step = s;
        render();
    }

    private void render() {
        render(false);
    }

    private void render(boolean cleanupRequested) {
        boolean previousCleanup = shownCleaning;
        boolean previousRunning = wasDownloadRunning;
        body.removeAllViews();
        progress = null;
        // 解包已经占用空间，返回向导时直接显示进度，不再要求第二份安装空间。
        shownCleaning = cleanupRequested || DownloadService.cleaning();
        if (DownloadService.running() && !shownCleaning) step = Step.FIRMWARE;
        // No firmware is fetched for a device iOS would not start on: a guide opened at the
        // firmware's step (Settings, after a system is deleted) has the GPU answer first,
        // and comes back here where it can draw.
        if (step == Step.FIRMWARE && !shownCleaning && !DownloadService.running() && !Kernel.hasFirmware(this)
                && !cpuAllowed() && !Boolean.FALSE.equals(cpuRendering())) {
            step = Step.GPU;
            firmwareNext = true;
        }
        java.util.List<Step> steps = steps();
        int n = steps.indexOf(step), of = steps.size() - 1;
        stepLabel.setText(n <= 0 ? "" : getString(R.string.setup_step, n, of));
        stepLabel.setVisibility(n <= 0 ? View.GONE : View.VISIBLE);  // the welcome step has none: no empty line
        back.setVisibility(n <= 0 ? View.INVISIBLE : View.VISIBLE);
        back.setEnabled(!shownCleaning && !DownloadService.running());
        next.setText(R.string.next);
        next.setEnabled(!shownCleaning);
        next.setOnClickListener(v -> {
            java.util.List<Step> now = steps();
            int at = now.indexOf(step);
            if (at >= 0 && at + 1 < now.size()) {
                Step target = now.get(at + 1);
                if (step == Step.WELCOME && bootTransition != null) {
                    next.setEnabled(false);
                    bootTransition.play(() -> go(target));
                } else {
                    go(target);
                }
            }
        });
        boolean isWelcome = !shownCleaning && step == Step.WELCOME;
        if (root != null) root.setBackgroundColor(Color.TRANSPARENT);
        if (silkBg != null) {
            silkBg.setVisibility(View.VISIBLE);
            silkBg.setRunning(true);
        }
        stepLabel.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setVisibility(isWelcome ? View.GONE : View.VISIBLE);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setTextColor(WHITE);
        title.setPadding(0, dp(12), 0, dp(16));
        android.view.ViewParent bodyParent = body.getParent();
        if (bodyParent instanceof ScrollView) ((ScrollView) bodyParent).setFillViewport(true);
        body.setGravity(Gravity.CENTER);
        if (shownCleaning) {
            title.setText(words(getText(R.string.firmware_title)));
            addProgress();
            progress.update(getString(R.string.staging_working), -1, "", GREY);
        } else switch (step) {
            case WELCOME: welcome(); break;
            case DEVICE: device(); break;
            case GPU: gpu(); break;
            case BACKGROUND: background(); break;
            case FIRMWARE: firmware(); break;
            case FIRST_BOOT: firstBoot(); break;
        }
        next.setAlpha(next.isEnabled() ? 1 : 0.4f);
        boolean operationChanged = previousCleanup != shownCleaning || previousRunning != wasDownloadRunning;
        if (displayedStep != step || operationChanged) {
            scroll.scrollTo(0, 0);
            if (displayedStep != step) Motion.enter(title, 6);
            Motion.enter(body, operationChanged ? 7 : 14);
            displayedStep = step;
        }
    }

    // ---- the steps ----

    private void welcome() {
        next.setText(R.string.welcome_start);
        Device current = Device.current(this);

        android.view.ViewParent parent = body.getParent();
        if (parent instanceof ScrollView) ((ScrollView) parent).setFillViewport(true);

        LinearLayout centerBox = new LinearLayout(this);
        centerBox.setOrientation(LinearLayout.VERTICAL);
        centerBox.setGravity(Gravity.CENTER);
        centerBox.setPadding(0, dp(16), 0, dp(16));

        centerBox.setClipChildren(false);
        centerBox.setClipToPadding(false);

        bootTransition = new BootTransitionView(this);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(120), dp(120));
        logoLp.bottomMargin = dp(8);
        centerBox.addView(bootTransition, logoLp);

        TextView welcomeTitle = new TextView(this);
        welcomeTitle.setText(words(getText(R.string.welcome_title)));
        welcomeTitle.setTextColor(Color.WHITE);
        welcomeTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        welcomeTitle.setTypeface(Typeface.DEFAULT_BOLD);
        welcomeTitle.setGravity(Gravity.CENTER_HORIZONTAL);
        welcomeTitle.setPadding(0, 0, 0, dp(20));
        centerBox.addView(welcomeTitle, wrap(0));

        TextView choose = new TextView(this);
        choose.setText(getString(R.string.welcome_choose));
        choose.setTextColor(0xB3FFFFFF);
        choose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        choose.setGravity(Gravity.CENTER_HORIZONTAL);
        choose.setPadding(0, 0, 0, dp(12));
        centerBox.addView(choose, wrap(0));

        centerBox.addView(liquidGlassDropdown(current), wrap(dp(12)));

        TextView note = new TextView(this);
        note.setText(getText(R.string.welcome_note));
        note.setTextColor(0x80FFFFFF);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setGravity(Gravity.CENTER_HORIZONTAL);
        note.setPadding(dp(8), dp(12), dp(8), 0);
        centerBox.addView(note, wrap(0));

        body.addView(centerBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        next.setEnabled(!switching);
    }

    /** Compact Liquid Glass dropdown pill for choosing the target OS. */
    private View liquidGlassDropdown(Device current) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(20), dp(12), dp(18), dp(12));
        GlassSurface.apply(pill, GlassSurface.Style.SEARCH);

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView osName = new TextView(this);
        osName.setText(current.system + " " + current.version);
        osName.setTextColor(Color.WHITE);
        osName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        osName.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(osName);

        TextView sub = new TextView(this);
        sub.setText(current.name + " · " + (current.installed(this) ? getString(R.string.welcome_installed)
                : getString(R.string.welcome_download, Setup.bytes(current.downloadTotal()))));
        sub.setTextColor(0xE0FFFFFF);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        labels.addView(sub);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(14);
        pill.addView(labels, lp);

        TextView chevron = new TextView(this);
        chevron.setText("▾");
        chevron.setTextColor(0xCCFFFFFF);
        chevron.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        pill.addView(chevron);

        if (switching) pill.setAlpha(0.5f);
        else pill.setOnClickListener(v -> showOsDropdown(v, current));
        return pill;
    }

    private void showOsDropdown(View anchor, Device current) {
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(8), dp(8), dp(8), dp(8));
        GlassSurface.apply(menu, GlassSurface.Style.PANEL);

        final android.widget.PopupWindow popup = new android.widget.PopupWindow(
                menu,
                Math.max(anchor.getWidth(), dp(250)),
                LinearLayout.LayoutParams.WRAP_CONTENT,
                true);
        popup.setAnimationStyle(R.style.Animation_Idroid_Dialog);
        popup.setElevation(dp(16));
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));

        for (Device d : Device.listed()) {
            boolean chosen = d == current;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(14), dp(7), dp(14), dp(7));
            if (chosen) {
                GlassSurface.apply(item, GlassSurface.Style.SELECTED);
            }
            LinearLayout words = new LinearLayout(this);
            words.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(d.system + " " + d.version);
            name.setTextColor(Color.WHITE);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            words.addView(name);
            TextView detail = new TextView(this);
            detail.setText(d.name + " · " + (d.installed(this) ? getString(R.string.welcome_installed)
                    : getString(R.string.welcome_download, Setup.bytes(d.downloadTotal()))));
            detail.setTextColor(0x99FFFFFF);
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            words.addView(detail);
            item.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            item.setOnClickListener(v -> {
                popup.dismiss();
                if (!chosen && !switching) choose(d);
            });
            menu.addView(item);
        }
        popup.showAsDropDown(anchor, 0, dp(8));
    }

    /** One device of the welcome step's choice: its system, then its name and what it costs to have. */
    private void deviceRow(Device d, boolean chosen) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        GlassSurface bg = GlassSurface.of(this, chosen ? GlassSurface.Style.SELECTED : GlassSurface.Style.FIELD);
        if (chosen) bg.setStroke(dp(2), GREEN);
        row.setBackground(bg);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(d.system + " " + d.version);
        name.setTextColor(WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        words.addView(name);
        TextView detail = new TextView(this);
        detail.setText(d.name + " · " + (d.installed(this) ? getString(R.string.welcome_installed)
                : getString(R.string.welcome_download, Setup.bytes(d.downloadTotal()))));
        detail.setTextColor(GREY);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        words.addView(detail);
        row.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView mark = new TextView(this);
        mark.setText(chosen ? "✓" : "");
        mark.setTextColor(GREEN);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(mark);
        row.setContentDescription(name.getText() + ", " + detail.getText());
        row.setSelected(chosen);
        if (!chosen && !switching) row.setOnClickListener(v -> choose(d));
        if (switching) row.setAlpha(0.5f);
        body.addView(row, wrap(dp(8)));
    }

    /**
     * Makes the app the device chosen on the welcome step, as Settings does: the guide goes
     * on for it, or, where its firmware is installed already, the app opens as it. Not while
     * a firmware is downloaded or installed: that is the current device's.
     */
    private void choose(Device d) {
        if (DownloadService.running()) {
            android.widget.Toast.makeText(this, R.string.settings_device_busy, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (switching) return;
        switching = true;
        render();  // Start and the rows wait
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Kernel.switchTo(app, d);
            runOnUiThread(() -> {
                switching = false;
                if (isFinishing() || isDestroyed()) return;
                if (!Setup.needed(app)) {  // set up already: the app opens as it
                    startActivity(new Intent(app, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                    finish();
                } else {
                    render();
                }
            });
        }, "choose device").start();
    }

    private void device() {
        title.setText(words(getText(R.string.device_title)));
        text(body, getText(R.string.device_body), 16, WHITE);
        boolean ok = true;

        Setup.CpuCheck cpu = Setup.checkCpu();
        String missing = cpu.missingRequired;
        ok &= missing == null;
        if (missing != null) {
            item(R.string.device_cpu, missing.isEmpty() ? getString(R.string.device_cpu_not64)
                    : getString(R.string.device_cpu_bad, missing), RED);
        } else if (cpu.emulated != null) {
            item(R.string.device_cpu, getString(R.string.device_cpu_emulated, cpu.emulated), AMBER);
        } else {
            item(R.string.device_cpu, getString(R.string.device_cpu_ok), GREEN);
        }

        boolean kernel = Setup.kernelOk(cpu.pauth);
        ok &= kernel;
        String release = Setup.kernelRelease();
        String shortRelease = release.split("-")[0];
        String kernelText;
        if (kernel)
            kernelText = getString(R.string.device_kernel_ok, shortRelease);
        else if (Boolean.TRUE.equals(cpu.pauth))
            kernelText = getString(R.string.device_kernel_bad_pac);
        else
            kernelText = getString(R.string.device_kernel_bad, shortRelease,
                    Setup.kernelMinVersion(cpu.pauth));
        item(R.string.device_kernel, kernelText, kernel ? GREEN : RED);

        memory();

        // Enough for a download, or only for an IPSW already on the phone (amber), or neither.
        boolean storage = Setup.storageOk(this), storageLocal = Setup.storageOkLocal(this);
        ok &= storageLocal;
        String free = Setup.bytes(Setup.freeStorage(this));
        item(R.string.device_storage, Kernel.hasFirmware(this) ? getString(R.string.device_storage_installed, free)
                : storage ? getString(R.string.device_storage_ok, free)
                : storageLocal ? getString(R.string.device_storage_local, free, Setup.bytes(Setup.storageNeeded(this)))
                : getString(R.string.device_storage_low, free, Setup.bytes(Setup.storageNeededLocal(this))),
                storage ? GREEN : storageLocal ? AMBER : RED);
        offerCleanup();

        if (!ok) {
            boolean onlySpace = missing == null && kernel;
            if (onlySpace) button(body, getString(R.string.retry), v -> render());
            else text(body, getString(R.string.device_unsupported), 16, RED);
            // A download given up on may be what takes the room: it can go from here, as the
            // firmware's step, which this one keeps the user from, would let it.
            if (onlySpace && !DownloadService.running() && !Kernel.hasFirmware(this)
                    && FirmwareDownload.have(this) > 0)
                button(body, getString(R.string.firmware_cancel), v -> cancelDownload());
        }
        next.setEnabled(ok);
    }

    /** The device's memory as sold: what Android reports, rounded up to the nearest size sold. */
    private int soldMemory() {
        long total = Setup.totalMemory(this);
        for (int gb : new int[] {2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24})
            if (total <= ((long) gb << 30)) return gb;
        return 32;
    }

    /** Whether memory is at what the guide recommends: 8 GB (6 GB is supported on the iPhone). */
    private boolean memoryOk() {
        int sold = soldMemory();
        return sold >= 8 || (sold == 6 && Device.current(this) == Device.PHONE);
    }

    /** The device step's memory line. */
    private String memoryText() {
        int sold = soldMemory();
        String size = sold + " GB";
        boolean phone = Device.current(this) == Device.PHONE;
        if (sold >= 8) return size;
        if (phone && sold == 6) return getString(R.string.device_memory_supported, size);
        return getString(phone && sold == 4 ? R.string.device_memory_experimental : R.string.device_memory_low, size);
    }

    /** Memory is advisory. Android reports less than the capacity sold, so use the same
     * rounded size for the check and its label. Only the iPhone has been tested at 6 GB. */
    private void memory() {
        item(R.string.device_memory, memoryText(), memoryOk() ? GREEN : AMBER);
    }

    private java.util.List<Step> steps() {
        return java.util.Arrays.asList(Step.values());
    }

    /** Whether iOS will draw on the CPU; null while the GPU has not answered for this device. */
    private Boolean cpuRendering() {
        if (gpu == null || gpuFor != Device.current(this)) return null;
        return gpu.cpuRendering();
    }

    /** The GPU step was come to from the firmware's, which is gone back to once the GPU can draw. */
    private boolean firmwareNext;

    /**
     * On a step that goes no further: a download from before can be given up from here, as
     * the firmware's step, which this one keeps the user from, would let it.
     */
    private void offerCancelDownload() {
        if (!DownloadService.running() && !Kernel.hasFirmware(this) && FirmwareDownload.have(this) > 0)
            button(body, getString(R.string.firmware_cancel), v -> cancelDownload());
    }

    /** A failed boot can be retried directly if this device passes the independent check. */
    private boolean bootRefused() {
        return getIntent().getBooleanExtra(GPU_STEP, false) && Device.current(this) == opened;
    }

    /** The device the guide was opened for: a refused boot is that one's, not of one chosen since. */
    private Device opened;

    /** CPU rendering was chosen (Gpu.cpuAllowed): the guide stops at the GPU step otherwise. */
    private boolean cpuAllowed() {
        return Gpu.cpuAllowed(this, Kernel.home(this));
    }

    /**
     * The way to chooseCpu, as the page's last and least word: a small line under all the
     * step says, not a button beside its verdict. There for who looks for it, and nothing
     * that reads as the next thing to press.
     */
    private void offerCpu() {
        TextView link = text(body, getString(R.string.gpu_cpu_anyway), 13, GREY);
        link.setPaintFlags(link.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        link.setAlpha(0.7f);
        link.setPadding(0, dp(32), 0, dp(16));  // apart from what is above, and tall enough to touch
        link.setOnClickListener(v -> chooseCpu());
    }

    /**
     * To who had iOS running here before: why it does not start now. Versions before drew on
     * the CPU without asking, and the system that worked yesterday is refused today.
     */
    private void sayWhatChanged() {
        if (Kernel.hasFirmware(this)) text(body, words(getText(R.string.gpu_required_before)), 15, WHITE);
    }

    /** Seconds before CPU rendering can be confirmed: the time its dialog takes to read. */
    private static final int CPU_CONFIRM_SECONDS = 8;

    /**
     * The way past a GPU that cannot draw for iOS, for who knows what it means: asked for,
     * not offered, and confirmed only after the time it takes to read what to expect, so
     * that the stutter that follows is known for the device's and not taken for a bug.
     */
    private void chooseCpu() {
        Dialogs.Modal dialog = Dialogs.builder(this)
                .setTitle(R.string.gpu_cpu_title)
                .setMessage(words(getText(R.string.gpu_cpu_detail)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.gpu_cpu_confirm, (d, which) -> {
                    Gpu.chooseCpu(this, true);
                    if (bootRefused()) {
                        // A system that was set up and in use: it starts, with no more of the
                        // guide to go through, which was gone through when it was installed.
                        startActivity(new Intent(this, MainActivity.class));
                        finish();
                        return;
                    }
                    if (!probing) gpu = null;  // asked again: a host for the wallpapers alone now counts
                    render();
                })
                .show();
        Dialogs.danger(dialog);
        Button confirm = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        confirm.setEnabled(false);
        confirm.setAlpha(0.4f);
        new Runnable() {
            int left = CPU_CONFIRM_SECONDS;

            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                if (left == 0) {
                    confirm.setText(R.string.gpu_cpu_confirm);
                    confirm.setEnabled(true);
                    confirm.setAlpha(1);
                    return;
                }
                confirm.setText(getString(R.string.gpu_cpu_wait, left--));
                main.postDelayed(this, 1000);
            }
        }.run();
    }

    /** Asks the GPU for its answer, as the GPU step does, where it has not been asked for this device. */
    private void askGpu() {
        if (gpuFor != Device.current(this) && !probing) gpu = null;
        if (gpu != null || probing) return;
        probing = true;
        final android.content.Context app = getApplicationContext();
        final Device asked = Device.current(this);
        new Thread(() -> {
            Gpu.Probe p = Gpu.probe(app);
            main.post(() -> {
                gpu = p;
                gpuFor = asked;
                probing = false;
                if (!isFinishing() && !isDestroyed()
                        && (step == Step.GPU || step == Step.FIRMWARE))
                    render();
            });
        }, "gpu probe").start();
    }

    private void gpu() {
        title.setText(words(getText(R.string.gpu_title)));
        if (bootRefused()) text(body, words(getText(R.string.gpu_start_failed)), 16, WHITE);
        else if (gpu != Gpu.Probe.FAILED) text(body, getString(R.string.gpu_body), 16, WHITE);
        boolean allowed = cpuAllowed();
        if (!Gpu.supportsHost()) {
            if (allowed) {
                item(R.string.gpu_title, getString(R.string.gpu_old_android), AMBER);
                if (Device.current(this) == Device.PHONE) text(body, getString(R.string.gpu_camera_unavailable), 14, GREY);
            } else {
                item(R.string.gpu_title, getString(R.string.gpu_required_android), RED);
                sayWhatChanged();
                offerCancelDownload();
                offerCpu();
                next.setEnabled(false);
            }
            return;
        }
        askGpu();
        if (gpu == null || gpuFor != Device.current(this)) {
            ProgressBar spinner = new ProgressBar(this);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(GREEN));
            body.addView(spinner, wrap(dp(16)));
            text(body, getString(R.string.gpu_checking), 15, GREY);
            next.setEnabled(false);
            return;
        }
        // Require a working GPU or explicit CPU consent, including after an inconclusive check.
        boolean blocked = gpu.cpuRendering() && !allowed;
        if (firmwareNext && !blocked) {
            firmwareNext = false;
            go(Step.FIRMWARE);
            return;
        }
        int what = gpu.message(Device.current(this), allowed);
        int color = blocked ? RED : gpu == Gpu.Probe.YES || gpu == Gpu.Probe.APPS ? GREEN
                : gpu == Gpu.Probe.EXPERIMENTAL ? BLUE : AMBER;
        item(R.string.gpu_title, getString(what), color,
                gpu == Gpu.Probe.EXPERIMENTAL ? Ui.Verdict.INFO
                        : color == GREEN ? Ui.Verdict.OK
                        : color == RED ? Ui.Verdict.ERROR : Ui.Verdict.WARN);
        boolean unsupported = blocked && gpu != Gpu.Probe.FAILED;
        if (unsupported) sayWhatChanged();
        if (gpu == Gpu.Probe.NO_HOST || gpu == Gpu.Probe.REFUSED || gpu == Gpu.Probe.FAILED) {
            if (unsupported) text(body, getString(R.string.gpu_required_report), 14, GREY);
            else if (allowed && Device.current(this) == Device.PHONE)
                text(body, getString(R.string.gpu_camera_unavailable), 14, GREY);
            String detail = Gpu.probeDetail(this, gpu);
            text(body, detail, 14, GREY);
            Button copy = button(body, getString(R.string.gpu_copy), null);
            copy.setOnClickListener(v -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(
                        ClipData.newPlainText(getString(R.string.gpu_title), detail));
                copy.setText(R.string.phantom_copied);
            });
        }
        if (gpu == Gpu.Probe.FAILED) {
            View.OnClickListener retry = v -> {
                gpu = null;
                render();
            };
            if (allowed) button(body, getString(R.string.retry), retry);
            else {
                next.setText(R.string.retry);
                next.setOnClickListener(retry);
            }
        }
        if (blocked) {
            offerCancelDownload();
            offerCpu();
            if (unsupported) next.setEnabled(false);
        } else if (bootRefused() && Kernel.hasFirmware(this)) {
            next.setText(words(getText(R.string.first_boot_start)));
            next.setOnClickListener(v -> {
                startActivity(new Intent(this, MainActivity.class));
                finish();
            });
            // The check runs without a display. Keep a way out if full boots keep failing.
            if (!allowed) offerCpu();
        }
    }

    private void background() {
        title.setText(words(getText(R.string.background_title)));
        text(body, getString(R.string.background_body), 16, WHITE);

        Setup.Phantom p = Setup.phantom(this);
        shownPhantom = p;
        switch (p) {
            case NONE: item(R.string.phantom_item, getString(R.string.phantom_not_needed), GREEN); break;
            case OFF: item(R.string.phantom_item, getString(R.string.phantom_off), GREEN); break;
            case ADB: item(R.string.phantom_item, getString(R.string.phantom_adb_confirmed), GREEN); break;
            case ON: item(R.string.phantom_item, getString(R.string.phantom_on), RED); break;
        }
        PhantomGuide guide = PhantomGuide.of(p == Setup.Phantom.ON, Setup.developerOptions(this), Build.VERSION.SDK_INT);
        shownGuide = guide;
        if (guide.steps()) {
            boolean step1 = guide.showStep1();
            text(body, getString(R.string.phantom_steps), 15, WHITE);
            item(R.string.phantom_step1, getString(step1 ? R.string.phantom_step_skip : R.string.phantom_step_done),
                    step1 ? BLUE : GREEN, step1 ? Ui.Verdict.INFO : Ui.Verdict.OK);
            if (step1) {
                text(body, getText(R.string.phantom_how_devoptions), 15, WHITE);
                button(body, getString(R.string.phantom_open_about), v -> open(Settings.ACTION_DEVICE_INFO_SETTINGS, "build_number"));
            }
            item(R.string.phantom_step2, getString(R.string.phantom_step_next), AMBER);
            if (guide.showStep2()) {
                text(body, getText(R.string.phantom_how_settings), 15, WHITE);
                button(body, getString(R.string.phantom_open_devoptions),
                        v -> open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "disable_phantom_process_monitor"));
            }
            if (!phantomCommands)
                button(body, getString(R.string.phantom_other_way), v -> {
                    phantomCommands = true;
                    render();
                    scroll.post(() -> scroll.smoothScrollBy(0, dp(240)));  // the commands are below
                });
        }
        if (guide.commands(phantomCommands)) {
            text(body, getString(guide.steps() ? R.string.phantom_how_adb_fallback : R.string.phantom_how_adb), 15, WHITE);
            String maker = Build.MANUFACTURER.toLowerCase(Locale.ROOT);
            if (maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco"))
                text(body, getText(R.string.phantom_adb_xiaomi), 15, AMBER);
            code(Setup.PHANTOM_ADB_COMMANDS);
            LinearLayout row = new LinearLayout(this);
            Button copy = button(row, getString(R.string.phantom_copy), null);
            copy.setOnClickListener(v -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("adb", Setup.PHANTOM_ADB_COMMANDS));
                copy.setText(R.string.phantom_copied);
            });
            body.addView(row);
            // Android 12: the monitor flag cannot distinguish a stock cap from one raised via
            // device_config, so the user checks and tells. From 13 on the commands turn the flag
            // off, and this page turns green by itself.
            if (guide.takesWord()) {
                text(body, getString(R.string.phantom_adb_verify, getString(R.string.phantom_did_adb)), 15, WHITE);
                code("adb shell \"dumpsys activity settings | grep max_phantom_processes\"");
                button(body, getString(R.string.phantom_did_adb), v -> {
                    Setup.phantomLiftedWithAdb(this);
                    render();
                });
                text(body, getString(R.string.phantom_adb_note), 13, GREY);
            }
        }

        boolean battery = Setup.batteryUnrestricted(this);
        item(R.string.battery_item, getString(battery ? R.string.battery_off : R.string.battery_on), battery ? GREEN : AMBER);
        if (!battery)
            button(body, getString(R.string.battery_allow), v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                } catch (RuntimeException e) {
                    open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                }
            });
        String vendor = Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        for (String m : new String[] {"xiaomi", "redmi", "huawei", "honor", "oppo", "vivo", "realme", "oneplus", "meizu"})
            if (vendor.contains(m)) {
                text(body, getString(R.string.vendor_hint), 13, GREY);
                break;
            }
        next.setEnabled(p != Setup.Phantom.ON);
    }

    /** What the firmware step looks like, other than its numbers: rebuilt when this changes. */
    private String firmwareShape() {
        FirmwareDownload.Status s = FirmwareDownload.status;
        return Kernel.hasFirmware(this) + "/" + FirmwareDownload.downloaded(this) + "/" + DownloadService.running()
                + "/" + (s.phase == FirmwareDownload.Phase.FAILED) + "/" + DownloadService.installing()
                + "/" + FirmwareInstall.status.phase + "/" + DownloadService.localRunning()
                + "/" + (FirmwareDownload.have(this) == 0) + "/" + hasStaging();
    }

    private boolean hasStaging() {
        return !DownloadService.running() && !Kernel.hasFirmware(this) && FirmwareStaging.exists(Kernel.home(this));
    }

    private void offerCleanup() {
        shownStaging = hasStaging();
        if (!shownStaging) return;
        Device device = Device.current(this);
        button(body, getString(R.string.staging_clean), v -> showLiquidGlassConfirm(
                getString(R.string.staging_title, device.name),
                getString(R.string.staging_detail),
                getString(R.string.staging_clean),
                true,
                () -> {
                    if (device == Device.current(this) && hasStaging()) {
                        DownloadService.clean(this, device);
                        render(true);
                    } else render();
                }));
    }

    /** The install's step, in words (the notification shows it too). */
    static String installStep(android.content.Context c) {
        String step = FirmwareInstall.stepName();
        if (step == null) return c.getString(R.string.install_starting);
        switch (step) {
            case "system": return c.getString(R.string.install_system);
            case "cryptex": return c.getString(R.string.install_cryptex);
            case "cache": return c.getString(R.string.install_cache);
            case "registry": return c.getString(R.string.install_registry);
            default: return c.getString(R.string.install_data);
        }
    }

    /** Small circular Liquid Glass "?" button that opens a Liquid Glass help popup. */
    private View helpBadge(CharSequence helpText) {
        TextView q = new TextView(this);
        q.setText("?");
        q.setTextColor(Color.WHITE);
        q.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        q.setTypeface(Typeface.DEFAULT_BOLD);
        q.setGravity(Gravity.CENTER);
        GlassSurface.apply(q, GlassSurface.Style.ACTION);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(26), dp(26));
        lp.leftMargin = dp(8);
        q.setLayoutParams(lp);
        q.setOnClickListener(v -> showLiquidGlassHelp(helpText));
        return q;
    }

    private void showLiquidGlassHelp(CharSequence helpText) {
        Dialogs.builder(this).setMessage(helpText).show();
    }

    private void showLiquidGlassConnections() {
        FirmwareConnectionChooser.show(this, ui, this::render);
    }

    private void addProgress() {
        progress = new TransferPanel(this);
        body.addView(progress, wrap(dp(16)));
    }

    private void firmware() {
        title.setText(words(getText(R.string.firmware_title)));
        firmwareShape = firmwareShape();
        if (Kernel.hasFirmware(this)) {
            item(R.string.firmware_title, getString(R.string.firmware_installed), GREEN);
            return;
        }
        next.setEnabled(false);
        String total = Setup.bytes(FirmwareDownload.total(this));
        Device device = Device.current(this);
        boolean running = DownloadService.running();
        wasDownloadRunning = running;

        LinearLayout summaryRow = new LinearLayout(this);
        summaryRow.setOrientation(LinearLayout.HORIZONTAL);
        summaryRow.setGravity(Gravity.CENTER);
        summaryRow.setPadding(0, 0, 0, dp(12));
        TextView summary = new TextView(this);
        summary.setText(device.system + " " + device.version + " · " + total);
        summary.setTextColor(WHITE);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        summaryRow.addView(summary);
        summaryRow.addView(helpBadge(getString(R.string.firmware_body,
                device.version, device.build, device.name, total, device.system)));
        body.addView(summaryRow, wrap(0));
        summaryRow.setVisibility(running ? View.GONE : View.VISIBLE);
        if (!running) offerCleanup();
        if (DownloadService.localRunning()) {
            text(body, getString(R.string.local_install), 15, WHITE);
            addProgress();
            button(body, getString(R.string.local_cancel), v -> DownloadService.pause(this));
            updateProgress();
            return;
        }
        if (!DownloadService.running() && FirmwareInstall.status.phase == FirmwareInstall.Phase.FAILED)
            text(body, FirmwareInstall.status.error, 15, RED);
        if (!DownloadService.running() && !FirmwareDownload.downloaded(this)
                && FirmwareDownload.have(this) == 0 && Setup.storageOkLocal(this)) {
            LinearLayout localRow = new LinearLayout(this);
            localRow.setOrientation(LinearLayout.HORIZONTAL);
            localRow.setGravity(Gravity.CENTER);
            Button pickBtn = new Button(this);
            pickBtn.setText(getString(R.string.local_open));
            flat(pickBtn);
            pickBtn.setOnClickListener(v -> {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(pick, 42);
            });
            localRow.addView(pickBtn);
            localRow.addView(helpBadge(getString(R.string.local_hint)));
            body.addView(localRow, wrap(dp(8)));
        }
        if (DownloadService.installing() || FirmwareDownload.downloaded(this)) {
            // Downloaded: made into the root on this device (FirmwareInstall), which takes minutes.
            item(R.string.firmware_title, getString(R.string.firmware_downloaded), GREEN);
            LinearLayout instRow = new LinearLayout(this);
            instRow.setOrientation(LinearLayout.HORIZONTAL);
            instRow.setGravity(Gravity.CENTER);
            instRow.setPadding(0, dp(4), 0, dp(8));
            TextView instLabel = new TextView(this);
            instLabel.setText(R.string.install_start);
            instLabel.setTextColor(GREY);
            instLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            instRow.addView(instLabel);
            instRow.addView(helpBadge(getString(R.string.install_body)));
            body.addView(instRow, wrap(0));
            if (DownloadService.installing() || DownloadService.running()) {
                addProgress();
                updateProgress();
            } else {
                button(body, getString(R.string.install_start), v -> {
                    DownloadService.start(this);
                    FirmwareInstall.status.phase = FirmwareInstall.Phase.RUNNING;
                    main.postDelayed(this::render, 100);
                });
                button(body, getString(R.string.firmware_delete), v -> {
                    if (!DownloadService.running()) FirmwareDownload.delete(this);
                    render();
                });
            }
            return;
        }
        if (!running && getSystemService(ConnectivityManager.class).isActiveNetworkMetered())
            text(body, getString(R.string.firmware_metered, total), 15, AMBER);

        addProgress();
        updateProgress();
        LinearLayout connections = ui.card(body, null);
        ui.row(connections, getString(R.string.settings_download_connections),
                FirmwareConnectionChooser.label(this, FirmwareConnectionChooser.get(this)),
                v -> showLiquidGlassConnections());
        connections.setVisibility(running ? View.GONE : View.VISIBLE);

        if (running) {
            button(body, getString(R.string.firmware_pause), v -> DownloadService.pause(this));
            return;
        }
        boolean started = FirmwareDownload.have(this) > 0;
        if (!Setup.storageOk(this)) {
            text(body, getString(R.string.device_storage_low, Setup.bytes(Setup.freeStorage(this)),
                    Setup.bytes(Setup.storageNeeded(this))), 15, RED);
            button(body, getString(R.string.retry), v -> render());
        } else {
            button(body, getString(started ? R.string.firmware_resume : R.string.firmware_download), v -> {
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
                DownloadService.start(this);
                FirmwareDownload.status.phase = FirmwareDownload.Phase.CONNECTING;
                // The last install's failure is acted on now: do not show it beside the download.
                FirmwareInstall.status.phase = FirmwareInstall.Phase.IDLE;
                main.postDelayed(this::render, 100);
            });
        }
        // Whatever the room: where it is too little, this is what frees it.
        if (started) button(body, getString(R.string.firmware_cancel), v -> cancelDownload());
    }

    /**
     * Gives up a paused or failed download: what has come so far is deleted, once the user says
     * so, and the download starts from nothing next time. Not while it runs: pause it first.
     */
    private void cancelDownload() {
        showLiquidGlassConfirm(
                getString(R.string.firmware_cancel),
                getString(R.string.firmware_cancel_detail, Setup.bytes(FirmwareDownload.have(this))),
                getString(R.string.firmware_cancel_confirm),
                true,
                () -> {
                    if (!DownloadService.running()) FirmwareDownload.delete(this);
                    render();
                });
    }

    private void showLiquidGlassConfirm(String titleText, CharSequence message, String confirmLabel,
                                        boolean danger, Runnable onConfirm) {
        Dialogs.Modal dialog = Dialogs.builder(this)
                .setTitle(titleText)
                .setMessage(message)
                .setPositiveButton(confirmLabel, (d, which) -> onConfirm.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        if (danger) Dialogs.danger(dialog);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 42 && result == RESULT_OK && data != null && data.getData() != null
                && !DownloadService.running() && !Kernel.hasFirmware(this)
                && !FirmwareDownload.downloaded(this) && FirmwareDownload.have(this) == 0
                && Setup.storageOkLocal(this)) {
            DownloadService.startLocal(this, data.getData());
            main.postDelayed(this::render, 100);
        }
    }

    private void updateProgress() {
        if (progress == null) return;
        if (DownloadService.installing() || FirmwareDownload.downloaded(this) || DownloadService.localRunning()) {
            FirmwareInstall.Status i = FirmwareInstall.status;
            boolean on = DownloadService.installing();
            int permille = on ? (int) (i.done * 1000 / FirmwareInstall.total()) : 0;
            progress.update(on ? installStep(this) : getString(R.string.install_starting),
                    on && permille > 0 ? permille : -1, on ? FirmwareInstall.progressDetail(this) : "", GREY);
            return;
        }
        FirmwareDownload.Status s = FirmwareDownload.status;
        boolean running = DownloadService.running();
        long done = running ? s.done : FirmwareDownload.have(this);
        long total = FirmwareDownload.total(this);
        int permille = total > 0 ? (int) (done * 1000 / total) : -1;
        if (running && (s.phase == FirmwareDownload.Phase.VERIFYING ||
                (s.phase == FirmwareDownload.Phase.CONNECTING && done == 0))) permille = -1;
        String detail = "";
        int color = GREY;
        switch (s.phase) {
            case CONNECTING: detail = getString(R.string.firmware_connecting); break;
            case DOWNLOADING:
                if (s.speed > 0) detail = getString(R.string.firmware_speed, Setup.bytes((long) s.speed),
                        Setup.duration(this, (long) ((FirmwareDownload.total(this) - done) / s.speed)));
                break;
            case WAITING: detail = getString(R.string.firmware_waiting, s.retryIn); color = AMBER; break;
            case VERIFYING: detail = getString(R.string.firmware_verifying); break;
            case PAUSED: detail = getString(R.string.firmware_paused); break;
            case FAILED:
                detail = getString(R.string.firmware_error, s.noSpace ? getString(R.string.firmware_no_space) : s.error);
                color = RED;
                break;
            default: break;
        }
        progress.update(getString(R.string.firmware_progress, Setup.bytes(done), Setup.bytes(total)),
                permille, detail, color);
    }

    private void firstBoot() {
        title.setText(words(getText(R.string.first_boot_title)));
        boolean mac = Device.current(this) == Device.MAC;
        text(body, getText(mac ? R.string.first_boot_body_mac : R.string.first_boot_body), 16, WHITE);
        boolean firmware = Kernel.hasFirmware(this);
        if (!firmware) text(body, getString(R.string.first_boot_no_firmware), 15, RED);
        next.setText(words(getText(R.string.first_boot_start)));
        next.setEnabled(firmware);
        next.setOnClickListener(v -> {
            Setup.markDone(this);
            startActivity(new Intent(this, MainActivity.class));
            finish();
        });
    }

    // ---- views ----

    private void open(String action) {
        open(action, null);
    }

    /**
     * @param key the entry that AOSP's Settings scrolls to and highlights, or null. Not a public
     *            API: a Settings app that does not know the key opens the page at its top.
     */
    private void open(String action, String key) {
        try {
            Intent page = new Intent(action);
            if (key != null) page.putExtra(":settings:fragment_args_key", key);
            startActivity(page);
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private int dp(float v) {
        return ui.dp(v);
    }

    private LinearLayout.LayoutParams wrap(int top) {
        return ui.wrap(top);
    }

    /** The guide's words, for the device the app is now (Device.words). */
    private CharSequence words(CharSequence s) {
        return ui.words(s);
    }

    private TextView text(LinearLayout parent, CharSequence s, float sp, int color) {
        TextView t = ui.text(parent, s, sp, color, parent == body ? dp(12) : 0);
        return t;
    }

    /** A line of the checks: a mark in the colour of the verdict, what was checked, the finding. */
    private void item(int label, String finding, int color) {
        ui.check(body, getText(label), finding, color);
    }

    /** As {@link #item(int, String, int)}, with the verdict named so the mark never follows colour. */
    private void item(int label, String finding, int color, Ui.Verdict verdict) {
        ui.check(body, getText(label), finding, color, verdict);
    }

    private void code(String s) {
        ui.code(body, s);
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        flat(b);
        b.setOnClickListener(click);
        parent.addView(b, wrap(dp(10)));
        return b;
    }

    private void primary(Button b) {
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(24), dp(12), dp(24), dp(12));
        GlassSurface.apply(b, GlassSurface.Style.PRIMARY);
    }

    private void flat(Button b) {
        b.setAllCaps(false);
        b.setTextColor(0xE6FFFFFF);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        GlassSurface.apply(b, GlassSurface.Style.ACTION);
    }
}
