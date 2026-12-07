package app.aibrowser.proxy.runtime;

oneway interface IModeCallback {
    void onStarted(String selectionId, String epoch, int port, in byte[] publicKeyFingerprint);
    void onFailed(String selectionId, String epoch, String code);
}
