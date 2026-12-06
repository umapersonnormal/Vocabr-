package androidx.tracing;
/** Test-only shim delegating to android.os.Trace. */
public final class Trace {
    private Trace() {}
    public static void beginSection(String label) { android.os.Trace.beginSection(label); }
    public static void endSection() { android.os.Trace.endSection(); }
    public static void forceEnableAppTracing() {}
    public static boolean isEnabled() { return false; }
}
