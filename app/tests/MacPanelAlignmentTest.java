package dev.idroid.panel;
public final class MacPanelAlignmentTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args) {
        check(BootStats.macPanelPortrait("650x1440@144","1440x650@144"));
        check(!BootStats.macPanelPortrait("1440x650@144","650x1440@144"));
        check(!BootStats.macPanelPortrait("1920x1080@160","650x1440@144"));
        check(BootStats.macPanelPortrait(null,"650x1440@144"));
        check(!BootStats.macPanelPortrait(null,"1920x1080@160"));
        check(BootStats.macPanelPortrait("unknown","650x1440@144"));
        check(!BootStats.macPanelPortrait("1x99999@144","1920x1080@160"));
        check(BootStats.macPanelDimensions("1440x650@144").equals("1440 \u00d7 650"));
        check(BootStats.macDesktopRestartNeeded("650x1440@144","1440x650@144"));
        System.out.println("9 geometry checks passed");
    }
}
