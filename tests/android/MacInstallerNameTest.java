// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;
public final class MacInstallerNameTest {
    public static void main(String[] args) {
        String[] allowed={"Demo.dmg","Setup.PKG","Xcode.xip","Programa (2).pkg","\u00c9l\u00e9ment.dmg"};
        String[] denied={null,"","../Demo.pkg","a/b.dmg","a\\b.pkg","a:foo.xip",".x.dmg","thing.sh","test\n.pkg","\ud800.pkg",new String(new char[221]).replace('\0','a')+".pkg"};
        for(String s:allowed)if(!MacInstallerUI.supported(s))throw new AssertionError("rejected "+s);
        for(String s:denied)if(MacInstallerUI.supported(s))throw new AssertionError("accepted "+s);
        System.out.println("Mac installer names: 16 checks passed");
    }
}
