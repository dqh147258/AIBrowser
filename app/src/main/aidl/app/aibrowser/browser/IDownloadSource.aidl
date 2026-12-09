package app.aibrowser.browser;

import android.os.ParcelFileDescriptor;

interface IDownloadSource {
    ParcelFileDescriptor open();
    void finished(boolean saved);
}
