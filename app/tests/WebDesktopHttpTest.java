package dev.idroid.panel;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
public final class WebDesktopHttpTest {
    static void expect(boolean b){if(!b)throw new AssertionError();}
    static String request(String base,String method,String path,String origin,String body)throws Exception{
        URL u=new URL(base);
        try(Socket s=new Socket(u.getHost(),u.getPort())){
            s.setSoTimeout(2000);String head=method+" "+path+" HTTP/1.1\r\nHost: "+u.getAuthority()+"\r\n";
            if(body!=null)head+="Origin: "+origin+"\r\nContent-Type: application/octet-stream\r\nContent-Length: "+body.length()+"\r\n";
            head+="Connection: close\r\n\r\n";
            s.getOutputStream().write((head+(body==null?"":body)).getBytes(StandardCharsets.US_ASCII));
            ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=s.getInputStream().read(b))>=0)data.write(b,0,n);
            return data.toString("UTF-8");
        }
    }
    public static void main(String[] args)throws Exception{
        AtomicInteger calls=new AtomicInteger(),releases=new AtomicInteger();
        WebDesktopHttp.Backend backend=new WebDesktopHttp.Backend(){
            public byte[] frame(){return new byte[]{1,2,3};}
            public boolean input(String v){calls.incrementAndGet();return true;}
            public void release(){releases.incrementAndGet();}
        };
        try(WebDesktopHttp server=new WebDesktopHttp(InetAddress.getByName("127.0.0.1"),backend,()->true,()->{})){
            server.start();String base=server.url(),origin=base.substring(0,base.length()-1);
            expect(request(base,"GET","/",null,null).contains("200 OK"));
            expect(request(base,"GET","/fake/frame",null,null).contains("404 Not Found"));
            String bad=server.pin().equals("000000")?"111111":"000000";
            expect(request(base,"POST","/pair",origin,bad).contains("403 Forbidden"));
            expect(request(base,"POST","/pair","http://evil.test",server.pin()).contains("403 Forbidden"));
            String pair=request(base,"POST","/pair",origin,server.pin());
            expect(pair.contains("200 OK"));String path=pair.substring(pair.indexOf("\r\n\r\n")+4);
            expect(path.matches("/[0-9a-f]{32}/"));
            expect(request(base,"GET",path+"frame",null,null).contains("200 OK"));
            expect(request(base,"POST",path+"input",origin,"P 1 0.5 0.5").contains("204 No Content"));
            expect(request(base,"POST",path+"input","http://evil.test","K 4 1").contains("403 Forbidden"));
            expect(request(base,"POST",path+"input",origin,"K 999 1").contains("400 Bad Request"));
            expect(request(base,"POST",path+"input",origin,"P 1 NaN 0.5").contains("400 Bad Request"));
            expect(request(base,"POST",path+"input",origin,"W 1 -2").contains("204 No Content"));
            expect(calls.get()==2);
            expect(!WebDesktopHttp.validInput("P 32 0 0"));expect(!WebDesktopHttp.validInput("W Infinity 0"));
        }
        expect(releases.get()==1);
        try(WebDesktopHttp server=new WebDesktopHttp(InetAddress.getByName("127.0.0.1"),backend,()->true,()->{})){
            server.start();String base=server.url(),origin=base.substring(0,base.length()-1);String bad=server.pin().equals("000000")?"111111":"000000";
            for(int i=0;i<5;i++)expect(request(base,"POST","/pair",origin,bad).contains("403 Forbidden"));
            expect(request(base,"POST","/pair",origin,server.pin()).contains("403 Forbidden"));
        }
        System.out.println("WebDesktopHttp: pairing, frame, controls, bounds, cross-origin rejection, five-attempt lockout and release passed");
    }
}
