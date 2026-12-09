package app.aibrowser.proxy.runtime;

import app.aibrowser.proxy.runtime.IBrowserEvents;

interface IBrowserCoordinator {
    boolean registerBrowser(String leaseNonce, IBrowserEvents client);
    boolean confirmFence(String leaseNonce, String policyDigest, String proof);
    void retry(String leaseNonce);
    void end(String leaseNonce);
}
