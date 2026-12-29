package com.squirtledev.squirtlelink;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Streaming structure. Real today: host discovery probe (Sunshine /
 * ProsperoSunshine HTTP serverinfo on :47989, TCP fallback).
 * TODO integration point: Moonlight protocol core (moonlight-common-c /
 * Limelight) — pairing (PIN + cert), RTSP session, RTP video/audio,
 * input channel. Pairing/StreamSession types below are the seams;
 * nothing here fake-connects.
 * iOS twin: HostDiscovery / Pairing / StreamSession — see CONVERSION.md.
 */
public class Streaming {
    public static final int SUNSHINE_HTTP_PORT = 47989;
    public static final int SUNSHINE_HTTPS_PORT = 47984;

    public static class HostInfo {
        public final String ip;
        public final String name;      // from serverinfo <hostname>, may be null
        public final boolean paired;   // from serverinfo <PairStatus>
        public final long rttMs;
        HostInfo(String ip, String name, boolean paired, long rttMs) {
            this.ip = ip; this.name = name; this.paired = paired; this.rttMs = rttMs;
        }
    }

    public interface ProbeCallback {
        void onResult(HostInfo host);   // null = not found / unreachable
    }

    /** Real probe on a background thread. Reports exactly what answered. */
    public static void probe(String ip, ProbeCallback cb) {
        new Thread(() -> {
            long t0 = System.currentTimeMillis();
            HostInfo info = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "http://" + ip + ":" + SUNSHINE_HTTP_PORT + "/serverinfo").openConnection();
                c.setConnectTimeout(2500);
                c.setReadTimeout(2500);
                c.setRequestProperty("User-Agent", "SquirtleLink/1.0.0");
                if (c.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(
                            new InputStreamReader(c.getInputStream()))) {
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line);
                    }
                    String xml = sb.toString();
                    if (xml.contains("root") || xml.contains("hostname")) {
                        info = new HostInfo(ip, tag(xml, "hostname"),
                                "1".equals(tag(xml, "PairStatus")),
                                System.currentTimeMillis() - t0);
                    }
                }
                c.disconnect();
            } catch (Exception ignored) { /* fall through to TCP check */ }
            if (info == null) {
                // TCP connect alone proves something listens, not that it is
                // Sunshine — only report found if serverinfo answered above.
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(ip, SUNSHINE_HTTP_PORT), 1500);
                } catch (Exception ignored) { }
            }
            final HostInfo result = info;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> cb.onResult(result));
        }, "link-probe").start();
    }

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<" + name + ">([^<]*)</" + name + ">").matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    // ---- TODO seams for the Moonlight protocol core ----

    /** Pairing state machine seam: PIN entry -> cert exchange -> paired. */
    public enum PairingState { UNPAIRED, PIN_SHOWN, EXCHANGING, PAIRED, FAILED }

    public static class Pairing {
        public PairingState state = PairingState.UNPAIRED;
        public String pin; // 4-digit, shown to user, entered on host
        // TODO: Limelight pairing (getservercert / pair challenge) via core.
    }

    public enum SessionState { IDLE, CONNECTING, STREAMING, RECONNECTING, ENDED, FAILED }

    /** One stream session. Config is real (from Settings); transport is TODO. */
    public static class StreamSession {
        public final HostInfo host;
        public final SessionConfig config;
        public SessionState state = SessionState.IDLE;
        public String failureReason;
        public StreamSession(HostInfo host, SessionConfig config) {
            this.host = host; this.config = config;
        }
        // TODO: core start (RTSP ANNOUNCE/SETUP/PLAY), VideoToolbox/MediaCodec
        // decode surface, Opus audio, 120Hz input state, FEC/NACK stats.
        // Network stats stay null until the core reports real values.
        public Long rttMs() { return null; }
        public Double lossPct() { return null; }
    }
}

/** Immutable stream settings snapshot (see Settings.sessionConfig). */
class SessionConfig {
    final String codec, resolution;
    final int fps, bitrateMbps, sharpenPct, opacityPct;
    final boolean hdr, upscale, frameGen, haptics, gameAudio, mic;
    SessionConfig(String codec, String resolution, int fps, int bitrateMbps,
                  boolean hdr, boolean upscale, int sharpenPct, boolean frameGen,
                  int opacityPct, boolean haptics, boolean gameAudio, boolean mic) {
        this.codec = codec; this.resolution = resolution; this.fps = fps;
        this.bitrateMbps = bitrateMbps; this.hdr = hdr; this.upscale = upscale;
        this.sharpenPct = sharpenPct; this.frameGen = frameGen;
        this.opacityPct = opacityPct; this.haptics = haptics;
        this.gameAudio = gameAudio; this.mic = mic;
    }
}
