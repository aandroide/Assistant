package com.s4me.assistant;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Proxy locale che apre tutte le connessioni in uscita solo in IPv4.
 * La WebView passa da qui, cosi il cookie cf_clearance viene emesso per lo
 * stesso indirizzo IPv4 pubblico che userano poi Kodi e gli altri dispositivi
 * di casa. Il traffico HTTPS resta cifrato end to end (tunnel CONNECT), quindi
 * l'impronta TLS e' sempre quella della WebView.
 */
public class Ipv4Proxy {
    private static final String TAG = "S4MeProxy";
    private static volatile int port = 0;
    private static ServerSocket server;
    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    /**
     * Un tunnel fermo da questo tempo in entrambe le direzioni si chiude. Se la connessione
     * verso il sito muore senza avviso, la WebView la riuserebbe e aspetterebbe 10 s
     * prima di accorgersene: chiudendola qui ne apre subito una nuova.
     */
    private static final long IDLE_MS = 45000;
    private static final int CHECK_MS = 5000;

    public static int port() {
        return port;
    }

    public static synchronized boolean start() {
        if (server != null) return true;
        try {
            server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            port = server.getLocalPort();
        } catch (IOException e) {
            Log.e(TAG, "avvio: " + e);
            server = null;
            return false;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        final Socket c = server.accept();
                        POOL.execute(new Runnable() {
                            @Override
                            public void run() {
                                handle(c);
                            }
                        });
                    } catch (Exception e) {
                        Log.e(TAG, "accept: " + e);
                        return;
                    }
                }
            }
        }, "s4me-ipv4-proxy");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** Indirizzi avuti dal DNS cifrato: host -> {indirizzo, scadenza in ms} */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object[]> DOH_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Servizi DNS cifrati (risposta JSON), contattati per indirizzo IP: il DNS del provider non li tocca */
    private static final String[] DOH_SERVERS = {
            "https://1.1.1.1/dns-query", "https://8.8.8.8/resolve"};

    /**
     * Indirizzo IPv4 dal DNS cifrato (DoH), come fa S4Me in Kodi. Alcuni provider bloccano dei siti
     * rispondendo dal loro DNS con l'indirizzo di una pagina di blocco: la WebView riceveva un
     * certificato sbagliato e la pagina non si apriva. Ritorna null se il DoH non risponde.
     */
    private static InetAddress doh(String host) {
        if (host.indexOf('.') < 0 || host.matches("[0-9.]+") || host.indexOf(':') >= 0) return null;
        Object[] c = DOH_CACHE.get(host);
        if (c != null && (Long) c[1] > System.currentTimeMillis()) return (InetAddress) c[0];
        for (String server : DOH_SERVERS) {
            java.net.HttpURLConnection con = null;
            try {
                long t0 = System.currentTimeMillis();
                java.net.URL u = new java.net.URL(server + "?type=A&name="
                        + java.net.URLEncoder.encode(host, "UTF-8"));
                con = (java.net.HttpURLConnection) u.openConnection(java.net.Proxy.NO_PROXY);
                con.setConnectTimeout(3000);
                con.setReadTimeout(3000);
                con.setRequestProperty("Accept", "application/dns-json");
                if (con.getResponseCode() != 200) continue;
                InputStream in = con.getInputStream();
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                org.json.JSONArray ans = new org.json.JSONObject(buf.toString("UTF-8")).optJSONArray("Answer");
                if (ans == null) return null;
                for (int i = 0; i < ans.length(); i++) {
                    org.json.JSONObject a = ans.getJSONObject(i);
                    if (a.optInt("type") != 1) continue;
                    String ip = a.optString("data");
                    if (!ip.matches("[0-9]{1,3}([.][0-9]{1,3}){3}")) continue;
                    long ttl = Math.max(60, Math.min(600, a.optLong("TTL", 300)));
                    InetAddress addr = InetAddress.getByName(ip);
                    DOH_CACHE.put(host, new Object[]{addr, System.currentTimeMillis() + ttl * 1000});
                    WebHolder.trace("proxy doh " + host + " = " + ip + " in " + (System.currentTimeMillis() - t0) + "ms");
                    return addr;
                }
                return null;
            } catch (Exception e) {
                WebHolder.trace("proxy doh " + host + " non riuscito: " + e.getMessage());
            } finally {
                if (con != null) con.disconnect();
            }
        }
        return null;
    }

    private static Socket connect(String host, int p) throws IOException {
        InetAddress pick = doh(host);
        if (pick == null) {
            // DoH non disponibile: DNS di sistema, preferendo IPv4
            long d0 = System.currentTimeMillis();
            InetAddress[] all = InetAddress.getAllByName(host);
            long dns = System.currentTimeMillis() - d0;
            if (dns > 200) WebHolder.trace("proxy dns " + host + " lento: " + dns + "ms");
            for (InetAddress a : all) {
                if (a instanceof Inet4Address) {
                    pick = a;
                    break;
                }
            }
            if (pick == null) pick = all[0];
        }
        Socket s = new Socket();
        long t0 = System.currentTimeMillis();
        try {
            s.connect(new InetSocketAddress(pick, p), 15000);
        } catch (IOException e) {
            WebHolder.trace("proxy " + host + " connessione fallita in "
                    + (System.currentTimeMillis() - t0) + "ms: " + e.getMessage());
            throw e;
        }
        WebHolder.trace("proxy " + host + " collegato in " + (System.currentTimeMillis() - t0) + "ms");
        s.setTcpNoDelay(true);
        return s;
    }

    /** Legge fino alla riga vuota che chiude le intestazioni. */
    private static byte[] readHead(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int state = 0;
        int b;
        while ((b = in.read()) != -1) {
            bo.write(b);
            if (b == '\r' && (state == 0 || state == 2)) state++;
            else if (b == '\n' && (state == 1 || state == 3)) state++;
            else state = (b == '\r') ? 1 : 0;
            if (state == 4) break;
            if (bo.size() > 65536) throw new IOException("intestazioni troppo lunghe");
        }
        return bo.toByteArray();
    }

    private static void handle(Socket c) {
        Socket up = null;
        try {
            c.setSoTimeout(0);
            InputStream cin = c.getInputStream();
            OutputStream cout = c.getOutputStream();
            byte[] head = readHead(cin);
            if (head.length == 0) return;
            String text = new String(head, "ISO-8859-1");
            int eol = text.indexOf("\r\n");
            String first = eol > 0 ? text.substring(0, eol) : text;
            String[] parts = first.split(" ");
            if (parts.length < 3) return;

            if (parts[0].equalsIgnoreCase("CONNECT")) {
                String hp = parts[1];
                int i = hp.lastIndexOf(':');
                String host = i > 0 ? hp.substring(0, i) : hp;
                int p = i > 0 ? Integer.parseInt(hp.substring(i + 1)) : 443;
                if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
                up = connect(host, p);
                cout.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes("ISO-8859-1"));
                cout.flush();
            } else {
                String url = parts[1];
                if (!url.toLowerCase().startsWith("http://")) return;
                String rest = url.substring(7);
                int slash = rest.indexOf('/');
                String hp = slash >= 0 ? rest.substring(0, slash) : rest;
                String path = slash >= 0 ? rest.substring(slash) : "/";
                int i = hp.lastIndexOf(':');
                String host = i > 0 ? hp.substring(0, i) : hp;
                int p = i > 0 ? Integer.parseInt(hp.substring(i + 1)) : 80;
                up = connect(host, p);
                String newFirst = parts[0] + " " + path + " " + parts[2];
                String newHead = newFirst + text.substring(eol).replaceAll("(?im)^Proxy-Connection:.*\r\n", "");
                up.getOutputStream().write(newHead.getBytes("ISO-8859-1"));
                up.getOutputStream().flush();
            }
            pipe(c, up);
        } catch (Exception e) {
            Log.w(TAG, "connessione: " + e);
        } finally {
            close(up);
            close(c);
        }
    }

    private static void pipe(final Socket a, final Socket b) throws IOException {
        final long[] last = {System.currentTimeMillis()};
        a.setSoTimeout(CHECK_MS);
        b.setSoTimeout(CHECK_MS);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                copy(b, a, last);
            }
        }, "s4me-pipe");
        t.setDaemon(true);
        t.start();
        copy(a, b, last);
        try {
            t.join(2000);
        } catch (InterruptedException ignored) {
        }
    }

    private static void copy(Socket from, Socket to, long[] last) {
        byte[] buf = new byte[16384];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            int n;
            while (true) {
                try {
                    n = in.read(buf);
                } catch (SocketTimeoutException e) {
                    if (System.currentTimeMillis() - last[0] < IDLE_MS) continue;
                    close(from);
                    close(to);
                    return;
                }
                if (n == -1) break;
                last[0] = System.currentTimeMillis();
                out.write(buf, 0, n);
                out.flush();
            }
            try {
                to.shutdownOutput();
            } catch (Exception ignored) {
            }
        } catch (IOException ignored) {
            close(from);
            close(to);
        }
    }

    private static void close(Socket s) {
        try {
            if (s != null) s.close();
        } catch (IOException ignored) {
        }
    }
}
