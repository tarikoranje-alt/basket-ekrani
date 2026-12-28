package io.github.tarik.basket;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Basket oyunu. Üstteki sekmeden bir uygulama seç, topu parmağınla geri çekip bırak;
 * top potaya girerse uygulama açılır.
 */
public class GameView extends View {

    public interface Host {
        void launchApp(AppEntry app);

        void openHomeSettings();

        void saveState(String selectedKey, int score, int shots);
    }

    // ---------- sabitler (dp cinsinden) ----------
    static final float BALL_R_DP = 20f;
    static final float GRAVITY_DP = 1500f;
    static final float POWER = 6.5f;          // çekme mesafesi -> hız
    static final float MAX_PULL_DP = 210f;
    static final float HINT_TIME = 0.30f;     // nişan noktaları kaç saniyelik yolu göstersin
    static final float JUMP_TIME = 0.55f;
    static final float CELEBRATE_TIME = 1.6f;
    // formadaki isim ve numara
    static final String PLAYER_NAME = "OYUNCU";
    static final String PLAYER_NUM = "7";

    static final int TEAM = 0xFFDB1F2B, TEAM_D = 0xFF850D17, TRIM = 0xFFFFCC38;
    static final int SKIN = 0xFFC2875C, SKIN_L = 0xFFE6AD80, SKIN_D = 0xFF8C5C3B;
    static final int HAIR = 0xFF170F0D, SLEEVE = 0xFF1A1A1F, WHITE = 0xFFF5F5FA;
    static final int PANEL = 0xE80A0A1A, GOLD = 0xFFFFD94D;
    static final int[] CONFETTI = {0xFFFF4D4D, 0xFFFFCC33, 0xFF4DCCFF, 0xFF66FF80, 0xFFFF80FF, 0xFFFFFFFF};

    static final class Ball {
        float x, y, vx, vy, angle;
        boolean flying, scored;
        int bounces;
        float time, minD = 1e9f;
        AppEntry app;
    }

    static final class Particle {
        float x, y, vx, vy, life, size;
        int color;
    }

    private final Host host;
    private final float d;     // dp -> px
    private final int slop;
    private final Random rnd = new Random();

    // uygulamalar
    private List<AppEntry> apps = new ArrayList<>();
    private boolean appsLoaded = false;
    private AppEntry selected;
    private String pendingKey;
    private CharSequence[] labels = new CharSequence[0];
    private int score, shots;

    // yerleşim
    private boolean laidOut;
    private int W, H, insetTop, insetBottom;
    private float top, bot, R, gravity, maxPull;
    private int cols;
    private float margin, cellW, cellH, iconPx, panelH, contentH, scroll, scrollMax, flingV;
    private float floorY, manH, manX, boardX, boardThick, rimY, rimBackX, rimW, rimFrontX;
    private float boardTop, boardBottom, homeX, homeY, tabW, tabH;
    private Bitmap bg;

    // oyun durumu
    private Ball ball = new Ball();
    private boolean dragging;
    private float dragSX, dragSY, pullX, pullY;
    private String msg = "";
    private float msgT;
    private int msgColor = Color.WHITE;
    private final ArrayList<Particle> particles = new ArrayList<>();
    private float swish, throwT, jumpT, celebrateT, crouch, clock, endTimer;
    private float throwDX = -0.7f, throwDY = -0.7f;
    private boolean drawerOpen;
    private float drawerAnim;

    // dokunma
    private static final int T_NONE = 0, T_TAB = 1, T_PANEL = 2, T_THROW = 3;
    private int touchMode = T_NONE;
    private float downX, downY, scroll0;
    private boolean moved, longFired;
    private VelocityTracker vt;
    private final Runnable longPressTab = new Runnable() {
        @Override
        public void run() {
            longFired = true;
            touchMode = T_NONE;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            host.openHomeSettings();
        }
    };

    // animasyon
    private boolean running;
    private long lastNs;

    // çizim araçları
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG); // simgeler hep tam opak
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private final Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);

    public GameView(Context ctx, Host host) {
        super(ctx);
        this.host = host;
        this.d = ctx.getResources().getDisplayMetrics().density;
        this.slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        setHapticFeedbackEnabled(true);
    }

    // ================= dışarıdan çağrılanlar =================

    void restore(String selectedKey, int score, int shots) {
        this.pendingKey = selectedKey;
        this.score = score;
        this.shots = shots;
    }

    void setInsets(int top, int bottom) {
        if (top != insetTop || bottom != insetBottom) {
            insetTop = top;
            insetBottom = bottom;
            laidOut = false;
            wake();
        }
    }

    void setApps(List<AppEntry> list) {
        String key = selected != null ? selected.key() : pendingKey;
        apps = list;
        appsLoaded = true;
        selected = null;
        if (key != null) {
            for (AppEntry a : list) {
                if (a.key().equals(key)) {
                    selected = a;
                    break;
                }
            }
        }
        pendingKey = null;
        laidOut = false;
        wake();
    }

    void say(String text, int color, float t) {
        msg = text;
        msgColor = color;
        msgT = t;
        wake();
    }

    void onBack() {
        if (drawerOpen) {
            drawerOpen = false;
        } else {
            recall();
        }
        wake();
    }

    void onHome() {
        drawerOpen = false;
        flingV = 0;
        recall();
        wake();
    }

    void wake() {
        if (!running) {
            running = true;
            lastNs = 0;
            postInvalidateOnAnimation();
        }
    }

    // ================= yerleşim =================

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        laidOut = false;
        wake();
    }

    private float dp(float v) {
        return v * d;
    }

    private void doLayout() {
        W = getWidth();
        H = getHeight();
        if (W == 0 || H == 0) {
            return;
        }
        top = insetTop;
        bot = H - insetBottom;
        float avail = bot - top;
        R = dp(BALL_R_DP);
        gravity = dp(GRAVITY_DP);
        maxPull = dp(MAX_PULL_DP);

        // uygulama listesi
        float wdp = W / d;
        cols = wdp >= 560 ? 6 : (wdp >= 400 ? 5 : 4);
        margin = dp(10);
        cellW = (W - 2 * margin) / cols;
        iconPx = Math.min(dp(52), cellW * 0.6f);
        cellH = iconPx + dp(34);
        int rows = (apps.size() + cols - 1) / cols;
        contentH = dp(12) + Math.max(rows, 1) * cellH + dp(40);
        panelH = Math.min(contentH, avail * 0.74f);
        scrollMax = Math.max(0, contentH - panelH);
        scroll = Math.min(scroll, scrollMax);
        tabW = dp(170);
        tabH = dp(40);
        TextPaint lp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        lp.setTextSize(dp(12));
        labels = new CharSequence[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            labels[i] = TextUtils.ellipsize(apps.get(i).label, lp, cellW - dp(6), TextUtils.TruncateAt.END);
        }

        // saha
        floorY = bot - dp(62);
        manH = Math.min(dp(205), avail * 0.25f);
        manX = W * 0.70f;
        boardX = dp(8);
        boardThick = dp(8);
        rimY = top + Math.max(dp(150), avail * 0.36f);
        rimY = Math.min(rimY, floorY - manH - dp(70));
        rimBackX = boardX + boardThick + dp(3);
        rimW = R * 2 * 1.75f;
        rimFrontX = rimBackX + rimW;
        boardTop = rimY - dp(100);
        boardBottom = rimY + dp(25);

        float[] b = body(0, 0);
        homeX = manX - manH * 0.01f;
        homeY = b[6] - R * 0.9f;
        if (!ball.flying) {
            ball.x = homeX;
            ball.y = homeY;
        }
        bg = null;
        laidOut = true;
    }

    /** Oyuncunun iskeleti: base, hipY, shY, hr, headX, headY, headTop. */
    private float[] body(float crouchV, float jump) {
        float h = manH;
        float base = floorY - jump;
        float hipY = base - h * 0.47f + crouchV * h * 0.07f;
        float shY = hipY - h * 0.29f;
        float hr = h * 0.085f;
        float hx = manX - h * 0.005f;
        float hy = shY - h * 0.135f;
        float headTop = hy - hr * 1.32f;
        return new float[]{base, hipY, shY, hr, hx, hy, headTop};
    }

    // ================= girdi =================

    private float drawerOffset() {
        float e = 1 - (float) Math.pow(1 - drawerAnim, 3);
        return -(top + panelH + dp(4)) * (1 - e);
    }

    private float panelBottom() {
        return drawerOffset() + top + panelH;
    }

    private float tabY() {
        return Math.max(top, drawerOffset() + top + panelH + dp(4));
    }

    private boolean inTab(float x, float y) {
        float tx = W / 2f - tabW / 2, ty = tabY();
        return x >= tx - dp(10) && x <= tx + tabW + dp(10) && y >= ty - dp(10) && y <= ty + tabH + dp(8);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!laidOut) {
            return true;
        }
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                moved = false;
                longFired = false;
                if (inTab(x, y)) {
                    touchMode = T_TAB;
                    postDelayed(longPressTab, 650);
                } else if (drawerOpen && y < panelBottom()) {
                    touchMode = drawerAnim > 0.95f ? T_PANEL : T_NONE;
                    scroll0 = scroll;
                    flingV = 0;
                    if (vt != null) {
                        vt.recycle();
                    }
                    vt = VelocityTracker.obtain();
                    vt.addMovement(e);
                } else if (!ball.flying && endTimer <= 0) {
                    if (selected == null) {
                        say("Önce yukarıdaki oktan bir uygulama seç!", 0xFFFF9999, 2.2f);
                        touchMode = T_NONE;
                    } else {
                        touchMode = T_THROW;
                        dragging = true;
                        dragSX = x;
                        dragSY = y;
                        pullX = pullY = 0;
                    }
                } else {
                    touchMode = T_NONE;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (!moved && Math.hypot(x - downX, y - downY) > slop) {
                    moved = true;
                }
                if (touchMode == T_TAB && moved && !inTab(x, y)) {
                    removeCallbacks(longPressTab);
                    touchMode = T_NONE;
                } else if (touchMode == T_PANEL) {
                    vt.addMovement(e);
                    if (moved) {
                        scroll = clamp(scroll0 - (y - downY), 0, scrollMax);
                    }
                } else if (touchMode == T_THROW) {
                    float px = x - dragSX, py = y - dragSY;
                    float len = (float) Math.hypot(px, py);
                    if (len > maxPull) {
                        px = px / len * maxPull;
                        py = py / len * maxPull;
                    }
                    pullX = px;
                    pullY = py;
                }
                break;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPressTab);
                if (touchMode == T_TAB && !longFired) {
                    drawerOpen = !drawerOpen;
                    flingV = 0;
                } else if (touchMode == T_PANEL) {
                    if (!moved) {
                        tapCell(x, y);
                    } else {
                        vt.addMovement(e);
                        vt.computeCurrentVelocity(1000);
                        flingV = -vt.getYVelocity();
                    }
                } else if (touchMode == T_THROW) {
                    dragging = false;
                    float px = pullX, py = pullY;
                    pullX = pullY = 0;
                    if (Math.hypot(px, py) >= dp(12)) {
                        throwBall(-px * POWER, -py * POWER);
                    }
                }
                endTouch();
                break;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPressTab);
                dragging = false;
                pullX = pullY = 0;
                endTouch();
                break;
            default:
                break;
        }
        wake();
        return true;
    }

    private void endTouch() {
        touchMode = T_NONE;
        if (vt != null) {
            vt.recycle();
            vt = null;
        }
    }

    private void tapCell(float x, float y) {
        float cy = y - (drawerOffset() + top + dp(12)) + scroll;
        if (cy < 0) {
            return;
        }
        int row = (int) (cy / cellH);
        int col = (int) ((x - margin) / cellW);
        if (col < 0 || col >= cols) {
            return;
        }
        int i = row * cols + col;
        if (i < 0 || i >= apps.size()) {
            return;
        }
        selected = apps.get(i);
        drawerOpen = false;     // telefonda ekran küçük: seçince liste kapansın
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        say(selected.label + " seçildi – şimdi basket at!", 0xFFFFE566, 2.2f);
        host.saveState(selected.key(), score, shots);
    }

    private void throwBall(float vx, float vy) {
        Ball b = ball;
        b.flying = true;
        b.vx = vx;
        b.vy = vy;
        b.scored = false;
        b.bounces = 0;
        b.time = 0;
        b.minD = 1e9f;
        b.app = selected;
        shots++;
        float sp = (float) Math.hypot(vx, vy);
        if (sp < 1) {
            sp = 1;
        }
        throwDX = vx / sp;
        throwDY = vy / sp;
        throwT = 0.55f;
        jumpT = JUMP_TIME;
        endTimer = 0;
        host.saveState(selected != null ? selected.key() : null, score, shots);
    }

    private void recall() {
        dragging = false;
        pullX = pullY = 0;
        if (!ball.flying || ball.scored) {
            return;
        }
        resetBall();
        endTimer = 0;
        say("Top geri geldi!", 0xFF99D9FF, 1.2f);
    }

    private void resetBall() {
        ball = new Ball();
        ball.x = homeX;
        ball.y = homeY;
    }

    // ================= fizik =================

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void collideSegment(float x1, float y1, float x2, float y2, float e, float pad) {
        Ball b = ball;
        float dx = x2 - x1, dy = y2 - y1;
        float l2 = dx * dx + dy * dy;
        float t = l2 == 0 ? 0 : clamp(((b.x - x1) * dx + (b.y - y1) * dy) / l2, 0, 1);
        float qx = x1 + t * dx, qy = y1 + t * dy;
        float ex = b.x - qx, ey = b.y - qy;
        float dist = (float) Math.hypot(ex, ey);
        float lim = R + pad;
        if (dist >= lim) {
            return;
        }
        if (dist < 1e-4f) {
            ex = 0;
            ey = -1;
            dist = 1;
        }
        float nx = ex / dist, ny = ey / dist;
        b.x = qx + nx * lim;
        b.y = qy + ny * lim;
        float vn = b.vx * nx + b.vy * ny;
        if (vn < 0) {
            b.vx -= (1 + e) * vn * nx;
            b.vy -= (1 + e) * vn * ny;
            b.vx *= 0.96f;
            b.vy *= 0.96f;
        }
    }

    private void physics(float dt) {
        Ball b = ball;
        b.vy += gravity * dt;
        float py = b.y;
        b.x += b.vx * dt;
        b.y += b.vy * dt;
        b.angle += b.vx * dt / R;

        float rimCx = (rimBackX + rimFrontX) / 2;
        b.minD = Math.min(b.minD, (float) Math.hypot(b.x - rimCx, b.y - rimY));

        if (!b.scored && b.vy > 0 && py < rimY && b.y >= rimY
                && b.x > rimBackX + dp(3) && b.x < rimFrontX - dp(3)) {
            onScore();
        }

        float edge = boardX + boardThick;
        collideSegment(edge, boardTop, edge, boardBottom, 0.65f, 0);
        collideSegment(boardX, boardTop, edge, boardTop, 0.5f, 0);
        collideSegment(rimFrontX, rimY, rimFrontX, rimY, 0.5f, dp(2.5f));
        collideSegment(rimBackX, rimY, rimBackX, rimY, 0.5f, dp(2.5f));

        if (b.y + R > floorY) {
            b.y = floorY - R;
            if (b.vy > 0) {
                if (b.vy > dp(120)) {
                    b.bounces++;
                }
                b.vy = -b.vy * 0.62f;
                b.vx *= 0.85f;
            }
        }
        if (b.x - R < 0) {
            b.x = R;
            b.vx = Math.abs(b.vx) * 0.6f;
        }
        if (b.x + R > W) {
            b.x = W - R;
            b.vx = -Math.abs(b.vx) * 0.6f;
        }
    }

    private void onScore() {
        ball.scored = true;
        score++;
        swish = 1;
        endTimer = 1.1f;
        celebrateT = CELEBRATE_TIME;
        String name = ball.app != null ? ball.app.label : "";
        say("SAYI! " + name + " açılıyor…", 0xFF80FF80, 2.5f);
        if (Build.VERSION.SDK_INT >= 30) {
            performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        } else {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
        float cx = (rimBackX + rimFrontX) / 2;
        for (int i = 0; i < 70; i++) {
            Particle q = new Particle();
            double a = -Math.PI * rnd.nextFloat();
            float s = dp(120 + rnd.nextFloat() * 420);
            q.x = cx;
            q.y = rimY;
            q.vx = (float) Math.cos(a) * s;
            q.vy = (float) Math.sin(a) * s;
            q.life = 0.8f + rnd.nextFloat() * 0.8f;
            q.color = CONFETTI[rnd.nextInt(CONFETTI.length)];
            q.size = dp(2.5f + rnd.nextFloat() * 3.5f);
            particles.add(q);
        }
        host.saveState(selected != null ? selected.key() : null, score, shots);
    }

    private boolean busy() {
        float want = dragging ? Math.min(1, (float) Math.hypot(pullX, pullY) / maxPull) : 0;
        float target = drawerOpen ? 1 : 0;
        return ball.flying || dragging || msgT > 0 || throwT > 0 || jumpT > 0 || celebrateT > 0
                || swish > 0 || !particles.isEmpty() || drawerAnim != target
                || Math.abs(crouch - want) > 0.002f || flingV != 0;
    }

    private void update(float dt) {
        clock += dt;
        msgT = Math.max(0, msgT - dt);
        throwT = Math.max(0, throwT - dt);
        jumpT = Math.max(0, jumpT - dt);
        celebrateT = Math.max(0, celebrateT - dt);
        swish = Math.max(0, swish - dt * 1.5f);
        float target = drawerOpen ? 1 : 0;
        float step = dt * 4f;
        drawerAnim = drawerAnim < target ? Math.min(target, drawerAnim + step)
                : Math.max(target, drawerAnim - step);
        float want = dragging ? Math.min(1, (float) Math.hypot(pullX, pullY) / maxPull) : 0;
        crouch += (want - crouch) * Math.min(1, dt * 14);
        if (Math.abs(crouch - want) <= 0.002f) {
            crouch = want;
        }

        // listeyi fırlatarak kaydırma
        if (flingV != 0 && touchMode != T_PANEL) {
            scroll += flingV * dt;
            flingV *= (float) Math.exp(-4 * dt);
            if (scroll < 0 || scroll > scrollMax) {
                scroll = clamp(scroll, 0, scrollMax);
                flingV = 0;
            }
            if (Math.abs(flingV) < dp(20)) {
                flingV = 0;
            }
        }

        Ball b = ball;
        if (!b.flying) {
            b.x = homeX + pullX * 0.12f;
            b.y = homeY + pullY * 0.12f + crouch * manH * 0.07f;
        } else {
            for (int i = 0; i < 6; i++) {
                physics(dt / 6);
            }
            b.time += dt;
            if (b.scored) {
                endTimer -= dt;
                if (endTimer <= 0) {
                    AppEntry app = b.app;
                    resetBall();
                    if (app != null) {
                        host.launchApp(app);
                    }
                }
            } else if (endTimer > 0) {
                endTimer -= dt;
                if (endTimer <= 0) {
                    resetBall();
                }
            } else if (b.bounces >= 2 || b.time > 5) {
                if (b.minD < dp(60)) {
                    say("Az kaldı! Bir daha dene", 0xFFFFC04D, 2.2f);
                } else {
                    say("Olmadı! Tekrar dene", 0xFFFF9999, 2.2f);
                }
                endTimer = 0.7f;
            }
        }

        for (int i = particles.size() - 1; i >= 0; i--) {
            Particle q = particles.get(i);
            q.vy += dp(900) * dt;
            q.x += q.vx * dt;
            q.y += q.vy * dt;
            q.life -= dt;
            if (q.life <= 0) {
                particles.remove(i);
            }
        }
    }

    // ================= çizim =================

    @Override
    protected void onDraw(Canvas c) {
        long now = System.nanoTime();
        float dt = lastNs == 0 ? 0 : Math.min(0.033f, (now - lastNs) / 1e9f);
        lastNs = now;
        if (!laidOut) {
            doLayout();
            if (!laidOut) {
                running = false;
                return;
            }
        }
        update(dt);

        if (bg == null) {
            bg = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(bg);
            drawBackground(bc);
            drawBoard(bc);
        }
        c.drawBitmap(bg, 0, 0, null);
        drawPlayer(c);
        drawAim(c);
        drawBall(c);
        drawRim(c);
        drawParticles(c);
        drawDrawer(c);
        drawTab(c);
        drawUi(c);

        if (busy()) {
            postInvalidateOnAnimation();
        } else {
            running = false;
            lastNs = 0;
        }
    }

    private static int shade(int col, float k) {
        int a = col >>> 24;
        int r = Math.min(255, (int) (((col >> 16) & 255) * k));
        int g = Math.min(255, (int) (((col >> 8) & 255) * k));
        int b = Math.min(255, (int) ((col & 255) * k));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int alpha(int col, float a) {
        return (Math.round(clamp(a, 0, 1) * ((col >>> 24) & 255)) << 24) | (col & 0xFFFFFF);
    }

    private void fill(int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    private void stroke(int color, float width) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setStrokeWidth(width);
    }

    private void oval(Canvas c, float cx, float cy, float rx, float ry) {
        rf.set(cx - rx, cy - ry, cx + rx, cy + ry);
        c.drawOval(rf, p);
    }

    private void text(Canvas c, String s, float x, float y, float sizePx, int color, boolean isBold,
                      Paint.Align align, boolean shadow) {
        tp.setTextSize(sizePx);
        tp.setTypeface(isBold ? bold : Typeface.DEFAULT);
        tp.setColor(color);
        tp.setTextAlign(align);
        if (shadow) {
            tp.setShadowLayer(dp(2), dp(1), dp(1.5f), 0x99000000);
        } else {
            tp.clearShadowLayer();
        }
        c.drawText(s, x, y, tp);
    }

    /** Yazı ekrana sığmazsa küçült. */
    private float fit(String s, float sizePx, float maxW, boolean isBold) {
        tp.setTextSize(sizePx);
        tp.setTypeface(isBold ? bold : Typeface.DEFAULT);
        float w = tp.measureText(s);
        return w > maxW ? sizePx * maxW / w : sizePx;
    }

    private void drawBackground(Canvas c) {
        p.setShader(new LinearGradient(0, 0, 0, floorY, 0xFF121433, 0xFF382961, Shader.TileMode.CLAMP));
        p.setStyle(Paint.Style.FILL);
        c.drawRect(0, 0, W, floorY, p);
        for (int i = 0; i < 3; i++) {
            float x = W * (i + 0.5f) / 3;
            float ly = top + dp(90);
            p.setShader(new RadialGradient(x, ly, dp(220), 0x18FFFFE6, 0x00FFFFE6, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, floorY, p);
        }
        p.setShader(null);
        fill(0xFFC7854A);
        c.drawRect(0, floorY, W, H, p);
        stroke(0x5A73451F, Math.max(1, dp(0.6f)));
        float step = dp(70);
        int k = 0;
        for (float x = 0; x < W; x += step, k++) {
            float xx = x + (k % 2 == 1 ? dp(16) : 0);
            c.drawLine(xx, floorY, xx, H, p);
        }
        c.drawLine(0, floorY + (H - floorY) / 2, W, floorY + (H - floorY) / 2, p);
        stroke(0xCCFFFFFF, dp(3));
        c.drawLine(0, floorY + dp(1.5f), W, floorY + dp(1.5f), p);
    }

    private void drawBoard(Canvas c) {
        float bx = boardX, t = boardThick;
        fill(0xFF737885);
        c.drawRect(0, boardTop + dp(30), dp(6), floorY, p);
        c.drawRect(0, boardTop + dp(38), bx, boardTop + dp(46), p);
        fill(0xFF4D525C);
        c.drawRect(0, floorY - dp(8), dp(14), floorY, p);
        fill(0xFFF2F2F7);
        rf.set(bx - dp(4), boardTop, bx + t, boardBottom);
        c.drawRoundRect(rf, dp(2), dp(2), p);
        fill(0xFFD93326);
        c.drawRect(bx - dp(4), rimY - dp(42), bx + t, rimY, p);
        stroke(0xFF333340, dp(1.5f));
        c.drawRoundRect(rf, dp(2), dp(2), p);
    }

    private void drawRim(Canvas c) {
        float x1 = rimBackX, x2 = rimFrontX, ry = rimY;
        float sw = (float) Math.sin(clock * 25) * dp(8) * swish;
        float depth = dp(50) + dp(12) * swish;
        stroke(0xD9FFFFFF, dp(1.3f));
        int n = 6;
        float bl = x1 + rimW * 0.2f + sw, br = x2 - rimW * 0.2f + sw;
        for (int i = 0; i <= n; i++) {
            c.drawLine(x1 + (x2 - x1) * i / n, ry, bl + (br - bl) * i / n, ry + depth, p);
        }
        for (int i = 0; i < n; i++) {
            c.drawLine(x1 + (x2 - x1) * i / n, ry, bl + (br - bl) * (i + 1) / n, ry + depth, p);
            c.drawLine(x1 + (x2 - x1) * (i + 1) / n, ry, bl + (br - bl) * i / n, ry + depth, p);
        }
        stroke(0xFFF2591A, dp(4));
        oval(c, (x1 + x2) / 2, ry, rimW / 2, dp(6));
        p.setStyle(Paint.Style.FILL);
    }

    // ----- oyuncu -----
    private void limb(Canvas c, float x1, float y1, float x2, float y2, float w1, float w2, int col) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-3f) {
            len = 1e-3f;
        }
        float nx = -dy / len, ny = dx / len;
        float lx = nx, ly = ny;
        if (nx * -0.7f + ny * -0.7f <= 0) {
            lx = -nx;
            ly = -ny;
        }
        float mx = (x1 + x2) / 2, my = (y1 + y2) / 2, w = Math.max(w1, w2) / 2;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(mx + lx * w, my + ly * w, mx - lx * w, my - ly * w,
                new int[]{shade(col, 1.2f), col, shade(col, 0.66f)}, new float[]{0, 0.4f, 1},
                Shader.TileMode.CLAMP));
        path.reset();
        path.moveTo(x1 + nx * w1 / 2, y1 + ny * w1 / 2);
        path.lineTo(x2 + nx * w2 / 2, y2 + ny * w2 / 2);
        path.lineTo(x2 - nx * w2 / 2, y2 - ny * w2 / 2);
        path.lineTo(x1 - nx * w1 / 2, y1 - ny * w1 / 2);
        path.close();
        c.drawPath(path, p);
        c.drawCircle(x1, y1, w1 / 2, p);
        c.drawCircle(x2, y2, w2 / 2, p);
        p.setShader(null);
    }

    /** İki parçalı kol: omuz S, el hedefi T. Dirsek dışa bükülür. Dönüş: ex, ey, tx, ty. */
    private static float[] ik(float sx, float sy, float tx, float ty, float a, float b, int side, float cx) {
        float dx = tx - sx, dy = ty - sy;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < 1e-3f) {
            dist = 1e-3f;
        }
        float dd = Math.max(Math.abs(a - b) + 1, Math.min(a + b - 0.5f, dist));
        float ux = dx / dist, uy = dy / dist;
        tx = sx + ux * dd;
        ty = sy + uy * dd;
        float cosA = (a * a + dd * dd - b * b) / (2 * a * dd);
        double aa = Math.acos(clamp(cosA, -1, 1));
        double base = Math.atan2(uy, ux);
        float e1x = sx + a * (float) Math.cos(base + aa), e1y = sy + a * (float) Math.sin(base + aa);
        float e2x = sx + a * (float) Math.cos(base - aa), e2y = sy + a * (float) Math.sin(base - aa);
        boolean first = (e1x - cx) * side > (e2x - cx) * side;
        return new float[]{first ? e1x : e2x, first ? e1y : e2y, tx, ty};
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private void drawPlayer(Canvas c) {
        float h = manH, fx = manX;
        float jump = 0;
        if (jumpT > 0) {
            float pr = 1 - jumpT / JUMP_TIME;
            jump = (float) Math.sin(Math.PI * pr) * h * 0.20f;
        }
        if (celebrateT > 0) {
            jump = Math.max(jump, Math.abs((float) Math.sin(celebrateT * 8)) * h * 0.08f);
        }
        float cr = crouch;
        float[] B = body(cr, jump);
        float base = B[0], hipY = B[1], shY = B[2], hr = B[3], hx = B[4], hy = B[5];

        // gölge
        float k = Math.max(0.4f, 1 - jump / (h * 0.4f));
        fill(alpha(0xFF000000, 0.35f * k));
        oval(c, fx, floorY + dp(2), h * 0.2f * k, h * 0.028f * k);

        // bacaklar
        float[][] legs = new float[2][];
        int li = 0;
        for (int s = -1; s <= 1; s += 2) {
            float hipX = fx + s * h * 0.06f;
            float kneeX = fx + s * (h * 0.085f + cr * h * 0.04f), kneeY = base - h * 0.235f + cr * h * 0.03f;
            float ankX = fx + s * h * 0.095f, ankY = base - h * 0.035f;
            legs[li++] = new float[]{hipX, hipY, kneeX, kneeY};
            limb(c, hipX, hipY, kneeX, kneeY, h * 0.088f, h * 0.068f, SKIN);
            limb(c, kneeX, kneeY, ankX, ankY, h * 0.066f, h * 0.048f, SKIN);
            float stx = lerp(ankX, kneeX, 0.5f), sty = lerp(ankY, kneeY, 0.5f);
            limb(c, stx, sty, ankX, ankY, h * 0.058f, h * 0.052f, WHITE);
            limb(c, lerp(stx, ankX, 0.10f), lerp(sty, ankY, 0.10f), lerp(stx, ankX, 0.20f),
                    lerp(sty, ankY, 0.20f), h * 0.059f, h * 0.058f, TEAM);
            limb(c, lerp(stx, ankX, 0.27f), lerp(sty, ankY, 0.27f), lerp(stx, ankX, 0.33f),
                    lerp(sty, ankY, 0.33f), h * 0.058f, h * 0.058f, TRIM);
            drawShoe(c, ankX, base, s, h);
        }
        drawShorts(c, fx, h, hipY, legs);

        // boyun ve göğüs
        float topJ = shY - h * 0.015f;
        limb(c, fx, topJ + h * 0.03f, hx, hy + hr * 0.6f, h * 0.06f, h * 0.052f, SKIN);
        fill(SKIN);
        oval(c, fx, topJ + h * 0.02f, h * 0.055f, h * 0.035f);
        drawJersey(c, fx, h, topJ, shY, hipY);

        // kollar
        float a = h * 0.19f, bl = h * 0.18f;
        for (int s = -1; s <= 1; s += 2) {
            float sx = fx + s * h * 0.105f, sy = shY + h * 0.025f;
            float tx, ty;
            if (celebrateT > 0) {
                float wave = (float) Math.sin(celebrateT * 8 + s) * h * 0.03f;
                tx = fx + s * h * 0.26f;
                ty = shY - h * 0.30f + wave;
            } else if (!ball.flying) {
                tx = ball.x + s * R * 0.88f;
                ty = ball.y + R * 0.45f;
            } else if (throwT > 0) {
                float r = h * 0.36f;
                tx = sx + throwDX * r + s * h * 0.02f;
                ty = sy + throwDY * r;
            } else {
                tx = fx + s * h * 0.16f;
                ty = hipY + h * 0.03f;
            }
            float[] E = ik(sx, sy, tx, ty, a, bl, s, fx);
            int col = s < 0 ? SLEEVE : SKIN;      // sol kolda siyah kolluk
            fill(shade(col, 1.05f));
            c.drawCircle(sx, sy, h * 0.042f, p);
            limb(c, sx, sy, E[0], E[1], h * 0.072f, h * 0.056f, col);
            limb(c, E[0], E[1], E[2], E[3], h * 0.056f, h * 0.046f, col);
            int band = s < 0 ? TRIM : TEAM;
            limb(c, lerp(E[0], E[2], 0.74f), lerp(E[1], E[3], 0.74f), lerp(E[0], E[2], 0.92f),
                    lerp(E[1], E[3], 0.92f), h * 0.054f, h * 0.052f, band);
            p.setShader(new RadialGradient(E[2] - h * 0.01f, E[3] - h * 0.01f, h * 0.036f,
                    SKIN_L, SKIN_D, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(E[2], E[3], h * 0.034f, p);
            p.setShader(null);
        }

        drawHead(c, hx, hy, hr);
    }

    private void drawShoe(Canvas c, float ax, float soleY, int s, float h) {
        c.save();
        c.translate(ax, soleY);
        c.scale(s, 1);
        path.reset();
        path.moveTo(-0.05f * h, -0.02f * h);
        path.lineTo(-0.052f * h, -0.098f * h);
        path.cubicTo(-0.03f * h, -0.105f * h, 0, -0.105f * h, 0.018f * h, -0.098f * h);
        path.lineTo(0.032f * h, -0.062f * h);
        path.cubicTo(0.06f * h, -0.058f * h, 0.09f * h, -0.045f * h, 0.088f * h, -0.02f * h);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, -0.1f * h, 0, 0, 0xFF38383F, 0xFF0F0F12, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        stroke(TEAM, 0.014f * h);
        path.reset();
        path.moveTo(-0.046f * h, -0.035f * h);
        path.cubicTo(-0.01f * h, -0.035f * h, 0.03f * h, -0.05f * h, 0.07f * h, -0.044f * h);
        c.drawPath(path, p);
        stroke(TRIM, 0.008f * h);
        c.drawLine(-0.05f * h, -0.096f * h, 0.016f * h, -0.096f * h, p);
        stroke(WHITE, 0.006f * h);
        for (int i = 0; i < 3; i++) {
            float x = 0.012f * h + i * 0.011f * h, y = -0.078f * h + i * 0.009f * h;
            c.drawLine(x - 0.007f * h, y, x + 0.007f * h, y + 0.004f * h, p);
        }
        fill(WHITE);
        rf.set(-0.055f * h, -0.022f * h, 0.093f * h, 0);
        c.drawRoundRect(rf, 0.008f * h, 0.008f * h, p);
        stroke(0xFF9999A6, Math.max(1, 0.003f * h));
        c.drawLine(-0.05f * h, -0.006f * h, 0.088f * h, -0.006f * h, p);
        c.restore();
        p.setStyle(Paint.Style.FILL);
    }

    private void drawShorts(Canvas c, float fx, float h, float hipY, float[][] legs) {
        float wy = hipY - h * 0.04f;
        float[] L = legs[0], Rg = legs[1];
        float hemLx = lerp(L[0], L[2], 0.72f), hemLy = lerp(L[1], L[3], 0.72f);
        float hemRx = lerp(Rg[0], Rg[2], 0.72f), hemRy = lerp(Rg[1], Rg[3], 0.72f);
        float hw = h * 0.07f;
        float[] pts = {
                fx - h * 0.125f, wy,
                hemLx - hw - h * 0.012f, hemLy,
                hemLx + hw, hemLy + h * 0.006f,
                fx, hipY + h * 0.08f,
                hemRx - hw, hemRy + h * 0.006f,
                hemRx + hw + h * 0.012f, hemRy,
                fx + h * 0.125f, wy};
        path.reset();
        path.moveTo(pts[0], pts[1]);
        for (int i = 2; i < pts.length; i += 2) {
            path.lineTo(pts[i], pts[i + 1]);
        }
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(fx - h * 0.14f, 0, fx + h * 0.14f, 0,
                new int[]{shade(TEAM, 0.8f), shade(TEAM, 1.1f), TEAM_D}, new float[]{0, 0.35f, 1},
                Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        stroke(TRIM, h * 0.016f);
        c.drawLine(fx - h * 0.12f, wy + h * 0.03f, pts[2] + h * 0.008f, pts[3] - h * 0.004f, p);
        c.drawLine(fx + h * 0.12f, wy + h * 0.03f, pts[10] - h * 0.008f, pts[11] - h * 0.004f, p);
        stroke(WHITE, h * 0.008f);
        c.drawLine(pts[2], pts[3], pts[4], pts[5], p);
        c.drawLine(pts[8], pts[9], pts[10], pts[11], p);
        fill(TEAM_D);
        rf.set(fx - h * 0.125f, wy - h * 0.005f, fx + h * 0.125f, wy + h * 0.027f);
        c.drawRoundRect(rf, h * 0.01f, h * 0.01f, p);
        stroke(TRIM, h * 0.005f);
        c.drawLine(fx - h * 0.125f, wy + h * 0.024f, fx + h * 0.125f, wy + h * 0.024f, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void jerseyPath(float fx, float h, float t, float shY, float hipY) {
        path.reset();
        path.moveTo(fx - h * 0.05f, t);
        path.lineTo(fx - h * 0.095f, t + h * 0.004f);
        path.cubicTo(fx - h * 0.098f, shY + h * 0.06f, fx - h * 0.128f, shY + h * 0.10f,
                fx - h * 0.12f, shY + h * 0.125f);
        path.lineTo(fx - h * 0.112f, hipY - h * 0.02f);
        path.lineTo(fx + h * 0.112f, hipY - h * 0.02f);
        path.lineTo(fx + h * 0.12f, shY + h * 0.125f);
        path.cubicTo(fx + h * 0.128f, shY + h * 0.10f, fx + h * 0.098f, shY + h * 0.06f,
                fx + h * 0.095f, t + h * 0.004f);
        path.lineTo(fx + h * 0.05f, t);
        path.cubicTo(fx + h * 0.035f, t + h * 0.065f, fx - h * 0.035f, t + h * 0.065f, fx - h * 0.05f, t);
        path.close();
    }

    private void drawJersey(Canvas c, float fx, float h, float t, float shY, float hipY) {
        jerseyPath(fx, h, t, shY, hipY);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(fx - h * 0.13f, 0, fx + h * 0.13f, 0,
                new int[]{shade(TEAM, 0.85f), shade(TEAM, 1.15f), TEAM_D}, new float[]{0, 0.3f, 1},
                Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        stroke(TRIM, h * 0.012f);
        path.reset();
        path.moveTo(fx + h * 0.05f, t);
        path.cubicTo(fx + h * 0.035f, t + h * 0.065f, fx - h * 0.035f, t + h * 0.065f, fx - h * 0.05f, t);
        path.moveTo(fx - h * 0.095f, t + h * 0.004f);
        path.cubicTo(fx - h * 0.098f, shY + h * 0.06f, fx - h * 0.128f, shY + h * 0.10f,
                fx - h * 0.12f, shY + h * 0.125f);
        path.moveTo(fx + h * 0.095f, t + h * 0.004f);
        path.cubicTo(fx + h * 0.098f, shY + h * 0.06f, fx + h * 0.128f, shY + h * 0.10f,
                fx + h * 0.12f, shY + h * 0.125f);
        c.drawPath(path, p);
        // isim ve numara
        text(c, PLAYER_NAME, fx, t + h * 0.06f + h * 0.034f, h * 0.034f, WHITE, true, Paint.Align.CENTER, false);
        tp.setTextSize(h * 0.12f);
        tp.setTypeface(bold);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.clearShadowLayer();
        tp.setStyle(Paint.Style.STROKE);
        tp.setStrokeWidth(h * 0.014f);
        tp.setStrokeJoin(Paint.Join.ROUND);
        tp.setColor(TRIM);
        float ny = t + h * 0.085f + h * 0.11f;
        c.drawText(PLAYER_NUM, fx, ny, tp);
        tp.setStyle(Paint.Style.FILL);
        tp.setColor(WHITE);
        c.drawText(PLAYER_NUM, fx, ny, tp);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawHead(Canvas c, float cx, float cy, float hr) {
        float sx = -hr * 0.1f;     // yüz hafif potaya bakıyor
        fill(SKIN_D);
        oval(c, cx - hr * 0.92f, cy + hr * 0.1f, hr * 0.17f, hr * 0.26f);
        oval(c, cx + hr * 0.92f, cy + hr * 0.1f, hr * 0.17f, hr * 0.26f);
        p.setShader(new RadialGradient(cx - hr * 0.35f, cy - hr * 0.35f, hr * 1.3f,
                new int[]{SKIN_L, SKIN, SKIN_D}, new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
        oval(c, cx, cy, hr * 0.9f, hr * 1.05f);
        // düz üst saç
        path.reset();
        path.moveTo(cx - hr * 0.9f, cy - hr * 0.2f);
        path.lineTo(cx - hr * 0.9f, cy - hr * 1.0f);
        path.cubicTo(cx - hr * 0.88f, cy - hr * 1.25f, cx - hr * 0.75f, cy - hr * 1.32f, cx - hr * 0.55f, cy - hr * 1.32f);
        path.lineTo(cx + hr * 0.55f, cy - hr * 1.32f);
        path.cubicTo(cx + hr * 0.75f, cy - hr * 1.32f, cx + hr * 0.88f, cy - hr * 1.25f, cx + hr * 0.9f, cy - hr * 1.0f);
        path.lineTo(cx + hr * 0.9f, cy - hr * 0.2f);
        path.cubicTo(cx + hr * 0.75f, cy - hr * 0.7f, cx - hr * 0.75f, cy - hr * 0.7f, cx - hr * 0.9f, cy - hr * 0.2f);
        path.close();
        p.setShader(new LinearGradient(0, cy - hr * 1.32f, 0, cy - hr * 0.2f, 0xFF33241A, HAIR, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
        // saç bandı (kafanın içine kırpılmış)
        c.save();
        path.reset();
        rf.set(cx - hr * 0.93f, cy - hr * 1.4f, cx + hr * 0.93f, cy + hr * 1.4f);
        path.addOval(rf, Path.Direction.CW);
        c.clipPath(path);
        fill(TEAM);
        c.drawRect(cx - hr, cy - hr * 0.66f, cx + hr, cy - hr * 0.40f, p);
        fill(TRIM);
        c.drawRect(cx - hr, cy - hr * 0.66f, cx + hr, cy - hr * 0.61f, p);
        c.drawRect(cx - hr, cy - hr * 0.45f, cx + hr, cy - hr * 0.40f, p);
        c.restore();
        // güneş gözlüğü
        stroke(0xFF0D0D0F, hr * 0.08f);
        c.drawLine(cx - hr * 0.9f, cy - hr * 0.12f, cx + hr * 0.9f, cy - hr * 0.12f, p);
        float[] lenses = {cx + sx - hr * 0.36f, cx + sx + hr * 0.30f};
        for (float lx : lenses) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(lx - hr * 0.3f, cy - hr * 0.28f, lx + hr * 0.3f, cy + hr * 0.06f,
                    new int[]{0xFF402673, 0xFF0D0D1A, 0xFF1A4D73}, new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
            rf.set(lx - hr * 0.29f, cy - hr * 0.28f, lx + hr * 0.29f, cy + hr * 0.06f);
            c.drawRoundRect(rf, hr * 0.12f, hr * 0.12f, p);
            stroke(0xB3FFFFFF, hr * 0.05f);
            c.drawLine(lx - hr * 0.16f, cy - hr * 0.2f, lx - hr * 0.04f, cy - hr * 0.08f, p);
        }
        // burun
        stroke(alpha(SKIN_D, 0.8f), hr * 0.06f);
        path.reset();
        path.moveTo(cx + sx - hr * 0.02f, cy + hr * 0.05f);
        path.cubicTo(cx + sx - hr * 0.14f, cy + hr * 0.22f, cx + sx - hr * 0.1f, cy + hr * 0.28f, cx + sx + hr * 0.04f, cy + hr * 0.27f);
        c.drawPath(path, p);
        // kendinden emin gülümseme
        stroke(0xFF401A14, hr * 0.08f);
        path.reset();
        path.moveTo(cx + sx - hr * 0.34f, cy + hr * 0.5f);
        path.cubicTo(cx + sx - hr * 0.12f, cy + hr * 0.62f, cx + sx + hr * 0.12f, cy + hr * 0.58f, cx + sx + hr * 0.26f, cy + hr * 0.4f);
        c.drawPath(path, p);
        // keçi sakal
        fill(HAIR);
        oval(c, cx + sx - hr * 0.02f, cy + hr * 0.84f, hr * 0.14f, hr * 0.09f);
    }

    private void drawBall(Canvas c) {
        Ball b = ball;
        float r = R;
        c.save();
        c.translate(b.x, b.y);
        fill(0x40000000);
        c.drawCircle(dp(1.5f), dp(2.5f), r, p);
        p.setShader(new RadialGradient(-r * 0.35f, -r * 0.35f, r * 1.3f, 0xFFFFA64D, 0xFFD16114, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, r, p);
        p.setShader(null);
        c.save();
        c.rotate((float) Math.toDegrees(b.angle));
        stroke(0xFF401F0D, dp(1.5f));
        c.drawCircle(0, 0, r, p);
        c.drawLine(-r, 0, r, 0, p);
        c.drawLine(0, -r, 0, r, p);
        float sweep = (float) Math.toDegrees(1.7);
        rf.set(-r * 1.25f - r * 0.85f, -r * 0.85f, -r * 1.25f + r * 0.85f, r * 0.85f);
        c.drawArc(rf, -sweep / 2, sweep, false, p);
        rf.set(r * 1.25f - r * 0.85f, -r * 0.85f, r * 1.25f + r * 0.85f, r * 0.85f);
        c.drawArc(rf, 180 - sweep / 2, sweep, false, p);
        c.restore();
        AppEntry app = b.flying ? b.app : selected;
        if (app != null) {
            fill(0xEBFFFFFF);
            c.drawCircle(0, 0, r * 0.68f, p);
            float s = r * 1.05f;
            rf.set(-s / 2, -s / 2, s / 2, s / 2);
            c.drawBitmap(app.icon, null, rf, bp);
        }
        c.restore();
    }

    private void drawAim(Canvas c) {
        if (!dragging) {
            return;
        }
        float len = (float) Math.hypot(pullX, pullY);
        if (len < dp(12)) {
            return;
        }
        float vx = -pullX * POWER, vy = -pullY * POWER;
        for (int i = 1; i <= 10; i++) {
            float t = HINT_TIME * i / 10;
            float x = ball.x + vx * t, y = ball.y + vy * t + 0.5f * gravity * t * t;
            fill(alpha(0xFFFFFFFF, 0.9f - i * 0.075f));
            c.drawCircle(x, y, dp(4.5f - i * 0.25f), p);
        }
        float pr = len / maxPull;
        float x0 = Math.min(W - dp(22), manX + manH * 0.32f), y0 = floorY - manH * 0.9f, bh = manH * 0.7f;
        fill(0x66000000);
        rf.set(x0, y0, x0 + dp(14), y0 + bh);
        c.drawRoundRect(rf, dp(6), dp(6), p);
        int col = Color.rgb(Math.round(255 * (0.3f + 0.7f * pr)), Math.round(255 * (1 - 0.6f * pr)), 77);
        fill(col);
        rf.set(x0, y0 + bh * (1 - pr), x0 + dp(14), y0 + bh);
        c.drawRoundRect(rf, dp(6), dp(6), p);
    }

    private void drawParticles(Canvas c) {
        for (Particle q : particles) {
            fill(alpha(q.color, Math.min(1, q.life)));
            c.drawRect(q.x, q.y, q.x + q.size, q.y + q.size, p);
        }
    }

    private void drawDrawer(Canvas c) {
        if (drawerAnim <= 0) {
            return;
        }
        float off = drawerOffset();
        float pb = off + top + panelH;
        fill(PANEL);
        rf.set(0, -dp(30), W, pb);
        c.drawRoundRect(rf, dp(18), dp(18), p);
        c.save();
        c.clipRect(0, off + top, W, pb);
        float y0 = off + top + dp(12) - scroll;
        if (!appsLoaded) {
            text(c, "Uygulamalar yükleniyor…", W / 2f, off + top + dp(40), dp(15), 0xCCFFFFFF, false, Paint.Align.CENTER, false);
        }
        for (int i = 0; i < apps.size(); i++) {
            int row = i / cols, col = i % cols;
            float cy = y0 + row * cellH;
            if (cy + cellH < off + top || cy > pb) {
                continue;
            }
            float cx = margin + col * cellW;
            AppEntry a = apps.get(i);
            if (a == selected) {
                fill(0x66FFCC33);
                rf.set(cx + dp(3), cy + dp(2), cx + cellW - dp(3), cy + cellH - dp(2));
                c.drawRoundRect(rf, dp(12), dp(12), p);
                stroke(GOLD, dp(2));
                c.drawRoundRect(rf, dp(12), dp(12), p);
            }
            rf.set(cx + (cellW - iconPx) / 2, cy + dp(6), cx + (cellW + iconPx) / 2, cy + dp(6) + iconPx);
            c.drawBitmap(a.icon, null, rf, bp);
            if (i < labels.length) {
                tp.setTextSize(dp(12));
                tp.setTypeface(Typeface.DEFAULT);
                tp.setColor(0xF2FFFFFF);
                tp.setTextAlign(Paint.Align.CENTER);
                tp.clearShadowLayer();
                CharSequence l = labels[i];
                c.drawText(l, 0, l.length(), cx + cellW / 2, cy + dp(6) + iconPx + dp(17), tp);
            }
        }
        int rows = (apps.size() + cols - 1) / cols;
        text(c, "İpucu: eski ana ekrana dönmek için sekmeye basılı tut",
                W / 2f, y0 + Math.max(rows, 1) * cellH + dp(22), fit("İpucu: eski ana ekrana dönmek için sekmeye basılı tut", dp(11), W - dp(24), false),
                0x99FFFFFF, false, Paint.Align.CENTER, false);
        c.restore();
        // kaydırma çubuğu
        if (scrollMax > 0) {
            float trackH = panelH - dp(16);
            float thumb = Math.max(dp(30), trackH * panelH / contentH);
            float ty = off + top + dp(8) + (trackH - thumb) * (scroll / scrollMax);
            fill(0x55FFFFFF);
            rf.set(W - dp(5), ty, W - dp(2), ty + thumb);
            c.drawRoundRect(rf, dp(2), dp(2), p);
        }
    }

    private void drawTab(Canvas c) {
        float tx = W / 2f - tabW / 2, ty = tabY();
        boolean glow = selected == null && !drawerOpen;
        fill(PANEL);
        rf.set(tx, ty - dp(18), tx + tabW, ty + tabH);
        c.drawRoundRect(rf, dp(14), dp(14), p);
        stroke(alpha(GOLD, glow ? 0.9f : 0.35f), dp(2));
        c.drawRoundRect(rf, dp(14), dp(14), p);
        float ax = tx + dp(26), ay = ty + tabH / 2;
        stroke(GOLD, dp(3.2f));
        path.reset();
        if (drawerOpen) {
            path.moveTo(ax - dp(7), ay + dp(4));
            path.lineTo(ax, ay - dp(4));
            path.lineTo(ax + dp(7), ay + dp(4));
        } else {
            path.moveTo(ax - dp(7), ay - dp(4));
            path.lineTo(ax, ay + dp(4));
            path.lineTo(ax + dp(7), ay - dp(4));
        }
        c.drawPath(path, p);
        text(c, drawerOpen ? "Kapat" : "Uygulamalar", tx + dp(42), ay + dp(6), dp(16), Color.WHITE, true,
                Paint.Align.LEFT, false);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawUi(Canvas c) {
        float y = Math.max(top, drawerOffset() + top + panelH) + tabH + dp(44);
        float maxW = W - dp(24);
        if (msgT > 0) {
            float s = fit(msg, dp(22), maxW, true);
            text(c, msg, W / 2f, y, s, alpha(msgColor, Math.min(1, msgT * 2)), true, Paint.Align.CENTER, true);
        } else if (selected == null && !drawerOpen) {
            String t = "Yukarıdaki oka dokun ve bir uygulama seç!";
            text(c, t, W / 2f, y, fit(t, dp(20), maxW, true), 0xE6FFFFFF, true, Paint.Align.CENTER, true);
        }
        if (selected != null && !ball.flying) {
            String n = selected.label;
            text(c, n, Math.max(dp(60), Math.min(W - dp(60), ball.x)), ball.y - R - dp(14),
                    fit(n, dp(15), dp(150), true), 0xFFFFE566, true, Paint.Align.CENTER, true);
        }
        String help = "Topu parmağınla geri çek, bırak ve at!";
        text(c, help, W / 2f, floorY + dp(25), fit(help, dp(13), maxW, false), 0xE6FFFFFF, false, Paint.Align.CENTER, true);
        text(c, "Sayı: " + score + "    Atış: " + shots, W / 2f, floorY + dp(46), dp(14), Color.WHITE, true,
                Paint.Align.CENTER, true);
    }
}
