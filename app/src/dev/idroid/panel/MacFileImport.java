// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.widget.Toast;
import android.system.Os;
import android.system.ErrnoException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only an explicit SAF file selection, no network listener, no software execution. */
final class MacFileImport {
    private static final int PICK=0x4d46;
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private MacFileImport() {}

    static void pick(Activity a) {
        if (BUSY.get()) { toast(a,R.string.mac_import_busy); return; }
        if (IosFiles.macDownloads(a)==null) { toast(a,R.string.mac_import_unavailable); return; }
        try {
            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK);
        } catch (ActivityNotFoundException e) { toast(a,R.string.mac_import_failed); }
    }
    static void picked(Activity a,int request,int result,Intent data) {
        if(request!=PICK || result!=Activity.RESULT_OK || data==null) return;
        Uri uri=data.getData();
        if(uri==null || !"content".equals(uri.getScheme()) || Device.current(a)!=Device.MAC) return;
        if(!BUSY.compareAndSet(false,true)){toast(a,R.string.mac_import_busy);return;}
        AtomicBoolean stop=new AtomicBoolean();
        Dialogs.Modal modal=Dialogs.builder(a).setTitle(R.string.mac_import_title)
                .setMessage(a.getString(R.string.mac_import_progress,""))
                .setNegativeButton(android.R.string.cancel,(d,w)->stop.set(true))
                .setOnCancelListener(d->stop.set(true)).show();
        // Keep permission to the selected source while the Activity lives. If Android
        // revokes it the stream fails and private staging is discarded.
        new Thread(()->{
            MacImportCopy.Result imported=null;
            long length=-1;
            String name=null;
            try(Cursor c=a.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
                if(c!=null&&c.moveToFirst()) {
                    if(!c.isNull(0)) name=c.getString(0);
                    if(!c.isNull(1)) length=c.getLong(1);
                }
            } catch(RuntimeException ignored) {}
            try(InputStream in=a.getContentResolver().openInputStream(uri)) {
                final long total=length;
                final long[] last={0};
                imported=MacImportCopy.transfer(in,total,name,a.getFilesDir(),a.getFilesDir(),
                        Device.MAC.home(a),stop,bytes->{
                            long now=android.os.SystemClock.elapsedRealtime();
                            if(now-last[0]<500) return;
                            last[0]=now;
                            String amount=android.text.format.Formatter.formatFileSize(a,bytes);
                            if(total>=0) amount+=" / "+android.text.format.Formatter.formatFileSize(a,total);
                            String label=a.getString(R.string.mac_import_progress,amount);
                            a.runOnUiThread(()->{if(modal.isShowing()&&!a.isFinishing()&&!a.isDestroyed())modal.setMessage(label);});
                        },stage->{
                            // Treat imported content as untrusted, not as an already approved Mac download.
                            String q="0081;"+Long.toHexString(System.currentTimeMillis()/1000)+";iDroid;"+UUID.randomUUID();
                            try { Os.setxattr(stage.toString(),"user.com.apple.quarantine",q.getBytes(StandardCharsets.UTF_8),0); }
                            catch(ErrnoException e) {throw new IOException("cannot mark imported file",e);}
                        });
            } catch(IOException|RuntimeException error) {
                // Do not log paths, names, contents or checksums; only a non-sensitive error class.
                android.util.Log.w("MacFileImport",error.getClass().getSimpleName());
                if(error instanceof java.nio.file.FileSystemException) {
                    String reason=((java.nio.file.FileSystemException)error).getReason();
                    if(reason!=null && (reason.equals("Cross-device link")||reason.equals("Permission denied")||reason.equals("Operation not permitted"))) android.util.Log.w("MacFileImport",reason);
                }
            } finally {BUSY.set(false);}
            MacImportCopy.Result done=imported;
            if(done!=null) a.getContentResolver().notifyChange(
                    DocumentsContract.buildChildDocumentsUri(IosFiles.AUTHORITY,IosFiles.MAC_DOWNLOADS+":"),null,false);
            a.runOnUiThread(()->{
                if(a.isFinishing()||a.isDestroyed()){
                    if(done!=null) Toast.makeText(a.getApplicationContext(),a.getString(R.string.mac_import_success,done.name,done.hash),Toast.LENGTH_LONG).show();
                    return;
                }
                if(modal.isShowing()) modal.dismiss();
                if(done==null){toast(a,stop.get()?R.string.mac_import_cancelled:R.string.mac_import_failed);return;}
                Dialogs.builder(a).setTitle(R.string.mac_import_title)
                        .setMessage(a.getString(R.string.mac_import_success,done.name,done.hash))
                        .setNeutralButton(R.string.mac_import_copy_hash,(d,w)->{
                            ClipboardManager clip=(ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE);
                            if(clip!=null)clip.setPrimaryClip(ClipData.newPlainText("SHA-256",done.hash));
                        })
                        .setPositiveButton(MacInstallerUI.supported(done.name) ? R.string.mac_install_open : R.string.files_mac_downloads,(d,w)->{
                            if(MacInstallerUI.supported(done.name)) MacInstallerUI.confirm(a,done.name);
                            else MacApps.downloads(a);
                        })
                        .setNegativeButton(android.R.string.ok,null).show();
            });
        },"mac-file-import").start();
    }
    private static void toast(Activity a,int message){Toast.makeText(a,message,Toast.LENGTH_LONG).show();}
}
