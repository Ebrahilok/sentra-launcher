package com.ebrah.sentra.companion;

import android.net.*;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Bound exclusively to the car-facing address. */
final class PhoneProxy {
    private final ConnectivityManager cm;
    private final Network car;
    private final InetAddress address;
    private final int prefix;
    private final ServerSocket listener;
    private final Set<Socket> sockets = Collections.synchronizedSet(new HashSet<Socket>());
    private final Semaphore slots = new Semaphore(64);
    final AtomicLong bytes = new AtomicLong();
    private volatile boolean closed;
    PhoneProxy(ConnectivityManager cm, Network car, LinkAddress link) throws IOException {
        this.cm = cm; this.car = car; address = link.getAddress(); prefix = link.getPrefixLength();
        listener = new ServerSocket(); listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress(address, 8766));
        new Thread(this::accept, "sentra-proxy").start();
    }
    private boolean sameSubnet(InetAddress peer) {
        byte[] a = address.getAddress(), b = peer.getAddress();
        if (a.length != 4 || b.length != 4 || prefix < 1 || prefix > 32) return false;
        for (int bit = 0; bit < prefix; bit++) if (((a[bit/8] ^ b[bit/8]) & (0x80 >>> (bit%8))) != 0) return false;
        return true;
    }
    private void accept() {
        try { while (!closed) {
            Socket s = listener.accept();
            if (!sameSubnet(s.getInetAddress()) || !slots.tryAcquire()) { s.close(); continue; }
            synchronized (sockets) { if (closed) { s.close(); slots.release(); break; } sockets.add(s); } new Thread(() -> { try { serve(s); } catch (Exception ignored) { } finally { close(s); slots.release(); } }, "sentra-proxy-client").start();
        }} catch (IOException e) { if (!closed) Log.w("SentraCompanion", "Proxy detenido", e); }
        finally { close(); }
    }
    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); int c;
        while ((c = in.read()) != -1 && c != '\n') { if (out.size() >= 8192) throw new IOException(); if (c != '\r') out.write(c); }
        if (c == -1) throw new EOFException(); return out.toString("ISO-8859-1");
    }
    private void serve(Socket client) throws Exception {
        client.setSoTimeout(30000); InputStream in = client.getInputStream(); OutputStream out = client.getOutputStream();
        String[] first = line(in).split(" ", 3); if (first.length != 3) return;
        boolean tunnel = "CONNECT".equalsIgnoreCase(first[0]);
        URI uri = tunnel ? new URI("http://" + first[1]) : new URI(first[1]);
        String host = uri.getHost(); int port = uri.getPort();
        if (host == null || uri.getUserInfo() != null || (!tunnel && !"http".equalsIgnoreCase(uri.getScheme()))) return;
        if (port < 0) port = 80;
        if (tunnel && port != 80 && port != 443) return;
        if (port < 1 || port > 65535) return;
        StringBuilder headers = new StringBuilder();
        for (int i = 0; i < 100; i++) { String h = line(in); if (h.isEmpty()) break; if (i == 99) throw new IOException();
            String lower = h.toLowerCase(Locale.ROOT); if (!lower.startsWith("proxy-connection:") && !lower.startsWith("connection:")) headers.append(h).append("\r\n"); }
        Network active = cm.getActiveNetwork(); if (active == null || active.equals(car)) return;
        InetAddress[] targets = active.getAllByName(host); Socket remote = null;
        for (InetAddress target : targets) { Socket candidate = active.getSocketFactory().createSocket(); synchronized (sockets) { if (closed) { candidate.close(); return; } sockets.add(candidate); }
            try { candidate.connect(new InetSocketAddress(target, port), 8000); remote = candidate; break; } catch (IOException e) { close(candidate); } }
        if (remote == null) return;
        final Socket upstream = remote;
        try {
            remote.setSoTimeout(30000);
            if (tunnel) { out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII)); out.flush(); }
            else { String path = uri.getRawPath(); if (path == null || path.isEmpty()) path = "/"; if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
                remote.getOutputStream().write((first[0] + " " + path + " " + first[2] + "\r\n" + headers + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1)); }
            Thread upload = new Thread(() -> pump(client, upstream), "sentra-proxy-upload"); upload.start(); pump(upstream, client); close(upstream); close(client); upload.join(1000);
        } finally { close(upstream); }
    }
    private void pump(Socket from, Socket to) { try { byte[] buf = new byte[8192]; int n; InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream(); while ((n = in.read(buf)) != -1) { out.write(buf, 0, n); out.flush(); bytes.addAndGet(n); } try { to.shutdownOutput(); } catch (IOException ignored) {} } catch (IOException ignored) {} }
    private void close(Socket s) { sockets.remove(s); try { s.close(); } catch (IOException ignored) {} }
    void close() { closed = true; try { listener.close(); } catch (IOException ignored) {} synchronized (sockets) { for (Socket s : sockets) try { s.close(); } catch (IOException ignored) {} sockets.clear(); } }
}
