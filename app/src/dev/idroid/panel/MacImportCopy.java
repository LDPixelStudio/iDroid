// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;

/** Copy selected bytes into private staging, verify before exposing them to Finder. */
final class MacImportCopy {
    static final long RESERVE = 64L << 20;
    interface Prepare { void apply(Path staged) throws IOException; }
    static final class Result {
        final String name, hash;
        Result(String name, String hash) { this.name=name; this.hash=hash; }
    }
    private MacImportCopy() {}
    static String safeName(String name) throws IOException {
        if (name == null || name.trim().isEmpty() || name.startsWith(".")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.indexOf(':') >= 0 || name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 220)
            throw new IOException("invalid file name");
        for (int i=0;i<name.length();i++) if (Character.isISOControl(name.charAt(i))) throw new IOException("invalid file name");
        return name;
    }
    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    static void active(AtomicBoolean stop) throws InterruptedIOException {
        if (stop.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("cancelled");
    }
    static String hex(byte[] bytes) {
        char[] chars = "0123456789abcdef".toCharArray(), out = new char[bytes.length*2];
        for (int i=0;i<bytes.length;i++) {out[i*2]=chars[(bytes[i] & 255) >>> 4];out[i*2+1]=chars[bytes[i]&15];}
        return new String(out);
    }
    /** Re-resolve the exact approved root at publish time; never replace any existing file. */
    static Result transfer(InputStream source, long expected, String displayName,
            File staging, File files, File macHome, AtomicBoolean stop, LongConsumer progress,
            Prepare prepare) throws IOException {
        String name=safeName(displayName);
        if (source == null) throw new IOException("missing stream");
        File downloads=IosFileTree.macDownloads(files, macHome);
        if (downloads == null) throw new IOException("no Downloads");
        long space=staging.getUsableSpace();
        if (space <= RESERVE || (expected >= 0 && expected > space-RESERVE)) throw new IOException("not enough space");
        active(stop);
        Path stage=Files.createTempFile(staging.toPath(), "mac-import-", ".part");
        try {
            MessageDigest sourceHash=digest();
            long count=0, nextSpaceCheck=0;
            byte[] buf=new byte[256*1024];
            try (FileOutputStream out=new FileOutputStream(stage.toFile())) {
                for (int n;(n=source.read(buf))!=-1;) {
                    active(stop);
                    if (n==0) continue;
                    if (count>=nextSpaceCheck) {
                        if (staging.getUsableSpace()<=RESERVE) throw new IOException("not enough space");
                        nextSpaceCheck=count+(16L<<20);
                    }
                    if (expected>=0 && n>expected-count) throw new IOException("source size changed");
                    out.write(buf,0,n); sourceHash.update(buf,0,n); count+=n;
                    progress.accept(count);
                }
                out.getFD().sync();
            }
            if (expected>=0 && count!=expected) throw new IOException("incomplete source");
            byte[] expectedHash=sourceHash.digest();
            MessageDigest destHash=digest();
            try(InputStream in=Files.newInputStream(stage)) {
                for(int n;(n=in.read(buf))!=-1;) {
                    active(stop); if(n!=0) destHash.update(buf,0,n);
                }
            }
            if(Files.size(stage)!=count || !MessageDigest.isEqual(expectedHash,destHash.digest()))
                throw new IOException("verification failed");
            prepare.apply(stage);
            active(stop);
            if(!downloads.equals(IosFileTree.macDownloads(files, macHome))) throw new IOException("destination changed");
            int dot=name.lastIndexOf('.');
            String stem=dot>0?name.substring(0,dot):name, ext=dot>0?name.substring(dot):"";
            for(int i=1;i<=10000;i++){
                active(stop);
                String choice=i==1?name:stem+" ("+i+")"+ext;
                try {
                    // Android SELinux denies hard links even within the app's own files.
                    // Stage is on the same filesystem; move without REPLACE_EXISTING
                    // or ATOMIC_MOVE (which has implementation-defined collision semantics).
                    Path dest=downloads.toPath().resolve(choice);
                    if(Files.exists(dest,LinkOption.NOFOLLOW_LINKS)) continue;
                    Files.move(stage,dest);
                    return new Result(choice,hex(expectedHash));
                } catch(FileAlreadyExistsException e) { continue; }
            }
            throw new IOException("too many duplicate files");
        } finally {
            Files.deleteIfExists(stage);
        }
    }
}
