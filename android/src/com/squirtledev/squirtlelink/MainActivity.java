package com.squirtledev.squirtlelink;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.View;
import android.view.WindowManager;
import android.content.Intent;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.widget.EditText;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Squirtle Link — jailbreak/local PS streaming client (APK first).
 * Design tokens + layout fractions below are the shared source of truth
 * for the later SwiftUI port (see CONVERSION.md). Screens match approved
 * mocks JailbreakStream-mocks 01-05; controls match approved 03/04.
 */
public class MainActivity extends Activity {
    // ---- Shared design tokens (iOS: LinkTheme) ----
    static final int BG = 0xFF05070A, CARD = 0xFF171B21, CARD2 = 0xFF20262F,
            SUB = 0xFF9AA3AE, BLUE = 0xFF2E8CFF, GREEN = 0xFF22D35F,
            LINE = 0xFF2A313B, WHITE = 0xFFFFFFFF, BLACK = 0xFF05070A;

    Settings settings;
    LinkView view;
    StreamEngine engine;
    String streamMessage = null;
    String pairingPin = null;
    Bitmap psLogo, iconGear, iconHeadset, iconBell, tabPlay, tabSearch, tabSocial;
    final java.util.Map<String, Bitmap> scaledCache = new HashMap<>();

    Bitmap loadAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Exception e) { return null; }
    }

    /** Stepwise high-quality downscale: halve until within 2x of target,
     *  then one filtered scale. Prevents pixelated/shimmering icons when
     *  drawing 288px/2048px PS-app assets at small sizes. Cached. */
    Bitmap scaled(Bitmap src, int targetW, int targetH) {
        if (src == null || targetW <= 0 || targetH <= 0) return src;
        String key = System.identityHashCode(src) + ":" + targetW + "x" + targetH;
        Bitmap hit = scaledCache.get(key);
        if (hit != null) return hit;
        Bitmap cur = src;
        while (cur.getWidth() > targetW * 2 && cur.getHeight() > targetH * 2) {
            Bitmap half = Bitmap.createScaledBitmap(cur,
                    Math.max(targetW, cur.getWidth() / 2),
                    Math.max(targetH, cur.getHeight() / 2), true);
            if (cur != src) cur.recycle();
            cur = half;
        }
        Bitmap out = (cur.getWidth() == targetW && cur.getHeight() == targetH)
                ? cur : Bitmap.createScaledBitmap(cur, targetW, targetH, true);
        if (cur != src && cur != out) cur.recycle();
        scaledCache.put(key, out);
        return out;
    }

    // Screen state
    int screen = 0; // 0 Connect, 1 Join, 2 Settings, 3 Gameplay, 4 Remap, 5 Host, 6 Controls editor
    String hostStatus = "Not checked yet";
    int hostState = 0;              // 0 idle, 1 searching, 2 found, 3 not found
    Streaming.HostInfo foundHost;
    boolean joinConnecting = false;
    String hostingMessage = null; // honest host-payload status, never a fake code/guest
    int settingsCategory = -1; // -1 Settings home, 0 Video .. 5 App
    String joinMessage = null;
    boolean keypadOpen = false;
    // Long-press help popup (in-app card, not a notification)
    String helpTitle = null, helpText = null;
    final Handler helpHandler = new Handler(Looper.getMainLooper());
    Runnable helpDismiss;

    // ---- PS-style in-app notification banner (own design, not
    // default Android/iOS look): dark translucent card, PS logo,
    // accent dot, slide-down. Guest requests carry action pills.
    String bannerKind = null, bannerTitle = null, bannerBody = null;
    long bannerShownAt = 0;
    Runnable bannerDismiss;
    void showBanner(String kind, String title, String body) {
        if (!settings.notifications() && !kind.equals("error") && !kind.equals("pin")) return;
        bannerKind = kind; bannerTitle = title; bannerBody = body;
        bannerShownAt = System.currentTimeMillis();
        if (bannerDismiss != null) helpHandler.removeCallbacks(bannerDismiss);
        bannerDismiss = () -> { bannerKind = null; view.invalidate(); };
        helpHandler.postDelayed(bannerDismiss,
                kind.equals("guest") ? 30000 : kind.equals("pin") ? 180000 : 5200);
        // System twin (custom layout) so it also lands in the shade.
        PsNotify.show(this, title, body, kind.hashCode() & 0xFFFF);
        view.invalidate();
    }
    void dismissBanner() {
        bannerKind = null;
        if (bannerDismiss != null) helpHandler.removeCallbacks(bannerDismiss);
        view.invalidate();
    }

    /** Bottom pill popup: translucent dark, white text, no outline.
     *  Auto-dismisses after ~3s; tap dismisses sooner. */
    void showHelp(String title, String text) {
        helpTitle = title; helpText = text;
        if (helpDismiss != null) helpHandler.removeCallbacks(helpDismiss);
        helpDismiss = () -> { helpTitle = null; helpText = null; view.invalidate(); };
        helpHandler.postDelayed(helpDismiss, 3200);
        view.invalidate();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new Settings(this);
        // Real PlayStation-app assets (extracted in SquirtleStation,
        // copied verbatim): ps-logo 2048x1584, icons 288x288 RGBA white
        // glyphs on transparent, tab_social 1152x1152. No invented icons.
        psLogo = loadAsset("ps-logo.png");
        // Pre-v1.0.10 actual extracted PS gear asset, verbatim.
        iconGear = loadAsset("icon_gear.png");
        iconHeadset = loadAsset("icon_headset.png");
        iconBell = loadAsset("icon_bell.png");
        tabPlay = loadAsset("tab_play.png");
        tabSearch = loadAsset("tab_search.png");
        tabSocial = loadAsset("tab_social.png");
        view = new LinkView(this);
        // Edge-to-edge: tab bar fills the bottom inset instead of a
        // black strip under it (user 2026-12-29). Insets are applied
        // inside LinkView (header offset + tab-bar height).
        if (android.os.Build.VERSION.SDK_INT >= 30)
            getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars());
                view.topInsetPx = bars.top;
                view.bottomInsetPx = bars.bottom;
            } else {
                view.topInsetPx = insets.getSystemWindowInsetTop();
                view.bottomInsetPx = insets.getSystemWindowInsetBottom();
            }
            v.invalidate();
            return insets;
        });
        engine = new StreamEngine(this, settings, new StreamEngine.Ui() {
            @Override public void onState(StreamEngine.State st, String msg) {
                streamMessage = msg;
                if (st == StreamEngine.State.STREAMING) {
                    dismissBanner(); // code connected: auto-close
                    hostState = 2; hostStatus = "Streaming · " + settings.hostIp();
                    showBanner("session", "Connected",
                            "Streaming from your PS5 · " + settings.resolution()
                                    + " " + settings.fps() + " fps");
                } else if (st == StreamEngine.State.FAILED) {
                    hostState = 3; hostStatus = msg;
                    showBanner("error", "Squirtle Link", msg);
                    if (screen == 3) showScreen(0);
                }
                view.invalidate();
            }
            @Override public void onPin(String pin) {
                pairingPin = pin;
                streamMessage = "Pairing PIN " + pin + " — enter it on your PS5";
                view.invalidate();
                showBanner("pin", "Pair with your PS5",
                        "Enter PIN " + pin + " on your PS5 host "
                                + "(ProsperoSunshine pairing / web UI)");
            }
            @Override public void onStats(String perf) { view.invalidate(); }
            @Override public void onRumble(int low, int high) {
                int amp = Math.max(low, high) * 255 / 65535;
                if (amp > 0) {
                    Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                    if (v != null && v.hasVibrator())
                        v.vibrate(VibrationEffect.createOneShot(60,
                                Math.max(1, Math.min(255, amp))));
                }
            }
        });
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(engine.surfaceView, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(view, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        handleIntent(getIntent());
    }

    @Override public void onBackPressed() {
        if (keypadOpen) { keypadOpen = false; view.invalidate(); return; }
        if (helpTitle != null) { helpTitle = null; helpText = null; view.invalidate(); return; }
        if (screen == 2 && settingsCategory >= 0) { showSettingsCategory(-1); return; }
        if (screen == 4 || screen == 6) { settingsCategory = 2; showScreen(2); return; }
        if (screen == 3) {
            if (engine != null) engine.stop(false);
            showScreen(0); return;
        }
        if (screen != 0) { showScreen(0); return; }
        super.onBackPressed();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** Automation/QA extras (also usable by deep links):
     *  --ei screen N (0 Connect 1 Join 2 Settings 3 Gameplay 4 Remap 5 Host)
     *  --ei tab N (bottom-nav switch, animated like the PS app)
     *  --ei animfreeze MS (QA: freeze tab transition at MS; -1 clears)
     *  --ei threefinger 1 (QA: synthetic 3-finger tap on gameplay)
     *  --ei scroll N (dp, applied after layout)
     *  --es set key=value (bool/int/string, persisted like a UI change) */
    void handleIntent(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra("set")) {
            String kv = intent.getStringExtra("set");
            if (kv != null && kv.contains("=")) {
                String k = kv.substring(0, kv.indexOf('=')).trim();
                String v = kv.substring(kv.indexOf('=') + 1).trim().replace("%20", " ");
                java.util.Set<String> boolKeys = new java.util.HashSet<>(java.util.Arrays.asList(
                        "auto_bitrate","hdr","debanding","framegen","pacing","redundant_input",
                        "nack","vsync","haptics","macros","turbo","auto_hide_controls",
                        "group_controls","game_audio","mic","voice_chat","push_to_talk","aec",
                        "noise_suppression","queue","system_buttons_lock","host_approve",
                        "stats_overlay","pip","recording","clips","notifications",
                        "keep_screen_on","join_control"));
                java.util.Set<String> intKeys = new java.util.HashSet<>(java.util.Arrays.asList(
                        "fps","bitrate","bitrate_cap","bitrate_floor","sharpen","fec",
                        "jitter_ms","input_rate","opacity","control_size","deadzone_l",
                        "deadzone_r","gyro_sens","haptics_intensity","game_volume","av_sync_ms"));
                if (boolKeys.contains(k) && (v.equals("true") || v.equals("false")))
                    settings.put(k, Boolean.parseBoolean(v));
                else if (intKeys.contains(k)) {
                    try { settings.put(k, Integer.parseInt(v)); } catch (NumberFormatException ignored) {}
                } else if (k.matches("[a-z_]+") && !boolKeys.contains(k) && !intKeys.contains(k)
                        && !(v.equals("true") || v.equals("false"))) {
                    settings.put(k, v);
                } else if (false) settings.put(k, Boolean.parseBoolean(v));
                else {
                    try { settings.put(k, Integer.parseInt(v)); }
                    catch (NumberFormatException e) {
                        try { settings.put(k, Float.parseFloat(v)); }
                        catch (NumberFormatException e2) { settings.put(k, v); }
                    }
                }
            }
        }
        if (intent.hasExtra("lstickx")) {
            view.forceLStickX = intent.getFloatExtra("lstickx", 0);
            view.forceLStickY = intent.getFloatExtra("lsticky", 0);
        }
        if (intent.hasExtra("rstickx")) {
            view.forceRStickX = intent.getFloatExtra("rstickx", 0);
            view.forceRStickY = intent.getFloatExtra("rsticky", 0);
        }
        if (intent.hasExtra("notify")) {
            String n = intent.getStringExtra("notify");
            view.post(() -> {
                if ("guest".equals(n)) showBanner("guest", "Guest request",
                        "Jordan wants to join your stream");
                else if ("error".equals(n)) showBanner("error", "Stream error",
                        "Connection lost — check your PS5 is still on");
                else showBanner("session", "Connected",
                        "Streaming from your PS5 · 1080p 60 fps");
            });
        }
        if (intent.hasExtra("help")) {
            String[] h = LinkView.HELP.get(intent.getStringExtra("help"));
            if (h != null) view.post(() -> showHelp(h[0], h[1]));
        }
        if (intent.hasExtra("animfreeze")) {
            view.animFreezeMs = intent.getIntExtra("animfreeze", -1);
            // QA freeze must NEVER stick two screens on screen
            // (user hit this live): auto-clear after 2.5 s.
            if (view.animFreezeMs >= 0)
                view.postDelayed(() -> {
                    view.animFreezeMs = -1;
                    view.animFromScreen = -1;
                    view.invalidate();
                }, 2500);
        }
        if (intent.hasExtra("screen")) { int sc = intent.getIntExtra("screen", 0); if (sc >= 0 && sc <= 6) showScreen(sc); }
        if (intent.hasExtra("tab")) { int tb = intent.getIntExtra("tab", 0); if (tb == 0 || tb == 1 || tb == 2 || tb == 5) showTabScreen(tb); }
        if (intent.hasExtra("settingscat")) {
            int cat = intent.getIntExtra("settingscat", -1);
            settingsCategory = (cat >= -1 && cat <= 5) ? cat : -1;
            showScreen(2);
        }
        if (intent.hasExtra("threefinger"))
            view.postDelayed(() -> view.synthesizeThreeFingerTap(), 350);
        if (intent.hasExtra("scroll")) {
            final int dpScroll = intent.getIntExtra("scroll", 0);
            view.post(() -> { view.scrollY = dpScroll * view.u; view.invalidate(); });
        }
        view.invalidate();
    }

    void showScreen(int s) {
        // Direct navigation kills any in-flight transition overlay.
        if (view != null && view.animFreezeMs < 0) view.animFromScreen = -1;
        screen = s;
        keypadOpen = false;
        if (view != null) view.scrollY = 0; // every screen starts at top
        if (s == 3 || s == 6) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            if (settings.keepScreenOn())
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (view != null) view.invalidate();
    }

    static int tabIndexForScreen(int s) {
        switch (s) {
            case 0: return 0;
            case 1: return 1;
            case 5: return 2; // Host
            case 2: case 4: return 3; // Settings / Remap
            default: return -1;
        }
    }

    /** Bottom-nav switch with the measured PS-app animation (Station
     *  pass 30): pill + selected colors swap instantly at the new tab
     *  (pill never slides); outgoing page holds, then slides away
     *  from the travel direction and fades to blank; incoming page
     *  fades in and settles down into place. Icon/label colors
     *  crossfade smoothly over the same beat. */
    void showTabScreen(int s) {
        if (s == screen || screen == 3 || s == 3) { showScreen(s); return; }
        int from = tabIndexForScreen(screen), to = tabIndexForScreen(s);
        if (from < 0 || to < 0) { showScreen(s); return; }
        int fromScreen = screen;
        float fromScroll = view.scrollY;
        showScreen(s);
        view.animFromScreen = fromScreen;
        view.animFromScroll = fromScroll;
        view.animDir = to > from ? 1 : -1;
        view.animStartMs = System.currentTimeMillis();
        view.tabPrevIndex = from;
        view.tabAnimStartMs = view.animStartMs;
        view.postInvalidateOnAnimation();
        // Watchdog: transition overlay dies even if a frame is dropped.
        view.postDelayed(() -> {
            if (view.animFreezeMs < 0
                    && System.currentTimeMillis() - view.animStartMs >= LinkView.TAB_ANIM_MS) {
                view.animFromScreen = -1;
                view.invalidate();
            }
        }, LinkView.TAB_ANIM_MS + 120);
    }

    /** Settings category push/pop, PS-app style: same slide/fade
     *  transition as bottom nav, direction by push vs back. */
    void showSettingsCategory(int cat) {
        if (screen != 2) { settingsCategory = cat; showTabScreen(2); return; }
        if (cat == settingsCategory) return;
        view.animFromScreen = 2;
        view.animFromCat = settingsCategory;
        view.animFromScroll = view.scrollY;
        view.animDir = cat >= 0 ? 1 : -1;
        view.animStartMs = System.currentTimeMillis();
        view.postInvalidateOnAnimation();
        settingsCategory = cat;
        view.scrollY = 0;
        view.invalidate();
    }

    void haptic() {
        if (!settings.haptics()) return;
        int intensity = settings.hapticsIntensity();
        if (intensity <= 0) return;
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                long ms = 4 + Math.round(intensity * 0.22f); // 5..26 ms
                int amp = Math.max(1, Math.min(255, Math.round(255 * intensity / 100f)));
                v.vibrate(VibrationEffect.createOneShot(ms, amp));
                return;
            }
        } catch (Exception ignored) { }
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    void playMyPs5() {
        showScreen(3);
        engine.connect();
    }
    void checkHost() { probeHost(0); }
    void startHosting() {
        hostingMessage = "Checking your PS5…";
        view.invalidate();
        probeHost(2);
    }

    /** purpose: 0 = status check, 1 = Play My PS5, 2 = Start Hosting.
     *  Hosting itself runs on the PS5 host payload, which is not
     *  integrated yet — Start Hosting probes for real and then says
     *  so. It never generates a code or pretends a guest can join. */
    void probeHost(int purpose) {
        if (hostState == 1) return;
        hostState = 1;
        hostStatus = "Searching " + settings.hostIp() + ":" + Streaming.SUNSHINE_HTTP_PORT + "…";
        view.invalidate();
        Streaming.probe(settings.hostIp(), host -> {
            if (host != null) {
                foundHost = host;
                hostState = 2;
                hostStatus = (host.name != null ? host.name : "Sunshine host")
                        + " · " + host.rttMs + " ms"
                        + (host.paired ? " · paired" : " · pairing needed");
                if (purpose == 1) {
                    showScreen(3);
                    engine.connect();
                } else if (purpose == 2) {
                    hostingMessage = "PS5 found, but the Squirtle Link host "
                            + "payload isn't integrated yet — hosting will start "
                            + "on the console, and no code was generated. "
                            + "Nobody can join yet.";
                }
            } else {
                foundHost = null;
                hostState = 3;
                hostStatus = "No host found at " + settings.hostIp()
                        + " — is ProsperoSunshine running?";
                if (purpose == 2)
                    hostingMessage = "Couldn't reach your PS5 at "
                            + settings.hostIp() + ". Check it's on, jailbroken, "
                            + "and the host payload is running.";
            }
            view.invalidate();
        });
    }

    void editHostIp() {
        EditText et = new EditText(this);
        et.setText(settings.hostIp());
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setSelection(et.getText().length());
        new AlertDialog.Builder(this)
                .setTitle("PS5 IP address")
                .setMessage("Sunshine / ProsperoSunshine host on your Wi-Fi.")
                .setView(et)
                .setPositiveButton("Save", (d, w) -> {
                    String ip = et.getText().toString().trim();
                    if (!ip.isEmpty()) {
                        settings.put("host_ip", ip);
                        hostState = 0; hostStatus = "Not checked yet";
                        view.invalidate();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void sendJoinRequest() {
        if (settings.joinCode().length() != 8) {
            joinMessage = "Enter the host's 8-digit code first.";
            view.invalidate();
            return;
        }
        joinConnecting = true;
        joinMessage = null;
        view.invalidate();
        // TODO: broker code lookup + ICE path to PS5 host. Until the broker
        // is integrated this honestly reports unreachable after the attempt;
        // Cancel works during the attempt.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!joinConnecting) return;
            joinConnecting = false;
            joinMessage = "Couldn't reach the host. Guest broker isn't "
                    + "integrated in v1.0.17 yet — code and permission are saved.";
            view.invalidate();
        }, 3500);
    }

    // ================= View =================
    class LinkView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Object[]> hits = new ArrayList<>(); // {RectF, action}
        float u;                 // dp unit = width/390 portrait
        float scrollY = 0, downY = 0, downScroll = 0;
        float downX = 0;
        boolean longPressFired = false;
        final Handler longPressHandler = new Handler(Looper.getMainLooper());
        Runnable longPressRunnable;
        boolean draggingSlider = false;
        boolean tabDownFired = false;
        int lastBarColor = 0;
        String sliderKey = null;
        float sliderMin, sliderMax;
        RectF sliderRect;
        // gameplay touch state
        final Set<String> pressed = new HashSet<>();
        final Map<Integer, String> pointerBtn = new HashMap<>();
        float lStickX = 0, lStickY = 0, rStickX = 0, rStickY = 0;
        // Max thumb travel from ring center (dp): 17 -> 20 -> 24
        // (user 2026-12-29). Thumb center can pull well past the
        // outer ring edge; input value clamps at this maximum and
        // past-limit whitening starts beyond it.
        static final float STICK_TRAVEL_DP = 24f;
        // Past-limit whitening: target 0..1 per stick, display value
        // eases toward it each frame (smooth, subtle, never glowing).
        float lStickOverTarget = 0, rStickOverTarget = 0;
        float lStickOver = 0, rStickOver = 0;
        // QA test hook: forced deflection in units of stick travel
        // (--ef lstickx 1.3 = pulled 30% past the limit). NaN = off.
        float forceLStickX = Float.NaN, forceLStickY = 0;
        float forceRStickX = Float.NaN, forceRStickY = 0;
        final Map<Integer, float[]> stickBase = new HashMap<>();
        // Bottom-nav transition state (PS-app measured, see showTabScreen)
        int animFromScreen = -1, animDir = 1, tabPrevIndex = -1, animFromCat = -1;
        float animFromScroll = 0;
        long animStartMs = 0, tabAnimStartMs = 0;
        int animFreezeMs = -1; // QA hook: freeze transition at this ms
        float topInsetPx = 0, bottomInsetPx = 0;
        float tabBarH() { return dp(78) + bottomInsetPx; }
        float bottomBarH() { return keypadOpen ? dp(300) + bottomInsetPx : tabBarH(); }
        static final long TAB_ANIM_MS = 540; // unmistakable slide (user: 360 read as teleport)
        // 3-finger tap to leave gameplay (user 2026-12-29). PS button
        // also still goes home (user choice, unchanged).
        final Map<Integer, Long> pointerDownAt = new HashMap<>();
        final Map<Integer, float[]> pointerStart = new HashMap<>();
        boolean threeTapCandidate = false;
        long threeTapStartMs = 0;
        float threeTapMaxMove = 0;

        LinkView(Context c) { super(c); setBackgroundColor(BG); }

        float dp(float v) { return v * u; }

        // PS-app appearance themes (palettes frame-sampled in
        // SquirtleStation): Match Device / Dark / Light / Starlight
        // Blue / Nova Pink / Cosmic Red / Galactic Purple / Midnight
        // Black. Columns: bg, card, card2, sub, tabBg, tabPill,
        // accent, line. Text is white except Light (black).
        static final String[] THEME_NAMES = {"Match Device", "Dark", "Light",
                "Starlight Blue", "Nova Pink", "Cosmic Red",
                "Galactic Purple", "Midnight Black"};
        // Exact Station frame-sampled PS palettes (Core.swift pass 11/29,
        // Android pass 14): bg, card, card2(segSel), sub, tabBg, tabPill,
        // accent(radio), line(field), tabOff(glyph), toggleOff.
        static final int[][] THEMES = {
            null,
            {0xFF121314,0xFF1D1E20,0xFF2C2D33,0xFF9A9A9A,0xFF1F2024,0xFF303134,0xFFFFFFFF,0xFF232426,0xFFB2B2B2,0xFF595959},
            {0xFFFFFFFF,0xFFF2F2F4,0xFFFFFFFF,0xFF666666,0xFFEDEDF0,0xFFD8D8DE,0xFF0578D5,0xFFEBEBEF,0xFF404040,0xFFC7C7CC},
            {0xFF1B222C,0xFF252E3A,0xFF364355,0xFF9FB0C3,0xFF303B4A,0xFF424F63,0xFF0385BF,0xFF2B3542,0xFFC4D2E4,0xFF4A5A6E},
            {0xFF281322,0xFF36202F,0xFF4A3042,0xFFC4A3B8,0xFF402A3B,0xFF54384D,0xFFE7005F,0xFF3D2838,0xFFDCC6D6,0xFF6B4A5E},
            {0xFF1F121B,0xFF2C1C28,0xFF402B3B,0xFFBFA3B4,0xFF382633,0xFF4C3545,0xFFA8003D,0xFF342231,0xFFD8C4D2,0xFF63485A},
            {0xFF181520,0xFF242130,0xFF372F4D,0xFFACA6C4,0xFF302B42,0xFF423C59,0xFF3818A9,0xFF2C273D,0xFFCCC6E4,0xFF554E73},
            {0xFF000000,0xFF141416,0xFF22232A,0xFF8C8C8C,0xFF26272C,0xFF37383C,0xFFFFFFFF,0xFF1C1D22,0xFFC7C7C7,0xFF595959},
        };
        // Vivid swatches sampled from real PS Appearance frames.
        static final int[] THEME_SWATCH = {0xFF000000, 0xFF000000, 0xFFFFFFFF,
                0xFF53BCF5, 0xFFEB3E99, 0xFFA91D4E, 0xFF472D96, 0xFF000000};
        int themeIdx() {
            String t = settings.theme();
            // Migrate pre-v1.0.10 names.
            if (t.equals("PS Blue")) t = "Starlight Blue";
            if (t.equals("Black")) t = "Midnight Black";
            for (int i = 0; i < THEME_NAMES.length; i++)
                if (THEME_NAMES[i].equals(t)) return i;
            return 1;
        }
        int[] palette() {
            int idx = themeIdx();
            if (idx == 0) {
                int night = getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                idx = night == android.content.res.Configuration.UI_MODE_NIGHT_YES ? 1 : 2;
            }
            return THEMES[idx];
        }
        boolean lightTheme() { return palette() == THEMES[2]; }
        int bgColor()    { return palette()[0]; }
        int cardColor()  { return palette()[1]; }
        int card2Color() { return palette()[2]; }
        int subColor()   { return palette()[3]; }
        int tabBgColor() { return palette()[4]; }
        int tabPillColor() { return palette()[5]; }
        int accentColor(){ return palette()[6]; }
        int lineColor()  { return palette()[7]; }
        int tabOffColor(){ return palette()[8]; }
        int toggleOffColor() { return palette()[9]; }
        int fg()         { return lightTheme() ? 0xFF000000 : WHITE; }
        int primaryBg()  { return fg(); }
        int primaryFg()  { return lightTheme() ? WHITE : BLACK; }
        int effectiveThemeIdx() {
            int idx = themeIdx();
            if (idx == 0) {
                int night = getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                idx = night == android.content.res.Configuration.UI_MODE_NIGHT_YES ? 1 : 2;
            }
            return idx;
        }
        /** Living Room PS5 / gameplay mountains artwork recolors
         *  with the theme (user 2026-12-29): 3 gradient stops. */
        int[] artGradient() {
            int[] pal = palette();
            return new int[]{pal[4], pal[1], pal[0]};
        }

        /** Draw a real PS-app icon centered at (cx,cy), tinted, no box.
         *  Source is pre-scaled stepwise (see scaled()) + FILTER_BITMAP. */
        void drawIcon(Canvas c, Bitmap icon, float cx, float cy, float sizeDp, int tint) {
            if (icon == null) return;
            float size = dp(sizeDp);
            float aspect = (float) icon.getWidth() / icon.getHeight();
            float w = aspect >= 1 ? size : size * aspect;
            float h = aspect >= 1 ? size / aspect : size;
            Bitmap bmp = scaled(icon, Math.max(1, Math.round(w)), Math.max(1, Math.round(h)));
            Paint ip = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            ip.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
            c.drawBitmap(bmp, cx - w / 2, cy - h / 2, ip);
        }
        void drawLogo(Canvas c, float x, float y, float hDp, int alpha) {
            if (psLogo == null) return;
            float h = dp(hDp), w = h * psLogo.getWidth() / psLogo.getHeight();
            Bitmap bmp = scaled(psLogo, Math.max(1, Math.round(w)), Math.max(1, Math.round(h)));
            Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            lp.setAlpha(alpha);
            if (alpha == 255 && lightTheme())
                lp.setColorFilter(new PorterDuffColorFilter(BLACK, PorterDuff.Mode.SRC_IN));
            c.drawBitmap(bmp, x, y, lp);
        }

        /** PS-style slider: 6dp rounded track, filled portion in
         *  foreground, 22dp white thumb with soft ring + accent core
         *  while dragging. Track inset by thumb radius, no clipping. */
        void drawSlider(Canvas c, RectF track, float frac, boolean active) {
            float r = track.height() / 2f;
            rrect(c, track, r / u, card2Color());
            float fx = track.left + track.width() * clamp(frac, 0f, 1f);
            if (fx > track.left + r)
                rrect(c, new RectF(track.left, track.top, fx, track.bottom),
                        r / u, fg());
            float tr = dp(11);
            p.setStyle(Paint.Style.FILL); p.setColor(0x33000000);
            c.drawCircle(fx, track.centerY() + dp(1.5f), tr, p);
            p.setColor(WHITE);
            c.drawCircle(fx, track.centerY(), tr, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1));
            p.setColor(0xFFC9CDD3);
            c.drawCircle(fx, track.centerY(), tr - dp(0.5f), p);
            if (active) {
                p.setStyle(Paint.Style.FILL); p.setColor(accentColor());
                c.drawCircle(fx, track.centerY(), dp(4.5f), p);
            }
        }

        void text(Canvas c, String s, float x, float y, float size, int color,
                  boolean bold, Paint.Align align) {
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(color);
            p.setTextSize(dp(size));
            p.setTypeface(bold ? Typeface.create("sans-serif-medium", Typeface.NORMAL)
                               : Typeface.create("sans-serif", Typeface.NORMAL));
            p.setTextAlign(align);
            c.drawText(s, x, y, p);
        }
        void lightText(Canvas c, String s, float x, float y, float size, int color) {
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(color);
            p.setTextSize(dp(size));
            p.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            p.setTextAlign(Paint.Align.LEFT);
            c.drawText(s, x, y, p);
        }
        void rrect(Canvas c, RectF r, float rad, int color) {
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(color);
            c.drawRoundRect(r, dp(rad), dp(rad), p);
        }
        void hit(RectF r, String action) { hits.add(new Object[]{r, action}); }

        @Override protected void onDraw(Canvas c) {
            u = (screen == 3 || screen == 6 ? Math.min(getWidth(), getHeight()) : getWidth()) / 390f;
            if (screen == 3) // gameplay unit scales with control-size setting
                u = stageScale() * settings.controlSizePct() / 100f
                        * (settings.layout().equals("Compact") ? 0.85f : 1f);
            if (screen == 6) // editor stage is letterboxed smaller (below)
                u = editorStage().width() / 844f * settings.controlSizePct() / 100f
                        * (settings.layout().equals("Compact") ? 0.85f : 1f);
            hits.clear();
            // Bottom inset strip (ARC app-bounds) shows the window
            // background: paint it + nav bar tab-bar color so the
            // bottom is full, no black line (user 2026-12-29).
            int barCol = tabBgColor();
            if (barCol != lastBarColor) {
                lastBarColor = barCol;
                getWindow().setBackgroundDrawable(new ColorDrawable(barCol));
                getWindow().setNavigationBarColor(barCol);
            }
            boolean liveVideo = screen == 3 && engine != null
                    && engine.surfaceView.getVisibility() == View.VISIBLE;
            if (!liveVideo) c.drawColor(bgColor());
            if (screen == 3) { drawGameplay(c); drawBanner(c); return; }
            if (screen == 6) { drawEditor(c); drawBanner(c); return; }
            drawHeader(c);
            java.util.List<Object[]> headerHits = new ArrayList<>(hits);
            float endY;
            long animElapsed = animFreezeMs >= 0 ? animFreezeMs
                    : System.currentTimeMillis() - animStartMs;
            if (animFromScreen >= 0 && animElapsed < TAB_ANIM_MS) {
                float t = animElapsed / (float) TAB_ANIM_MS;
                // Full-width directional slide (user 2026-12-29):
                // next page scrolls over from the right, back scrolls
                // back from the left, like the PS app / Station.
                // Both pages move together from t=0; outgoing exits
                // the opposite side. Header + tab pill stay put.
                // Smoothstep, NOT cubic-out: cubic-out did ~88% of
                // the travel in the first half and read as a teleport
                // on the Chromebook (user 2026-12-29). Smoothstep
                // keeps visible motion across the full slide.
                float ease = t * t * (3 - 2 * t);
                float wpx = getWidth();
                int incomingCat = settingsCategory;
                if (animFromScreen == 2) settingsCategory = animFromCat;
                drawContent(c, animFromScreen, animFromScroll,
                        -animDir * wpx * ease, 0, 255);
                settingsCategory = incomingCat;
                hits.clear(); hits.addAll(headerHits);
                endY = drawContent(c, screen, scrollY,
                        animDir * wpx * (1 - ease), 0, 255);
                // No stale-coordinate taps mid-slide.
                hits.clear(); hits.addAll(headerHits);
                if (animFreezeMs < 0) postInvalidateOnAnimation();
            } else {
                animFromScreen = -1;
                endY = drawContent(c, screen, scrollY, 0, 0, 255);
            }
            // Content coords are absolute; visible bottom sits above the
            // tab bar. +padding so the last card clears the tab bar fully
            // instead of being cut by it (v1.0.0 Hosting-card bug).
            float visibleBottom = getHeight() - bottomBarH();
            maxScroll = Math.max(0, endY + dp(28) - visibleBottom);
            if (scrollY > maxScroll) { scrollY = maxScroll; postInvalidate(); }
            if (scrollY < 0) { scrollY = 0; postInvalidate(); }
            if (keypadOpen) drawKeypad(c); else drawTabBar(c);
            if ((screen == 2 && settingsCategory >= 0) || screen == 4)
                drawFloatingBack(c);
            drawHelpPopup(c);
            drawBanner(c);
        }
        float maxScroll = 0;

        float drawContent(Canvas c, int scr, float scroll,
                            float dx, float dy, int alpha) {
            c.save();
            c.clipRect(0, dp(64) + topInsetPx, getWidth(),
                    getHeight() - bottomBarH());
            c.translate(dx, dy - scroll + topInsetPx);
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(bgColor());
            c.drawRect(-dp(24), scroll - dp(80), getWidth() + dp(24),
                    scroll + getHeight(), p);
            int layer = alpha < 255 ? c.saveLayerAlpha(null, alpha) : -1;
            float endY = scr == 0 ? drawConnect(c)
                    : scr == 1 ? drawJoin(c)
                    : scr == 5 ? drawHost(c)
                    : scr == 4 ? drawRemap(c) : drawSettings(c);
            if (layer >= 0) c.restoreToCount(layer);
            c.restore();
            return endY;
        }

        /** PS-app floating white circular back button, bottom-left. */
        void drawFloatingBack(Canvas c) {
            float cx = dp(38), cy = getHeight() - tabBarH() - dp(38);
            p.setStyle(Paint.Style.FILL); p.setColor(WHITE);
            c.drawCircle(cx, cy, dp(24), p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.6f));
            p.setColor(BLACK); p.setStrokeCap(Paint.Cap.ROUND);
            Path ch = new Path();
            ch.moveTo(cx + dp(4), cy - dp(8)); ch.lineTo(cx - dp(5), cy);
            ch.lineTo(cx + dp(4), cy + dp(8));
            c.drawPath(ch, p); p.setStrokeCap(Paint.Cap.BUTT);
            // Obvious label so back is never a mystery (user
            // couldn't find how to go back, 2026-12-29).
            RectF lbl = new RectF(cx + dp(30), cy - dp(15), cx + dp(88), cy + dp(15));
            rrect(c, lbl, 15, 0xD9111418);
            text(c, "Back", lbl.centerX(), lbl.centerY() + dp(5), 13.5f,
                    WHITE, true, Paint.Align.CENTER);
            hit(new RectF(cx - dp(26), cy - dp(26), cx + dp(92), cy + dp(26)),
                    "floating:back");
        }

        void drawHeader(Canvas c) {
            c.save(); c.translate(0, topInsetPx);
            float x = dp(22);
            if (psLogo != null) {
                float h = dp(30), w = h * psLogo.getWidth() / psLogo.getHeight();
                drawLogo(c, x, dp(18), 30, 255);
                x += w + dp(12);
            }
            text(c, "Squirtle Link", x, dp(34), 19, fg(), true, Paint.Align.LEFT);
            text(c, "Jailbreak streaming", x, dp(52), 12.5f, subColor(), false, Paint.Align.LEFT);
            // Settings lives top-right (real PS-app gear, no invented
            // sun-gear) on every main screen; bottom nav is
            // Connect / Join / Host only (user 2026-12-29).
            float gx = getWidth() - dp(40), gy = dp(34);
            // Just the gear, no button background/circle (PS app).
            drawIcon(c, iconGear, Math.round(gx), Math.round(gy), 26, fg());
            hit(new RectF(gx - dp(24), gy - dp(24) + topInsetPx,
                    gx + dp(24), gy + dp(24) + topInsetPx), "tab:2");
            c.restore();
        }

        float fitSize(String s, float size, float maxW) {
            p.setTextSize(dp(size));
            while (size > 9.5f && p.measureText(s) > maxW) {
                size -= 0.5f;
                p.setTextSize(dp(size));
            }
            return size;
        }
        void titleBlock(Canvas c, String title, String sub) {
            lightText(c, title, dp(22), dp(122),
                    fitSize(title, 40, getWidth() - dp(110)), fg());
            text(c, sub, dp(22), dp(148),
                    fitSize(sub, 15, getWidth() - dp(44)), subColor(), false, Paint.Align.LEFT);
        }

        // ---------- Connect ----------
        float drawConnect(Canvas c) {
            titleBlock(c, "Connect", "Your PS5, anywhere in the house.");
            float x = dp(22), w = getWidth() - dp(44), y = dp(168);
            // Host card with drawn gradient art (placeholder, not a screenshot)
            RectF card = new RectF(x, y, x + w, y + dp(156));
            c.save();
            Path clip = new Path();
            clip.addRoundRect(card, dp(22), dp(22), Path.Direction.CW);
            c.clipPath(clip);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, y, w, y + dp(156),
                    artGradient(), null, Shader.TileMode.CLAMP));
            c.drawRect(card, p);
            p.setShader(null);
            // abstract ridge silhouettes
            int[] ridge = {0x66000000, 0x88000000, 0xAA000000};
            for (int i = 0; i < 3; i++) {
                Path rp = new Path();
                float base = y + dp(58 + i * 30);
                rp.moveTo(x, y + dp(156));
                for (int s = 0; s <= 6; s++) {
                    rp.lineTo(x + w * s / 6f,
                            base + (float) Math.sin(s * 1.7 + i * 2.1) * dp(16));
                }
                rp.lineTo(x + w, y + dp(156)); rp.close();
                p.setColor(ridge[i]); c.drawPath(rp, p);
            }
            if (psLogo != null) { // faint watermark, right side of card art
                float lh = dp(96), lw2 = lh * psLogo.getWidth() / psLogo.getHeight();
                drawLogo(c, x + w - lw2 - dp(18), y + dp(14), 96, 46);
            }
            // status overlay bar
            rrect(c, new RectF(x, y + dp(100), x + w, y + dp(156)), 0, 0xB3000000);
            c.restore();
            int dot = hostState == 2 ? GREEN : hostState == 1 ? 0xFFFFC24B
                    : hostState == 3 ? 0xFFFF5A5A : subColor();
            p.setStyle(Paint.Style.FILL); p.setColor(dot);
            c.drawCircle(x + dp(20), y + dp(112), dp(4.5f), p);
            text(c, hostState == 2 ? "PS5 READY" : hostState == 1 ? "SEARCHING"
                    : hostState == 3 ? "NOT FOUND" : "PS5 HOST",
                    x + dp(32), y + dp(117), 11.5f, WHITE, true, Paint.Align.LEFT);
            text(c, "Living Room PS5", x + dp(18), y + dp(141), 21, WHITE, true, Paint.Align.LEFT);
            text(c, settings.hostIp(), x + w - dp(18), y + dp(141), 13, 0xFFD6DCE4,
                    false, Paint.Align.RIGHT);
            hit(new RectF(x + w - dp(130), y + dp(100), x + w, y + dp(156)), "edit-ip");
            y += dp(156 + 14);
            // Play pill
            RectF play = new RectF(x + dp(14), y, x + w - dp(14), y + dp(54));
            rrect(c, play, 27, fg());
            text(c, hostState == 1 ? "Searching…" : "Play My PS5",
                    play.centerX(), play.centerY() + dp(6), 17, primaryFg(), true, Paint.Align.CENTER);
            hit(play, "play");
            y += dp(54 + 14);
            // Quality chips (live from settings)
            String[][] chips = {
                    {settings.resolution(), settings.fps() + " fps"},
                    {settings.codec(), settings.hdr() ? "HDR" : "SDR"},
                    {settings.bitrateMbps() + " Mbps", "Local"}};
            float cw = (w - dp(20)) / 3f;
            for (int i = 0; i < 3; i++) {
                RectF ch = new RectF(x + i * (cw + dp(10)), y, x + i * (cw + dp(10)) + cw, y + dp(56));
                rrect(c, ch, 16, cardColor());
                text(c, chips[i][0], ch.left + dp(14), y + dp(26), 16, fg(), true, Paint.Align.LEFT);
                text(c, chips[i][1], ch.left + dp(14), y + dp(45), 12.5f, subColor(), false, Paint.Align.LEFT);
            }
            y += dp(56 + 14);
            // Join card
            RectF join = new RectF(x, y, x + w, y + dp(76));
            rrect(c, join, 20, cardColor());
            drawIcon(c, tabSearch, x + dp(34), y + dp(38), 30, fg());
            text(c, "Join a Stream", x + dp(64), y + dp(35), 18, fg(), true, Paint.Align.LEFT);
            text(c, "Enter a host code", x + dp(64), y + dp(57), 13.5f, subColor(), false, Paint.Align.LEFT);
            chevron(c, x + w - dp(26), y + dp(38));
            hit(join, "tab:1");
            y += dp(76 + 14);
            // Hosting card
            RectF host = new RectF(x, y, x + w, y + dp(104));
            rrect(c, host, 20, cardColor());
            drawIcon(c, tabPlay, x + dp(34), y + dp(36), 34, fg());
            text(c, "Host your PS5", x + dp(64), y + dp(40), 18, fg(), true, Paint.Align.LEFT);
            text(c, "Guests join direct to your console", x + dp(64), y + dp(62), 13.5f, subColor(),
                    false, Paint.Align.LEFT);
            chevron(c, x + w - dp(26), y + dp(52));
            RectF pill = new RectF(x + dp(64), y + dp(72), x + dp(158), y + dp(96));
            rrect(c, pill, 12, 0xFF14351F);
            text(c, "Open Host", pill.centerX(), pill.centerY() + dp(4.5f), 12.5f,
                    GREEN, true, Paint.Align.CENTER);
            hit(host, "tab:5");
            y += dp(104 + 14);
            // Honest status / preview controls
            if (hostStatus != null) {
                text(c, hostStatus, x + dp(4), y + dp(14), 13,
                        hostState == 3 ? 0xFFFF8A8A : subColor(), false, Paint.Align.LEFT);
                y += dp(26);
            }
            RectF prev = new RectF(x, y, x + w, y + dp(52));
            rrect(c, prev, 26, card2Color());
            text(c, "Preview touch controls", prev.centerX(), prev.centerY() + dp(5.5f),
                    15.5f, fg(), true, Paint.Align.CENTER);
            hit(prev, "preview-controls");
            return y + dp(52 + 24);
        }

        void chevron(Canvas c, float cx, float cy) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.2f)); p.setColor(subColor());
            Path ch = new Path();
            ch.moveTo(cx - dp(4), cy - dp(7)); ch.lineTo(cx + dp(4), cy);
            ch.lineTo(cx - dp(4), cy + dp(7));
            c.drawPath(ch, p);
        }


        // ---------- Host ----------
        /** Hosting area: status probe is real; Start Hosting, code,
         *  guest approval and live-session controls are the real UI
         *  for the PS5 host payload, clearly labeled until that
         *  payload is integrated. No fake code, guest or session. */
        float drawHost(Canvas c) {
            titleBlock(c, "Host your PS5", "Guests join direct to your console.");
            float x = dp(22), w = getWidth() - dp(44), y = dp(166);
            // Status card (real probe)
            RectF status = new RectF(x, y, x + w, y + dp(118));
            rrect(c, status, 22, cardColor());
            drawIcon(c, tabSocial, x + dp(38), y + dp(42), 36, fg());
            text(c, "Living Room PS5", x + dp(70), y + dp(38), 19, fg(), true,
                    Paint.Align.LEFT);
            int dot = hostState == 2 ? GREEN : hostState == 1 ? 0xFFFFC24B
                    : hostState == 3 ? 0xFFFF5A5A : subColor();
            p.setStyle(Paint.Style.FILL); p.setColor(dot);
            c.drawCircle(x + dp(76), y + dp(58), dp(4.5f), p);
            text(c, hostState == 2 ? "PS5 READY" : hostState == 1 ? "CHECKING…"
                    : hostState == 3 ? "NOT FOUND" : "NOT CHECKED",
                    x + dp(88), y + dp(63), 12, fg(), true, Paint.Align.LEFT);
            text(c, settings.hostIp(), x + w - dp(20), y + dp(63), 13, subColor(), false,
                    Paint.Align.RIGHT);
            RectF check = new RectF(x + dp(20), y + dp(76), x + w - dp(20), y + dp(76 + 34));
            rrect(c, check, 17, card2Color());
            text(c, hostState == 1 ? "Checking…" : "Check PS5", check.centerX(),
                    check.centerY() + dp(5.5f), 15, fg(), true, Paint.Align.CENTER);
            hit(check, "host-check");
            y += dp(118 + 14);
            // Start hosting
            RectF start = new RectF(x, y, x + w, y + dp(54));
            rrect(c, start, 27, fg());
            text(c, "Start Hosting", start.centerX(), start.centerY() + dp(6), 17,
                    primaryFg(), true, Paint.Align.CENTER);
            hit(start, "host-start");
            y += dp(54 + 10);
            text(c, "Hosting runs on the PS5 itself — this phone is not a middleman.",
                    x + dp(4), y + dp(12), 12.5f, subColor(), false, Paint.Align.LEFT);
            y += dp(34);
            if (hostingMessage != null) {
                RectF msg = new RectF(x, y, x + w, y + dp(74));
                rrect(c, msg, 18, 0xFF2A2113);
                drawWrapped(c, hostingMessage, x + dp(18), y + dp(28), w - dp(36),
                        13.5f, 0xFFFFD9A0);
                y += dp(74 + 14);
            }
            // Guest code card — placeholder dashes, never a fake code
            RectF codeCard = new RectF(x, y, x + w, y + dp(140));
            rrect(c, codeCard, 22, cardColor());
            text(c, "GUEST CODE", x + dp(22), y + dp(32), 12, subColor(), true, Paint.Align.LEFT);
            text(c, "----  ----", x + w / 2, y + dp(82), 40, fg(), true,
                    Paint.Align.CENTER);
            text(c, "Appears on your TV and here when hosting starts",
                    x + w / 2, y + dp(106), 12.5f, subColor(), false, Paint.Align.CENTER);
            text(c, "Expires " + settings.codeExpiry() + " · single-use",
                    x + w / 2, y + dp(124), 12.5f, subColor(), false, Paint.Align.CENTER);
            y += dp(140 + 14);
            // Guest approval
            RectF approve = new RectF(x, y, x + w, y + dp(166));
            rrect(c, approve, 22, cardColor());
            text(c, "Guest requests", x + dp(22), y + dp(36), 18, fg(), true,
                    Paint.Align.LEFT);
            text(c, "No requests yet. When a guest enters your code,",
                    x + dp(22), y + dp(62), 13.5f, subColor(), false, Paint.Align.LEFT);
            text(c, "approve them here or on the TV.",
                    x + dp(22), y + dp(82), 13.5f, subColor(), false, Paint.Align.LEFT);
            String[] labels = {"View only", "Control", "Deny"};
            float bw = (w - dp(44) - dp(20)) / 3f;
            for (int i = 0; i < 3; i++) {
                RectF b = new RectF(x + dp(22) + i * (bw + dp(10)), y + dp(100),
                        x + dp(22) + i * (bw + dp(10)) + bw, y + dp(100 + 42));
                rrect(c, b, 21, card2Color());
                text(c, labels[i], b.centerX(), b.centerY() + dp(5.5f), 14.5f,
                        subColor(), true, Paint.Align.CENTER);
                hit(b, "host-stub:No guest is waiting yet — approval unlocks "
                        + "when the PS5 host payload is integrated.");
            }
            y += dp(166 + 14);
            // Live session
            RectF live = new RectF(x, y, x + w, y + dp(196));
            rrect(c, live, 22, cardColor());
            text(c, "Live session", x + dp(22), y + dp(36), 18, fg(), true,
                    Paint.Align.LEFT);
            text(c, "Not hosting · no guests connected", x + dp(22), y + dp(62),
                    13.5f, subColor(), false, Paint.Align.LEFT);
            text(c, "New guest permission", x + dp(22), y + dp(94), 13.5f, subColor(),
                    false, Paint.Align.LEFT);
            boolean watch = settings.guestPermission().equals("Watch");
            RectF wBtn = new RectF(x + dp(22), y + dp(104), x + dp(168), y + dp(104 + 38));
            RectF cBtn = new RectF(x + dp(180), y + dp(104), x + w - dp(22), y + dp(104 + 38));
            rrect(c, watch ? wBtn : cBtn, 19, fg());
            text(c, "Watch", wBtn.centerX(), wBtn.centerY() + dp(5.5f), 15,
                    watch ? primaryFg() : subColor(), true, Paint.Align.CENTER);
            text(c, "Control", cBtn.centerX(), cBtn.centerY() + dp(5.5f), 15,
                    watch ? subColor() : primaryFg(), true, Paint.Align.CENTER);
            hit(wBtn, "host-perm:Watch"); hit(cBtn, "host-perm:Control");
            RectF kick = new RectF(x + dp(22), y + dp(152), x + dp(168), y + dp(152 + 34));
            RectF end = new RectF(x + dp(180), y + dp(152), x + w - dp(22), y + dp(152 + 34));
            rrect(c, kick, 17, card2Color()); rrect(c, end, 17, card2Color());
            text(c, "Kick guest", kick.centerX(), kick.centerY() + dp(5), 14, subColor(),
                    true, Paint.Align.CENTER);
            text(c, "End hosting", end.centerX(), end.centerY() + dp(5), 14, subColor(),
                    true, Paint.Align.CENTER);
            hit(kick, "host-stub:No guest is connected yet.");
            hit(end, "host-stub:You're not hosting yet — End hosting unlocks "
                    + "with the PS5 host payload.");
            y += dp(196 + 14);
            // How it works + settings link
            RectF how = new RectF(x, y, x + w, y + dp(150));
            rrect(c, how, 22, cardColor());
            text(c, "How hosting works", x + dp(22), y + dp(36), 17, fg(), true,
                    Paint.Align.LEFT);
            String[] steps = {
                    "1  Start hosting on your PS5",
                    "2  An 8-digit code shows on the TV",
                    "3  Your guest enters it in Squirtle Link",
                    "4  You approve View only or Control"};
            for (int i = 0; i < steps.length; i++)
                text(c, steps[i], x + dp(22), y + dp(66 + i * 24), 14, subColor(), false,
                        Paint.Align.LEFT);
            y += dp(150 + 14);
            RectF set = new RectF(x, y, x + w, y + dp(72));
            rrect(c, set, 20, cardColor());
            drawIcon(c, iconGear, x + dp(36), y + dp(36), 28, fg());
            text(c, "Host settings", x + dp(64), y + dp(33), 17, fg(), true,
                    Paint.Align.LEFT);
            text(c, "Permission, code expiry, queue, turn timer",
                    x + dp(64), y + dp(55), 13, subColor(), false, Paint.Align.LEFT);
            chevron(c, x + w - dp(26), y + dp(36));
            hit(set, "host-settings");
            return y + dp(72 + 24);
        }

        // ---------- Join ----------
        float drawJoin(Canvas c) {
            titleBlock(c, "Join a Stream", "Ask the host for their 8-digit code.");
            float x = dp(22), w = getWidth() - dp(44), y = dp(166);
            String code = settings.joinCode();
            float bw = (w - dp(7 * 8)) / 8f;
            for (int i = 0; i < 8; i++) {
                RectF b = new RectF(x + i * (bw + dp(8)), y, x + i * (bw + dp(8)) + bw, y + dp(58));
                rrect(c, b, 13, card2Color());
                if (i == code.length() && keypadOpen) {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f)); p.setColor(accentColor());
                    c.drawRoundRect(b, dp(13), dp(13), p);
                }
                if (i < code.length())
                    text(c, String.valueOf(code.charAt(i)), b.centerX(), b.centerY() + dp(8),
                            24, fg(), true, Paint.Align.CENTER);
            }
            hit(new RectF(x, y, x + w, y + dp(58)), "code");
            y += dp(58 + 12);
            text(c, "Host code", x, y + dp(12), 13, subColor(), false, Paint.Align.LEFT);
            text(c, code.length() + " of 8", x + w, y + dp(12), 13, subColor(), false, Paint.Align.RIGHT);
            y += dp(36);
            // Request card
            RectF card = new RectF(x, y, x + w, y + dp(196));
            rrect(c, card, 22, cardColor());
            if (joinConnecting) {
                float cx = x + dp(46), cy = y + dp(52);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(4)); p.setColor(accentColor());
                float sweep = (System.currentTimeMillis() % 900) / 900f * 360f;
                c.drawArc(new RectF(cx - dp(20), cy - dp(20), cx + dp(20), cy + dp(20)),
                        sweep, 270, false, p);
                postInvalidateDelayed(50);
                text(c, "Request sent", x + dp(86), y + dp(46), 19, fg(), true, Paint.Align.LEFT);
                text(c, "Waiting for the host to approve", x + dp(86), y + dp(70), 14, subColor(),
                        false, Paint.Align.LEFT);
                text(c, "on their PS5.", x + dp(86), y + dp(90), 14, subColor(), false, Paint.Align.LEFT);
            } else {
                text(c, "Ready to request", x + dp(24), y + dp(46), 19, fg(), true, Paint.Align.LEFT);
                text(c, "The host approves on their PS5.", x + dp(24), y + dp(70), 14, subColor(),
                        false, Paint.Align.LEFT);
                text(c, "You join directly — no phone middleman.", x + dp(24), y + dp(90), 14, subColor(),
                        false, Paint.Align.LEFT);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(lineColor());
            c.drawRect(x + dp(24), y + dp(108), x + w - dp(24), y + dp(109), p);
            text(c, "Requested permission", x + dp(24), y + dp(134), 13.5f, subColor(), false, Paint.Align.LEFT);
            boolean control = settings.joinControl();
            RectF cBtn = new RectF(x + dp(24), y + dp(146), x + dp(168), y + dp(146 + 40));
            RectF vBtn = new RectF(x + dp(182), y + dp(146), x + w - dp(24), y + dp(146 + 40));
            rrect(c, control ? cBtn : vBtn, 20, fg());
            text(c, "Control", cBtn.centerX(), cBtn.centerY() + dp(5.5f), 15.5f,
                    control ? primaryFg() : subColor(), true, Paint.Align.CENTER);
            text(c, "View only", vBtn.centerX(), vBtn.centerY() + dp(5.5f), 15.5f,
                    control ? subColor() : primaryFg(), true, Paint.Align.CENTER);
            hit(cBtn, "perm:control"); hit(vBtn, "perm:view");
            y += dp(196 + 14);
            // Voice card
            RectF voice = new RectF(x, y, x + w, y + dp(76));
            rrect(c, voice, 20, cardColor());
            drawIcon(c, iconHeadset, x + dp(34), y + dp(38), 32, fg());
            text(c, "Voice chat", x + dp(64), y + dp(35), 17, fg(), true, Paint.Align.LEFT);
            text(c, "Talk with the host", x + dp(64), y + dp(57), 13.5f, subColor(), false, Paint.Align.LEFT);
            drawToggle(c, x + w - dp(76), y + dp(22), settings.voiceChat());
            hit(new RectF(x + w - dp(90), y, x + w, y + dp(76)), "toggle:voice_chat");
            y += dp(76 + 16);
            if (joinMessage != null) {
                drawWrapped(c, joinMessage, x + dp(4), y + dp(14), w - dp(8), 13.5f, 0xFFFFB3B3);
                y += dp(52);
            }
            RectF main = new RectF(x, y, x + w, y + dp(54));
            if (joinConnecting) {
                rrect(c, main, 27, card2Color());
                text(c, "Cancel request", main.centerX(), main.centerY() + dp(6), 16, fg(),
                        true, Paint.Align.CENTER);
                hit(main, "join-cancel");
            } else {
                rrect(c, main, 27, fg());
                text(c, "Send request", main.centerX(), main.centerY() + dp(6), 16, primaryFg(),
                        true, Paint.Align.CENTER);
                hit(main, "join-send");
            }
            return y + dp(54 + 24);
        }

        void drawWrapped(Canvas c, String s, float x, float y, float maxW, float size, int color) {
            p.setTextSize(dp(size));
            String[] words = s.split(" ");
            StringBuilder line = new StringBuilder();
            float yy = y;
            for (String word : words) {
                if (p.measureText(line + " " + word) > maxW && line.length() > 0) {
                    text(c, line.toString(), x, yy, size, color, false, Paint.Align.LEFT);
                    yy += dp(size + 6); line = new StringBuilder(word);
                } else {
                    if (line.length() > 0) line.append(' ');
                    line.append(word);
                }
            }
            if (line.length() > 0) text(c, line.toString(), x, yy, size, color, false, Paint.Align.LEFT);
        }

        void drawToggle(Canvas c, float x, float y, boolean on) {
            RectF t = new RectF(x, y, x + dp(54), y + dp(32));
            rrect(c, t, 16, on ? 0xFF16C056 : toggleOffColor());
            float cx = on ? x + dp(54 - 17) : x + dp(17);
            p.setStyle(Paint.Style.FILL); p.setColor(WHITE);
            c.drawCircle(cx, y + dp(16), dp(13), p);
            if (on) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.4f)); p.setColor(0xFF0B3D1E);
                Path chk = new Path();
                chk.moveTo(cx - dp(5.5f), y + dp(16));
                chk.lineTo(cx - dp(1.5f), y + dp(20));
                chk.lineTo(cx + dp(6), y + dp(11.5f));
                c.drawPath(chk, p);
            }
        }

        // ---------- Settings ----------
        // Row forms:
        //  {"value", label, display, key, String[] options}   tap cycles
        //  {"valueInt", label, display, key, int[] options}   tap cycles
        //  {"toggle", label, subOrNull, key, Boolean}
        //  {"slider", label, display, key, min, max, val}
        //  {"action", label, display, action}
        //  {"info", label, display, null}
        // Every row persists to SharedPreferences + SessionConfig.
        static final String[] SETTINGS_CATS = {"Video", "Latency & Network",
                "Controls", "Audio & Voice", "Guest & Host", "App"};
        static final String[] BUTTON_STYLES = {"Feathered", "Plain",
                "Dark Glass", "Outline", "Solid Soft"};

        float drawSettings(Canvas c) {
            float x = dp(22), w = getWidth() - dp(44), y = dp(172);
            if (settingsCategory < 0) {
                titleBlock(c, "Settings", "Best defaults on. Tap a category.");
                String[] subs = {
                        settings.resolution() + " · " + settings.fps() + " fps · "
                                + settings.codec() + (settings.hdr() ? " · HDR" : " · SDR")
                                + " · " + settings.bitrateMbps() + " Mbps",
                        "FEC " + settings.fecPct() + "% · jitter "
                                + settings.jitterMs() + " ms · input "
                                + settings.inputRateHz() + " Hz",
                        settings.buttonStyle() + " · opacity " + settings.opacityPct()
                                + "% · haptics " + settings.hapticsIntensity() + "%",
                        (settings.gameAudio() ? "Stereo" : "Game audio off")
                                + " · voice " + settings.voiceJoin().toLowerCase(),
                        settings.guestPermission() + " · approve "
                                + (settings.hostApprove() ? "on" : "off")
                                + " · code " + settings.codeExpiry(),
                        settings.theme() + " · notifications "
                                + (settings.notifications() ? "on" : "off")};
                Bitmap[] catIcons = {tabPlay, tabSearch, tabPlay,
                        iconHeadset, tabSocial, iconGear};
                for (int i = 0; i < SETTINGS_CATS.length; i++) {
                    RectF row = new RectF(x, y, x + w, y + dp(76));
                    rrect(c, row, 20, cardColor());
                    if (i == 5) drawIcon(c, iconGear, x + dp(38), y + dp(38), 30, fg());
                    else drawIcon(c, catIcons[i], x + dp(38), y + dp(38),
                            i == 0 || i == 2 ? 34 : 30, fg());
                    text(c, SETTINGS_CATS[i], x + dp(70), y + dp(35), 18, fg(),
                            true, Paint.Align.LEFT);
                    text(c, subs[i], x + dp(70), y + dp(58),
                            fitSize(subs[i], 13, w - dp(118)), subColor(), false,
                            Paint.Align.LEFT);
                    chevron(c, x + w - dp(26), y + dp(38));
                    hit(row, "settings-cat:" + i);
                    y += dp(76 + 12);
                }
                y = section(c, x, w, y + dp(6), "PRESETS", new Object[][]{
                        {"action", "Best defaults preset", "Apply", "best-defaults"},
                        {"action", "Reset all settings", "Reset", "reset-defaults"},
                });
                drawWrapped(c, "Squirtle Link v1.0.17 (18) · defaults are highest "
                        + "quality with best performance; quality is never lowered "
                        + "automatically. Long-press any setting for what it does.",
                        x + dp(4), y + dp(16), w - dp(8), 12, subColor());
                return y + dp(64);
            }
            titleBlock(c, SETTINGS_CATS[settingsCategory],
                    "Long-press a setting for what it does.");

            if (settingsCategory == 0) y = section(c, x, w, y, "VIDEO", new Object[][]{
                    {"value", "Resolution", settings.resolution(), "resolution", new String[]{"720p", "1080p", "1440p"}},
                    {"valueInt", "Frame rate", settings.fps() + " fps", "fps", new int[]{30, 60}},
                    {"value", "Codec", settings.codec(), "codec", new String[]{"HEVC", "H.264"}},
                    {"slider", "Bitrate", settings.bitrateMbps() + " Mbps", "bitrate", 5, 100, settings.bitrateMbps()},
                    {"toggle", "Auto bitrate", null, "auto_bitrate", settings.autoBitrate()},
                    {"slider", "Auto cap (guest)", settings.bitrateCap() + " Mbps", "bitrate_cap", 5, 50, settings.bitrateCap()},
                    {"slider", "Auto floor (guest)", settings.bitrateFloor() + " Mbps", "bitrate_floor", 3, 30, settings.bitrateFloor()},
                    {"toggle", "HDR", "generic metadata", "hdr", settings.hdr()},
                    {"value", "Upscale", settings.upscaleMode(), "upscale_mode", new String[]{"FSR", "Off"}},
                    {"slider", "Sharpen (RCAS)", settings.sharpenPct() + "%", "sharpen", 0, 100, settings.sharpenPct()},
                    {"toggle", "Debanding", null, "debanding", settings.debanding()},
                    {"toggle", "Frame generation", "+1 frame", "framegen", settings.frameGen()},
                    {"value", "Display fit", settings.displayFit(), "display_fit", new String[]{"Fit", "Fill", "Stretch"}},
            });
            if (settingsCategory == 1) y = section(c, x, w, y, "LATENCY & NETWORK", new Object[][]{
                    {"slider", "FEC", settings.fecPct() + "%", "fec", 0, 50, settings.fecPct()},
                    {"slider", "Jitter buffer", settings.jitterMs() + " ms", "jitter_ms", 0, 100, settings.jitterMs()},
                    {"toggle", "Packet pacing", null, "pacing", settings.pacing()},
                    {"value", "Congestion control", settings.congestion(), "congestion", new String[]{"Delay-based", "Loss-based", "Off"}},
                    {"valueInt", "Input rate", settings.inputRateHz() + " Hz", "input_rate", new int[]{60, 120, 240}},
                    {"toggle", "Redundant input", "x2 WAN", "redundant_input", settings.redundantInput()},
                    {"toggle", "Retransmit (NACK)", "deadline", "nack", settings.nack()},
                    {"toggle", "V-Sync", null, "vsync", settings.vsync()},
                    {"value", "Frame pacing", settings.framePacing(), "frame_pacing", new String[]{"Lowest latency", "Smooth"}},
            });
            if (settingsCategory == 2) y = section(c, x, w, y, "CONTROLS", new Object[][]{
                    {"value", "Touch layout", settings.layout(), "layout", new String[]{"DualSense", "Compact", "Mirrored"}},
                    {"value", "Button style", settings.buttonStyle(), "button_style", BUTTON_STYLES},
                    {"slider", "Button opacity", settings.opacityPct() + "%", "opacity", 20, 100, settings.opacityPct()},
                    {"slider", "Control size", settings.controlSizePct() + "%", "control_size", 70, 130, settings.controlSizePct()},
                    {"slider", "Deadzone L stick", settings.deadzoneL() + "%", "deadzone_l", 0, 40, settings.deadzoneL()},
                    {"slider", "Deadzone R stick", settings.deadzoneR() + "%", "deadzone_r", 0, 40, settings.deadzoneR()},
                    {"value", "Stick curve", settings.stickCurve(), "stick_curve", new String[]{"Linear", "Smooth", "Fast"}},
                    {"value", "Gyro aim", settings.gyroMode(), "gyro_mode", new String[]{"Off", "ADS hold", "Always"}},
                    {"slider", "Gyro sensitivity", settings.gyroSensPct() + "%", "gyro_sens", 20, 200, settings.gyroSensPct()},
                    {"toggle", "Haptics", null, "haptics", settings.haptics()},
                    {"slider", "Haptics intensity", settings.hapticsIntensity() + "%", "haptics_intensity", 0, 100, settings.hapticsIntensity()},
                    {"toggle", "Macros", null, "macros", settings.macros()},
                    {"toggle", "Turbo", null, "turbo", settings.turbo()},
                    {"toggle", "Auto-hide with controller", null, "auto_hide_controls", settings.autoHideControls()},
                    {"toggle", "Move D-pad & shapes as group", null, "group_controls", settings.groupControls()},
                    {"action", "Controls editor", "Drag · size · opacity", "open-editor"},
                    {"action", "Button remapping", remapSummary(), "open-remap"},
            });
            if (settingsCategory == 3) y = section(c, x, w, y, "AUDIO & VOICE", new Object[][]{
                    {"toggle", "Game audio", settings.gameAudio() ? "Stereo" : null, "game_audio", settings.gameAudio()},
                    {"slider", "Game volume", settings.gameVolumePct() + "%", "game_volume", 0, 150, settings.gameVolumePct()},
                    {"toggle", "Microphone", null, "mic", settings.mic()},
                    {"value", "Voice join", settings.voiceJoin(), "voice_join", new String[]{"Muted", "Open mic"}},
                    {"toggle", "Push to talk", null, "push_to_talk", settings.pushToTalk()},
                    {"toggle", "Echo cancellation", null, "aec", settings.aec()},
                    {"toggle", "Noise suppression", null, "noise_suppression", settings.noiseSuppression()},
                    {"slider", "A/V sync offset", settings.avSyncMs() + " ms", "av_sync_ms", -200, 200, settings.avSyncMs()},
            });
            if (settingsCategory == 4) y = section(c, x, w, y, "GUEST & HOST", new Object[][]{
                    {"value", "New guest permission", settings.guestPermission(), "guest_permission", new String[]{"Watch", "Control"}},
                    {"toggle", "Host approves every guest", null, "host_approve", settings.hostApprove()},
                    {"value", "Code expiry", settings.codeExpiry(), "code_expiry", new String[]{"5 min", "10 min", "30 min", "1 hour"}},
                    {"toggle", "Guest queue", null, "queue", settings.queue()},
                    {"value", "Turn timer", settings.turnTimer(), "turn_timer", new String[]{"Off", "5 min", "10 min", "15 min"}},
                    {"toggle", "Lock system buttons", "guests", "system_buttons_lock", settings.systemButtonsLock()},
                    {"value", "Clip ring", settings.clipRing(), "clip_ring", new String[]{"Off", "15 s", "30 s", "60 s"}},
                    {"value", "Idle kick (watch)", settings.idleKick(), "idle_kick", new String[]{"Off", "5 min", "10 min", "30 min"}},
            });
            if (settingsCategory == 5) y = drawThemePreview(c, x, w, y);
            if (settingsCategory == 5) y = section(c, x, w, y, "APP", new Object[][]{
                    {"toggle", "Stats overlay", null, "stats_overlay", settings.statsOverlay()},
                    {"toggle", "Picture in picture", null, "pip", settings.pip()},
                    {"toggle", "Recording", null, "recording", settings.recording()},
                    {"toggle", "Clips", null, "clips", settings.clips()},
                    {"toggle", "Notifications", null, "notifications", settings.notifications()},
                    {"toggle", "Keep screen on in stream", null, "keep_screen_on", settings.keepScreenOn()},
                    {"action", "Best defaults preset", "Apply", "best-defaults"},
                    {"action", "Reset all settings", "Reset", "reset-defaults"},
            });
            if (settingsCategory == 2) y = drawButtonStylePreview(c, x, w, y);
            drawWrapped(c, "Squirtle Link v1.0.17 (18) · settings save instantly and apply to the next stream. "
                    + "Opacity, size, layout, deadzones, haptics, theme and stats apply in this app now; "
                    + "stream-engine values are saved into the session config for the core.",
                    x + dp(4), y + dp(16), w - dp(8), 12, subColor());
            return y + dp(64);
        }

        /** Live mini preview of the selected touch-button style.
         *  Aspect preserved with black bars (letterbox): the stage
         *  keeps 844:390, artwork/controls are never stretched and
         *  nothing is blocked by the bars. */
        float drawButtonStylePreview(Canvas c, float x, float w, float y) {
            text(c, "BUTTON STYLE PREVIEW", x + dp(4), y + dp(14), 12, subColor(), true, Paint.Align.LEFT);
            y += dp(24);
            RectF card = new RectF(x, y, x + w, y + dp(150));
            rrect(c, card, 20, 0xFF000000); // black bars
            float stageW = Math.min(w - dp(24), dp(150 - 24) * 844f / 390f);
            float stageH = stageW * 390f / 844f;
            RectF st = new RectF(x + (w - stageW) / 2, y + (dp(150) - stageH) / 2,
                    x + (w + stageW) / 2, y + (dp(150) + stageH) / 2);
            p.setShader(new LinearGradient(st.left, st.top, st.right, st.bottom,
                    artGradient(), null, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawRect(st, p);
            p.setShader(null);
            float cy = st.centerY();
            float sc = stageH / dp(390) * 2.4f; // readable preview scale, aspect kept
            glossRoundRect(c, new RectF(st.left + stageW * 0.06f, cy - dp(15) * sc,
                    st.left + stageW * 0.06f + dp(60) * sc, cy + dp(15) * sc), dp(15) * sc, false);
            text(c, "L1", st.left + stageW * 0.06f + dp(30) * sc, cy + dp(6) * sc,
                    Math.max(9f, 16 * sc), WHITE, true, Paint.Align.CENTER);
            Ctrl petal = new Ctrl("DUp", st.left + stageW * 0.34f, cy, dp(20) * sc, dp(28) * sc);
            glossPath(c, petalPath(petal), new RectF(petal.cx - petal.hw, petal.cy - petal.hh,
                    petal.cx + petal.hw, petal.cy + petal.hh), false);
            float fcx = st.left + stageW * 0.58f;
            glossCircle(c, fcx, cy, dp(24) * sc, false, 0f);
            p.setShader(null); p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2.4f) * sc); p.setColor(WHITE);
            Path tri = new Path();
            tri.moveTo(fcx, cy - dp(10) * sc);
            tri.lineTo(fcx - dp(10) * sc, cy + dp(8) * sc);
            tri.lineTo(fcx + dp(10) * sc, cy + dp(8) * sc); tri.close();
            c.drawPath(tri, p);
            float rcx = st.left + stageW * 0.84f;
            Path ring = new Path();
            ring.addCircle(rcx, cy, dp(30) * sc, Path.Direction.CW);
            glossEdge(c, ring, false);
            glossCircle(c, rcx, cy, dp(19) * sc, false, 0f);
            text(c, settings.buttonStyle(), x + w / 2, y + dp(140), 12.5f,
                    WHITE, true, Paint.Align.CENTER);
            return y + dp(150 + 22);
        }

        /** Appearance exactly like PS app / Station: subtitle, rows
         *  on the background (no card), 28dp square vivid swatch
         *  radius 4, label 15, 18dp radio ring with 8dp accent dot. */
        float drawThemePreview(Canvas c, float x, float w, float y) {
            text(c, "APPEARANCE", x + dp(4), y + dp(14), 12, subColor(), true, Paint.Align.LEFT);
            y += dp(24);
            drawWrapped(c, "Personalize your experience by choosing an appearance.",
                    x + dp(4), y + dp(14), w - dp(8), 13, subColor());
            y += dp(26);
            for (int i = 0; i < THEME_NAMES.length; i++) {
                float rowH = dp(i == 0 ? 72 : 56);
                RectF sw = new RectF(x + dp(4), y + (rowH - dp(28)) / 2,
                        x + dp(32), y + (rowH + dp(28)) / 2);
                if (i == 0) {
                    c.save();
                    Path clip = new Path();
                    clip.addRoundRect(sw, dp(4), dp(4), Path.Direction.CW);
                    c.clipPath(clip);
                    p.setStyle(Paint.Style.FILL); p.setColor(0xFF000000);
                    c.drawRect(sw.left, sw.top, sw.centerX(), sw.bottom, p);
                    p.setColor(WHITE);
                    c.drawRect(sw.centerX(), sw.top, sw.right, sw.bottom, p);
                    c.restore();
                } else {
                    rrect(c, sw, 4, THEME_SWATCH[i]);
                }
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1));
                p.setColor((fg() & 0x00FFFFFF) | 0x99000000);
                c.drawRoundRect(sw, dp(4), dp(4), p);
                boolean sel = settings.theme().equals(THEME_NAMES[i]);
                if (i == 0) {
                    text(c, THEME_NAMES[i], x + dp(48), y + dp(24), 15, fg(),
                            false, Paint.Align.LEFT);
                    drawWrapped(c, "If you've selected light or dark mode in this "
                            + "device's settings, that will be your default appearance.",
                            x + dp(48), y + dp(42), w - dp(96), 13, subColor());
                } else {
                    text(c, THEME_NAMES[i], x + dp(48), y + rowH / 2 + dp(5), 15,
                            fg(), false, Paint.Align.LEFT);
                }
                float rcx = x + w - dp(16), rcy = y + rowH / 2;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.5f));
                p.setColor((fg() & 0x00FFFFFF) | 0xCC000000);
                c.drawCircle(rcx, rcy, dp(9), p);
                if (sel) {
                    p.setStyle(Paint.Style.FILL); p.setColor(accentColor());
                    c.drawCircle(rcx, rcy, dp(4), p);
                }
                hit(new RectF(x, y, x + w, y + rowH), "theme-set:" + THEME_NAMES[i]);
                y += rowH;
            }
            return y + dp(14);
        }

        String remapSummary() {
            int changed = 0;
            for (String b : REMAP_BUTTONS)
                if (!settings.remap(b).equals(b)) changed++;
            return changed == 0 ? "Default" : changed + " remapped";
        }

        static final String[] REMAP_BUTTONS = {"Cross", "Circle", "Square", "Triangle",
                "L1", "L2", "R1", "R2", "Share", "Options", "Touchpad", "PS"};
        static final String[] REMAP_TARGETS = {"Cross", "Circle", "Square", "Triangle",
                "L1", "L2", "R1", "R2", "L3", "R3", "Share", "Options", "Touchpad", "PS", "Mute"};

        /** Real remap screen: tap a row to cycle its target; mapping is
         *  persisted per-button (remap_<button>) and read by input code. */
        float drawRemap(Canvas c) {
            titleBlock(c, "Button remapping", "Tap a button to cycle what it sends.");
            float x = dp(22), w = getWidth() - dp(44), y = dp(172);
            Object[][] rows = new Object[REMAP_BUTTONS.length + 1][];
            for (int i = 0; i < REMAP_BUTTONS.length; i++) {
                String b = REMAP_BUTTONS[i];
                rows[i] = new Object[]{"action", b, "→ " + settings.remap(b), "remap:" + b};
            }
            rows[REMAP_BUTTONS.length] =
                    new Object[]{"action", "Reset remapping", "Default", "remap-reset"};
            y = section(c, x, w, y, "TOUCH BUTTONS", rows);
            RectF back = new RectF(x, y, x + w, y + dp(52));
            rrect(c, back, 26, fg());
            text(c, "Back to Settings", back.centerX(), back.centerY() + dp(5.5f),
                    15.5f, primaryFg(), true, Paint.Align.CENTER);
            hit(back, "tab:2");
            return y + dp(52 + 24);
        }

        float section(Canvas c, float x, float w, float y, String name, Object[][] rows) {
            text(c, name, x + dp(4), y + dp(14), 12, subColor(), true, Paint.Align.LEFT);
            y += dp(24);
            float rowH = dp(54);
            float total = 0;
            for (Object[] r : rows) total += r[0].equals("slider") ? dp(74) : rowH;
            rrect(c, new RectF(x, y, x + w, y + total), 20, cardColor());
            float ry = y;
            for (int i = 0; i < rows.length; i++) {
                Object[] r = rows[i];
                String type = (String) r[0], label = (String) r[1];
                float h = type.equals("slider") ? dp(74) : rowH;
                // Shrink long labels so they never collide with the value.
                p.setTextSize(dp(16.5f));
                float labelSize = p.measureText(label) > w * 0.58f ? 14.5f : 16.5f;
                text(c, label, x + dp(20), ry + dp(34), labelSize, fg(), false, Paint.Align.LEFT);
                if (type.equals("value") || type.equals("valueInt") || type.equals("info")
                        || type.equals("action")) {
                    boolean tappable = !type.equals("info");
                    text(c, (String) r[2], x + w - dp(tappable ? 42 : 20),
                            ry + dp(34), fitSize((String) r[2], 15, w * 0.42f),
                            subColor(), false, Paint.Align.RIGHT);
                    if (tappable) {
                        chevron(c, x + w - dp(24), ry + dp(28));
                        String act = type.equals("action") ? (String) r[3]
                                : "cycle:" + r[3];
                        hit(new RectF(x, ry, x + w, ry + h), act);
                    }
                } else if (type.equals("toggle")) {
                    if (r[2] != null)
                        text(c, (String) r[2], x + w - dp(88), ry + dp(34), 13.5f, subColor(),
                                false, Paint.Align.RIGHT);
                    drawToggle(c, x + w - dp(74), ry + dp(11), (Boolean) r[4]);
                    hit(new RectF(x, ry, x + w, ry + h), "toggle:" + r[3]);
                } else if (type.equals("slider")) {
                    text(c, (String) r[2], x + w - dp(20), ry + dp(34), 15, subColor(),
                            false, Paint.Align.RIGHT);
                    float min = (Integer) r[4], max = (Integer) r[5], val = (Integer) r[6];
                    RectF track = new RectF(x + dp(31), ry + dp(50), x + w - dp(31), ry + dp(56));
                    float frac = (val - min) / (max - min);
                    drawSlider(c, track, frac,
                            draggingSlider && r[3].equals(sliderKey));
                    hits.add(new Object[]{new RectF(x, ry + dp(38), x + w, ry + h),
                            "slider:" + r[3] + ":" + (int) min + ":" + (int) max});
                }
                ry += h;
                if (i < rows.length - 1) {
                    p.setStyle(Paint.Style.FILL); p.setColor(lineColor());
                    c.drawRect(x + dp(20), ry, x + w - dp(20), ry + dp(1), p);
                }
            }
            return y + total + dp(22);
        }


        // Long-press help for EVERY setting: key -> {title, 1-2 sentences}
        static final java.util.Map<String, String[]> HELP = new HashMap<>();
        static {
            String[][] rows = {
            {"resolution", "Resolution", "Stream picture size. 1080p is the stable max on PS5; 1440p is experimental. Default: 1080p."},
            {"fps", "Frame rate", "Frames per second from the PS5. 60 is the capture ceiling — there is no 120 fps capture. Default: 60 fps."},
            {"codec", "Codec", "Video compression. HEVC looks better at the same bitrate; H.264 is the fallback. No AV1 on PS5. Default: HEVC."},
            {"bitrate", "Bitrate", "How much data the video uses. Higher is cleaner but needs more network. Default: 50 Mbps local."},
            {"auto_bitrate", "Auto bitrate", "Adjusts guest bitrate to the connection, between your floor and cap. Default: off — quality is never lowered automatically."},
            {"bitrate_cap", "Auto cap (guest)", "Highest bitrate auto mode may use for guests. Default: 25 Mbps."},
            {"bitrate_floor", "Auto floor (guest)", "Lowest bitrate auto mode may drop to before warning you. Default: 12 Mbps."},
            {"hdr", "HDR", "High dynamic range picture when the game and screen support it. Metadata is generic, not per-game. Default: on."},
            {"upscale_mode", "Upscale", "FSR sharpening-upscale when the stream is smaller than your screen. Default: FSR on."},
            {"sharpen", "Sharpen (RCAS)", "Edge sharpening after upscaling. Too much looks crunchy. Default: 50%."},
            {"debanding", "Debanding", "Smooths color banding in dark scenes. Cheap, leave it on. Default: on."},
            {"framegen", "Frame generation", "Creates in-between frames for smoother motion, but adds about one frame of delay. Default: off for control."},
            {"display_fit", "Display fit", "Fit keeps the whole picture with bars. Fill crops, Stretch distorts. Default: Fit."},
            {"fec", "FEC", "Extra repair data so lost packets don't freeze the picture. More FEC = more overhead. Default: 30% for guests."},
            {"jitter_ms", "Jitter buffer", "Waits a moment to smooth uneven packet arrival. Lower is less delay, higher is smoother. Default: 17 ms."},
            {"pacing", "Packet pacing", "Spreads packets out instead of dumping a whole frame at once. Default: on."},
            {"congestion", "Congestion control", "How the stream reacts to a busy network. Delay-based reacts before lag builds up. Default: Delay-based."},
            {"input_rate", "Input rate", "How often your button/stick state is sent. Higher feels more responsive. Default: 120 Hz."},
            {"redundant_input", "Redundant input", "Sends each input twice over the internet so one lost packet doesn't drop a press. Default: on."},
            {"nack", "Retransmit (NACK)", "Re-asks for lost packets only if they can still arrive in time to matter. Default: on."},
            {"vsync", "V-Sync", "Matches picture updates to your screen refresh to stop tearing. Default: on."},
            {"frame_pacing", "Frame pacing", "Lowest latency shows frames ASAP; Smooth evens out timing. Default: Lowest latency."},
            {"layout", "Touch layout", "Button arrangement: full DualSense, Compact (smaller), or Mirrored (sides swapped). Default: DualSense."},
            {"opacity", "Button opacity", "How see-through the touch buttons are. Lower shows more game. Default: 55%."},
            {"control_size", "Control size", "Scales every touch button up or down together. Default: 100%."},
            {"deadzone_l", "Deadzone L stick", "How far the left stick must move before it counts. Stops drift. Default: 8%."},
            {"deadzone_r", "Deadzone R stick", "How far the right stick must move before it counts. Stops drift. Default: 8%."},
            {"stick_curve", "Stick curve", "How stick movement maps to aim: Linear is 1-to-1, Smooth is finer, Fast is quicker. Default: Linear."},
            {"gyro_mode", "Gyro aim", "Tilt the phone to aim. ADS hold only works while aiming. Default: off."},
            {"gyro_sens", "Gyro sensitivity", "How much tilt it takes to turn. Default: 100%."},
            {"haptics", "Haptics", "Phone vibration for button presses and rumble. Default: on."},
            {"haptics_intensity", "Haptics intensity", "How strong the vibration feels. Default: 70%."},
            {"macros", "Macros", "Saved button sequences on one press. Guests can't use them unless the host allows. Default: off."},
            {"turbo", "Turbo", "Holding a button repeats it rapidly. Default: off."},
            {"auto_hide_controls", "Auto-hide with controller", "Hides touch buttons when a real controller is connected. Tap to bring them back. Default: on."},
            {"open-remap", "Button remapping", "Change what each touch button sends. Tap a row there to cycle its target."},
            {"group_controls", "Move as group", "In the editor, dragging one D-pad or shape button moves the whole cluster together. Turn off to split them apart. Default: on."},
            {"open-editor", "Controls editor", "Drag buttons where you want them, size and opacity live, save profiles. Applies in game instantly."},
            {"game_audio", "Game audio", "Stream the PS5 game sound to this device. Default: on, stereo."},
            {"game_volume", "Game volume", "Game sound level on this device. Default: 100%."},
            {"mic", "Microphone", "Your mic for app voice chat. It cannot inject into PS5 games or parties. Default: on."},
            {"voice_join", "Voice join", "Join voice muted or with mic open. Default: muted."},
            {"push_to_talk", "Push to talk", "Mic only sends while you hold talk. Default: on."},
            {"aec", "Echo cancellation", "Stops your speakers feeding back into your mic. Default: on."},
            {"noise_suppression", "Noise suppression", "Cleans background noise out of your voice. Default: on."},
            {"av_sync_ms", "A/V sync offset", "Shifts audio earlier or later if lips don't match sound. Default: 0 ms."},
            {"guest_permission", "New guest permission", "What new guests get first: Watch or Control. Host can change it anytime. Default: Watch."},
            {"host_approve", "Host approves every guest", "Every new guest must be approved on the PS5 before joining. Default: on."},
            {"code_expiry", "Code expiry", "How long a join code stays valid. Shorter is safer. Default: 10 min."},
            {"queue", "Guest queue", "Guests line up for control turns instead of fighting over it. Default: on."},
            {"turn_timer", "Turn timer", "Limits each guest's control turn. Default: off."},
            {"system_buttons_lock", "Lock system buttons", "Guests can't press PS/Home or other system buttons. Default: on."},
            {"clip_ring", "Clip ring", "Rolling buffer so you can save the last seconds as a clip. Default: 30 s."},
            {"idle_kick", "Idle kick (watch)", "Removes watchers who sit idle too long. Default: 10 min."},
            {"stats_overlay", "Stats overlay", "Shows resolution, bitrate, FEC and network numbers over the stream. Default: off."},
            {"pip", "Picture in picture", "Shrink the stream to a floating window when you leave the app. Default: on."},
            {"recording", "Recording", "Record the stream on this device. Shows a REC dot in game. Default: off."},
            {"clips", "Clips", "Allow saving short clips from the stream. Default: on."},
            {"theme", "Theme", "PlayStation app appearances: Match Device, Dark, Light, Starlight Blue, Nova Pink, Cosmic Red, Galactic Purple, Midnight Black. Default: Dark."},
            {"button_style", "Button style", "Touch button look: Feathered (current), Plain, Dark Glass, Outline, or Solid Soft. Geometry never changes. Default: Feathered."},
            {"notifications", "Notifications", "Alerts for guest requests and stream events. Default: on."},
            {"keep_screen_on", "Keep screen on in stream", "Stops the screen sleeping while you play. Default: on."},
            {"best-defaults", "Best defaults preset", "Applies the recommended best-quality values everywhere at once."},
            {"reset-defaults", "Reset all settings", "Puts every setting back to its default. Your host IP and join code stay saved."},
            {"voice_chat", "Voice chat", "Talk with the host and guests in the app. Not PS5 party chat."}
            };
            for (String[] r : rows) HELP.put(r[0], new String[]{r[1], r[2]});
        }

        /** Small in-app popup card near the long-pressed setting.
         *  Tap anywhere outside it to dismiss. */
        RectF bannerRect = null;
        java.util.List<Object[]> bannerHits = new ArrayList<>();
        void drawBanner(Canvas c) {
            bannerHits.clear();
            if (bannerKind == null) { bannerRect = null; return; }
            long age = System.currentTimeMillis() - bannerShownAt;
            float t = Math.min(1f, age / 280f);
            float ease = 1f - (1f - t) * (1f - t);
            if (t < 1f) postInvalidateOnAnimation();
            float w = Math.min(getWidth() - dp(24), dp(520));
            boolean guest = bannerKind.equals("guest");
            java.util.List<String> lines = wrapLines(bannerBody, w - dp(86), 13.5f);
            if (lines.size() > 2) lines = lines.subList(0, 2);
            float h = dp(58) + lines.size() * dp(18) + dp(44);
            float x = (getWidth() - w) / 2;
            float y = dp(14) + topInsetPx - (1f - ease) * (h + dp(24));
            RectF card = new RectF(x, y, x + w, y + h);
            bannerRect = card;
            rrect(c, card, 22, 0xE614181D);
            // PS logo in a soft circle, accent dot by kind.
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF20262F);
            c.drawCircle(x + dp(34), y + dp(34), dp(21), p);
            if (psLogo != null) drawLogo(c, x + dp(22), y + dp(25), 17, 255);
            int dot = bannerKind.equals("error") ? 0xFFFF3B30
                    : bannerKind.equals("guest") ? 0xFF2E8CFF : GREEN;
            p.setColor(dot);
            c.drawCircle(x + w - dp(20), y + dp(22), dp(4), p);
            text(c, bannerTitle, x + dp(66), y + dp(30), 15, WHITE,
                    true, Paint.Align.LEFT);
            float ly = y + dp(52);
            for (String line : lines) {
                text(c, line, x + dp(66), ly, 13.5f, 0xFFC7CDD6,
                        false, Paint.Align.LEFT);
                ly += dp(18);
            }
            // Explicit close (X) top-right, PS style.
            text(c, "✕", x + w - dp(20), y + dp(42), 13, 0xFF9AA3AE,
                    false, Paint.Align.CENTER);
            bannerHits.add(new Object[]{new RectF(x + w - dp(38), y + dp(24),
                    x + w - dp(2), y + dp(54)), "banner:Close"});
            if (!guest) {
                RectF pill = new RectF(x + w - dp(116), y + h - dp(40),
                        x + w - dp(16), y + h - dp(10));
                rrect(c, pill, 15, WHITE);
                text(c, "Confirm", pill.centerX(), pill.centerY() + dp(5),
                        13, BLACK, true, Paint.Align.CENTER);
                bannerHits.add(new Object[]{pill, "banner:Confirm"});
            }
            if (guest) {
                String[] acts = {"Allow control", "View only", "Deny"};
                float aw = (w - dp(56)) / 3f;
                for (int i = 0; i < 3; i++) {
                    RectF pill = new RectF(x + dp(16) + i * (aw + dp(12)),
                            y + h - dp(40), x + dp(16) + i * (aw + dp(12)) + aw,
                            y + h - dp(10));
                    rrect(c, pill, 15, i == 0 ? WHITE
                            : i == 2 ? 0xFF3A1D22 : 0xFF20262F);
                    text(c, acts[i], pill.centerX(), pill.centerY() + dp(5),
                            13, i == 0 ? BLACK : WHITE, true, Paint.Align.CENTER);
                    bannerHits.add(new Object[]{pill, "banner:" + acts[i]});
                }
            }
        }

        void drawHelpPopup(Canvas c) {
            if (helpTitle == null) return;
            // Small bottom pill, PS-app style: translucent dark fill,
            // white text, fully rounded, NO outline/border/shadow/dim.
            float maxW = getWidth() - dp(36);
            String body = helpTitle + " — " + helpText;
            java.util.List<String> lines = wrapLines(body, maxW - dp(36), 13.5f);
            float h = dp(26) + lines.size() * dp(19);
            float w = maxW;
            float x = (getWidth() - w) / 2;
            float y = getHeight() - tabBarH() - dp(14) - h; // above tab bar
            RectF pill = new RectF(x, y, x + w, y + h);
            rrect(c, pill, Math.min(dp(28), h / 2), 0xD9111418);
            float ly = y + dp(26);
            for (String line : lines) {
                text(c, line, pill.centerX(), ly, 13.5f, WHITE, false, Paint.Align.CENTER);
                ly += dp(19);
            }
            helpCardRect = pill;
        }
        RectF helpCardRect = null;

        java.util.List<String> wrapLines(String s, float maxW, float sizeDp) {
            p.setTextSize(dp(sizeDp));
            java.util.List<String> out = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            for (String word : s.split(" ")) {
                if (p.measureText(line + " " + word) > maxW && line.length() > 0) {
                    out.add(line.toString()); line = new StringBuilder(word);
                } else {
                    if (line.length() > 0) line.append(' ');
                    line.append(word);
                }
            }
            if (line.length() > 0) out.add(line.toString());
            return out;
        }

        String helpKeyForAction(String a) {
            if (a.startsWith("toggle:")) return a.substring(7);
            if (a.startsWith("cycle:")) return a.substring(6);
            if (a.startsWith("slider:")) return a.split(":")[1];
            if (HELP.containsKey(a)) return a;
            return null;
        }

        // ---------- Tab bar / keypad ----------
        int lerpColor(int a, int b, float t) {
            int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
            int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
            int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
            return Color.rgb(r, g, bl);
        }

        void drawTabBar(Canvas c) {
            float h = tabBarH(), y = getHeight() - h; // fills bottom inset, no black strip
            p.setStyle(Paint.Style.FILL);
            p.setColor(tabBgColor());
            c.drawRect(0, y, getWidth(), getHeight(), p);
            p.setColor(lineColor()); c.drawRect(0, y, getWidth(), y + dp(1), p);
            String[] labels = {"Connect", "Join", "Host"};
            Bitmap[] icons = {tabPlay, tabSearch, tabSocial};
            int[] screens = {0, 1, 5};
            float tw = getWidth() / 3f;
            int selectedIdx = tabIndexForScreen(screen);
            // Icon/label colors crossfade; the pill itself swaps
            // instantly to the new tab and never slides (PS app).
            float colorT = tabPrevIndex >= 0
                    ? clamp((System.currentTimeMillis() - tabAnimStartMs) / (float) TAB_ANIM_MS, 0f, 1f)
                    : 1f;
            if (colorT >= 1f) tabPrevIndex = -1;
            for (int i = 0; i < 3; i++) {
                float cx = tw * i + tw / 2;
                boolean selected = i == selectedIdx;
                if (selected) {
                    float half = Math.min(dp(46), tw / 2 - dp(8));
                    rrect(c, new RectF(cx - half, y + dp(8), cx + half, y + dp(62)),
                            18, tabPillColor());
                }
                int col = selected ? lerpColor(tabOffColor(), fg(), colorT)
                        : i == tabPrevIndex ? lerpColor(fg(), tabOffColor(), colorT) : tabOffColor();
                drawIcon(c, icons[i], cx, y + dp(27),
                        i == 0 ? 34 : i == 2 ? 32 : 27, col);
                text(c, labels[i], cx, y + dp(57), 12, col, selected,
                        Paint.Align.CENTER);
                hit(new RectF(tw * i, y, tw * (i + 1), getHeight()),
                        "tab:" + screens[i]);
            }
        }

        void drawKeypad(Canvas c) {
            float h = dp(300) + bottomInsetPx, y = getHeight() - h;
            p.setStyle(Paint.Style.FILL); p.setColor(tabBgColor());
            c.drawRect(0, y, getWidth(), getHeight(), p);
            String[][] keys = {{"1","2","3"},{"4","5","6"},{"7","8","9"},{"","0","⌫"}};
            float kw = getWidth() / 3f, kh = dp(62);
            for (int r = 0; r < 4; r++)
                for (int col = 0; col < 3; col++) {
                    String k = keys[r][col];
                    if (k.isEmpty()) continue;
                    RectF b = new RectF(kw * col + dp(10), y + dp(12) + r * kh,
                            kw * (col + 1) - dp(10), y + dp(12) + r * kh + kh - dp(10));
                    rrect(c, b, 14, card2Color());
                    text(c, k, b.centerX(), b.centerY() + dp(9), 26, fg(), false, Paint.Align.CENTER);
                    hit(b, "key:" + k);
                }
            RectF done = new RectF(dp(22), y + dp(12) + 4 * kh, getWidth() - dp(22),
                    y + dp(12) + 4 * kh + dp(40));
            rrect(c, done, 20, fg());
            text(c, "Done", done.centerX(), done.centerY() + dp(6), 16, primaryFg(), true, Paint.Align.CENTER);
            hit(done, "key:done");
        }

        // ---------- Gameplay (approved controls 03/04) ----------
        // Geometry as fractions of screen w/h — shared with iOS (CONVERSION.md).
        static class Ctrl {
            String name; float cx, cy, hw, hh; // center + half-size, px
            Ctrl(String n, float cx, float cy, float hw, float hh) {
                name = n; this.cx = cx; this.cy = cy; this.hw = hw; this.hh = hh;
            }
            boolean contains(float x, float y) {
                return Math.abs(x - cx) <= hw && Math.abs(y - cy) <= hh;
            }
        }

        /** Landscape stage: always 844:390 aspect, centered. On a phone in
         *  landscape it fills the screen; in a portrait Chromebook window
         *  it letterboxes instead of squishing/overlapping (v1.0.0 bug).
         *  Control sizes derive from stageScale, positions from stage
         *  fractions — no overlap/clipping at any window size. */
        float stageScale() {
            return Math.min(getWidth() / 844f, getHeight() / 390f);
        }
        RectF stage() {
            float sc = stageScale();
            float sw = 844f * sc, sh = 390f * sc;
            float left = (getWidth() - sw) / 2f, top = (getHeight() - sh) / 2f;
            return new RectF(left, top, left + sw, top + sh);
        }

        List<Ctrl> controls() { return controlsFor(stage()); }
        List<Ctrl> controlsFor(RectF st) {
            float w = st.width(), h = st.height();
            boolean mirror = settings.layout().equals("Mirrored");
            List<Ctrl> l = new ArrayList<>();
            // helper via arrays: name, fx, fy, halfW(dp), halfH(dp)
            // Sticks mirrored around PS logo (fx 0.5): 0.265 / 0.735,
            // equal distance both sides, spaced clear of the logo.
            Object[][] defs = {
                    {"L2", 0.065f, 0.082f, 26f, 14f},
                    {"L1", 0.140f, 0.082f, 26f, 14f},
                    {"R1", 0.860f, 0.082f, 26f, 14f},
                    {"R2", 0.935f, 0.082f, 26f, 14f},
                    {"Share", 0.368f, 0.10f, 27f, 12f},
                    {"Options", 0.632f, 0.10f, 31f, 12f},
                    {"Touchpad", 0.5f, 0.10f, 50f, 18f},
                    {"LStick", 0.265f, 0.76f, 31f, 31f},
                    {"RStick", 0.735f, 0.76f, 31f, 31f},
                    {"PS", 0.5f, 0.855f, 15f, 12f},
                    {"Mute", 0.5f, 0.945f, 21f, 8.5f},
            };
            for (Object[] d : defs) {
                float fx = (Float) d[1];
                if (mirror) fx = 1f - fx;
                String nm = (String) d[0];
                l.add(new Ctrl(nm, st.left + w * fx + dp(settings.ctrlDx(nm)),
                        st.top + h * (Float) d[2] + dp(settings.ctrlDy(nm)),
                        dp((Float) d[3]), dp((Float) d[4])));
            }
            // D-pad center level with face diamond center (fy 0.56),
            // petals at equal cardinal radius, symmetrical.
            float dCx = st.left + w * (mirror ? 0.90f : 0.10f), dCy = st.top + h * 0.56f;
            // Petals lengthened radially a little (v1.0.2): radial
            // half-size 24->28dp and offset 26->27dp, width unchanged,
            // so outer ends reach further while the center gap stays.
            float dOff = dp(27);
            l.add(new Ctrl("DUp", dCx + dp(settings.ctrlDx("DUp")), dCy - dOff + dp(settings.ctrlDy("DUp")), dp(20), dp(28)));
            l.add(new Ctrl("DDown", dCx + dp(settings.ctrlDx("DDown")), dCy + dOff + dp(settings.ctrlDy("DDown")), dp(20), dp(28)));
            l.add(new Ctrl("DLeft", dCx - dOff + dp(settings.ctrlDx("DLeft")), dCy + dp(settings.ctrlDy("DLeft")), dp(28), dp(20)));
            l.add(new Ctrl("DRight", dCx + dOff + dp(settings.ctrlDx("DRight")), dCy + dp(settings.ctrlDy("DRight")), dp(28), dp(20)));
            float fCx = st.left + w * (mirror ? 0.125f : 0.875f), fCy = st.top + h * 0.56f;
            float fOffX = dp(36), fOffY = dp(40);
            l.add(new Ctrl("Triangle", fCx + dp(settings.ctrlDx("Triangle")), fCy - fOffY + dp(settings.ctrlDy("Triangle")), dp(22), dp(22)));
            l.add(new Ctrl("Square", fCx - fOffX + dp(settings.ctrlDx("Square")), fCy + dp(settings.ctrlDy("Square")), dp(22), dp(22)));
            l.add(new Ctrl("Circle", fCx + fOffX + dp(settings.ctrlDx("Circle")), fCy + dp(settings.ctrlDy("Circle")), dp(22), dp(22)));
            l.add(new Ctrl("Cross", fCx + dp(settings.ctrlDx("Cross")), fCy + fOffY + dp(settings.ctrlDy("Cross")), dp(22), dp(22)));
            return l;
        }

        // PS4 Remote Play overlay style (user reference 2026-12-29):
        // translucent soft glossy light fill, soft white edge glow,
        // white glyphs, see-through. Opacity setting scales the fill.
        float glossAlpha(boolean pr) {
            float base = settings.opacityPct() / 100f; // 0.55 default
            return Math.min(1f, base * (pr ? 1.5f : 1f));
        }
        // Button style presets (user 2026-12-29). Geometry is
        // identical in every style; only fill/edge change.
        // Feathered = current reference style (default).
        String buttonStyle() { return settings.buttonStyle(); }
        // Style colors derive from the theme so presets never look
        // out of place (user 2026-12-29): fill tint = accent mixed
        // toward white, edge = near-white with a hint of accent,
        // dark glass = theme card color.
        int mixColor(int a, int b, float t) {
            return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
        }
        int styleFillRgb() { return mixColor(accentColor(), WHITE, 0.72f); }
        int styleEdgeRgb() { return mixColor(accentColor(), WHITE, 0.88f); }
        int withAlpha(int rgb, int alpha) {
            return Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb));
        }
        void glossFillPaint(RectF bounds, boolean pr, float extraWhite) {
            float a = glossAlpha(pr);
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            switch (buttonStyle()) {
                case "Plain":
                    p.setColor(withAlpha(styleFillRgb(), Math.round(255 * Math.min(1f,
                            a * 0.38f + extraWhite))));
                    break;
                case "Dark Glass":
                    p.setColor(withAlpha(mixColor(cardColor(), BLACK, 0.35f),
                            Math.round(255 * Math.min(1f, a * 0.78f + extraWhite))));
                    break;
                case "Outline":
                    p.setColor(withAlpha(styleFillRgb(), Math.round(255 * Math.min(1f,
                            a * 0.08f + extraWhite))));
                    break;
                case "Solid Soft":
                    p.setColor(withAlpha(mixColor(accentColor(), WHITE, 0.62f),
                            Math.round(255 * Math.min(1f, a * 0.85f + extraWhite))));
                    break;
                default: // Feathered
                    p.setColor(withAlpha(styleFillRgb(), Math.round(255 * Math.min(1f,
                            a * 0.24f + extraWhite))));
            }
        }
        void glossEdge(Canvas c, Path path, boolean pr) {
            p.setShader(null); p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            switch (buttonStyle()) {
                case "Plain":
                    p.setStrokeWidth(dp(1.4f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 240 : 205));
                    c.drawPath(path, p);
                    break;
                case "Dark Glass":
                    p.setStrokeWidth(dp(3f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 60 : 36));
                    c.drawPath(path, p);
                    p.setStrokeWidth(dp(1.2f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 225 : 170));
                    c.drawPath(path, p);
                    break;
                case "Outline":
                    p.setStrokeWidth(dp(2.2f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 255 : 232));
                    c.drawPath(path, p);
                    break;
                case "Solid Soft":
                    p.setStrokeWidth(dp(1f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 160 : 110));
                    c.drawPath(path, p);
                    break;
                default: // Feathered: soft layered edge, no reflection
                    p.setStrokeWidth(dp(6f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 45 : 28));
                    c.drawPath(path, p);
                    p.setStrokeWidth(dp(3.5f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 80 : 55));
                    c.drawPath(path, p);
                    p.setStrokeWidth(dp(1.6f));
                    p.setColor(withAlpha(styleEdgeRgb(), pr ? 220 : 175));
                    c.drawPath(path, p);
            }
            p.setStrokeJoin(Paint.Join.MITER);
        }
        void glossRoundRect(Canvas c, RectF r, float rad, boolean pr) {
            Path path = new Path();
            path.addRoundRect(r, rad, rad, Path.Direction.CW);
            glossFillPaint(r, pr, 0f);
            c.drawPath(path, p);
            p.setShader(null);
            glossEdge(c, path, pr);
        }
        void glossCircle(Canvas c, float cx, float cy, float rad, boolean pr, float extraWhite) {
            RectF bounds = new RectF(cx - rad, cy - rad, cx + rad, cy + rad);
            Path path = new Path();
            path.addCircle(cx, cy, rad, Path.Direction.CW);
            glossFillPaint(bounds, pr, extraWhite);
            c.drawPath(path, p);
            p.setShader(null);
            glossEdge(c, path, pr);
        }
        void glossPath(Canvas c, Path path, RectF bounds, boolean pr) {
            glossFillPaint(bounds, pr, 0f);
            c.drawPath(path, p);
            p.setShader(null);
            glossEdge(c, path, pr);
        }
        int ctrlStroke() {
            return Color.argb(215, 255, 255, 255);
        }

        void drawGameplay(Canvas c) {
            RectF st = stage();
            boolean live = engine != null && (engine.streaming()
                    || engine.state() == StreamEngine.State.CONNECTING
                    || engine.state() == StreamEngine.State.PAIRING);
            if (!live) {
                // Letterbox outside the stage (portrait windows stay clean).
                p.setStyle(Paint.Style.FILL); p.setColor(0xFF000000);
                c.drawRect(0, 0, getWidth(), getHeight(), p);
            }
            // Display fit applies to the picture area: Fit = stage,
            // Fill/Stretch = full window behind the same controls.
            RectF pic = settings.displayFit().equals("Fit")
                    ? st : new RectF(0, 0, getWidth(), getHeight());
            // Placeholder backdrop only when not streaming; live video
            // is on the SurfaceView behind this view.
            if (!live) {
            p.setShader(new LinearGradient(pic.left, pic.top, pic.right, pic.bottom,
                    artGradient(), null, Shader.TileMode.CLAMP));
            c.drawRect(pic, p);
            p.setShader(null);
            for (int i = 0; i < 3; i++) {
                Path rp = new Path();
                float base = pic.top + pic.height() * (0.45f + i * 0.18f);
                rp.moveTo(pic.left, pic.bottom);
                for (int k = 0; k <= 8; k++)
                    rp.lineTo(pic.left + pic.width() * k / 8f,
                            base + (float) Math.sin(k * 1.4 + i * 2.0) * dp(18));
                rp.lineTo(pic.right, pic.bottom); rp.close();
                p.setColor(new int[]{0x55000000, 0x77000000, 0x99000000}[i]);
                c.drawPath(rp, p);
            }
            }
            // green status dot, top-left of stage
            p.setColor(Color.argb(55, 34, 211, 95)); // small, more transparent green
            c.drawCircle(st.left + dp(12), st.top + dp(12), dp(2.5f), p);
            if (settings.recording()) {
                p.setColor(0xFFFF3B30);
                c.drawCircle(st.right - dp(52), st.top + dp(14), dp(5), p);
                text(c, "REC", st.right - dp(42), st.top + dp(18.5f), 12, WHITE,
                        true, Paint.Align.LEFT);
            }
            // Stats overlay setting applies visibly here. Network values
            // stay honest dashes until a real session reports them.
            if (settings.statsOverlay()) {
                String[] lines = {
                        settings.resolution() + " · " + settings.fps() + " fps · " + settings.codec(),
                        settings.bitrateMbps() + " Mbps · FEC " + settings.fecPct()
                                + "% · jitter " + settings.jitterMs() + " ms",
                        "RTT " + (engine != null && engine.rttMs() >= 0
                                ? engine.rttMs() + " ms" : "—") + " · "
                                + settings.displayFit()
                                + (settings.hdr() ? " · HDR" : " · SDR")};
                float bw = dp(252), bh = dp(64);
                RectF box = new RectF(st.left + dp(24), st.top + dp(52),
                        st.left + dp(24) + bw, st.top + dp(52) + bh);
                rrect(c, box, 12, 0xB3000000);
                for (int i = 0; i < lines.length; i++)
                    text(c, lines[i], box.left + dp(12), box.top + dp(20 + i * 18),
                            12.5f, WHITE, false, Paint.Align.LEFT);
            }
            // honest preview label, small, center-low (clear of sticks)
            String label = engine != null && engine.streaming()
                    ? "Streaming · 3-finger tap to exit"
                    : (streamMessage != null ? streamMessage
                            : "Not connected — preview · 3-finger tap to exit");
            p.setTextSize(dp(11));
            float lw = p.measureText(label) + dp(28);
            float cx = st.centerX(), ly = st.top + st.height() * 0.70f;
            RectF lp = new RectF(cx - lw / 2, ly, cx + lw / 2, ly + dp(24));
            rrect(c, lp, 12, 0x99000000);
            text(c, label, cx, lp.centerY() + dp(4.5f), 11, WHITE, false, Paint.Align.CENTER);

            // QA forced deflection (test hook) + whitening ease.
            float travel = dp(STICK_TRAVEL_DP);
            if (!Float.isNaN(forceLStickX)) {
                float ratio = (float) Math.hypot(forceLStickX, forceLStickY);
                float cl = Math.min(1f, ratio);
                float ang = ratio > 0 ? cl / ratio : 0;
                lStickX = forceLStickX * ang * travel;
                lStickY = forceLStickY * ang * travel;
                lStickOverTarget = Math.max(0f, Math.min(1f, (ratio - 1f) / 0.35f));
                pressed.add("LStick");
            }
            if (!Float.isNaN(forceRStickX)) {
                float ratio = (float) Math.hypot(forceRStickX, forceRStickY);
                float cl = Math.min(1f, ratio);
                float ang = ratio > 0 ? cl / ratio : 0;
                rStickX = forceRStickX * ang * travel;
                rStickY = forceRStickY * ang * travel;
                rStickOverTarget = Math.max(0f, Math.min(1f, (ratio - 1f) / 0.35f));
                pressed.add("RStick");
            }
            lStickOver += (lStickOverTarget - lStickOver) * 0.35f;
            rStickOver += (rStickOverTarget - rStickOver) * 0.35f;
            if (Math.abs(lStickOverTarget - lStickOver) > 0.01f
                    || Math.abs(rStickOverTarget - rStickOver) > 0.01f)
                postInvalidateDelayed(16);
            for (Ctrl ct : controls()) drawCtrl(c, ct);
        }

        void drawCtrl(Canvas c, Ctrl ct) {
            boolean pr = pressed.contains(ct.name);
            RectF r = new RectF(ct.cx - ct.hw, ct.cy - ct.hh, ct.cx + ct.hw, ct.cy + ct.hh);
            switch (ct.name) {
                case "L2": case "L1": case "R1": case "R2": {
                    glossRoundRect(c, r, ct.hh, pr);
                    text(c, ct.name, ct.cx, ct.cy + dp(6), 16, WHITE, true, Paint.Align.CENTER);
                    break;
                }
                case "Share": case "Options": {
                    // Text only, no glyph/icon (user 2026-12-29):
                    // plain translucent pill with the word centered.
                    glossRoundRect(c, r, ct.hh, pr);
                    text(c, ct.name, ct.cx, ct.cy + dp(4.5f), 12, WHITE, false,
                            Paint.Align.CENTER);
                    break;
                }
                case "Touchpad": {
                    Path tp = touchpadPath(ct);
                    glossPath(c, tp, r, pr); // shape only, no label
                    break;
                }
                case "DUp": case "DDown": case "DLeft": case "DRight": {
                    // Plain shield petals at cardinal positions, no
                    // feathered edge, little DualSense arrow in each petal.
                    Path petal = petalPath(ct);
                    glossFillPaint(r, pr, 0f);
                    c.drawPath(petal, p);
                    if (buttonStyle().equals("Feathered")) {
                        p.setShader(null); p.setStyle(Paint.Style.STROKE);
                        p.setStrokeJoin(Paint.Join.ROUND);
                        float[][] feather = {{7f, 20}, {4.5f, 36}, {2.6f, 58}, {1.3f, 92}};
                        for (float[] f : feather) {
                            p.setStrokeWidth(dp(f[0]));
                            p.setColor(withAlpha(styleEdgeRgb(),
                                    Math.round(f[1] * (pr ? 1.7f : 1f))));
                            c.drawPath(petal, p);
                        }
                        p.setStrokeJoin(Paint.Join.MITER);
                    } else {
                        glossEdge(c, petal, pr);
                    }
                    // Little DualSense D-pad arrow: short, wide,
                    // filled triangle at the outer end of the petal,
                    // pointing its direction (2026-12-29). Center
                    // 16dp out from petal center (outer end 28dp),
                    // matching the DualSense photo where the arrow
                    // sits near the tip, not mid-petal.
                    float adx = ct.name.equals("DLeft") ? -1 : ct.name.equals("DRight") ? 1 : 0;
                    float ady = ct.name.equals("DUp") ? -1 : ct.name.equals("DDown") ? 1 : 0;
                    float acx = ct.cx + adx * dp(16), acy = ct.cy + ady * dp(16);
                    Path arrow = new Path();
                    // Height unchanged, wider/fatter (user
                    // 2026-12-29): half-width 3.6 -> 4.7dp.
                    arrow.moveTo(acx + adx * dp(3.2f), acy + ady * dp(3.2f));
                    arrow.lineTo(acx - adx * dp(2.2f) - ady * dp(4.7f),
                            acy - ady * dp(2.2f) - adx * dp(4.7f));
                    arrow.lineTo(acx - adx * dp(2.2f) + ady * dp(4.7f),
                            acy - ady * dp(2.2f) + adx * dp(4.7f));
                    arrow.close();
                    p.setStyle(Paint.Style.FILL);
                    // Subtle/transparent filled arrow (user
                    // 2026-12-29): faint etched look, not bright.
                    p.setColor(Color.argb(pr ? 165 : 105, 255, 255, 255));
                    c.drawPath(arrow, p);
                    break;
                }
                case "LStick": case "RStick": {
                    boolean left = ct.name.equals("LStick");
                    float ox = left ? lStickX : rStickX, oy = left ? lStickY : rStickY;
                    float over = left ? lStickOver : rStickOver;
                    // Pixel-snap the ring center and derive the thumb
                    // center from that exact same point, so at rest
                    // (ox=oy=0) thumb and ring are concentric to the
                    // pixel. Single thumb edge (no inner second ring,
                    // which read as off-center in v1.0.1).
                    float scx = Math.round(ct.cx), scy = Math.round(ct.cy);
                    float tcx = scx + ox, tcy = scy + oy;
                    Path ring = new Path();
                    ring.addCircle(scx, scy, ct.hw, Path.Direction.CW);
                    glossEdge(c, ring, pr);
                    // thumb: plain translucent disc; pulled past the
                    // limit it gets slightly whiter (eased, subtle)
                    glossCircle(c, tcx, tcy, ct.hw * 0.64f, pr,
                            over * 0.22f);
                    // L3/R3 inside the thumb center, moves with it.
                    text(c, left ? "L3" : "R3", tcx, tcy + dp(4.5f), 12, WHITE,
                            false, Paint.Align.CENTER);
                    break;
                }
                case "Triangle": case "Square": case "Circle": case "Cross": {
                    glossCircle(c, ct.cx, ct.cy, ct.hw, pr, 0f);
                    p.setShader(null); p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2.4f)); p.setColor(WHITE);
                    float s = dp(9.5f);
                    if (ct.name.equals("Triangle")) {
                        Path t = new Path();
                        t.moveTo(ct.cx, ct.cy - s);
                        t.lineTo(ct.cx - s, ct.cy + s * 0.78f);
                        t.lineTo(ct.cx + s, ct.cy + s * 0.78f);
                        t.close(); c.drawPath(t, p);
                    } else if (ct.name.equals("Square")) {
                        c.drawRect(ct.cx - s * 0.85f, ct.cy - s * 0.85f,
                                ct.cx + s * 0.85f, ct.cy + s * 0.85f, p);
                    } else if (ct.name.equals("Circle")) {
                        c.drawCircle(ct.cx, ct.cy, s * 0.9f, p);
                    } else {
                        c.drawLine(ct.cx - s * 0.8f, ct.cy - s * 0.8f,
                                ct.cx + s * 0.8f, ct.cy + s * 0.8f, p);
                        c.drawLine(ct.cx + s * 0.8f, ct.cy - s * 0.8f,
                                ct.cx - s * 0.8f, ct.cy + s * 0.8f, p);
                    }
                    break;
                }
                case "PS": {
                    if (psLogo != null) {
                        float hh = dp(22), ww = hh * psLogo.getWidth() / psLogo.getHeight();
                        drawLogo(c, ct.cx - ww / 2, ct.cy - hh / 2, 22, pr ? 160 : 255);
                    }
                    break;
                }
                case "Mute": {
                    glossRoundRect(c, r, ct.hh, pr);
                    text(c, "Mute", ct.cx, ct.cy + dp(4), 10.5f, WHITE, false, Paint.Align.CENTER);
                    break;
                }
            }
        }

        Path touchpadPath(Ctrl ct) {
            // DualSense pad (approved mock 03): wide, shallow, top edge
            // nearly straight with rounded corners, sides curve smoothly
            // inward, bottom edge a shallow convex curve. Not a trapezoid.
            Path tp = new Path();
            float l = ct.cx - ct.hw, r = ct.cx + ct.hw;
            float t = ct.cy - ct.hh, b = ct.cy + ct.hh;
            float cr = ct.hh * 0.55f; // corner radius
            tp.moveTo(l + cr, t);
            tp.lineTo(r - cr, t);
            tp.cubicTo(r - cr * 0.3f, t, r, t + cr * 0.5f, r - ct.hw * 0.045f, t + ct.hh * 0.85f);
            tp.cubicTo(r - ct.hw * 0.10f, b - ct.hh * 0.28f,
                    ct.cx + ct.hw * 0.45f, b, ct.cx, b);
            tp.cubicTo(ct.cx - ct.hw * 0.45f, b,
                    l + ct.hw * 0.10f, b - ct.hh * 0.28f, l + ct.hw * 0.045f, t + ct.hh * 0.85f);
            tp.cubicTo(l, t + cr * 0.5f, l + cr * 0.3f, t, l + cr, t);
            tp.close();
            return tp;
        }

        Path petalPath(Ctrl ct) {
            // PS Remote Play shield petal (user reference 2026-12-29):
            // four petals at cardinal up/down/left/right positions.
            // Each is a wide, flat-ish rounded outer end with near-
            // parallel sides that taper in the inner third to a soft
            // narrow point near the center, leaving a diamond gap.
            // NOT a pointed pie-slice/fan wedge. Built pointing up in
            // unit space (outer end at y=-1, inner point at y=+0.68),
            // rotated to its cardinal direction by rot().
            float[][][] segs = {
                    {{-0.58f, -0.98f}, {-0.25f, -1.04f}, {0.25f, -1.04f}, {0.58f, -0.98f}},
                    {{0.58f, -0.98f}, {0.85f, -0.92f}, {0.94f, -0.68f}, {0.93f, -0.35f}},
                    {{0.93f, -0.35f}, {0.93f, -0.08f}, {0.90f, 0.02f}, {0.86f, 0.08f}},
                    {{0.86f, 0.08f}, {0.76f, 0.22f}, {0.62f, 0.34f}, {0.48f, 0.42f}},
                    {{0.48f, 0.42f}, {0.30f, 0.56f}, {0.12f, 0.64f}, {0f, 0.68f}},
                    {{0f, 0.68f}, {-0.12f, 0.64f}, {-0.30f, 0.56f}, {-0.48f, 0.42f}},
                    {{-0.48f, 0.42f}, {-0.62f, 0.34f}, {-0.76f, 0.22f}, {-0.86f, 0.08f}},
                    {{-0.86f, 0.08f}, {-0.90f, 0.02f}, {-0.93f, -0.08f}, {-0.93f, -0.35f}},
                    {{-0.93f, -0.35f}, {-0.94f, -0.68f}, {-0.85f, -0.92f}, {-0.58f, -0.98f}},
            };
            Path petal = new Path();
            float[] start = rot(segs[0][0], ct);
            petal.moveTo(start[0], start[1]);
            for (float[][] s : segs) {
                float[] c1 = rot(s[1], ct), c2 = rot(s[2], ct), end = rot(s[3], ct);
                petal.cubicTo(c1[0], c1[1], c2[0], c2[1], end[0], end[1]);
            }
            petal.close();
            return petal;
        }

        float[] rot(float[] pt, Ctrl ct) {
            float px = pt[0], py = pt[1], rx, ry;
            switch (ct.name) {
                case "DDown": rx = -px; ry = -py; break;
                case "DLeft": rx = py; ry = -px; break;
                case "DRight": rx = -py; ry = px; break;
                default: rx = px; ry = py;
            }
            return new float[]{ct.cx + rx * ct.hw, ct.cy + ry * ct.hh};
        }

        // ---------- Controls editor ----------
        // Drag any button to move it (offset persisted in dp and
        // applied in gameplay), size + opacity sliders preview
        // live, remap, reset, and 3 save/load profiles.
        String editorDrag = null;
        float editorDragOffX = 0, editorDragOffY = 0;
        String editorSlider = null;
        String editorMsg = null;
        static final String[] EDITOR_BUTTONS = {"L2","L1","R1","R2","Share",
                "Options","Touchpad","LStick","RStick","PS","Mute","DUp",
                "DDown","DLeft","DRight","Triangle","Square","Circle","Cross"};

        /** Editor stage: shrunk with black bars top/bottom so the
         *  editor chrome sits OUTSIDE the stage and never covers
         *  controls. Aspect 844:390 preserved, never stretched. */
        float editorChromeH() { return Math.max(54f, getHeight() * 0.105f); }
        RectF editorStage() {
            float chrome = editorChromeH();
            float availW = getWidth() * 0.97f;
            float availH = getHeight() - chrome * 2;
            float sc = Math.min(availW / 844f, availH / 390f);
            float sw = 844f * sc, sh = 390f * sc;
            float left = (getWidth() - sw) / 2f;
            float top = chrome + (availH - sh) / 2f;
            return new RectF(left, top, left + sw, top + sh);
        }
        // Group drag: D-pad petals / shape buttons move as one
        // unless the group setting is off (user 2026-12-29).
        final java.util.Map<String, float[]> editorDragStart = new HashMap<>();
        String[] groupOf(String name) {
            if (!settings.groupControls()) return new String[]{name};
            if (name.startsWith("D") && !name.equals("Done"))
                return new String[]{"DUp", "DDown", "DLeft", "DRight"};
            if (name.equals("Triangle") || name.equals("Square")
                    || name.equals("Circle") || name.equals("Cross"))
                return new String[]{"Triangle", "Square", "Circle", "Cross"};
            return new String[]{name};
        }

        void drawEditor(Canvas c) {
            RectF st = editorStage();
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF000000);
            c.drawRect(0, 0, getWidth(), getHeight(), p);
            p.setShader(new LinearGradient(st.left, st.top, st.right, st.bottom,
                    artGradient(), null, Shader.TileMode.CLAMP));
            c.drawRect(st, p); p.setShader(null);
            for (int i = 0; i < 3; i++) {
                Path rp = new Path();
                float base = st.top + st.height() * (0.45f + i * 0.18f);
                rp.moveTo(st.left, st.bottom);
                for (int k = 0; k <= 8; k++)
                    rp.lineTo(st.left + st.width() * k / 8f,
                            base + (float) Math.sin(k * 1.4 + i * 2.0) * dp(18));
                rp.lineTo(st.right, st.bottom); rp.close();
                p.setColor(new int[]{0x55000000, 0x77000000, 0x99000000}[i]);
                c.drawPath(rp, p);
            }
            for (Ctrl ct : controlsFor(st)) {
                drawCtrl(c, ct);
                if (editorDrag != null
                        && java.util.Arrays.asList(groupOf(editorDrag)).contains(ct.name)) {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.6f));
                    p.setColor(accentColor());
                    c.drawRoundRect(new RectF(ct.cx - ct.hw - dp(5), ct.cy - ct.hh - dp(5),
                            ct.cx + ct.hw + dp(5), ct.cy + ct.hh + dp(5)), dp(10), dp(10), p);
                }
            }
            // Editor chrome OUTSIDE the stage, in the black bars:
            // top bar = Back + title + Group toggle + sliders,
            // bottom bar = Done / Remap / Reset / profiles.
            float chrome = editorChromeH();
            float barY = chrome / 2f;
            // Obvious floating back, top-left, labeled.
            float bcx = dp(30), bcy = barY;
            p.setStyle(Paint.Style.FILL); p.setColor(WHITE);
            c.drawCircle(bcx, bcy, dp(17), p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.4f));
            p.setColor(BLACK); p.setStrokeCap(Paint.Cap.ROUND);
            Path bch = new Path();
            bch.moveTo(bcx + dp(3), bcy - dp(6)); bch.lineTo(bcx - dp(4), bcy);
            bch.lineTo(bcx + dp(3), bcy + dp(6));
            c.drawPath(bch, p); p.setStrokeCap(Paint.Cap.BUTT);
            text(c, "Back", bcx + dp(24), bcy + dp(5), 14, WHITE, true, Paint.Align.LEFT);
            hit(new RectF(0, 0, dp(96), chrome), "editor:done");
            text(c, "Controls editor", dp(104), bcy + dp(5), 14.5f, WHITE,
                    true, Paint.Align.LEFT);
            // Group toggle chip
            String grp = "Group: " + (settings.groupControls() ? "On" : "Off");
            p.setTextSize(dp(12.5f));
            float gw = p.measureText(grp) + dp(26);
            RectF gchip = new RectF(dp(232), bcy - dp(15), dp(232) + gw, bcy + dp(15));
            rrect(c, gchip, 15, settings.groupControls() ? accentColor() : 0xFF232A33);
            text(c, grp, gchip.centerX(), gchip.centerY() + dp(4.5f), 12.5f,
                    WHITE, true, Paint.Align.CENTER);
            hit(gchip, "editor:group");
            editorSlider(c, "Size", settings.controlSizePct(), 70, 130,
                    getWidth() * 0.52f, barY, getWidth() * 0.17f);
            editorSlider(c, "Opacity", settings.opacityPct(), 20, 100,
                    getWidth() * 0.75f, barY, getWidth() * 0.17f);
            // Bottom bar in bottom black bar.
            float by = getHeight() - chrome + (chrome - dp(38)) / 2f;
            String[][] btns = {{"Done","done"},{"Remap","remap"},{"Reset","reset"},
                    {"Save 1","save:1"},{"Save 2","save:2"},{"Save 3","save:3"},
                    {"Load 1","load:1"},{"Load 2","load:2"},{"Load 3","load:3"}};
            float bw = (getWidth() * 0.94f - (btns.length - 1) * dp(8)) / btns.length;
            float bx0 = getWidth() * 0.03f;
            for (int i = 0; i < btns.length; i++) {
                RectF b = new RectF(bx0 + i * (bw + dp(8)), by,
                        bx0 + i * (bw + dp(8)) + bw, by + dp(38));
                boolean done = btns[i][1].equals("done");
                rrect(c, b, 12, done ? WHITE : 0xFF232A33);
                text(c, btns[i][0], b.centerX(), b.centerY() + dp(4.5f), 12.5f,
                        done ? BLACK : WHITE, true, Paint.Align.CENTER);
                hit(b, "editor:" + btns[i][1]);
            }
            if (editorMsg != null) {
                p.setTextSize(dp(12));
                float lw = p.measureText(editorMsg) + dp(28);
                RectF lp = new RectF(st.centerX() - lw / 2, st.top + st.height() * 0.34f,
                        st.centerX() + lw / 2, st.top + st.height() * 0.34f + dp(26));
                rrect(c, lp, 13, 0xD9111418);
                text(c, editorMsg, st.centerX(), lp.centerY() + dp(4.5f), 12,
                        WHITE, false, Paint.Align.CENTER);
            }
        }

        void editorSlider(Canvas c, String label, int val, int min, int max,
                          float x, float cy, float w) {
            text(c, label + " " + val + "%", x, cy - dp(10), 11.5f, WHITE,
                    true, Paint.Align.LEFT);
            RectF track = new RectF(x + dp(11), cy + dp(4), x + w - dp(11), cy + dp(10));
            float frac = (val - min) / (float) (max - min);
            drawSlider(c, track, frac, editorSlider != null
                    && editorSlider.startsWith("editor-slider:" + label.toLowerCase()));
            hit(new RectF(x - dp(8), cy - dp(20), x + w + dp(8), cy + dp(20)),
                    "editor-slider:" + label.toLowerCase() + ":" + min + ":" + max
                            + ":" + Math.round(x) + ":" + Math.round(w));
        }

        String serializeProfile() {
            StringBuilder sb = new StringBuilder();
            sb.append(settings.controlSizePct()).append(';')
              .append(settings.opacityPct()).append(';')
              .append(settings.buttonStyle()).append(';')
              .append(settings.layout());
            for (String n : EDITOR_BUTTONS)
                sb.append(';').append(n).append('=')
                  .append(settings.ctrlDx(n)).append(',')
                  .append(settings.ctrlDy(n));
            return sb.toString();
        }
        void applyProfile(String data) {
            if (data == null || data.isEmpty()) { editorMsg = "That profile slot is empty"; return; }
            try {
                String[] parts = data.split(";");
                settings.put("control_size", Integer.parseInt(parts[0]));
                settings.put("opacity", Integer.parseInt(parts[1]));
                settings.put("button_style", parts[2]);
                settings.put("layout", parts[3]);
                for (int i = 4; i < parts.length; i++) {
                    String[] kv = parts[i].split("=");
                    String[] xy = kv[1].split(",");
                    settings.setCtrlOffset(kv[0], Float.parseFloat(xy[0]),
                            Float.parseFloat(xy[1]));
                }
                editorMsg = "Profile loaded";
            } catch (Exception e) { editorMsg = "Profile could not be read"; }
        }
        void resetEditorLayout() {
            for (String n : EDITOR_BUTTONS) settings.setCtrlOffset(n, 0f, 0f);
            settings.put("control_size", 100);
            settings.put("opacity", 55);
            editorMsg = "Layout reset";
        }

        boolean editorTouch(MotionEvent e) {
            int act = e.getActionMasked();
            float x = e.getX(), y = e.getY();
            if (act == MotionEvent.ACTION_DOWN) {
                for (int i = hits.size() - 1; i >= 0; i--) {
                    RectF r = (RectF) hits.get(i)[0];
                    String a = (String) hits.get(i)[1];
                    if (!r.contains(x, y)) continue;
                    if (a.startsWith("editor-slider:")) {
                        editorSlider = a;
                        applyEditorSlider(x);
                        return true;
                    }
                    if (a.startsWith("editor:")) {
                        String cmd = a.substring(7);
                        haptic();
                        if (cmd.equals("done")) { settingsCategory = 2; showScreen(2); }
                        else if (cmd.equals("group")) {
                            settings.put("group_controls", !settings.groupControls());
                            editorMsg = settings.groupControls()
                                    ? "Group move on" : "Group move off — split apart";
                        }
                        else if (cmd.equals("remap")) showScreen(4);
                        else if (cmd.equals("reset")) resetEditorLayout();
                        else if (cmd.startsWith("save:")) {
                            settings.put("ctrl_profile_" + cmd.substring(5), serializeProfile());
                            editorMsg = "Saved profile " + cmd.substring(5);
                        } else if (cmd.startsWith("load:")) {
                            applyProfile(settings.str("ctrl_profile_" + cmd.substring(5), ""));
                        }
                        invalidate();
                        return true;
                    }
                }
                List<Ctrl> ctrls = controlsFor(editorStage());
                for (int i = ctrls.size() - 1; i >= 0; i--) {
                    Ctrl ct = ctrls.get(i);
                    if (ct.contains(x, y)) {
                        editorDrag = ct.name;
                        editorDragOffX = x - ct.cx;
                        editorDragOffY = y - ct.cy;
                        editorDragStart.clear();
                        for (String n : groupOf(ct.name))
                            editorDragStart.put(n, new float[]{
                                    settings.ctrlDx(n), settings.ctrlDy(n)});
                        editorMsg = groupOf(ct.name).length > 1
                                ? ct.name + " group" : ct.name;
                        haptic();
                        invalidate();
                        return true;
                    }
                }
                return true;
            }
            if (act == MotionEvent.ACTION_MOVE) {
                if (editorSlider != null) { applyEditorSlider(x); return true; }
                if (editorDrag != null) {
                    // New center = touch - grab offset; offset stored
                    // relative to the button's default center.
                    float baseCx = 0, baseCy = 0;
                    float curDx = settings.ctrlDx(editorDrag);
                    float curDy = settings.ctrlDy(editorDrag);
                    for (Ctrl ct : controlsFor(editorStage()))
                        if (ct.name.equals(editorDrag)) {
                            baseCx = ct.cx - dp(curDx);
                            baseCy = ct.cy - dp(curDy);
                        }
                    float ndx = (x - editorDragOffX - baseCx) / u;
                    float ndy = (y - editorDragOffY - baseCy) / u;
                    ndx = clamp(ndx, -160f, 160f);
                    ndy = clamp(ndy, -110f, 110f);
                    float[] start0 = editorDragStart.get(editorDrag);
                    float ddx = start0 == null ? 0 : ndx - start0[0];
                    float ddy = start0 == null ? 0 : ndy - start0[1];
                    for (java.util.Map.Entry<String, float[]> en
                            : editorDragStart.entrySet())
                        settings.setCtrlOffset(en.getKey(),
                                clamp(en.getValue()[0] + ddx, -160f, 160f),
                                clamp(en.getValue()[1] + ddy, -110f, 110f));
                    invalidate();
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                if (editorDrag != null) editorMsg = editorDrag
                        + (editorDragStart.size() > 1 ? " group saved" : " saved");
                editorDrag = null;
                editorSlider = null;
                invalidate();
                return true;
            }
            return true;
        }

        void applyEditorSlider(float x) {
            String[] parts = editorSlider.split(":");
            String key = parts[1].equals("size") ? "control_size" : "opacity";
            float min = Float.parseFloat(parts[2]), max = Float.parseFloat(parts[3]);
            float sx = Float.parseFloat(parts[4]) + dp(11);
            float sw = Float.parseFloat(parts[5]) - dp(22);
            float frac = clamp((x - sx) / sw, 0f, 1f);
            settings.put(key, Math.round(min + frac * (max - min)));
            invalidate();
        }

        // ---------- Touch ----------
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (bannerKind != null && bannerRect != null
                    && e.getActionMasked() == MotionEvent.ACTION_DOWN
                    && bannerRect.contains(e.getX(), e.getY())) {
                for (Object[] hit : bannerHits) {
                    if (((RectF) hit[0]).contains(e.getX(), e.getY())) {
                        String act = (String) hit[1];
                        dismissBanner();
                        if (act.equals("banner:Close")
                                || act.equals("banner:Confirm"))
                            return true;
                        // Guest resolved: confirmation auto-closes.
                        showBanner("session", "Guest",
                                act.equals("banner:Deny") ? "Guest denied"
                                        : act.equals("banner:View only")
                                                ? "Guest can watch"
                                                : "Guest can control");
                        helpHandler.postDelayed(() -> {
                            if ("session".equals(bannerKind)) dismissBanner();
                        }, 2600);
                        return true;
                    }
                }
                dismissBanner();
                return true;
            }
            if (screen == 3) return gameplayTouch(e);
            if (screen == 6) return editorTouch(e);
            int act = e.getActionMasked();
            float x = e.getX(), y = e.getY();
            if (act == MotionEvent.ACTION_DOWN) {
                downY = y; downX = x; downScroll = scrollY; draggingSlider = false;
                // Bottom tabs switch on finger-DOWN so the slide starts
                // the instant the user clicks (waiting for UP read as
                // static/teleport on Chromebook mouse, user 2026-12-29).
                if (!keypadOpen && y >= getHeight() - tabBarH()) {
                    for (int i = hits.size() - 1; i >= 0; i--) {
                        RectF r = (RectF) hits.get(i)[0];
                        String a = (String) hits.get(i)[1];
                        if (a.startsWith("tab:") && r.contains(x, y)) {
                            tabDownFired = true;
                            onAction(a);
                            return true;
                        }
                    }
                }
                longPressFired = false;
                if (helpTitle != null) {
                    // Tap outside the popup dismisses it (and eats the tap).
                    if (helpCardRect == null || !helpCardRect.contains(x, y)) {
                        helpTitle = null; helpText = null; invalidate();
                        return true;
                    }
                    return true;
                }
                // Arm long-press: hold ~450ms without moving/scrolling.
                final float fx = x, fy = y;
                longPressRunnable = () -> {
                    if (Math.abs(scrollY - downScroll) > dp(4)) return;
                    for (int i = hits.size() - 1; i >= 0; i--) {
                        RectF r = (RectF) hits.get(i)[0];
                        String a = (String) hits.get(i)[1];
                        boolean inScroll = fy >= dp(64) + topInsetPx
                                && fy < getHeight() - bottomBarH();
                        float hy = inScroll ? fy + scrollY - topInsetPx : fy;
                        if (r.contains(fx, hy)) {
                            String key = helpKeyForAction(a);
                            String[] h = key == null ? null : HELP.get(key);
                            if (h != null) {
                                longPressFired = true;
                                draggingSlider = false;
                                haptic();
                                showHelp(h[0], h[1]);
                            }
                            return;
                        }
                    }
                };
                longPressHandler.postDelayed(longPressRunnable, 450);
                // slider grab (hits are in scrolled coords above tab bar)
                for (int i = hits.size() - 1; i >= 0; i--) {
                    RectF r = (RectF) hits.get(i)[0];
                    String a = (String) hits.get(i)[1];
                    float hy = y < getHeight() - bottomBarH() ? y + scrollY - topInsetPx : y;
                    if (a.startsWith("slider:") && r.contains(x, hy)) {
                        String[] parts = a.split(":");
                        sliderKey = parts[1];
                        sliderMin = Float.parseFloat(parts[2]);
                        sliderMax = Float.parseFloat(parts[3]);
                        sliderRect = new RectF(dp(53), r.top, getWidth() - dp(53), r.bottom);
                        draggingSlider = true;
                        applySlider(x);
                        return true;
                    }
                }
                return true;
            }
            if (act == MotionEvent.ACTION_MOVE) {
                if (Math.abs(y - downY) > dp(12) || Math.abs(x - downX) > dp(12))
                    longPressHandler.removeCallbacks(longPressRunnable);
                if (draggingSlider) { applySlider(x); return true; }
                if (!keypadOpen) {
                    scrollY = clamp(downScroll - (y - downY), 0, maxScroll);
                    invalidate();
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                longPressHandler.removeCallbacks(longPressRunnable);
                if (longPressFired) { longPressFired = false; return true; }
                if (act == MotionEvent.ACTION_CANCEL) { tabDownFired = false; return true; }
                if (tabDownFired) { tabDownFired = false; return true; }
                if (draggingSlider) { draggingSlider = false; return true; }
                if (Math.abs(y - downY) > dp(14) && !keypadOpen) return true; // was a scroll
                for (int i = hits.size() - 1; i >= 0; i--) {
                    RectF r = (RectF) hits.get(i)[0];
                    String a = (String) hits.get(i)[1];
                    boolean inScrollArea = y >= dp(64) + topInsetPx
                            && y < getHeight() - bottomBarH();
                    float hy = a.startsWith("floating:") ? y
                            : inScrollArea ? y + scrollY - topInsetPx : y;
                    if (r.contains(x, hy)) { onAction(a); return true; }
                }
                return true;
            }
            return true;
        }

        float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

        void applySlider(float x) {
            float frac = clamp((x - sliderRect.left) / sliderRect.width(), 0, 1);
            int val = Math.round(sliderMin + frac * (sliderMax - sliderMin));
            settings.put(sliderKey, val);
            invalidate();
        }

        void pushInput() {
            if (engine != null)
                engine.updateInput(pressed, lStickX, lStickY, rStickX, rStickY,
                        dp(STICK_TRAVEL_DP));
        }

        boolean gameplayTouch(MotionEvent e) {
            int act = e.getActionMasked();
            int idx = e.getActionIndex();
            int pid = e.getPointerId(idx);
            List<Ctrl> ctrls = controls();
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
                float x = e.getX(idx), y = e.getY(idx);
                pointerDownAt.put(pid, System.currentTimeMillis());
                pointerStart.put(pid, new float[]{x, y});
                if (e.getPointerCount() == 3) {
                    long min = Long.MAX_VALUE, max = Long.MIN_VALUE;
                    for (long t : pointerDownAt.values()) {
                        min = Math.min(min, t); max = Math.max(max, t);
                    }
                    // Three fingers landing together = tap candidate.
                    // A third finger joining long-held controls is not.
                    threeTapCandidate = max - min <= 400;
                    threeTapStartMs = System.currentTimeMillis();
                    threeTapMaxMove = 0;
                } else if (e.getPointerCount() > 3) {
                    threeTapCandidate = false;
                }
                for (int i = ctrls.size() - 1; i >= 0; i--) {
                    Ctrl ct = ctrls.get(i);
                    if (ct.contains(x, y)) {
                        pointerBtn.put(pid, ct.name);
                        pressed.add(ct.name);
                        if (ct.name.endsWith("Stick"))
                            stickBase.put(pid, new float[]{ct.cx, ct.cy});
                        haptic();
                        pushInput();
                        invalidate();
                        break;
                    }
                }
            } else if (act == MotionEvent.ACTION_MOVE) {
                if (threeTapCandidate) {
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        float[] st0 = pointerStart.get(e.getPointerId(i));
                        if (st0 != null) threeTapMaxMove = Math.max(threeTapMaxMove,
                                (float) Math.hypot(e.getX(i) - st0[0], e.getY(i) - st0[1]));
                    }
                    if (threeTapMaxMove > dp(28)) threeTapCandidate = false;
                }
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    String name = pointerBtn.get(id);
                    if (name != null && name.endsWith("Stick")) {
                        float[] base = stickBase.get(id);
                        float dx = e.getX(i) - base[0], dy = e.getY(i) - base[1];
                        float max = dp(STICK_TRAVEL_DP);
                        float len = (float) Math.hypot(dx, dy);
                        float overT = Math.max(0f, Math.min(1f, (len / max - 1f) / 0.35f));
                        if (name.equals("LStick")) lStickOverTarget = overT;
                        else rStickOverTarget = overT;
                        // Deadzone setting applies: inside it, output is 0.
                        int dz = name.equals("LStick") ? settings.deadzoneL()
                                : settings.deadzoneR();
                        if (len < max * dz / 100f) { dx = 0; dy = 0; len = 0; }
                        if (len > max) { dx *= max / len; dy *= max / len; len = max; }
                        // Stick curve setting reshapes magnitude.
                        if (len > 0 && !settings.stickCurve().equals("Linear")) {
                            double frac = len / max;
                            double shaped = settings.stickCurve().equals("Fast")
                                    ? Math.pow(frac, 0.7) : Math.pow(frac, 1.4);
                            dx *= (float) (shaped / frac);
                            dy *= (float) (shaped / frac);
                        }
                        if (name.equals("LStick")) { lStickX = dx; lStickY = dy; }
                        else { rStickX = dx; rStickY = dy; }
                    }
                }
                pushInput();
                invalidate();
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP
                    || act == MotionEvent.ACTION_CANCEL) {
                // 3-finger tap: all three down together, released
                // quickly without dragging -> leave gameplay to home.
                // Holding 3 controls to play does not exit.
                if (threeTapCandidate && act == MotionEvent.ACTION_UP
                        && System.currentTimeMillis() - threeTapStartMs <= 550
                        && threeTapMaxMove <= dp(28)) {
                    threeTapCandidate = false;
                    pointerDownAt.clear(); pointerStart.clear();
                    pointerBtn.clear(); stickBase.clear(); pressed.clear();
                    lStickX = lStickY = rStickX = rStickY = 0;
                    lStickOverTarget = rStickOverTarget = 0;
                    haptic();
                    if (engine != null) engine.stop(false);
                    showScreen(0);
                    return true;
                }
                if (act == MotionEvent.ACTION_CANCEL) threeTapCandidate = false;
                pointerDownAt.remove(pid);
                pointerStart.remove(pid);
                String name = pointerBtn.remove(pid);
                stickBase.remove(pid);
                if (name != null) {
                    if (!pointerBtn.containsValue(name)) pressed.remove(name);
                    if (name.equals("LStick")) { lStickX = 0; lStickY = 0; lStickOverTarget = 0; }
                    if (name.equals("RStick")) { rStickX = 0; rStickY = 0; rStickOverTarget = 0; }
                    if (name.equals("PS") && act != MotionEvent.ACTION_CANCEL) {
                        pushInput();
                        if (engine != null) engine.stop(false);
                        showScreen(0);
                        return true;
                    }
                    if (name.equals("Mute")) {
                        boolean mic = !settings.mic();
                        settings.put("mic", mic);
                        showBanner("session", "Voice",
                                mic ? "Microphone on" : "Microphone muted");
                    }
                }
                invalidate();
            }
            return true;
        }

        /** QA hook: dispatch a real 3-pointer tap through
         *  gameplayTouch (adb input cannot do multitouch). */
        void synthesizeThreeFingerTap() {
            if (screen != 3) return;
            long t0 = SystemClock.uptimeMillis();
            float[][] pts = {{getWidth() * 0.38f, getHeight() * 0.42f},
                    {getWidth() * 0.50f, getHeight() * 0.38f},
                    {getWidth() * 0.62f, getHeight() * 0.42f}};
            for (int n = 1; n <= 3; n++) {
                MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[n];
                MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[n];
                for (int i = 0; i < n; i++) {
                    pp[i] = new MotionEvent.PointerProperties();
                    pp[i].id = i; pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                    pc[i] = new MotionEvent.PointerCoords();
                    pc[i].x = pts[i][0]; pc[i].y = pts[i][1];
                    pc[i].pressure = 1; pc[i].size = 1;
                }
                int action = n == 1 ? MotionEvent.ACTION_DOWN
                        : MotionEvent.ACTION_POINTER_DOWN
                                | ((n - 1) << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
                MotionEvent ev = MotionEvent.obtain(t0, t0 + n * 40, action,
                        n, pp, pc, 0, 0, 1, 1, 0, 0, 0, 0);
                dispatchTouchEvent(ev); ev.recycle();
            }
            for (int n = 3; n >= 1; n--) {
                MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[n];
                MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[n];
                for (int i = 0; i < n; i++) {
                    pp[i] = new MotionEvent.PointerProperties();
                    pp[i].id = i; pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                    pc[i] = new MotionEvent.PointerCoords();
                    pc[i].x = pts[i][0]; pc[i].y = pts[i][1];
                    pc[i].pressure = 1; pc[i].size = 1;
                }
                int action = n == 1 ? MotionEvent.ACTION_UP
                        : MotionEvent.ACTION_POINTER_UP
                                | ((n - 1) << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
                MotionEvent ev = MotionEvent.obtain(t0, t0 + 160 + (3 - n) * 40,
                        action, n, pp, pc, 0, 0, 1, 1, 0, 0, 0, 0);
                dispatchTouchEvent(ev); ev.recycle();
            }
        }

        void onAction(String a) {
            haptic();
            if (a.equals("floating:back")) {
                if (screen == 4) { settingsCategory = 2; showScreen(2); }
                else showSettingsCategory(-1);
            } else if (a.startsWith("settings-cat:")) {
                showSettingsCategory(Integer.parseInt(a.substring(13)));
            } else if (a.equals("host-settings")) {
                settingsCategory = 4;
                showTabScreen(2);
            } else if (a.startsWith("tab:")) {
                int dest = Integer.parseInt(a.substring(4));
                if (dest == 2 && screen == 2 && settingsCategory >= 0) {
                    showSettingsCategory(-1);
                    return;
                }
                // showScreen resets incoming scroll; outgoing scroll
                // is captured inside showTabScreen for the transition.
                showTabScreen(dest);
            } else if (a.equals("host-check")) {
                checkHost();
            } else if (a.equals("host-start")) {
                startHosting();
            } else if (a.startsWith("host-perm:")) {
                settings.put("guest_permission", a.substring(10));
                invalidate();
            } else if (a.startsWith("host-stub:")) {
                hostingMessage = a.substring(10);
                showBanner("host", "Hosting", hostingMessage);
                invalidate();
            } else if (a.equals("play")) {
                playMyPs5();
            } else if (a.equals("edit-ip")) {
                editHostIp();
            } else if (a.equals("preview-controls")) {
                showScreen(3);
            } else if (a.equals("code")) {
                keypadOpen = true; invalidate();
            } else if (a.startsWith("key:")) {
                String k = a.substring(4);
                String code = settings.joinCode();
                if (k.equals("done")) keypadOpen = false;
                else if (k.equals("⌫")) {
                    if (!code.isEmpty()) settings.put("join_code", code.substring(0, code.length() - 1));
                } else if (code.length() < 8) {
                    settings.put("join_code", code + k);
                    if (code.length() == 7) keypadOpen = false;
                }
                invalidate();
            } else if (a.equals("perm:control")) {
                settings.put("join_control", true); invalidate();
            } else if (a.equals("perm:view")) {
                settings.put("join_control", false); invalidate();
            } else if (a.equals("join-send")) {
                sendJoinRequest();
            } else if (a.equals("join-cancel")) {
                joinConnecting = false;
                joinMessage = "Request cancelled.";
                invalidate();
            } else if (a.startsWith("toggle:")) {
                String key = a.substring(7);
                settings.put(key, !settings.bool(key, toggleDefault(key)));
                invalidate();
            } else if (a.startsWith("cycle:")) {
                cycleSetting(a.substring(6));
                invalidate();
            } else if (a.startsWith("theme-set:")) {
                settings.put("theme", a.substring(10));
                invalidate();
            } else if (a.equals("open-editor")) {
                showScreen(6);
            } else if (a.equals("open-remap")) {
                showScreen(4);
            } else if (a.startsWith("remap:")) {
                String button = a.substring(6);
                settings.put("remap_" + button, next(REMAP_TARGETS, settings.remap(button)));
                invalidate();
            } else if (a.equals("remap-reset")) {
                for (String b : REMAP_BUTTONS) settings.put("remap_" + b, b);
                invalidate();
            } else if (a.equals("best-defaults")) {
                settings.applyBestDefaults();
                showBanner("session", "Settings", "Best defaults applied");
                invalidate();
            } else if (a.equals("reset-defaults")) {
                settings.resetDefaults();
                showBanner("session", "Settings", "Settings reset to defaults");
                invalidate();
            }
        }

        boolean toggleDefault(String key) {
            switch (key) {
                case "framegen": case "macros": case "turbo": case "auto_bitrate":
                case "stats_overlay": case "recording":
                    return false;
                default:
                    return true;
            }
        }

        void cycleSetting(String key) {
            switch (key) {
                case "resolution":
                    settings.put(key, next(new String[]{"720p", "1080p", "1440p"}, settings.resolution())); break;
                case "codec":
                    settings.put(key, next(new String[]{"HEVC", "H.264"}, settings.codec())); break;
                case "fps":
                    settings.put(key, settings.fps() == 60 ? 30 : 60); break;
                case "input_rate": {
                    int[] opts = {60, 120, 240};
                    int cur = settings.inputRateHz(), nxt = opts[0];
                    for (int i = 0; i < opts.length; i++)
                        if (opts[i] == cur) nxt = opts[(i + 1) % opts.length];
                    settings.put(key, nxt); break;
                }
                case "upscale_mode":
                    settings.put(key, next(new String[]{"FSR", "Off"}, settings.upscaleMode())); break;
                case "display_fit":
                    settings.put(key, next(new String[]{"Fit", "Fill", "Stretch"}, settings.displayFit())); break;
                case "congestion":
                    settings.put(key, next(new String[]{"Delay-based", "Loss-based", "Off"}, settings.congestion())); break;
                case "frame_pacing":
                    settings.put(key, next(new String[]{"Lowest latency", "Smooth"}, settings.framePacing())); break;
                case "layout":
                    settings.put(key, next(new String[]{"DualSense", "Compact", "Mirrored"}, settings.layout())); break;
                case "stick_curve":
                    settings.put(key, next(new String[]{"Linear", "Smooth", "Fast"}, settings.stickCurve())); break;
                case "gyro_mode":
                    settings.put(key, next(new String[]{"Off", "ADS hold", "Always"}, settings.gyroMode())); break;
                case "voice_join":
                    settings.put(key, next(new String[]{"Muted", "Open mic"}, settings.voiceJoin())); break;
                case "guest_permission":
                    settings.put(key, next(new String[]{"Watch", "Control"}, settings.guestPermission())); break;
                case "code_expiry":
                    settings.put(key, next(new String[]{"5 min", "10 min", "30 min", "1 hour"}, settings.codeExpiry())); break;
                case "turn_timer":
                    settings.put(key, next(new String[]{"Off", "5 min", "10 min", "15 min"}, settings.turnTimer())); break;
                case "clip_ring":
                    settings.put(key, next(new String[]{"Off", "15 s", "30 s", "60 s"}, settings.clipRing())); break;
                case "idle_kick":
                    settings.put(key, next(new String[]{"Off", "5 min", "10 min", "30 min"}, settings.idleKick())); break;
                case "theme":
                    settings.put(key, next(THEME_NAMES, settings.theme())); break;
                case "button_style":
                    settings.put(key, next(BUTTON_STYLES, settings.buttonStyle())); break;
            }
        }

        String next(String[] opts, String cur) {
            for (int i = 0; i < opts.length; i++)
                if (opts[i].equals(cur)) return opts[(i + 1) % opts.length];
            return opts[0];
        }
    }
}
