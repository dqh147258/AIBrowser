package app.aibrowser.spike;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

public final class Launcher extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        status.setText("Local network-fence experiment. Remote browsing is locked.");
        setContentView(status);
        if (state == null) startActivity(new Intent(this, ProbeActivity.class));
    }
}
