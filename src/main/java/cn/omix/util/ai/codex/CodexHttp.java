package cn.omix.util.ai.codex;

import cn.omix.Client;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

/**
 * Shared proxy-aware HTTP client for the Codex Agent backend and its web tools.
 */
public final class CodexHttp {
    private static final int[] LOCAL_PROXY_PORTS = {7897, 7890, 10809, 2080, 8888, 1080};
    private static volatile HttpClient shared;

    private CodexHttp() {
    }

    public static HttpClient client() {
        HttpClient current = shared;
        if (current != null) return current;
        synchronized (CodexHttp.class) {
            if (shared == null) shared = buildClient();
            return shared;
        }
    }

    private static HttpClient buildClient() {
        System.setProperty("java.net.useSystemProxies", "true");
        ProxySelector selector;
        try {
            selector = ProxySelector.getDefault();
        } catch (Throwable ignored) {
            selector = ProxySelector.of(null);
        }
        try {
            List<Proxy> proxies = selector.select(URI.create("https://chatgpt.com"));
            if (proxies.size() == 1 && proxies.getFirst().type() == Proxy.Type.DIRECT) {
                ProxySelector detected = detectLocalProxy();
                if (detected != null) selector = detected;
            } else if (Client.logger != null) {
                Client.logger.info("Codex Agent using the system proxy");
            }
        } catch (Throwable ignored) {
        }
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(10))
                .proxy(bypassLoopback(selector))
                .build();
    }

    private static ProxySelector bypassLoopback(ProxySelector delegate) {
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                String host = uri == null ? null : uri.getHost();
                if (host != null && (host.equalsIgnoreCase("localhost")
                        || host.equals("127.0.0.1")
                        || host.equals("::1")
                        || host.equals("[::1]")
                        || host.equals("0:0:0:0:0:0:0:1"))) {
                    return List.of(Proxy.NO_PROXY);
                }
                return delegate == null ? List.of(Proxy.NO_PROXY) : delegate.select(uri);
            }

            @Override
            public void connectFailed(URI uri, java.net.SocketAddress sa, IOException ioe) {
                if (delegate != null) delegate.connectFailed(uri, sa, ioe);
            }
        };
    }

    private static ProxySelector detectLocalProxy() {
        for (int port : LOCAL_PROXY_PORTS) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 150);
                if (Client.logger != null) {
                    Client.logger.info("Codex Agent using local proxy 127.0.0.1:{}", port);
                }
                return ProxySelector.of(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            } catch (IOException ignored) {
            }
        }
        return null;
    }
}
