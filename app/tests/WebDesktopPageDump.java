package dev.idroid.panel;
public final class WebDesktopPageDump {
    public static void main(String[] args) throws Exception {
        if (!WebDesktopHttp.validInput("T 4 0") || !WebDesktopHttp.validInput("T 31 1") ||
            WebDesktopHttp.validInput("T 999 1") || WebDesktopHttp.validInput("T 4 9")) throw new AssertionError();
        java.nio.file.Files.write(java.nio.file.Paths.get(args[0]), WebDesktopHttp.browserPage().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
