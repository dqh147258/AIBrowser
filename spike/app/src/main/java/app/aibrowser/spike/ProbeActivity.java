package app.aibrowser.spike;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class ProbeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        status.setText(ProbeApplication.probesPassed
                ? "Kernel socket probes passed. Browser qualification is pending."
                : "Network fence unavailable. Browser locked.");
        setContentView(status);
    }
}
