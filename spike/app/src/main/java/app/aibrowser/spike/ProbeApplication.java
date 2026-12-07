package app.aibrowser.spike;

import android.app.Application;
import android.content.Context;
import android.os.Process;
import android.util.Log;
import android.system.Os;
import android.system.OsConstants;
import android.system.ErrnoException;
import app.aibrowser.fence.NetworkFence;

public final class ProbeApplication extends Application {
    static boolean probesPassed;
    private static int openAndClose(int family, int type) {
        try {
            Os.close(Os.socket(family, type, 0));
            return 0;
        } catch (ErrnoException failure) { return failure.errno; }
    }

    @Override protected void attachBaseContext(Context context) {
        super.attachBaseContext(context);
        if ((context.getPackageName() + ":probe").equals(getProcessName())) {
            Log.i("AIBrowserFence", "phase=attach pid=" + Process.myPid() + " uid=" + Process.myUid());
            int v4tcp = openAndClose(OsConstants.AF_INET, OsConstants.SOCK_STREAM);
            int v4udp = openAndClose(OsConstants.AF_INET, OsConstants.SOCK_DGRAM);
            int v6tcp = openAndClose(OsConstants.AF_INET6, OsConstants.SOCK_STREAM);
            int v6udp = openAndClose(OsConstants.AF_INET6, OsConstants.SOCK_DGRAM);
            Log.i("AIBrowserFence", "phase=control v4tcp=" + v4tcp + " v4udp=" + v4udp
                    + " v6tcp=" + v6tcp + " v6udp=" + v6udp);
            probesPassed = NetworkFence.installAndVerify(false)
                    && v4tcp == 0 && v4udp == 0 && v6tcp == 0 && v6udp == 0;
            Log.i("AIBrowserFence", "socketProbesPassed=" + probesPassed);
        }
    }
}
