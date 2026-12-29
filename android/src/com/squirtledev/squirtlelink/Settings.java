package com.squirtledev.squirtlelink;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persisted settings model. Defaults = deep-study Part 6 best defaults
 * (jailbreak-streaming-deep-study-20261229). Every value here is wired
 * into SessionConfig, which the Moonlight-protocol core will consume;
 * no toggle exists that does not persist and feed the config.
 * iOS twin: LinkSettings (ObservableObject + UserDefaults) — see CONVERSION.md.
 */
public class Settings {
    private final SharedPreferences p;

    public Settings(Context c) {
        p = c.getSharedPreferences("squirtle_link_settings", Context.MODE_PRIVATE);
    }

    // Video
    public String codec()      { return p.getString("codec", "HEVC"); }          // HEVC | H.264
    public String resolution() { return p.getString("resolution", "1080p"); }    // 720p | 1080p | 1440p
    public int fps()           { return p.getInt("fps", 60); }                   // 30 | 60
    public int bitrateMbps()   { return p.getInt("bitrate", 50); }               // local cap, 5..100
    public boolean hdr()       { return p.getBoolean("hdr", true); }
    public boolean upscale()   { return p.getBoolean("upscale", true); }         // FSR (Android) / MetalFX (iOS)
    public int sharpenPct()    { return p.getInt("sharpen", 50); }               // RCAS 0..100
    public boolean frameGen()  { return p.getBoolean("framegen", false); }       // OFF: +1 frame latency
    // Controls
    public int opacityPct()    { return p.getInt("opacity", 55); }               // 20..100
    public boolean haptics()   { return p.getBoolean("haptics", true); }
    // Audio
    public boolean gameAudio() { return p.getBoolean("game_audio", true); }
    public boolean mic()       { return p.getBoolean("mic", true); }
    public boolean voiceChat() { return p.getBoolean("voice_chat", true); }
    // Host
    public String hostIp()     { return p.getString("host_ip", "192.168.1.143"); }
    public String joinCode()   { return p.getString("join_code", ""); }
    public boolean joinControl() { return p.getBoolean("join_control", true); }  // true=Control, false=View

    public void put(String k, String v)  { p.edit().putString(k, v).apply(); }
    public void put(String k, int v)     { p.edit().putInt(k, v).apply(); }
    public void put(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }

    /** Immutable snapshot handed to StreamSession when a stream starts. */
    public SessionConfig sessionConfig() {
        return new SessionConfig(codec(), resolution(), fps(), bitrateMbps(), hdr(),
                upscale(), sharpenPct(), frameGen(), opacityPct(), haptics(),
                gameAudio(), mic());
    }
}
