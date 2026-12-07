package app.aibrowser.proxy.runtime;

import android.os.ParcelFileDescriptor;
import app.aibrowser.proxy.runtime.IModeCallback;

interface IModeCore {
    void startMode(String selectionId, String mode, String epoch, int length,
        in ParcelFileDescriptor readFd, IModeCallback callback);
    void stopMode(String selectionId, String epoch);
    boolean isModeRunning(String selectionId, String epoch);
}
