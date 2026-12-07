package app.aibrowser.localgecko;

import android.app.Application;
import android.content.Context;
import android.os.Process;
import android.util.Log;
import app.aibrowser.fence.NetworkFence;

public final class FencedApplication extends Application {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        boolean passed = NetworkFence.installAndVerify(Process.isIsolated());
        Log.i("AIBrowserGecko", "role=" + getProcessName() + " isolated=" + Process.isIsolated()
                + " uid=" + Process.myUid() + " socketFence=" + passed);
        if (!passed) throw new IllegalStateException("FENCE_UNAVAILABLE");
    }
}
