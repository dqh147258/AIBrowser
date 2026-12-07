package app.aibrowser.proxy.runtime;

oneway interface IBrowserEvents {
    void onNetworkState(String phase, String code, String epoch);
    void onEnded();
}
