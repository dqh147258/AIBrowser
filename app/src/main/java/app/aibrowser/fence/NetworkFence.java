package app.aibrowser.fence;

import android.os.Process;

/** Per-process socket-domain fence. Call before constructing Gecko or opening browser IPC. */
public final class NetworkFence {
    private static boolean attempted;
    private static boolean passed;

    private NetworkFence() {}

    /**
     * Requires the caller to identify the expected Android isolation role. A true result attests
     * this process's socket creation and startup socket descriptors only. Gecko configuration,
     * delegated networking and descriptors received later need their own authorization.
     */
    public static synchronized boolean installAndVerify(boolean isolated) {
        if (isolated != Process.isIsolated()) return false;
        if (attempted) return passed;
        attempted = true;
        try {
            System.loadLibrary("aibrowser_fence");
            passed = nativeInstallAndVerify();
        } catch (LinkageError | SecurityException unavailable) {
            passed = false;
        }
        return passed;
    }

    private static native boolean nativeInstallAndVerify();
}
