package dev.idroid.panel;
public final class MacBrowserProfileTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args) {
        MacDesktop.Config c=new MacDesktop.Config();
        c.preset=MacDesktop.Preset.AUTO;c.enabled=false;
        MacDesktop.enableBrowserProfile(c);
        check(c.enabled);check(c.preset==MacDesktop.Preset.FHD_16_9);
        check(MacDesktop.panelSpec(MacDesktop.resolvePanelGeometry(c,false,1440,650,1440,144,true)).equals("1920x1080@160"));
        c.preset=MacDesktop.Preset.QHD_16_9;MacDesktop.enableBrowserProfile(c);
        check(c.preset==MacDesktop.Preset.QHD_16_9);
        check(MacDesktop.panelSpec(MacDesktop.resolvePanelGeometry(c,false,1440,650,1440,144,true)).equals("2560x1440@220"));
        c.preset=MacDesktop.Preset.CUSTOM;c.customWidth=1800;c.customHeight=1000;MacDesktop.enableBrowserProfile(c);
        check(c.preset==MacDesktop.Preset.CUSTOM&&c.customWidth==1800&&c.customHeight==1000);
        check(MacDesktop.panelSpec(MacDesktop.resolvePanelGeometry(c,false,1440,650,1440,144,true)).startsWith("1800x1000@"));
        System.out.println("7 shared browser profile checks passed");
    }
}
