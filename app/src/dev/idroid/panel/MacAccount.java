// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.Arrays;

/** The personal fork's offline editor for the seeded local Mac user. No credentials in preferences,
 * saved UI state, logs, command arguments, or files outside the guest's account database. */
final class MacAccount {
    static final int BUSY = 6, UNCONFIRMED = 7;
    private static final java.util.concurrent.atomic.AtomicBoolean updating = new java.util.concurrent.atomic.AtomicBoolean();

    private MacAccount() {}

    static boolean available(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libmacaccount.so").isFile();
    }

    private static EditText field(Activity a, Ui ui, LinearLayout body, int hint, boolean secret) {
        EditText edit = new EditText(a);
        edit.setTextColor(ui.textPrimary);
        edit.setHintTextColor(ui.textSecondary);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setSaveEnabled(false);
        edit.setFreezesText(false);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | (secret
                ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_CAP_WORDS));
        edit.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_NEXT);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        GlassSurface.apply(edit, GlassSurface.Style.FIELD);
        edit.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = ui.dp(10);
        body.addView(edit, lp);
        return edit;
    }

    static void show(Activity a, Ui ui) {
        if (updating.get()) {
            Toast.makeText(a, R.string.mac_account_busy, Toast.LENGTH_LONG).show();
            return;
        }
        if (!available(a) || !Device.MAC.installed(a)) {
            Toast.makeText(a, R.string.mac_account_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(10));
        body.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        EditText display = field(a, ui, body, R.string.mac_account_name, false);
        EditText current = field(a, ui, body, R.string.mac_account_current, true);
        EditText next = field(a, ui, body, R.string.mac_account_new, true);
        EditText repeat = field(a, ui, body, R.string.mac_account_repeat, true);
        Dialogs.Modal dialog = Dialogs.builder(a)
                .setTitle(R.string.mac_account_title)
                .setMessage(R.string.mac_account_explanation)
                .setView(body)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        if (dialog.getWindow() != null)
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(ignored -> {
            current.getText().clear(); next.getText().clear(); repeat.getText().clear();
        });
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = display.getText().toString().trim();
            String old = current.getText().toString();
            String password = next.getText().toString();
            if (name.isEmpty() && password.isEmpty()) {
                display.setError(a.getString(R.string.mac_account_nothing)); return;
            }
            if (name.codePointCount(0, name.length()) > 80) {
                display.setError(a.getString(R.string.mac_account_bad_name)); return;
            }
            if (old.isEmpty()) {
                current.setError(a.getString(R.string.mac_account_current)); return;
            }
            if (!password.isEmpty() && (password.codePointCount(0, password.length()) < 8 || password.equals(old))) {
                next.setError(a.getString(R.string.mac_account_bad_password)); return;
            }
            if (!password.equals(repeat.getText().toString())) {
                repeat.setError(a.getString(R.string.mac_account_mismatch)); return;
            }
            if (!updating.compareAndSet(false, true)) return;
            Context context = a.getApplicationContext();
            dialog.dismiss();
            // The Kernel method owns the device lifecycle lock and rechecks every precondition.
            new Thread(() -> {
                int result;
                try { result = Kernel.updateMacAccount(context, name, old, password); }
                finally { updating.set(false); }
                a.runOnUiThread(() -> {
                    int message = result == 0 ? R.string.mac_account_success
                            : result == 2 ? R.string.mac_account_invalid
                            : result == 3 ? R.string.mac_account_wrong
                            : result == 8 ? R.string.mac_account_srp_mismatch
                            : result == 4 ? R.string.mac_account_unsupported
                            : result == BUSY ? R.string.mac_account_busy
                            : result == UNCONFIRMED ? R.string.mac_account_unconfirmed
                            : R.string.mac_account_failure;
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                });
            }, "mac-account").start();
        });
    }

    // Only Kernel calls this while holding its lock. Keep error output out of logs.
    static int apply(Context c, String name, String old, String password) {
        Process process = null;
        byte[] payload = null;
        try {
            JSONObject json = new JSONObject();
            json.put("displayName", name);
            json.put("currentPassword", old);
            json.put("newPassword", password);
            payload = json.toString().getBytes(StandardCharsets.UTF_8);
            File executable = new File(c.getApplicationInfo().nativeLibraryDir, "libmacaccount.so");
            File root = new File(Device.MAC.home(c), "root");
            process = new ProcessBuilder(executable.getPath(), root.getPath())
                    .redirectErrorStream(true).start();
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(payload);
            }
            Arrays.fill(payload, (byte)0);
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor();
                return UNCONFIRMED;
            }
            return process.exitValue();
        } catch (Exception e) {
            if (process != null) {
                process.destroyForcibly();
                try { process.waitFor(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            return UNCONFIRMED;
        } finally {
            if (payload != null) Arrays.fill(payload, (byte)0);
        }
    }
}
