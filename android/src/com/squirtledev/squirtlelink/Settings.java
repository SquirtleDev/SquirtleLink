package com.squirtledev.squirtlelink;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persisted settings model. Defaults = docs/DEFAULTS.md (deep-study best
 * defaults). Every value persists in SharedPreferences and is copied into
 * SessionConfig, which the streaming core will consume when integrated.
 * Settings that affect this client today (opacity, control size/layout,
 * deadzones, haptics, theme, stats overlay, display fit, keep-screen-on)
 * apply visibly in the UI; engine settings are stored + handed to the
 * session config and labelled honestly in README/docs — never fake-claimed
 * as live until the Moonlight-protocol core lands.
 * No AV1, no 120 fps capture, no mic-injection options exist here: the
 * jailbroken PS5 cannot do them (see docs/DEFAULTS.md honest limits).
 */
public class Settings {
    private final SharedPreferences p;

    public Settings(Context c) {
        p = c.getSharedPreferences("squirtle_link_settings", Context.MODE_PRIVATE);
        // v1.0.9 default change: Auto bitrate OFF (quality never
        // lowered automatically). One-time migration so existing
        // installs get the new best default too.
        if (!p.contains("defaults_v109")) {
            p.edit().putBoolean("auto_bitrate", false)
                    .putBoolean("defaults_v109", true).apply();
        }
        // v1.0.11: defaults are the best settings (highest quality,
        // never lowered). One-time apply so test-tweaked values on
        // existing installs return to best; identity/remaps/offsets
        // are untouched by applyBestDefaults().
        if (!p.contains("defaults_v111")) {
            applyBestDefaults();
            p.edit().putBoolean("defaults_v111", true).apply();
        }
    }

    // Generic accessors (defaults supplied by caller / getters below)
    public boolean bool(String k, boolean d) { return p.getBoolean(k, d); }
    public int integer(String k, int d) { return p.getInt(k, d); }
    public String str(String k, String d) { return p.getString(k, d); }
    public void put(String k, String v)  { p.edit().putString(k, v).apply(); }
    public void put(String k, int v)     { p.edit().putInt(k, v).apply(); }
    public void put(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }
    public void put(String k, float v)   { p.edit().putFloat(k, v).apply(); }
    public float flt(String k, float d)  { return p.getFloat(k, d); }
    // Controls editor: per-button drag offsets in dp.
    public float ctrlDx(String name) { return flt("ctrl_dx_" + name, 0f); }
    public float ctrlDy(String name) { return flt("ctrl_dy_" + name, 0f); }
    public void setCtrlOffset(String name, float dx, float dy) {
        p.edit().putFloat("ctrl_dx_" + name, dx)
                .putFloat("ctrl_dy_" + name, dy).apply();
    }
    public boolean contains(String k) { return p.contains(k); }
    public Map<String, ?> all() { return p.getAll(); }

    // ---- Video ----
    public String resolution() { return str("resolution", "1080p"); }
    public int fps()           { return integer("fps", 60); }
    public String codec()      { return str("codec", "HEVC"); }
    public int bitrateMbps()   { return integer("bitrate", 50); }
    public boolean autoBitrate() { return bool("auto_bitrate", false); } // OFF: never lower quality automatically
    public int bitrateCap()    { return integer("bitrate_cap", 25); }
    public int bitrateFloor()  { return integer("bitrate_floor", 12); }
    public boolean hdr()       { return bool("hdr", true); }
    public String upscaleMode(){ return str("upscale_mode", "FSR"); } // Off|FSR (MetalFX on iOS)
    public boolean upscale()   { return !"Off".equals(upscaleMode()); }
    public int sharpenPct()    { return integer("sharpen", 50); }
    public boolean debanding() { return bool("debanding", true); }
    public boolean frameGen()  { return bool("framegen", false); }
    public String displayFit() { return str("display_fit", "Fit"); } // Fit|Fill|Stretch

    // ---- Latency / network ----
    public int fecPct()        { return integer("fec", 30); }
    public int jitterMs()      { return integer("jitter_ms", 17); }
    public boolean pacing()    { return bool("pacing", true); }
    public String congestion() { return str("congestion", "Delay-based"); }
    public int inputRateHz()   { return integer("input_rate", 120); }
    public boolean redundantInput() { return bool("redundant_input", true); }
    public boolean nack()      { return bool("nack", true); }
    public boolean vsync()     { return bool("vsync", true); }
    public String framePacing(){ return str("frame_pacing", "Lowest latency"); }

    // ---- Controls ----
    public String layout()     { return str("layout", "DualSense"); } // DualSense|Compact|Mirrored
    public String buttonStyle(){ return str("button_style", "Feathered"); } // Feathered|Plain|Dark Glass|Outline|Solid Soft
    public int opacityPct()    { return integer("opacity", 55); }
    public int controlSizePct(){ return integer("control_size", 100); }
    public int deadzoneL()     { return integer("deadzone_l", 8); }
    public int deadzoneR()     { return integer("deadzone_r", 8); }
    public String gyroMode()   { return str("gyro_mode", "Off"); } // Off|Always|ADS hold
    public int gyroSensPct()   { return integer("gyro_sens", 100); }
    public boolean haptics()   { return bool("haptics", true); }
    public int hapticsIntensity() { return integer("haptics_intensity", 70); }
    public boolean macros()    { return bool("macros", false); }
    public boolean turbo()     { return bool("turbo", false); }
    public boolean autoHideControls() { return bool("auto_hide_controls", true); }
    public String stickCurve() { return str("stick_curve", "Linear"); }
    public boolean groupControls() { return bool("group_controls", true); }
    public String remap(String button) { return str("remap_" + button, button); }

    // ---- Audio / voice ----
    public boolean gameAudio() { return bool("game_audio", true); }
    public int gameVolumePct() { return integer("game_volume", 100); }
    public boolean mic()       { return bool("mic", true); }
    public boolean voiceChat() { return bool("voice_chat", true); }
    public String voiceJoin()  { return str("voice_join", "Muted"); } // Muted|Open mic
    public boolean pushToTalk(){ return bool("push_to_talk", true); }
    public boolean aec()       { return bool("aec", true); }
    public boolean noiseSuppression() { return bool("noise_suppression", true); }
    public int avSyncMs()      { return integer("av_sync_ms", 0); }

    // ---- Guest / host ----
    public String guestPermission() { return str("guest_permission", "Watch"); }
    public String codeExpiry() { return str("code_expiry", "10 min"); }
    public boolean queue()     { return bool("queue", true); }
    public String turnTimer()  { return str("turn_timer", "Off"); }
    public boolean systemButtonsLock() { return bool("system_buttons_lock", true); }
    public String clipRing()   { return str("clip_ring", "30 s"); }
    public boolean hostApprove() { return bool("host_approve", true); }
    public String idleKick()   { return str("idle_kick", "10 min"); }

    // ---- App ----
    public boolean statsOverlay() { return bool("stats_overlay", false); }
    public boolean pip()       { return bool("pip", true); }
    public boolean recording() { return bool("recording", false); }
    public boolean clips()     { return bool("clips", true); }
    public String theme()      { return str("theme", "Dark"); } // PS-app appearances (8)
    public boolean notifications() { return bool("notifications", true); }
    public boolean keepScreenOn() { return bool("keep_screen_on", true); }

    // ---- Host / join state ----
    public String hostIp()     { return str("host_ip", "192.168.1.143"); }
    public String joinCode()   { return str("join_code", ""); }
    public boolean joinControl() { return bool("join_control", true); }

    /** Best-defaults preset: writes every DEFAULTS.md value explicitly. */
    public void applyBestDefaults() {
        SharedPreferences.Editor e = p.edit();
        e.putString("resolution", "1080p"); e.putInt("fps", 60);
        e.putString("codec", "HEVC"); e.putInt("bitrate", 50);
        e.putBoolean("auto_bitrate", false); e.putInt("bitrate_cap", 25);
        e.putInt("bitrate_floor", 12); e.putBoolean("hdr", true);
        e.putString("upscale_mode", "FSR"); e.putInt("sharpen", 50);
        e.putBoolean("debanding", true); e.putBoolean("framegen", false);
        e.putString("display_fit", "Fit");
        e.putInt("fec", 30); e.putInt("jitter_ms", 17);
        e.putBoolean("pacing", true); e.putString("congestion", "Delay-based");
        e.putInt("input_rate", 120); e.putBoolean("redundant_input", true);
        e.putBoolean("nack", true); e.putBoolean("vsync", true);
        e.putString("frame_pacing", "Lowest latency");
        e.putString("layout", "DualSense"); e.putString("button_style", "Feathered");
        e.putInt("opacity", 55);
        e.putInt("control_size", 100); e.putInt("deadzone_l", 8);
        e.putInt("deadzone_r", 8); e.putString("gyro_mode", "Off");
        e.putInt("gyro_sens", 100); e.putBoolean("haptics", true);
        e.putInt("haptics_intensity", 70); e.putBoolean("macros", false);
        e.putBoolean("turbo", false); e.putBoolean("auto_hide_controls", true);
        e.putString("stick_curve", "Linear"); e.putBoolean("group_controls", true);
        e.putBoolean("game_audio", true); e.putInt("game_volume", 100);
        e.putBoolean("mic", true); e.putBoolean("voice_chat", true);
        e.putString("voice_join", "Muted");
        e.putBoolean("push_to_talk", true); e.putBoolean("aec", true);
        e.putBoolean("noise_suppression", true); e.putInt("av_sync_ms", 0);
        e.putString("guest_permission", "Watch");
        e.putString("code_expiry", "10 min"); e.putBoolean("queue", true);
        e.putString("turn_timer", "Off");
        e.putBoolean("system_buttons_lock", true);
        e.putString("clip_ring", "30 s"); e.putBoolean("host_approve", true);
        e.putString("idle_kick", "10 min");
        e.putBoolean("stats_overlay", false); e.putBoolean("pip", true);
        e.putBoolean("recording", false); e.putBoolean("clips", true);
        e.putString("theme", "Dark"); e.putBoolean("notifications", true);
        e.putBoolean("keep_screen_on", true);
        e.apply();
    }

    /** Reset: clear settings keys, keep host IP / join code / remaps out of
     *  the blast radius only if keepIdentity; default full reset of the
     *  settings above (identity kept so the user is not re-typing codes). */
    public void resetDefaults() {
        String ip = hostIp(), code = joinCode();
        boolean jc = joinControl();
        p.edit().clear().apply();
        put("host_ip", ip); put("join_code", code); put("join_control", jc);
    }

    /** Immutable snapshot handed to StreamSession when a stream starts. */
    public SessionConfig sessionConfig() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("resolution", resolution()); m.put("fps", fps());
        m.put("codec", codec()); m.put("bitrateMbps", bitrateMbps());
        m.put("autoBitrate", autoBitrate()); m.put("bitrateCap", bitrateCap());
        m.put("bitrateFloor", bitrateFloor()); m.put("hdr", hdr());
        m.put("upscaleMode", upscaleMode()); m.put("sharpenPct", sharpenPct());
        m.put("debanding", debanding()); m.put("frameGen", frameGen());
        m.put("displayFit", displayFit());
        m.put("fecPct", fecPct()); m.put("jitterMs", jitterMs());
        m.put("pacing", pacing()); m.put("congestion", congestion());
        m.put("inputRateHz", inputRateHz());
        m.put("redundantInput", redundantInput()); m.put("nack", nack());
        m.put("vsync", vsync()); m.put("framePacing", framePacing());
        m.put("layout", layout()); m.put("buttonStyle", buttonStyle());
        m.put("opacityPct", opacityPct());
        m.put("controlSizePct", controlSizePct());
        m.put("deadzoneL", deadzoneL()); m.put("deadzoneR", deadzoneR());
        m.put("gyroMode", gyroMode()); m.put("gyroSensPct", gyroSensPct());
        m.put("haptics", haptics()); m.put("hapticsIntensity", hapticsIntensity());
        m.put("macros", macros()); m.put("turbo", turbo());
        m.put("autoHideControls", autoHideControls());
        m.put("stickCurve", stickCurve()); m.put("groupControls", groupControls());
        m.put("gameAudio", gameAudio()); m.put("gameVolumePct", gameVolumePct());
        m.put("mic", mic()); m.put("voiceChat", voiceChat());
        m.put("voiceJoin", voiceJoin());
        m.put("pushToTalk", pushToTalk()); m.put("aec", aec());
        m.put("noiseSuppression", noiseSuppression()); m.put("avSyncMs", avSyncMs());
        m.put("guestPermission", guestPermission());
        m.put("codeExpiry", codeExpiry()); m.put("queue", queue());
        m.put("turnTimer", turnTimer());
        m.put("systemButtonsLock", systemButtonsLock());
        m.put("clipRing", clipRing()); m.put("hostApprove", hostApprove());
        m.put("idleKick", idleKick());
        m.put("statsOverlay", statsOverlay()); m.put("pip", pip());
        m.put("recording", recording()); m.put("clips", clips());
        m.put("theme", theme()); m.put("notifications", notifications());
        m.put("keepScreenOn", keepScreenOn());
        return new SessionConfig(m);
    }
}
