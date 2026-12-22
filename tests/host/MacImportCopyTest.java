// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
final class MacImportCopyTest {
  static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
  static void fail(RunnableIO fn)throws Exception {try{fn.run();throw new AssertionError("unexpected success");}catch(IOException expected){}}
  interface RunnableIO{void run()throws Exception;}
  public static void main(String[] args)throws Exception{
    Path t=Files.createTempDirectory("idroid-mac-import-test");
    File files=t.resolve("files").toFile(), home=new File(files,"mac"), stage=t.resolve("cache").toFile();
    Path downloads=home.toPath().resolve("root/Users/darwin/Downloads");
    Files.createDirectories(downloads); Files.createDirectories(stage.toPath());
    Path desktop=Files.createDirectory(downloads.resolveSibling("Desktop"));
    Path documents=Files.createDirectory(downloads.resolveSibling("Documents"));
    check(desktop.toFile().equals(IosFileTree.macFolder(files,home,"Desktop")),"desktop");
    check(documents.toFile().equals(IosFileTree.macFolder(files,home,"Documents")),"docs");
    check(IosFileTree.macFolder(files,home,"Library")==null,"reject Library");
    check(IosFileTree.macFolder(files,home,"../Library")==null,"reject traversal");
    byte[] b="abc".getBytes(StandardCharsets.UTF_8);
    AtomicBoolean stop=new AtomicBoolean();
    MacImportCopy.Result a=MacImportCopy.transfer(new ByteArrayInputStream(b),3,"demo.dmg",stage,files,home,stop,n->{},p->{});
    check(a.hash.equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),"SHA-256");
    check(java.util.Arrays.equals(Files.readAllBytes(downloads.resolve("demo.dmg")),b),"same content");
    MacImportCopy.Result duplicate=MacImportCopy.transfer(new ByteArrayInputStream(b),-1,"demo.dmg",stage,files,home,stop,n->{},p->{});
    check(duplicate.name.equals("demo (2).dmg"),"never overwrite");
    fail(()->MacImportCopy.transfer(new ByteArrayInputStream(b),4,"partial.xip",stage,files,home,stop,n->{},p->{}));
    fail(()->MacImportCopy.transfer(new ByteArrayInputStream(b),2,"excess.pkg",stage,files,home,stop,n->{},p->{}));
    fail(()->MacImportCopy.transfer(new ByteArrayInputStream(b),3,"../bad",stage,files,home,stop,n->{},p->{}));
    fail(()->MacImportCopy.transfer(new ByteArrayInputStream(b),3,"bad.pkg",stage,files,home,stop,n->{},p->{throw new IOException("quarantine failed");}));
    fail(()->MacImportCopy.transfer(new ByteArrayInputStream(b),3,"cancelled.pkg",stage,files,home,stop,n->stop.set(true),p->{}));
    check(!Files.exists(downloads.resolve("partial.xip"))&&!Files.exists(downloads.resolve("excess.pkg"))&&!Files.exists(downloads.resolve("bad.pkg"))&&!Files.exists(downloads.resolve("cancelled.pkg")),"no partial imports");
    try(java.util.stream.Stream<Path> paths=Files.list(stage.toPath())){check(paths.count()==0,"stage cleaned");}
    System.out.println("MacImportCopy: 12 checks passed");
  }
}
