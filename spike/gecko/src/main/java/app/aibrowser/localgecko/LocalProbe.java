package app.aibrowser.localgecko;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.UUID;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;

public final class LocalProbe extends Activity {
    private static final String TAG = "AIBrowserGecko";
    private static final String HOST = "gecko-probe.invalid";
    private final String challenge = UUID.randomUUID().toString();
    private LocalSocket bound;
    private LocalServerSocket listener;
    private GeckoSession session;
    private volatile boolean handshake;
    private volatile boolean tokenFetched;
    private boolean rtcControl;
    private boolean finished;

    private void status(String code) {
        Log.i(TAG, code);
        TextView text = new TextView(this);
        text.setText(code);
        setContentView(text);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        status("LOCAL_ONLY");
        if (checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED) {
            status("BLOCKED_INTERNET_PERMISSION");
            return;
        }
        try {
            File socket = new File(getFilesDir(), "p.sock");
            Files.deleteIfExists(socket.toPath());
            bound = new LocalSocket();
            bound.bind(new LocalSocketAddress(socket.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            listener = new LocalServerSocket(bound.getFileDescriptor());
            new Thread(this::accept, "local-socks").start();

            File config = new File(getFilesDir(), "prefs.yaml");
            String good = "prefs:\n"
                    + "  network.proxy.type: 1\n"
                    + "  network.proxy.socks: '" + android.net.Uri.fromFile(socket).toString() + "'\n"
                    + "  network.proxy.socks_port: 1\n"
                    + "  network.proxy.socks_version: 5\n"
                    + "  network.proxy.socks5_remote_dns: true\n"
                    + "  network.proxy.no_proxies_on: ''\n"
                    + "  network.proxy.allow_hijacking_localhost: true\n"
                    + "  network.proxy.failover_direct: false\n"
                    + "  network.trr.mode: 5\n"
                    + "  network.dns.disablePrefetch: true\n"
                    + "  network.prefetch-next: false\n"
                    + "  network.captive-portal-service.enabled: false\n"
                    + "  network.connectivity-service.enabled: false\n"
                    + "  network.http.http3.enable: false\n"
                    + "  media.peerconnection.enabled: false\n"
                    + "  dom.security.https_first: false\n";
            String fixture = BuildConfig.FAULT_FIXTURES ? getIntent().getStringExtra("fixture") : null;
            rtcControl = "rtcControl".equals(fixture);
            if (rtcControl) good = good.replace("media.peerconnection.enabled: false", "media.peerconnection.enabled: true");
            Log.i(TAG, "embeddedGeckoBuildId=" + org.mozilla.geckoview.BuildConfig.class
                    .getField("MOZ_APP_BUILDID").get(null));
            byte[] expected = good.getBytes(StandardCharsets.UTF_8);
            Files.deleteIfExists(config.toPath());
            if (!"missing".equals(fixture)) {
                String yaml = good;
                if ("malformed".equals(fixture)) yaml = "prefs: [\n";
                if ("wrongPolicy".equals(fixture)) yaml = good.replace("network.proxy.type: 1", "network.proxy.type: 0");
                Files.write(config.toPath(), yaml.getBytes(StandardCharsets.UTF_8));
            }
            if (!config.isFile() || !Arrays.equals(expected, Files.readAllBytes(config.toPath()))) {
                status("BLOCKED_CONFIG_PRECHECK");
                listener.close();
                return;
            }
            if ("deadPath".equals(fixture)) {
                listener.close();
                Files.deleteIfExists(socket.toPath());
            }
            GeckoView view = new GeckoView(this);
            setContentView(view);
            // Pin the profile to this APK's private storage. The fixture has no external destination.
            File profile = new File(getFilesDir(), "profile");
            Files.createDirectories(profile.toPath());
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .isolatedProcessEnabled("isolated".equals(fixture))
                    .appZygoteProcessEnabled(false)
                    .configFilePath(config.getPath())
                    .arguments(new String[]{"-profile", profile.getPath()})
                    .build();
            GeckoRuntime runtime = GeckoRuntime.create(this, settings);
            session = new GeckoSession();
            session.setContentDelegate(new GeckoSession.ContentDelegate() {
                @Override public void onTitleChange(GeckoSession s, String title) {
                    if (!finished && handshake && tokenFetched && challenge.equals(title)) {
                        finished = true;
                        status(rtcControl ? "PASS_RTC_EXPOSED_CONTROL" : "PASS_LOCAL_SOCKS_REMOTE_DNS_TITLE");
                    }
                }
            });
            session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
                @Override public void onPageStop(GeckoSession s, boolean success) {
                    Log.i(TAG, "pageStop success=" + success);
                }
            });
            session.open(runtime);
            view.setSession(session);
            session.loadUri("http://" + HOST + "/probe");
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (!finished) { finished = true; status("BLOCKED_NO_ATTESTED_RESPONSE"); }
            }, 30000);
        } catch (Exception error) {
            status("BLOCKED_SETUP_" + error.getClass().getSimpleName());
            Log.e(TAG, "Fixture startup failed", error);
        }
    }

    private void accept() {
        for (;;) {
            try {
                LocalSocket client = listener.accept();
                new Thread(() -> respond(client), "socks-connection").start();
            } catch (IOException closed) { return; }
        }
    }

    // This endpoint answers only a synthetic SOCKS5 domain. It never dials an upstream.
    private void respond(LocalSocket client) {
        try (LocalSocket connection = client) {
            connection.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(connection.getInputStream());
            OutputStream out = connection.getOutputStream();
            if (in.readUnsignedByte() != 5) return;
            int methods = in.readUnsignedByte();
            byte[] methodList = new byte[methods];
            in.readFully(methodList);
            boolean noAuth = false;
            for (byte method : methodList) noAuth |= method == 0;
            if (!noAuth) return;
            out.write(new byte[]{5, 0});
            if (in.readUnsignedByte() != 5 || in.readUnsignedByte() != 1 ||
                    in.readUnsignedByte() != 0 || in.readUnsignedByte() != 3) return;
            byte[] name = new byte[in.readUnsignedByte()];
            in.readFully(name);
            int port = in.readUnsignedShort();
            if (!HOST.equals(new String(name, StandardCharsets.US_ASCII)) || port != 80) return;
            out.write(new byte[]{5,0,0,1,127,0,0,1,0,1});
            BufferedReader http = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            String request = http.readLine();
            boolean page = "GET /probe HTTP/1.1".equals(request);
            boolean token = "GET /token HTTP/1.1".equals(request);
            if (!page && !token) return;
            String line;
            while ((line = http.readLine()) != null && !line.isEmpty()) {}
            String body;
            if (page) {
                handshake = true;
                String expectedType = rtcControl ? "function" : "undefined";
                body = "<!doctype html><title>Pending</title><script>"
                        + "if(typeof RTCPeerConnection==='" + expectedType + "')"
                        + "fetch('/token',{cache:'no-store'}).then(r=>r.text()).then(t=>document.title=t)"
                        + "</script>";
            } else {
                tokenFetched = true;
                body = challenge;
            }
            android.net.Credentials peer = connection.getPeerCredentials();
            Log.i(TAG, "SOCKS5 domain=gecko-probe.invalid port=80 request=" + (page ? "/probe" : "/token")
                    + " peerPid=" + peer.getPid() + " peerUid=" + peer.getUid());
            String type = page ? "text/html" : "text/plain";
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: "
                    + body.length() + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
                    + body).getBytes(StandardCharsets.US_ASCII));
        } catch (IOException ignored) {
            // Engine may cancel speculative connections.
        }
    }
}
