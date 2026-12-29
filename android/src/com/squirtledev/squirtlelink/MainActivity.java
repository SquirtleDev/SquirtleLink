package com.squirtledev.squirtlelink;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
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
    Bitmap psLogo;

    // Screen state
    int screen = 0;                 // 0 Connect, 1 Join, 2 Settings, 3 Gameplay
    String hostStatus = "Not checked yet";
    int hostState = 0;              // 0 idle, 1 searching, 2 found, 3 not found
    Streaming.HostInfo foundHost;
    boolean joinConnecting = false;
    String joinMessage = null;
    boolean keypadOpen = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new Settings(this);
        try (InputStream in = getAssets().open("ps-logo.png")) {
            psLogo = BitmapFactory.decodeStream(in);
        } catch (Exception ignored) { }
        view = new LinkView(this);
        setContentView(view);
        if (getIntent() != null && getIntent().hasExtra("screen")) {
            showScreen(getIntent().getIntExtra("screen", 0));
        }
    }

    void showScreen(int s) {
        screen = s;
        keypadOpen = false;
        if (s == 3) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        view.invalidate();
    }

    void haptic() {
        if (settings.haptics())
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    void playMyPs5() {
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
                // TODO: Moonlight core pairing/session start goes here.
                // Until it lands we say so — never fake-connect.
                Toast.makeText(this,
                        "Host found. Stream core not integrated yet (v1.0.0 scaffold).",
                        Toast.LENGTH_LONG).show();
            } else {
                foundHost = null;
                hostState = 3;
                hostStatus = "No host found at " + settings.hostIp()
                        + " — is ProsperoSunshine running?";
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
                    + "integrated in v1.0.0 yet — code and permission are saved.";
            view.invalidate();
        }, 3500);
    }

    // ================= View =================
    class LinkView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Object[]> hits = new ArrayList<>(); // {RectF, action}
        float u;                 // dp unit = width/390 portrait
        float scrollY = 0, downY = 0, downScroll = 0;
        boolean draggingSlider = false;
        String sliderKey = null;
        float sliderMin, sliderMax;
        RectF sliderRect;
        // gameplay touch state
        final Set<String> pressed = new HashSet<>();
        final Map<Integer, String> pointerBtn = new HashMap<>();
        float lStickX = 0, lStickY = 0, rStickX = 0, rStickY = 0;
        final Map<Integer, float[]> stickBase = new HashMap<>();

        LinkView(Context c) { super(c); setBackgroundColor(BG); }

        float dp(float v) { return v * u; }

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
            u = (screen == 3 ? getHeight() : getWidth()) / 390f;
            hits.clear();
            c.drawColor(BG);
            if (screen == 3) { drawGameplay(c); return; }
            drawHeader(c);
            c.save();
            c.clipRect(0, dp(64), getWidth(), getHeight() - dp(keypadOpen ? 300 : 78));
            c.translate(0, -scrollY);
            float endY = screen == 0 ? drawConnect(c)
                    : screen == 1 ? drawJoin(c) : drawSettings(c);
            c.restore();
            maxScroll = Math.max(0, endY - (getHeight() - dp(64) - dp(78)));
            if (keypadOpen) drawKeypad(c); else drawTabBar(c);
        }
        float maxScroll = 0;

        void drawHeader(Canvas c) {
            float x = dp(22);
            if (psLogo != null) {
                float h = dp(30), w = h * psLogo.getWidth() / psLogo.getHeight();
                c.drawBitmap(psLogo, null, new RectF(x, dp(18), x + w, dp(18) + h), p);
                x += w + dp(12);
            }
            text(c, "Squirtle Link", x, dp(34), 19, WHITE, true, Paint.Align.LEFT);
            text(c, "Jailbreak streaming", x, dp(52), 12.5f, SUB, false, Paint.Align.LEFT);
            // gear
            float gx = getWidth() - dp(40), gy = dp(34);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(WHITE);
            c.drawCircle(gx, gy, dp(7), p);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                c.drawLine(gx + (float) Math.cos(a) * dp(9), gy + (float) Math.sin(a) * dp(9),
                        gx + (float) Math.cos(a) * dp(12), gy + (float) Math.sin(a) * dp(12), p);
            }
            hit(new RectF(gx - dp(24), gy - dp(24), gx + dp(24), gy + dp(24)), "tab:2");
        }

        void titleBlock(Canvas c, String title, String sub) {
            lightText(c, title, dp(22), dp(122), 40, WHITE);
            text(c, sub, dp(22), dp(148), 15, SUB, false, Paint.Align.LEFT);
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
                    new int[]{0xFF0B2A4A, 0xFF0E4D5C, 0xFF123B2E}, null, Shader.TileMode.CLAMP));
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
                p.setAlpha(46);
                c.drawBitmap(psLogo, null, new RectF(x + w - lw2 - dp(18), y + dp(14),
                        x + w - dp(18), y + dp(14) + lh), p);
                p.setAlpha(255);
            }
            // status overlay bar
            rrect(c, new RectF(x, y + dp(92), x + w, y + dp(156)), 0, 0xB3000000);
            c.restore();
            int dot = hostState == 2 ? GREEN : hostState == 1 ? 0xFFFFC24B
                    : hostState == 3 ? 0xFFFF5A5A : SUB;
            p.setStyle(Paint.Style.FILL); p.setColor(dot);
            c.drawCircle(x + dp(20), y + dp(112), dp(4.5f), p);
            text(c, hostState == 2 ? "PS5 READY" : hostState == 1 ? "SEARCHING"
                    : hostState == 3 ? "NOT FOUND" : "PS5 HOST",
                    x + dp(32), y + dp(117), 11.5f, WHITE, true, Paint.Align.LEFT);
            text(c, "Living Room PS5", x + dp(18), y + dp(141), 21, WHITE, true, Paint.Align.LEFT);
            text(c, settings.hostIp(), x + w - dp(18), y + dp(141), 13, 0xFFD6DCE4,
                    false, Paint.Align.RIGHT);
            hit(new RectF(x + w - dp(130), y + dp(92), x + w, y + dp(156)), "edit-ip");
            y += dp(156 + 14);
            // Play pill
            RectF play = new RectF(x + dp(14), y, x + w - dp(14), y + dp(54));
            rrect(c, play, 27, WHITE);
            text(c, hostState == 1 ? "Searching…" : "Play My PS5",
                    play.centerX(), play.centerY() + dp(6), 17, BLACK, true, Paint.Align.CENTER);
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
                rrect(c, ch, 16, CARD);
                text(c, chips[i][0], ch.left + dp(14), y + dp(26), 16, WHITE, true, Paint.Align.LEFT);
                text(c, chips[i][1], ch.left + dp(14), y + dp(45), 12.5f, SUB, false, Paint.Align.LEFT);
            }
            y += dp(56 + 14);
            // Join card
            RectF join = new RectF(x, y, x + w, y + dp(76));
            rrect(c, join, 20, CARD);
            drawMagnifier(c, x + dp(34), y + dp(38), WHITE);
            text(c, "Join a Stream", x + dp(64), y + dp(35), 18, WHITE, true, Paint.Align.LEFT);
            text(c, "Enter a host code", x + dp(64), y + dp(57), 13.5f, SUB, false, Paint.Align.LEFT);
            chevron(c, x + w - dp(26), y + dp(38));
            hit(join, "tab:1");
            y += dp(76 + 14);
            // Hosting card
            RectF host = new RectF(x, y, x + w, y + dp(104));
            rrect(c, host, 20, CARD);
            drawGamepad(c, x + dp(34), y + dp(34), WHITE);
            text(c, "Hosting on PS5", x + dp(64), y + dp(40), 18, WHITE, true, Paint.Align.LEFT);
            text(c, "Start hosting from the console", x + dp(64), y + dp(62), 13.5f, SUB,
                    false, Paint.Align.LEFT);
            RectF pill = new RectF(x + dp(64), y + dp(72), x + dp(150), y + dp(96));
            rrect(c, pill, 12, 0xFF14351F);
            text(c, "On console", pill.centerX(), pill.centerY() + dp(4.5f), 12.5f,
                    GREEN, true, Paint.Align.CENTER);
            y += dp(104 + 14);
            // Honest status / preview controls
            if (hostStatus != null) {
                text(c, hostStatus, x + dp(4), y + dp(14), 13,
                        hostState == 3 ? 0xFFFF8A8A : SUB, false, Paint.Align.LEFT);
                y += dp(26);
            }
            RectF prev = new RectF(x, y, x + w, y + dp(52));
            rrect(c, prev, 26, CARD2);
            text(c, "Preview touch controls", prev.centerX(), prev.centerY() + dp(5.5f),
                    15.5f, WHITE, true, Paint.Align.CENTER);
            hit(prev, "preview-controls");
            return y + dp(52 + 24);
        }

        void drawMagnifier(Canvas c, float cx, float cy, int color) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.4f)); p.setColor(color);
            c.drawCircle(cx - dp(3), cy - dp(3), dp(8), p);
            c.drawLine(cx + dp(3), cy + dp(3), cx + dp(11), cy + dp(11), p);
        }
        void drawGamepad(Canvas c, float cx, float cy, int color) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.2f)); p.setColor(color);
            Path gp = new Path();
            gp.moveTo(cx - dp(13), cy + dp(8));
            gp.cubicTo(cx - dp(16), cy - dp(6), cx - dp(10), cy - dp(11), cx - dp(4), cy - dp(8));
            gp.lineTo(cx + dp(4), cy - dp(8));
            gp.cubicTo(cx + dp(10), cy - dp(11), cx + dp(16), cy - dp(6), cx + dp(13), cy + dp(8));
            gp.cubicTo(cx + dp(11), cy + dp(13), cx + dp(6), cy + dp(11), cx + dp(4), cy + dp(7));
            gp.lineTo(cx - dp(4), cy + dp(7));
            gp.cubicTo(cx - dp(6), cy + dp(11), cx - dp(11), cy + dp(13), cx - dp(13), cy + dp(8));
            gp.close();
            c.drawPath(gp, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx - dp(6), cy - dp(1), dp(1.8f), p);
            c.drawCircle(cx + dp(6), cy - dp(1), dp(1.8f), p);
        }
        void chevron(Canvas c, float cx, float cy) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.2f)); p.setColor(SUB);
            Path ch = new Path();
            ch.moveTo(cx - dp(4), cy - dp(7)); ch.lineTo(cx + dp(4), cy);
            ch.lineTo(cx - dp(4), cy + dp(7));
            c.drawPath(ch, p);
        }

        // ---------- Join ----------
        float drawJoin(Canvas c) {
            titleBlock(c, "Join a Stream", "Ask the host for their 8-digit code.");
            float x = dp(22), w = getWidth() - dp(44), y = dp(172);
            String code = settings.joinCode();
            float bw = (w - dp(7 * 8)) / 8f;
            for (int i = 0; i < 8; i++) {
                RectF b = new RectF(x + i * (bw + dp(8)), y, x + i * (bw + dp(8)) + bw, y + dp(58));
                rrect(c, b, 13, CARD2);
                if (i == code.length() && keypadOpen) {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f)); p.setColor(BLUE);
                    c.drawRoundRect(b, dp(13), dp(13), p);
                }
                if (i < code.length())
                    text(c, String.valueOf(code.charAt(i)), b.centerX(), b.centerY() + dp(8),
                            24, WHITE, true, Paint.Align.CENTER);
            }
            hit(new RectF(x, y, x + w, y + dp(58)), "code");
            y += dp(58 + 12);
            text(c, "Host code", x, y + dp(12), 13, SUB, false, Paint.Align.LEFT);
            text(c, code.length() + " of 8", x + w, y + dp(12), 13, SUB, false, Paint.Align.RIGHT);
            y += dp(36);
            // Request card
            RectF card = new RectF(x, y, x + w, y + dp(196));
            rrect(c, card, 22, CARD);
            if (joinConnecting) {
                float cx = x + dp(46), cy = y + dp(52);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(4)); p.setColor(BLUE);
                float sweep = (System.currentTimeMillis() % 900) / 900f * 360f;
                c.drawArc(new RectF(cx - dp(20), cy - dp(20), cx + dp(20), cy + dp(20)),
                        sweep, 270, false, p);
                postInvalidateDelayed(50);
                text(c, "Request sent", x + dp(86), y + dp(46), 19, WHITE, true, Paint.Align.LEFT);
                text(c, "Waiting for the host to approve", x + dp(86), y + dp(70), 14, SUB,
                        false, Paint.Align.LEFT);
                text(c, "on their PS5.", x + dp(86), y + dp(90), 14, SUB, false, Paint.Align.LEFT);
            } else {
                text(c, "Ready to request", x + dp(24), y + dp(46), 19, WHITE, true, Paint.Align.LEFT);
                text(c, "The host approves on their PS5.", x + dp(24), y + dp(70), 14, SUB,
                        false, Paint.Align.LEFT);
                text(c, "You join directly — no phone middleman.", x + dp(24), y + dp(90), 14, SUB,
                        false, Paint.Align.LEFT);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(LINE);
            c.drawRect(x + dp(24), y + dp(108), x + w - dp(24), y + dp(109), p);
            text(c, "Requested permission", x + dp(24), y + dp(134), 13.5f, SUB, false, Paint.Align.LEFT);
            boolean control = settings.joinControl();
            RectF cBtn = new RectF(x + dp(24), y + dp(146), x + dp(168), y + dp(146 + 40));
            RectF vBtn = new RectF(x + dp(182), y + dp(146), x + w - dp(24), y + dp(146 + 40));
            rrect(c, control ? cBtn : vBtn, 20, WHITE);
            text(c, "Control", cBtn.centerX(), cBtn.centerY() + dp(5.5f), 15.5f,
                    control ? BLACK : SUB, true, Paint.Align.CENTER);
            text(c, "View only", vBtn.centerX(), vBtn.centerY() + dp(5.5f), 15.5f,
                    control ? SUB : BLACK, true, Paint.Align.CENTER);
            hit(cBtn, "perm:control"); hit(vBtn, "perm:view");
            y += dp(196 + 14);
            // Voice card
            RectF voice = new RectF(x, y, x + w, y + dp(76));
            rrect(c, voice, 20, CARD);
            text(c, "Voice chat", x + dp(64), y + dp(35), 17, WHITE, true, Paint.Align.LEFT);
            text(c, "Talk with the host", x + dp(64), y + dp(57), 13.5f, SUB, false, Paint.Align.LEFT);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2.2f)); p.setColor(WHITE);
            c.drawArc(new RectF(x + dp(22), y + dp(22), x + dp(48), y + dp(52)), 180, 180, false, p);
            rrect(c, new RectF(x + dp(20), y + dp(36), x + dp(27), y + dp(50)), 3, WHITE);
            rrect(c, new RectF(x + dp(43), y + dp(36), x + dp(50), y + dp(50)), 3, WHITE);
            drawToggle(c, x + w - dp(76), y + dp(22), settings.voiceChat());
            hit(new RectF(x + w - dp(90), y, x + w, y + dp(76)), "toggle:voice_chat");
            y += dp(76 + 16);
            if (joinMessage != null) {
                drawWrapped(c, joinMessage, x + dp(4), y + dp(14), w - dp(8), 13.5f, 0xFFFFB3B3);
                y += dp(52);
            }
            RectF main = new RectF(x, y, x + w, y + dp(54));
            if (joinConnecting) {
                rrect(c, main, 27, CARD2);
                text(c, "Cancel request", main.centerX(), main.centerY() + dp(6), 16, WHITE,
                        true, Paint.Align.CENTER);
                hit(main, "join-cancel");
            } else {
                rrect(c, main, 27, WHITE);
                text(c, "Send request", main.centerX(), main.centerY() + dp(6), 16, BLACK,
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
            rrect(c, t, 16, on ? GREEN : 0xFF3A424D);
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
        float drawSettings(Canvas c) {
            titleBlock(c, "Settings", "Stream quality and controls.");
            float x = dp(22), w = getWidth() - dp(44), y = dp(172);
            y = section(c, x, w, y, "VIDEO", new Object[][]{
                    {"value", "Resolution", settings.resolution(), "cycle:resolution"},
                    {"value", "Frame rate", settings.fps() + " fps", "cycle:fps"},
                    {"value", "Codec", settings.codec(), "cycle:codec"},
                    {"slider", "Bitrate", settings.bitrateMbps() + " Mbps", "bitrate", 5, 100, settings.bitrateMbps()},
                    {"toggle", "HDR", null, "hdr", settings.hdr()},
                    {"toggle", "Upscale (FSR)", null, "upscale", settings.upscale()},
                    {"slider", "Sharpen (RCAS)", settings.sharpenPct() + "%", "sharpen", 0, 100, settings.sharpenPct()},
                    {"toggle", "Frame generation", null, "framegen", settings.frameGen()},
            });
            y = section(c, x, w, y, "CONTROLS", new Object[][]{
                    {"info", "Touch layout", "DualSense", null},
                    {"slider", "Button opacity", settings.opacityPct() + "%", "opacity", 20, 100, settings.opacityPct()},
                    {"toggle", "Haptics", null, "haptics", settings.haptics()},
            });
            y = section(c, x, w, y, "AUDIO & NETWORK", new Object[][]{
                    {"toggle", "Game audio", settings.gameAudio() ? "Stereo" : null, "game_audio", settings.gameAudio()},
                    {"toggle", "Microphone", null, "mic", settings.mic()},
                    {"info", "Network", "— · — loss", null},
            });
            text(c, "Squirtle Link v1.0.0 (1) · settings apply to the next stream",
                    x + dp(4), y + dp(8), 12, SUB, false, Paint.Align.LEFT);
            return y + dp(36);
        }

        float section(Canvas c, float x, float w, float y, String name, Object[][] rows) {
            text(c, name, x + dp(4), y + dp(14), 12, SUB, true, Paint.Align.LEFT);
            y += dp(24);
            float rowH = dp(54);
            float total = 0;
            for (Object[] r : rows) total += r[0].equals("slider") ? dp(74) : rowH;
            rrect(c, new RectF(x, y, x + w, y + total), 20, CARD);
            float ry = y;
            for (int i = 0; i < rows.length; i++) {
                Object[] r = rows[i];
                String type = (String) r[0], label = (String) r[1];
                float h = type.equals("slider") ? dp(74) : rowH;
                text(c, label, x + dp(20), ry + dp(34), 16.5f, WHITE, false, Paint.Align.LEFT);
                if (type.equals("value") || type.equals("info")) {
                    text(c, (String) r[2], x + w - dp(type.equals("value") ? 42 : 20),
                            ry + dp(34), 15, SUB, false, Paint.Align.RIGHT);
                    if (type.equals("value")) {
                        chevron(c, x + w - dp(24), ry + dp(28));
                        hit(new RectF(x, ry, x + w, ry + h), (String) r[3]);
                    }
                } else if (type.equals("toggle")) {
                    if (r[2] != null)
                        text(c, (String) r[2], x + w - dp(88), ry + dp(34), 15, SUB,
                                false, Paint.Align.RIGHT);
                    drawToggle(c, x + w - dp(74), ry + dp(11), (Boolean) r[4]);
                    hit(new RectF(x + w - dp(96), ry, x + w, ry + h), "toggle:" + r[3]);
                } else if (type.equals("slider")) {
                    text(c, (String) r[2], x + w - dp(20), ry + dp(34), 15, SUB,
                            false, Paint.Align.RIGHT);
                    float min = (Integer) r[4], max = (Integer) r[5], val = (Integer) r[6];
                    RectF track = new RectF(x + dp(20), ry + dp(52), x + w - dp(20), ry + dp(57));
                    rrect(c, track, 2.5f, 0xFF333B46);
                    float frac = (val - min) / (max - min);
                    rrect(c, new RectF(track.left, track.top,
                            track.left + track.width() * frac, track.bottom), 2.5f, BLUE);
                    p.setStyle(Paint.Style.FILL); p.setColor(WHITE);
                    c.drawCircle(track.left + track.width() * frac, track.centerY(), dp(11), p);
                    hits.add(new Object[]{new RectF(x, ry + dp(38), x + w, ry + h),
                            "slider:" + r[3] + ":" + (int) min + ":" + (int) max});
                }
                ry += h;
                if (i < rows.length - 1) {
                    p.setStyle(Paint.Style.FILL); p.setColor(LINE);
                    c.drawRect(x + dp(20), ry, x + w - dp(20), ry + dp(1), p);
                }
            }
            return y + total + dp(22);
        }

        // ---------- Tab bar / keypad ----------
        void drawTabBar(Canvas c) {
            float h = dp(78), y = getHeight() - h;
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF0A0D11);
            c.drawRect(0, y, getWidth(), getHeight(), p);
            p.setColor(LINE); c.drawRect(0, y, getWidth(), y + dp(1), p);
            String[] labels = {"Connect", "Join", "Settings"};
            float tw = getWidth() / 3f;
            for (int i = 0; i < 3; i++) {
                float cx = tw * i + tw / 2;
                if (screen == i)
                    rrect(c, new RectF(cx - dp(52), y + dp(8), cx + dp(52), y + dp(62)), 18, CARD2);
                int col = screen == i ? WHITE : SUB;
                if (i == 0) drawGamepad(c, cx, y + dp(28), col);
                else if (i == 1) drawMagnifier(c, cx, y + dp(28), col);
                else {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(col);
                    c.drawCircle(cx, y + dp(28), dp(6), p);
                    for (int k = 0; k < 8; k++) {
                        double a = k * Math.PI / 4;
                        c.drawLine(cx + (float) Math.cos(a) * dp(8), y + dp(28) + (float) Math.sin(a) * dp(8),
                                cx + (float) Math.cos(a) * dp(11), y + dp(28) + (float) Math.sin(a) * dp(11), p);
                    }
                }
                text(c, labels[i], cx, y + dp(56), 12, col, screen == i, Paint.Align.CENTER);
                hit(new RectF(tw * i, y, tw * (i + 1), getHeight()), "tab:" + i);
            }
        }

        void drawKeypad(Canvas c) {
            float h = dp(300), y = getHeight() - h;
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF0D1015);
            c.drawRect(0, y, getWidth(), getHeight(), p);
            String[][] keys = {{"1","2","3"},{"4","5","6"},{"7","8","9"},{"","0","⌫"}};
            float kw = getWidth() / 3f, kh = dp(62);
            for (int r = 0; r < 4; r++)
                for (int col = 0; col < 3; col++) {
                    String k = keys[r][col];
                    if (k.isEmpty()) continue;
                    RectF b = new RectF(kw * col + dp(10), y + dp(12) + r * kh,
                            kw * (col + 1) - dp(10), y + dp(12) + r * kh + kh - dp(10));
                    rrect(c, b, 14, CARD2);
                    text(c, k, b.centerX(), b.centerY() + dp(9), 26, WHITE, false, Paint.Align.CENTER);
                    hit(b, "key:" + k);
                }
            RectF done = new RectF(dp(22), y + dp(12) + 4 * kh, getWidth() - dp(22),
                    y + dp(12) + 4 * kh + dp(40));
            rrect(c, done, 20, WHITE);
            text(c, "Done", done.centerX(), done.centerY() + dp(6), 16, BLACK, true, Paint.Align.CENTER);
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

        List<Ctrl> controls() {
            float w = getWidth(), h = getHeight();
            List<Ctrl> l = new ArrayList<>();
            float trigW = w * 0.056f, trigH = h * 0.052f, trigY = h * 0.095f;
            l.add(new Ctrl("L2", w * 0.078f, trigY, trigW, trigH));
            l.add(new Ctrl("L1", w * 0.201f, trigY, trigW, trigH));
            l.add(new Ctrl("R1", w * 0.799f, trigY, trigW, trigH));
            l.add(new Ctrl("R2", w * 0.922f, trigY, trigW, trigH));
            l.add(new Ctrl("Share", w * 0.365f, h * 0.105f, dp(15), dp(24)));
            l.add(new Ctrl("Options", w * 0.635f, h * 0.105f, dp(15), dp(24)));
            l.add(new Ctrl("Touchpad", w * 0.5f, h * 0.105f, w * 0.087f, h * 0.062f));
            float dCx = w * 0.105f, dCy = h * 0.66f, dOff = dp(50);
            l.add(new Ctrl("DUp", dCx, dCy - dOff, dp(27), dp(32)));
            l.add(new Ctrl("DDown", dCx, dCy + dOff, dp(27), dp(32)));
            l.add(new Ctrl("DLeft", dCx - dOff, dCy, dp(32), dp(27)));
            l.add(new Ctrl("DRight", dCx + dOff, dCy, dp(32), dp(27)));
            l.add(new Ctrl("LStick", w * 0.238f, h * 0.76f, dp(54), dp(54)));
            l.add(new Ctrl("RStick", w * 0.688f, h * 0.76f, dp(54), dp(54)));
            float fCx = w * 0.888f, fCy = h * 0.60f, fOff = dp(54);
            l.add(new Ctrl("Triangle", fCx, fCy - fOff, dp(39), dp(39)));
            l.add(new Ctrl("Square", fCx - fOff, fCy, dp(39), dp(39)));
            l.add(new Ctrl("Circle", fCx + fOff, fCy, dp(39), dp(39)));
            l.add(new Ctrl("Cross", fCx, fCy + fOff, dp(39), dp(39)));
            l.add(new Ctrl("PS", w * 0.5f, h * 0.865f, dp(26), dp(22)));
            l.add(new Ctrl("Mute", w * 0.5f, h * 0.945f, dp(34), dp(14)));
            return l;
        }

        int ctrlFill(boolean isPressed) {
            int a = Math.round(255 * settings.opacityPct() / 100f);
            return isPressed ? Color.argb(Math.min(255, a + 90), 46, 140, 255)
                             : Color.argb(a, 8, 10, 14);
        }
        int ctrlStroke() {
            int a = Math.round(255 * Math.min(1f, settings.opacityPct() / 100f + 0.38f));
            return Color.argb(a, 255, 255, 255);
        }

        void drawGameplay(Canvas c) {
            float w = getWidth(), h = getHeight();
            // Placeholder backdrop: dark gradient art, NOT a live stream.
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{0xFF0A1E33, 0xFF0C3B3E, 0xFF0A2E22}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            for (int i = 0; i < 3; i++) {
                Path rp = new Path();
                float base = h * (0.45f + i * 0.18f);
                rp.moveTo(0, h);
                for (int s = 0; s <= 8; s++)
                    rp.lineTo(w * s / 8f, base + (float) Math.sin(s * 1.4 + i * 2.0) * dp(22));
                rp.lineTo(w, h); rp.close();
                p.setColor(new int[]{0x55000000, 0x77000000, 0x99000000}[i]);
                c.drawPath(rp, p);
            }
            // green status dot, top-left above L2
            p.setColor(GREEN);
            c.drawCircle(w * 0.018f, h * 0.032f, dp(4), p);
            // honest preview label, small, under touchpad
            String label = "Not connected — preview · tap PS to exit";
            p.setTextSize(dp(11));
            float lw = p.measureText(label) + dp(28);
            RectF lp = new RectF(w / 2 - lw / 2, h * 0.755f, w / 2 + lw / 2, h * 0.755f + dp(26));
            rrect(c, lp, 13, 0x99000000);
            text(c, label, w / 2, lp.centerY() + dp(4.5f), 11, WHITE, false, Paint.Align.CENTER);

            for (Ctrl ct : controls()) drawCtrl(c, ct);
        }

        void drawCtrl(Canvas c, Ctrl ct) {
            boolean pr = pressed.contains(ct.name);
            RectF r = new RectF(ct.cx - ct.hw, ct.cy - ct.hh, ct.cx + ct.hw, ct.cy + ct.hh);
            switch (ct.name) {
                case "L2": case "L1": case "R1": case "R2": {
                    rrect(c, r, ct.hh, ctrlFill(pr));
                    strokeRound(c, r, ct.hh);
                    text(c, ct.name, ct.cx, ct.cy + dp(7), 19, WHITE, true, Paint.Align.CENTER);
                    break;
                }
                case "Share": case "Options": {
                    rrect(c, r, ct.hw, ctrlFill(pr));
                    strokeRound(c, r, ct.hw);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(WHITE);
                    if (ct.name.equals("Share")) {
                        Path a = new Path();
                        a.moveTo(ct.cx, ct.cy - dp(11)); a.lineTo(ct.cx - dp(6), ct.cy - dp(4));
                        a.moveTo(ct.cx, ct.cy - dp(11)); a.lineTo(ct.cx + dp(6), ct.cy - dp(4));
                        a.moveTo(ct.cx, ct.cy - dp(11)); a.lineTo(ct.cx, ct.cy + dp(5));
                        a.moveTo(ct.cx - dp(8), ct.cy + dp(1)); a.lineTo(ct.cx - dp(8), ct.cy + dp(11));
                        a.lineTo(ct.cx + dp(8), ct.cy + dp(11)); a.lineTo(ct.cx + dp(8), ct.cy + dp(1));
                        c.drawPath(a, p);
                    } else {
                        for (int i = -1; i <= 1; i++)
                            c.drawLine(ct.cx - dp(7), ct.cy + i * dp(6),
                                    ct.cx + dp(7), ct.cy + i * dp(6), p);
                    }
                    text(c, ct.name, ct.cx, ct.cy + ct.hh + dp(17), 12.5f, WHITE, false,
                            Paint.Align.CENTER);
                    break;
                }
                case "Touchpad": {
                    Path tp = touchpadPath(ct);
                    p.setStyle(Paint.Style.FILL); p.setColor(ctrlFill(pr));
                    c.drawPath(tp, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f));
                    p.setColor(ctrlStroke());
                    c.drawPath(tp, p);
                    text(c, "TOUCH PAD", ct.cx, ct.cy + dp(5.5f), 15, WHITE, false,
                            Paint.Align.CENTER);
                    break;
                }
                case "DUp": case "DDown": case "DLeft": case "DRight": {
                    Path petal = petalPath(ct);
                    p.setStyle(Paint.Style.FILL); p.setColor(ctrlFill(pr));
                    c.drawPath(petal, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f));
                    p.setColor(ctrlStroke());
                    c.drawPath(petal, p);
                    // direction triangle glyph
                    float s = dp(9);
                    Path g = new Path();
                    if (ct.name.equals("DUp")) {
                        g.moveTo(ct.cx, ct.cy - s); g.lineTo(ct.cx - s, ct.cy + s * 0.7f);
                        g.lineTo(ct.cx + s, ct.cy + s * 0.7f);
                    } else if (ct.name.equals("DDown")) {
                        g.moveTo(ct.cx, ct.cy + s); g.lineTo(ct.cx - s, ct.cy - s * 0.7f);
                        g.lineTo(ct.cx + s, ct.cy - s * 0.7f);
                    } else if (ct.name.equals("DLeft")) {
                        g.moveTo(ct.cx - s, ct.cy); g.lineTo(ct.cx + s * 0.7f, ct.cy - s);
                        g.lineTo(ct.cx + s * 0.7f, ct.cy + s);
                    } else {
                        g.moveTo(ct.cx + s, ct.cy); g.lineTo(ct.cx - s * 0.7f, ct.cy - s);
                        g.lineTo(ct.cx - s * 0.7f, ct.cy + s);
                    }
                    g.close();
                    p.setStyle(Paint.Style.FILL); p.setColor(WHITE);
                    c.drawPath(g, p);
                    break;
                }
                case "LStick": case "RStick": {
                    boolean left = ct.name.equals("LStick");
                    float ox = left ? lStickX : rStickX, oy = left ? lStickY : rStickY;
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f));
                    p.setColor(ctrlStroke());
                    c.drawCircle(ct.cx, ct.cy, ct.hw, p);
                    p.setStyle(Paint.Style.FILL); p.setColor(ctrlFill(pr));
                    c.drawCircle(ct.cx + ox, ct.cy + oy, dp(35), p);
                    p.setStyle(Paint.Style.STROKE); p.setColor(ctrlStroke());
                    c.drawCircle(ct.cx + ox, ct.cy + oy, dp(35), p);
                    p.setStrokeWidth(dp(1.2f));
                    p.setColor(Color.argb(120, 255, 255, 255));
                    c.drawCircle(ct.cx + ox, ct.cy + oy, dp(29), p);
                    text(c, left ? "L3" : "R3", ct.cx, ct.cy + ct.hh + dp(18), 13, WHITE,
                            false, Paint.Align.CENTER);
                    break;
                }
                case "Triangle": case "Square": case "Circle": case "Cross": {
                    p.setStyle(Paint.Style.FILL); p.setColor(ctrlFill(pr));
                    c.drawCircle(ct.cx, ct.cy, ct.hw, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f));
                    p.setColor(ctrlStroke());
                    c.drawCircle(ct.cx, ct.cy, ct.hw, p);
                    p.setStrokeWidth(dp(3.2f)); p.setColor(WHITE);
                    float s = dp(15);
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
                        float hh = dp(38), ww = hh * psLogo.getWidth() / psLogo.getHeight();
                        p.setAlpha(pr ? 160 : 255);
                        c.drawBitmap(psLogo, null,
                                new RectF(ct.cx - ww / 2, ct.cy - hh / 2,
                                        ct.cx + ww / 2, ct.cy + hh / 2), p);
                        p.setAlpha(255);
                    }
                    break;
                }
                case "Mute": {
                    rrect(c, r, ct.hh, ctrlFill(pr));
                    strokeRound(c, r, ct.hh);
                    text(c, "Mute", ct.cx, ct.cy + dp(5), 13.5f, WHITE, false, Paint.Align.CENTER);
                    break;
                }
            }
        }

        void strokeRound(Canvas c, RectF r, float rad) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.8f)); p.setColor(ctrlStroke());
            c.drawRoundRect(r, rad, rad, p);
        }

        Path touchpadPath(Ctrl ct) {
            // DualSense pad: wide flat top, sides curve in, rounded bottom.
            Path tp = new Path();
            float l = ct.cx - ct.hw, r = ct.cx + ct.hw, t = ct.cy - ct.hh, b = ct.cy + ct.hh;
            tp.moveTo(l + dp(14), t);
            tp.lineTo(r - dp(14), t);
            tp.quadTo(r, t, r - dp(6), t + ct.hh * 0.9f);
            tp.quadTo(r - dp(12), b, ct.cx, b);
            tp.quadTo(l + dp(12), b, l + dp(6), t + ct.hh * 0.9f);
            tp.quadTo(l, t, l + dp(14), t);
            tp.close();
            return tp;
        }

        Path petalPath(Ctrl ct) {
            // D-pad petal only: angled outer face, tapers toward center. No hub.
            Path petal = new Path();
            float hw = ct.hw, hh = ct.hh;
            // built pointing up, rotated by direction
            float[][] pts = {{-0.62f, -1f}, {0.62f, -1f}, {1f, -0.35f},
                    {0.55f, 0.55f}, {0f, 1f}, {-0.55f, 0.55f}, {-1f, -0.35f}};
            for (int i = 0; i < pts.length; i++) {
                float px = pts[i][0], py = pts[i][1];
                float rx, ry;
                switch (ct.name) {
                    case "DDown": rx = -px; ry = -py; break;
                    case "DLeft": rx = py; ry = -px; break;
                    case "DRight": rx = -py; ry = px; break;
                    default: rx = px; ry = py;
                }
                float x = ct.cx + rx * hw, y = ct.cy + ry * hh;
                if (i == 0) petal.moveTo(x, y); else petal.lineTo(x, y);
            }
            petal.close();
            return petal;
        }

        // ---------- Touch ----------
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (screen == 3) return gameplayTouch(e);
            int act = e.getActionMasked();
            float x = e.getX(), y = e.getY();
            if (act == MotionEvent.ACTION_DOWN) {
                downY = y; downScroll = scrollY; draggingSlider = false;
                // slider grab (hits are in scrolled coords above tab bar)
                for (int i = hits.size() - 1; i >= 0; i--) {
                    RectF r = (RectF) hits.get(i)[0];
                    String a = (String) hits.get(i)[1];
                    float hy = y < getHeight() - dp(keypadOpen ? 300 : 78) ? y + scrollY : y;
                    if (a.startsWith("slider:") && r.contains(x, hy)) {
                        String[] parts = a.split(":");
                        sliderKey = parts[1];
                        sliderMin = Float.parseFloat(parts[2]);
                        sliderMax = Float.parseFloat(parts[3]);
                        sliderRect = new RectF(dp(42), r.top, getWidth() - dp(42), r.bottom);
                        draggingSlider = true;
                        applySlider(x);
                        return true;
                    }
                }
                return true;
            }
            if (act == MotionEvent.ACTION_MOVE) {
                if (draggingSlider) { applySlider(x); return true; }
                if (!keypadOpen) {
                    scrollY = clamp(downScroll - (y - downY), 0, maxScroll);
                    invalidate();
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP) {
                if (draggingSlider) { draggingSlider = false; return true; }
                if (Math.abs(y - downY) > dp(14) && !keypadOpen) return true; // was a scroll
                for (int i = hits.size() - 1; i >= 0; i--) {
                    RectF r = (RectF) hits.get(i)[0];
                    String a = (String) hits.get(i)[1];
                    boolean inScrollArea = y >= dp(64)
                            && y < getHeight() - dp(keypadOpen ? 300 : 78);
                    float hy = inScrollArea ? y + scrollY : y;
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

        boolean gameplayTouch(MotionEvent e) {
            int act = e.getActionMasked();
            int idx = e.getActionIndex();
            int pid = e.getPointerId(idx);
            List<Ctrl> ctrls = controls();
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
                float x = e.getX(idx), y = e.getY(idx);
                for (int i = ctrls.size() - 1; i >= 0; i--) {
                    Ctrl ct = ctrls.get(i);
                    if (ct.contains(x, y)) {
                        pointerBtn.put(pid, ct.name);
                        pressed.add(ct.name);
                        if (ct.name.endsWith("Stick"))
                            stickBase.put(pid, new float[]{ct.cx, ct.cy});
                        haptic();
                        invalidate();
                        break;
                    }
                }
            } else if (act == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    String name = pointerBtn.get(id);
                    if (name != null && name.endsWith("Stick")) {
                        float[] base = stickBase.get(id);
                        float dx = e.getX(i) - base[0], dy = e.getY(i) - base[1];
                        float max = dp(26);
                        float len = (float) Math.hypot(dx, dy);
                        if (len > max) { dx *= max / len; dy *= max / len; }
                        if (name.equals("LStick")) { lStickX = dx; lStickY = dy; }
                        else { rStickX = dx; rStickY = dy; }
                    }
                }
                invalidate();
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP
                    || act == MotionEvent.ACTION_CANCEL) {
                String name = pointerBtn.remove(pid);
                stickBase.remove(pid);
                if (name != null) {
                    if (!pointerBtn.containsValue(name)) pressed.remove(name);
                    if (name.equals("LStick")) { lStickX = 0; lStickY = 0; }
                    if (name.equals("RStick")) { rStickX = 0; rStickY = 0; }
                    if (name.equals("PS") && act != MotionEvent.ACTION_CANCEL) {
                        showScreen(0);
                        return true;
                    }
                    if (name.equals("Mute")) {
                        boolean mic = !settings.mic();
                        settings.put("mic", mic);
                        Toast.makeText(MainActivity.this,
                                mic ? "Microphone on" : "Microphone muted",
                                Toast.LENGTH_SHORT).show();
                    }
                }
                invalidate();
            }
            return true;
        }

        void onAction(String a) {
            haptic();
            if (a.startsWith("tab:")) {
                scrollY = 0;
                showScreen(Integer.parseInt(a.substring(4)));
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
                boolean cur;
                switch (key) {
                    case "hdr": cur = settings.hdr(); break;
                    case "upscale": cur = settings.upscale(); break;
                    case "framegen": cur = settings.frameGen(); break;
                    case "haptics": cur = settings.haptics(); break;
                    case "game_audio": cur = settings.gameAudio(); break;
                    case "mic": cur = settings.mic(); break;
                    case "voice_chat": cur = settings.voiceChat(); break;
                    default: cur = false;
                }
                settings.put(key, !cur);
                invalidate();
            } else if (a.startsWith("cycle:")) {
                String key = a.substring(6);
                switch (key) {
                    case "resolution": {
                        String[] opts = {"720p", "1080p", "1440p"};
                        settings.put(key, next(opts, settings.resolution()));
                        break;
                    }
                    case "codec": {
                        String[] opts = {"HEVC", "H.264"};
                        settings.put(key, next(opts, settings.codec()));
                        break;
                    }
                    case "fps":
                        settings.put(key, settings.fps() == 60 ? 30 : 60);
                        break;
                }
                invalidate();
            }
        }

        String next(String[] opts, String cur) {
            for (int i = 0; i < opts.length; i++)
                if (opts[i].equals(cur)) return opts[(i + 1) % opts.length];
            return opts[0];
        }
    }
}
