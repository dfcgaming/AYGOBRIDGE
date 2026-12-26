package android.util;
/** The framework's Log needs Android's native code. This one lets framework classes run on a PC. */
public final class Log {
    public static int d(String t, String m) { return 0; }
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int e(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable x) { return 0; }
}
