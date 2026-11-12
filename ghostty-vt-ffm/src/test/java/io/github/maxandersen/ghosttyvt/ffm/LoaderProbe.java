package io.github.maxandersen.ghosttyvt.ffm;

/** Child-JVM entry point for {@link LoaderTest}. */
public class LoaderProbe {
    public static void main(String[] args) {
        try {
            NativeLibraryInfo info = GhosttyLibrary.load();
            System.out.println("LOADED " + info.source() + " " + info.version());
        } catch (GhosttyNativeException e) {
            System.out.println("FAILED " + e.getMessage());
            System.exit(3);
        }
    }
}
