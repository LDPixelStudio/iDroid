// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.graphics.Bitmap;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.util.*;
import android.os.SystemClock;

/** Remote view of the existing private Mac panel, only over an explicitly enabled USB network. */
final class WebDesktop implements WebDesktopHttp.Backend {
    private static WebDesktop selected;
    private final Context app;
    private final InetAddress address;
    private final int generation;
    private final WebDesktopHttp http;
    private volatile byte[] jpeg;
    private volatile HostSocket panel;
    private volatile boolean closed;
    private final Set<Integer> held = new HashSet<>();
    private float lastX,lastY;
    private volatile long inputAt;
    private WebDesktop(Context ctx,InetAddress addr) throws IOException{
        app=ctx.getApplicationContext();address=addr;generation=Kernel.generation();
        http=new WebDesktopHttp(addr,this,this::valid,()->end(this));
    }
    static synchronized boolean active(){return selected!=null&&!selected.closed;}
    static synchronized String url(){return active()?selected.http.url():null;} static synchronized String pin(){return active()?selected.http.pin():null;}
    static synchronized String start(Context c)throws IOException{
        if(active())return selected.http.url();
        if(Device.current(c)!=Device.MAC||!Kernel.hasFirmware(c)||!DisplayLink.listening(PanelLink.socketPath(c).getPath()))
            throw new IOException("mac");
        InetAddress addr=usbAddress();
        if(addr==null)throw new IOException("usb");
        WebDesktop s=new WebDesktop(c,addr);selected=s;
        s.http.start();new Thread(s::frames,"web-desktop-panel").start();
        BackgroundService.refreshWebNotification();return s.http.url();
    }
    private static InetAddress usbAddress() throws SocketException{
        for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces())){
            String name=n.getName().toLowerCase(Locale.ROOT);
            if(!(name.startsWith("rndis")||name.startsWith("usb")||name.startsWith("ncm"))||!n.isUp())continue;
            for(InetAddress a:Collections.list(n.getInetAddresses()))
                if(a instanceof Inet4Address&&a.isSiteLocalAddress())return a;
        }
        return null;
    }
    private boolean valid(){
        if(closed||Device.current(app)!=Device.MAC||generation!=Kernel.generation())return false;
        try{return address.equals(usbAddress());}catch(SocketException e){return false;}
    }
    static synchronized void stop(){WebDesktop s=selected;selected=null;if(s!=null){s.shutdown();BackgroundService.refreshWebNotification();}}
    private static synchronized void end(WebDesktop s){if(selected==s){selected=null;s.shutdown();BackgroundService.refreshWebNotification();}}
    private void shutdown(){closed=true;http.close();HostSocket p=panel;if(p!=null)try{p.close();}catch(IOException ignored){}jpeg=null;}
    @Override public byte[] frame(){return valid()?jpeg:null;}
    private void frames(){
        Bitmap bitmap=null,scaled=null;
        try(HostSocket p=HostSocket.connect(PanelLink.socketPath(app))){
            panel=p;p.setSoTimeout(0);
            DataInputStream in=new DataInputStream(p.getInputStream());byte[] header=new byte[16],rgba=null;
            long previous=0;
            while(valid()){
                in.readFully(header);
                ByteBuffer h=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);int tag=h.getInt(),w=h.getInt(),ht=h.getInt();h.getInt();
                if(tag==0x57504449){if(w==0)jpeg=null;continue;} // power
                if(tag==0x52534449||tag==0x4c4b4449||tag==0x4c474449||tag==0x56474449||tag==0x43474449||tag==0x45474449)continue;
                if(tag!=0x42464449||w<1||ht<1||w>4096||ht>4096||(long)w*ht>10000000)throw new IOException("unsupported panel frame");
                int bytes=w*ht*4;if(rgba==null||rgba.length!=bytes)rgba=new byte[bytes];in.readFully(rgba);
                long now=SystemClock.elapsedRealtime();if(now-previous<80)continue;previous=now;
                if(bitmap==null||bitmap.getWidth()!=w||bitmap.getHeight()!=ht){if(bitmap!=null)bitmap.recycle();bitmap=Bitmap.createBitmap(w,ht,Bitmap.Config.ARGB_8888);}
                bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba));
                // JPEG is the conservative first prototype, not a promise of 60fps.
                int target=Math.min(w,1280);scaled=target==w?bitmap:Bitmap.createScaledBitmap(bitmap,target,Math.max(1,ht*target/w),true);
                ByteArrayOutputStream out=new ByteArrayOutputStream(128*1024);
                if(scaled.compress(Bitmap.CompressFormat.JPEG,82,out))jpeg=out.toByteArray();
                if(scaled!=bitmap)scaled.recycle();scaled=null;
                if(inputAt!=0&&now-inputAt>3000)release();
            }
        }catch(IOException|RuntimeException ignored){}
        finally{if(scaled!=null&&scaled!=bitmap)scaled.recycle();if(bitmap!=null)bitmap.recycle();release();panel=null;end(this);}
    }
    private boolean send(ByteBuffer b){
        HostSocket p=panel;if(p==null)return false;
        try{p.getOutputStream().write(b.array());p.getOutputStream().flush();return true;}catch(IOException e){return false;}
    }
    private static ByteBuffer packet(int magic){return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(magic);}
    @Override public synchronized boolean input(String command){
        if(!valid()||panel==null||!WebDesktopHttp.validInput(command))return false;
        inputAt=SystemClock.elapsedRealtime();
        if(command.equals("R")){release();return true;}String[] q=command.split(" ");
        if(q[0].equals("P")){int mask=Integer.parseInt(q[1]);lastX=Float.parseFloat(q[2]);lastY=Float.parseFloat(q[3]);return send(packet(0x54504449).putInt(mask).putInt(1).putFloat(lastX).putFloat(lastY));}
        if(q[0].equals("W"))return send(packet(0x52434449).putFloat(Float.parseFloat(q[1])).putFloat(Float.parseFloat(q[2])).putInt(0).putInt(0));
        int usage=Integer.parseInt(q[1]);boolean down=q[2].equals("1");if(down)held.add(usage);else held.remove(usage);
        return send(packet(0x594b4449).putInt(7).putInt(usage).putInt(down?1:0).putInt(0));
    }
    @Override public void tick(){if(inputAt!=0&&SystemClock.elapsedRealtime()-inputAt>3000)release();}
    @Override public synchronized void release(){
        for(int k:held)send(packet(0x594b4449).putInt(7).putInt(k).putInt(0).putInt(0));held.clear();
        send(packet(0x54504449).putInt(0).putInt(1).putFloat(lastX).putFloat(lastY));inputAt=0;
    }
}
