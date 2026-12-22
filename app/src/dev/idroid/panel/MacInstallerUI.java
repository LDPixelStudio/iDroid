// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Experimental opt-in bridge to macOS native installer UI. */
final class MacInstallerUI {
    private static final String ENABLED="mac_native_installer";
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private MacInstallerUI() {}
    static boolean enabled(Context c) { return c.getSharedPreferences("panel",Context.MODE_PRIVATE).getBoolean(ENABLED,false); }
    private static void save(Context c, boolean on) {c.getSharedPreferences("panel",Context.MODE_PRIVATE).edit().putBoolean(ENABLED,on).apply();}
    static void setEnabled(Activity a, boolean on) {save(a,on);message(a,on?R.string.mac_install_enable_help:R.string.mac_install_disable_help);}
    static boolean supported(String name) {
        if(name==null || name.isEmpty() || name.startsWith(".") || name.getBytes(StandardCharsets.UTF_8).length>220) return false;
        for(int i=0;i<name.length();i++) {
            char c=name.charAt(i);
            if(c=='/' || c=='\\' || c==':' || Character.isISOControl(c)) return false;
            if(Character.isSurrogate(c) && (!Character.isHighSurrogate(c) || ++i>=name.length() || !Character.isLowSurrogate(name.charAt(i)))) return false;
        }
        String low=name.toLowerCase(Locale.ROOT);
        return low.endsWith(".dmg")||low.endsWith(".pkg")||low.endsWith(".xip");
    }
    static boolean registered(File root) {return Files.isRegularFile(new File(root,"usr/libexec/idroid-mac-install").toPath(),LinkOption.NOFOLLOW_LINKS);}
    static void registerJob(Context c,File root,boolean enable) {
        if(!enable && !registered(root)) return;
        File helper=new File(c.getApplicationInfo().nativeLibraryDir,"libmacinstalljob.so");
        if(!helper.isFile()) return;
        try {
            Process p=new ProcessBuilder(helper.getPath(),root.getPath(),enable?"on":"off")
                    .redirectErrorStream(true).redirectOutput(new File(root.getParentFile(),"mac-install-job.log")).start();
            if(!BootWait.exited(p,12)){p.destroyForcibly();android.util.Log.w("MacInstallerUI","registration timeout");}
            else if(p.exitValue()!=0) android.util.Log.w("MacInstallerUI","registration unavailable");
        } catch(IOException e) {android.util.Log.w("MacInstallerUI","registration unavailable");}
        catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
    private static void message(Activity a,int body) {
        if(!a.isFinishing()&&!a.isDestroyed()) Dialogs.builder(a).setTitle(R.string.mac_install_title).setMessage(body).setPositiveButton(android.R.string.ok,null).show();
    }
    private static void enablePrompt(Activity a) {
        Dialogs.builder(a).setTitle(R.string.mac_install_native).setMessage(R.string.mac_install_enable_help)
                .setPositiveButton(R.string.mac_install_activate,(d,w)->{save(a,true);a.recreate();})
                .setNegativeButton(android.R.string.cancel,null).show();
    }
    static void choose(Activity a) {
        if(!enabled(a)){enablePrompt(a);return;}
        if(BUSY.get()){message(a,R.string.mac_install_busy);return;}
        new Thread(()->{
            File downloads=IosFiles.macDownloads(a);
            String[] names=downloads==null?null:downloads.list((dir,name)->supported(name)
                    && Files.isRegularFile(new File(dir,name).toPath(),LinkOption.NOFOLLOW_LINKS));
            if(names!=null) Arrays.sort(names,String.CASE_INSENSITIVE_ORDER);
            a.runOnUiThread(()->{
                if(a.isFinishing()||a.isDestroyed()||Device.current(a)!=Device.MAC||!enabled(a))return;
                if(names==null||names.length==0){
                    Dialogs.builder(a).setTitle(R.string.mac_install_title).setMessage(R.string.mac_install_none)
                        .setPositiveButton(R.string.mac_import_title,(d,w)->MacFileImport.pick(a))
                        .setNegativeButton(android.R.string.cancel,null).show();return;
                }
                Dialogs.builder(a).setTitle(R.string.mac_install_title)
                    .setMessage(R.string.mac_install_pick).setItems(names,(d,w)->confirm(a,names[w]))
                    .setNegativeButton(android.R.string.cancel,null).show();
            });
        },"mac-installer-list").start();
    }
    static void confirm(Activity a,String name) {
        if(!enabled(a)){enablePrompt(a);return;}
        if(!supported(name)||Device.current(a)!=Device.MAC)return;
        Dialogs.builder(a).setTitle(R.string.mac_install_title)
            .setMessage(a.getString(R.string.mac_install_confirm,name))
            .setPositiveButton(R.string.mac_install_open,(d,w)->open(a,name))
            .setNegativeButton(android.R.string.cancel,null).show();
    }
    private static void open(Activity a,String name) {
        if(!BUSY.compareAndSet(false,true)){message(a,R.string.mac_install_busy);return;}
        Dialogs.Modal progress=Dialogs.builder(a).setTitle(R.string.mac_install_title)
                .setMessage(R.string.mac_install_busy).setCancelable(false).show();
        new Thread(()->{
            int result=R.string.mac_install_unavailable;
            boolean requested=false;
            try {
                int generation=Kernel.generation();
                File downloads=IosFiles.macDownloads(a);
                if(enabled(a)&&Device.current(a)==Device.MAC&&downloads!=null&&supported(name)
                        &&Files.isRegularFile(new File(downloads,name).toPath(),LinkOption.NOFOLLOW_LINKS)
                        &&Kernel.probeRunningMacPanelSpec(a)!=null&&generation==Kernel.generation()) {
                    try(HostSocket socket=HostSocket.connect(new File(Device.MAC.home(a),"root/Users/darwin/Library/.idroid-install-ui"))) {
                        if(enabled(a)&&generation==Kernel.generation()&&Device.current(a)==Device.MAC) {
                            socket.setSoTimeout(12000);
                            byte[] n=name.getBytes(StandardCharsets.UTF_8);
                            DataOutputStream out=new DataOutputStream(socket.getOutputStream());
                            requested=true;
                            out.writeByte('I');out.writeShort(n.length);out.write(n);out.flush();
                            int answer=socket.getInputStream().read();
                            result=answer=='O'?R.string.mac_install_requested:answer=='N'?R.string.mac_install_invalid:
                                   answer=='E'?R.string.mac_install_failed:R.string.mac_install_unknown;
                        }
                    }
                }
            } catch(IOException|RuntimeException e) {result=requested?R.string.mac_install_unknown:R.string.mac_install_unavailable;}
            finally {BUSY.set(false);}
            final int status=result;
            a.runOnUiThread(()->{
                if(a.isFinishing()||a.isDestroyed()){Toast.makeText(a.getApplicationContext(),status,Toast.LENGTH_LONG).show();return;}
                if(progress.isShowing())progress.dismiss();
                Dialogs.Builder d=Dialogs.builder(a).setTitle(R.string.mac_install_title).setMessage(status);
                if(status==R.string.mac_install_requested||status==R.string.mac_install_unknown)
                    d.setPositiveButton(R.string.mac_install_return,(x,w)->{
                        a.startActivity(new Intent(a,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
                        a.finish();
                    }).setNegativeButton(android.R.string.ok,null);
                else d.setPositiveButton(android.R.string.ok,null);
                d.show();
            });
        },"mac-installer-open").start();
    }
}
