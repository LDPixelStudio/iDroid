// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** One explicitly started, private-network-only browser session. No raw panel port or cloud service. */
final class WebDesktopHttp implements Closeable {
    interface Backend {
        byte[] frame();
        boolean input(String command);
        void release(); default void tick() {}
    }
    private final ServerSocket server;
    private final Backend backend;
    private final String origin, prefix, pin; private InetAddress paired; private int failedPairs;
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final Semaphore slots = new Semaphore(3);
    private volatile boolean closed;
    private volatile long lastContact = System.nanoTime();
    private final Set<Socket> clients=Collections.synchronizedSet(new HashSet<>());
    private final long created=System.nanoTime();
    private final BooleanSupplier valid;
    private final Runnable ended;
    WebDesktopHttp(InetAddress address, Backend backend, BooleanSupplier valid, Runnable ended) throws IOException {
        byte[] random=new byte[16]; new SecureRandom().nextBytes(random);
        StringBuilder token=new StringBuilder(); for(byte b:random) token.append(String.format(Locale.ROOT,"%02x",b&255));
        prefix="/"+token; pin=String.format(Locale.ROOT,"%06d",new SecureRandom().nextInt(1000000));
        this.backend=backend; this.valid=valid; this.ended=ended;
        server=new ServerSocket(); server.bind(new InetSocketAddress(address,0),4); server.setSoTimeout(1000);
        origin="http://"+address.getHostAddress()+":"+server.getLocalPort();
    }
    String url(){return origin+"/";} String pin(){return pin;}
    void start(){new Thread(this::accept,"web-desktop-accept").start();}
    boolean active(){return !closed;}
    private void accept(){
        try{
            while(!closed&&valid.getAsBoolean()){
                backend.tick(); long now=System.nanoTime();
                if(now-created>TimeUnit.HOURS.toNanos(2)||now-lastContact>TimeUnit.MINUTES.toNanos(5))break;
                try{
                    Socket s=server.accept();
                    if(!slots.tryAcquire()){s.close();continue;}
                    s.setSoTimeout(3000);clients.add(s);
                    workers.execute(()->{try(Socket c=s){handle(c);}catch(IOException|RuntimeException ignored){}finally{clients.remove(s);slots.release();}});
                }catch(SocketTimeoutException ignored){}
            }
        }catch(IOException ignored){}
        finally{close();ended.run();}
    }
    private static String line(InputStream in,int max)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        while(b.size()<max){int c=in.read();if(c<0)throw new EOFException();if(c=='\n'){byte[] v=b.toByteArray();if(v.length==0||v[v.length-1]!='\r')throw new IOException("invalid line");return new String(v,0,v.length-1,StandardCharsets.US_ASCII);}b.write(c);}
        throw new IOException("line too long");
    }
    private void handle(Socket s)throws IOException{
        InputStream in=new BufferedInputStream(s.getInputStream()); OutputStream out=s.getOutputStream();
        String[] parts=line(in,2048).split(" ",-1);
        if(parts.length!=3||!parts[2].startsWith("HTTP/1.")){reply(out,400,"text/plain",new byte[0]);return;}
        Map<String,String> headers=new HashMap<>();
        boolean end=false;
        for(int i=0;i<32;i++){String l=line(in,2048);if(l.isEmpty()){end=true;break;}int c=l.indexOf(':');if(c<1){reply(out,400,"text/plain",new byte[0]);return;}String k=l.substring(0,c).toLowerCase(Locale.ROOT);
            if(headers.put(k,l.substring(c+1).trim())!=null){reply(out,400,"text/plain",new byte[0]);return;}}
        if(!end||headers.containsKey("transfer-encoding")||!origin.substring(7).equals(headers.get("host"))){reply(out,403,"text/plain",new byte[0]);return;}
        String path=parts[1],method=parts[0];
        if(closed||!valid.getAsBoolean()){
            reply(out,404,"text/plain",new byte[0]);return;}
        String site=headers.get("sec-fetch-site");
        if(site!=null&&!site.equals("same-origin")&&!site.equals("none")){reply(out,403,"text/plain",new byte[0]);return;}
                if("GET".equals(method)&&path.equals("/")){
            reply(out,200,"text/html; charset=utf-8",PAIR_PAGE.getBytes(StandardCharsets.UTF_8));return;
        }
        if("POST".equals(method)&&path.equals("/pair")){
            if(!origin.equals(headers.get("origin"))||!"application/octet-stream".equals(headers.get("content-type"))||!"6".equals(headers.get("content-length"))){reply(out,403,"text/plain",new byte[0]);return;}
            byte[] data=new byte[6];new DataInputStream(in).readFully(data);
            if(!pair(s.getInetAddress(),new String(data,StandardCharsets.US_ASCII))){reply(out,403,"text/plain",new byte[0]);return;}
            lastContact=System.nanoTime();reply(out,200,"text/plain", (prefix+"/").getBytes(StandardCharsets.US_ASCII));return;
        }
        if(!path.startsWith(prefix+"/")||!paired(s.getInetAddress())){reply(out,404,"text/plain",new byte[0]);return;}
        if("GET".equals(method)&&path.equals(prefix+"/")){
            lastContact=System.nanoTime();reply(out,200,"text/html; charset=utf-8",PAGE.getBytes(StandardCharsets.UTF_8));return;
        }
        if("GET".equals(method)&&path.equals(prefix+"/frame")){
            lastContact=System.nanoTime();byte[] frame=backend.frame();
            reply(out,frame==null?204:200,"image/jpeg",frame==null?new byte[0]:frame);return;
        }
        if("POST".equals(method)&&path.equals(prefix+"/input")){
            if(!origin.equals(headers.get("origin"))||!"application/octet-stream".equals(headers.get("content-type"))){
                reply(out,403,"text/plain",new byte[0]);return;}
            int n; try{n=Integer.parseInt(headers.getOrDefault("content-length","-1"));}catch(NumberFormatException e){n=-1;}
            if(n<1||n>128){reply(out,400,"text/plain",new byte[0]);return;}
            byte[] data=new byte[n];new DataInputStream(in).readFully(data);
            String command=new String(data,StandardCharsets.US_ASCII);
            if(!validInput(command)||!backend.input(command)){reply(out,400,"text/plain",new byte[0]);return;}
            lastContact=System.nanoTime();reply(out,204,"text/plain",new byte[0]);return;
        }
        reply(out,404,"text/plain",new byte[0]);
    }
    private synchronized boolean pair(InetAddress peer,String code){
        if(paired!=null)return false;
        if(failedPairs>=5)return false;
        if(!pin.equals(code)){failedPairs++;return false;}
        paired=peer;return true;
    }
    private synchronized boolean paired(InetAddress peer){return paired!=null&&paired.equals(peer);}
    private static final String PAIR_PAGE="<!doctype html><html lang='fr'><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>iDroid Desktop</title><style>body{background:#121822;color:#eee;font:16px system-ui;display:grid;place-items:center;height:100vh;margin:0}form{background:#202b39;border-radius:20px;padding:32px;max-width:380px}input,button{font:inherit;padding:12px;border-radius:8px}input{width:90%}button{margin-top:12px;background:#4169a1;color:#fff;border:0}</style><form><h1>iDroid Desktop</h1><p>Saisis le code à six chiffres affiché sur ton téléphone.</p><input id='pin' required inputmode='numeric' maxlength='6' pattern='[0-9]{6}' autocomplete='off'><button>Connecter</button><p id='status'></p></form><script>document.querySelector('form').onsubmit=async e=>{e.preventDefault();let p=document.querySelector('#pin').value;if(!/^[0-9]{6}$/.test(p))return;let r=await fetch('/pair',{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:p});if(r.ok)location.replace(await r.text());else document.querySelector('#status').textContent='Code invalide ou session verrouillée. Relance le mode sur le téléphone après cinq échecs.';};</script></html>";
    static boolean validInput(String command){
        if(command.equals("R"))return true;
        String[] p=command.split(" ",-1);
        try{
            if(p.length==4&&p[0].equals("P")){int m=Integer.parseInt(p[1]);float x=Float.parseFloat(p[2]),y=Float.parseFloat(p[3]);return m>=0&&m<=31&&x>=0f&&x<=1f&&y>=0f&&y<=1f;}
            if(p.length==3&&p[0].equals("K")){int k=Integer.parseInt(p[1]);return ((k>=4&&k<=115)||(k>=224&&k<=231))&&(p[2].equals("0")||p[2].equals("1"));}
            if(p.length==3&&p[0].equals("T")){int k=Integer.parseInt(p[1]);return k>=4&&k<=56&&(p[2].equals("0")||p[2].equals("1"));}
            if(p.length==3&&p[0].equals("W")){float y=Float.parseFloat(p[1]),x=Float.parseFloat(p[2]);return y>=-10&&y<=10&&x>=-10&&x<=10;}
        }catch(NumberFormatException ignored){}
        return false;
    }
    private static void reply(OutputStream out,int code,String type,byte[] content)throws IOException{
        String status=code==200?"OK":code==204?"No Content":code==403?"Forbidden":code==404?"Not Found":"Bad Request";
        String h="HTTP/1.1 "+code+" "+status+"\r\nContent-Type: "+type+"\r\nContent-Length: "+content.length+"\r\nConnection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nContent-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));out.write(content);out.flush();
    }
    @Override public synchronized void close(){
        if(closed)return;closed=true;try{server.close();}catch(IOException ignored){}
        synchronized(clients){for(Socket s:clients)try{s.close();}catch(IOException ignored){}}
        workers.shutdownNow();backend.release();
    }
    // Browser input is limited to this session's Mac panel; no shell, file access or clipboard.
    static String browserPage() { return PAGE; }
    private static final String PAGE =
        "<!doctype html><html lang=\"fr\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n" +
        "<title>iDroid Desktop</title><style>*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;overflow:hidden}body{background:#10131a;color:#eee;font:14px system-ui;display:flex;flex-direction:column}header{flex:0 0 48px;display:flex;align-items:center;justify-content:space-between;padding:0 20px;background:#191e27}button{background:#324861;color:white;border:0;border-radius:8px;padding:8px 14px}main{position:relative;flex:1;min-width:0;min-height:0;width:100%;display:flex;align-items:center;justify-content:center;overflow:hidden;background:#000;outline:none;touch-action:none}main:fullscreen{width:100vw;height:100vh;flex:none}img{display:block;width:100%;height:100%;object-fit:contain;user-select:none;outline:none;pointer-events:none}#hint{color:#aab8ca}#notice{position:absolute;bottom:16px;left:50%;transform:translateX(-50%);background:#292c35;color:white;border-radius:8px;padding:8px 14px;max-width:90%;font-size:13px;text-align:center;pointer-events:none;display:none}</style>\n" +
        "<header><b>iDroid · macOS Desktop</b><span id=\"hint\">Connexion locale…</span><button id=\"full\">Plein écran</button></header><main id=\"stage\" tabindex=\"0\" aria-label=\"Bureau macOS interactif\"><img id=\"screen\" draggable=\"false\" alt=\"Bureau macOS\"><span id=\"notice\" role=\"status\"></span></main>\n" +
        "<script>\n" +
        "const s=document.querySelector('#screen'),stage=document.querySelector('#stage'),h=document.querySelector('#hint'),notice=document.querySelector('#notice');\n" +
        "let objectUrl=null,active=true,q=[],sending=false,drag=false,noticeTimer=0,imageW=0,imageH=0;s.onload=()=>{imageW=s.naturalWidth;imageH=s.naturalHeight};const typedCodes=new Set();\n" +
        "function warn(msg){notice.textContent=msg;notice.style.display='block';clearTimeout(noticeTimer);noticeTimer=setTimeout(()=>notice.style.display='none',4500);}\n" +
        "async function frame(){let failures=0;while(active){try{let r=await fetch('frame',{cache:'no-store'});if(r.status===404){h.textContent='Session terminée';active=false;break;}failures=0;if(r.ok&&r.status!==204){let b=await r.blob();let u=URL.createObjectURL(b);let old=objectUrl;objectUrl=u;s.src=u;if(old)URL.revokeObjectURL(old);h.textContent='Connecté · USB local';}else h.textContent='En attente du bureau…';}catch(e){h.textContent='Connexion interrompue';if(++failures>=15){warn('Session fermée : relance le bureau navigateur sur le téléphone.');active=false;break;}}await new Promise(r=>setTimeout(r,80));}}\n" +
        "function put(v){if(!active)return;if(v.startsWith('P ')&&q.length&&q[q.length-1].startsWith('P ')&&q[q.length-1].split(' ')[1]===v.split(' ')[1])q[q.length-1]=v;else if(q.length<96)q.push(v);else{q=['R'];warn('Commandes trop rapides, réessaie.');}flush();}\n" +
        "async function flush(){if(sending)return;sending=true;try{while(q.length&&active){let v=q.shift(),r=await fetch('input',{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:v});if(!r.ok)throw Error('input');}}catch(e){q=[];typedCodes.clear();warn('Commande non transmise. Clique dans le bureau puis réessaie.');try{await fetch('input',{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:'R'});}catch(_){}}finally{sending=false;}}\n" +
        "function contentRect(r,w,h){if(!r.width||!r.height||!w||!h)return null;let k=Math.min(r.width/w,r.height/h),cw=w*k,ch=h*k;return {left:r.left+(r.width-cw)/2,top:r.top+(r.height-ch)/2,width:cw,height:ch};}\n" +
        "function ptr(e,b,clamp){let r=contentRect(s.getBoundingClientRect(),imageW||s.naturalWidth,imageH||s.naturalHeight);if(!r)return false;let x=(e.clientX-r.left)/r.width,y=(e.clientY-r.top)/r.height;if(!clamp&&(x<0||x>1||y<0||y>1))return false;put('P '+b+' '+Math.max(0,Math.min(1,x)).toFixed(5)+' '+Math.max(0,Math.min(1,y)).toFixed(5));return true;}\n" +
        "stage.onpointerdown=e=>{e.preventDefault();stage.focus({preventScroll:true});if(ptr(e,e.buttons,false)){drag=true;try{stage.setPointerCapture(e.pointerId)}catch(_){}}};\n" +
        "stage.onpointermove=e=>{if(!e.buttons||drag)ptr(e,e.buttons,drag)};stage.onpointerup=e=>{if(drag)ptr(e,e.buttons,true);drag=false;};stage.onpointercancel=e=>{drag=false;put('R')};stage.oncontextmenu=e=>e.preventDefault();\n" +
        "stage.addEventListener('wheel',e=>{e.preventDefault();put('W '+Math.max(-10,Math.min(10,-e.deltaY/100))+' '+Math.max(-10,Math.min(10,-e.deltaX/100)))},{passive:false});\n" +
        "const keys={Enter:40,NumpadEnter:40,Escape:41,Backspace:42,Tab:43,Space:44,Minus:45,Equal:46,BracketLeft:47,BracketRight:48,Backslash:49,Semicolon:51,Quote:52,Backquote:53,Comma:54,Period:55,Slash:56,CapsLock:57,Insert:73,Home:74,PageUp:75,Delete:76,End:77,PageDown:78,ArrowRight:79,ArrowLeft:80,ArrowDown:81,ArrowUp:82,ControlLeft:224,ShiftLeft:225,AltLeft:226,MetaLeft:227,ControlRight:228,ShiftRight:229,AltRight:230,MetaRight:231};\n" +
        "function usage(c){if(/^Key[A-Z]$/.test(c))return c.charCodeAt(3)-65+4;if(/^Digit[0-9]$/.test(c))return c==='Digit0'?39:Number(c[5])+29;if(/^F([1-9]|1[0-2])$/.test(c))return Number(c.slice(1))+57;return keys[c]||0;}\n" +
        "function asciiKey(k){if(k.length!==1)return null;if(/[a-z]/.test(k))return [k.charCodeAt(0)-97+4,0];if(/[A-Z]/.test(k))return [k.charCodeAt(0)-65+4,1];let digits='1234567890',shifted='!@#$%^&*()',i=digits.indexOf(k);if(i>=0)return [30+i,0];i=shifted.indexOf(k);if(i>=0)return [30+i,1];let normal=[' ','-','=','[',']',String.fromCharCode(92),';',String.fromCharCode(39),String.fromCharCode(96),',','.','/'],upper=[' ','_','+','{','}','|',':','\"','~','<','>','?'],codes=[44,45,46,47,48,49,51,52,53,54,55,56];i=normal.indexOf(k);if(i>=0)return [codes[i],0];i=upper.indexOf(k);if(i>=0)return [codes[i],1];return null;}\n" +
        "function focused(){return document.fullscreenElement===stage||document.activeElement===stage;}\n" +
        "function key(e,down){if(!focused())return;if(e.key==='Escape'&&document.fullscreenElement===stage)return;let k=usage(e.code)||(e.key==='Enter'?40:0);if(!down&&typedCodes.has(e.code)){typedCodes.delete(e.code);e.preventDefault();return;}let altGr=e.getModifierState&&e.getModifierState('AltGraph');let plain=(!e.ctrlKey&&!e.metaKey&&!e.altKey)||altGr;let text=plain?asciiKey(e.key):null;if(down&&text){e.preventDefault();typedCodes.add(e.code);put('T '+text[0]+' '+text[1]);return;}if(!k)return;e.preventDefault();if(!e.repeat)put('K '+k+' '+(down?1:0));}\n" +
        "document.addEventListener('keydown',e=>key(e,true),true);document.addEventListener('keyup',e=>key(e,false),true);window.addEventListener('blur',()=>{typedCodes.clear();drag=false;put('R')});document.addEventListener('visibilitychange',()=>{if(document.hidden){typedCodes.clear();drag=false;put('R')}});\n" +
        "document.querySelector('#full').onclick=async()=>{try{await stage.requestFullscreen();stage.focus({preventScroll:true});}catch(e){stage.focus({preventScroll:true});warn('Plein écran indisponible dans ce navigateur.');}};document.addEventListener('fullscreenchange',()=>{if(document.fullscreenElement===stage)stage.focus({preventScroll:true})});frame();\n" +
        "</script></html>";
}
