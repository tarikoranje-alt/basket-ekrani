#!/usr/bin/env python3
"""Basket Ekranı – uygulamaları basket atarak aç!

Üstteki oka tıkla, uygulama listesini aç ve bir uygulama seç.
Fareyle topu geri çekip bırak. Top potaya girerse uygulama açılır.
Space: topu geri al   Tab: uygulama listesini aç/kapat

--masaustu ile başlatılınca masaüstü (duvar kağıdı) olarak çalışır; bunu
"Basket Masaüstü" GNOME eklentisi yapar. Bayraksız başlatılırsa tam ekran
oyun penceresi açılır (Esc: çıkış, F11: tam ekran).
"""
import math
import os
import sys
import random

import cairo
import gi

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")
gi.require_version("PangoCairo", "1.0")
from gi.repository import Gdk, Gio, GLib, Gtk, Pango, PangoCairo  # noqa: E402

SELF_ID = "basket-ekrani.desktop"
GRAVITY = 1500.0
BALL_R = 24
POWER = 6.0          # çekme mesafesi -> hız çarpanı
MAX_PULL = 300.0     # en fazla bu kadar piksel geri çekilebilir
HINT_TIME = 0.30     # nişan noktaları kaç saniyelik yolu göstersin
JUMP_TIME = 0.55     # atış zıplaması
CELEBRATE_TIME = 1.6



def forma():
    """Formadaki isim ve numara: ~/.config/basket-ekrani/forma (1. satır isim, 2. satır numara)."""
    try:
        with open(os.path.join(GLib.get_user_config_dir(), "basket-ekrani", "forma"), encoding="utf-8") as f:
            s = [x.strip() for x in f.read().splitlines()] + ["", ""]
    except (OSError, UnicodeDecodeError):
        s = ["", ""]
    return s[0][:12] or "OYUNCU", s[1][:2] or "7"


PLAYER_NAME, PLAYER_NUM = forma()

CONFETTI = [(1, .3, .3), (1, .8, .2), (.3, .8, 1), (.4, 1, .5), (1, .5, 1), (1, 1, 1)]

# oyuncu renkleri
TEAM = (0.86, 0.12, 0.17)
TEAM_D = (0.52, 0.05, 0.09)
TRIM = (1.0, 0.80, 0.22)
SKIN = (0.76, 0.53, 0.36)
SKIN_L = (0.90, 0.68, 0.50)
SKIN_D = (0.55, 0.36, 0.23)
HAIR = (0.09, 0.06, 0.05)
SLEEVE = (0.10, 0.10, 0.12)
WHITE = (0.96, 0.96, 0.98)
LIGHT = (-0.7, -0.7)   # ışık sol üstten


def shade(c, k):
    return tuple(max(0.0, min(1.0, v * k)) for v in c)


def lerp(p, q, t):
    return (p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t)


def rounded_rect(cr, x, y, w, h, r):
    r = min(r, w / 2, h / 2)
    cr.new_sub_path()
    cr.arc(x + w - r, y + r, r, -math.pi / 2, 0)
    cr.arc(x + w - r, y + h - r, r, 0, math.pi / 2)
    cr.arc(x + r, y + h - r, r, math.pi / 2, math.pi)
    cr.arc(x + r, y + r, r, math.pi, 3 * math.pi / 2)
    cr.close_path()


def ellipse(cr, cx, cy, rx, ry):
    cr.save()
    cr.translate(cx, cy)
    cr.scale(rx, ry)
    cr.new_sub_path()
    cr.arc(0, 0, 1, 0, 2 * math.pi)
    cr.restore()


def make_layout(cr, s, size, bold=False):
    layout = PangoCairo.create_layout(cr)
    fd = Pango.FontDescription.from_string("Sans Bold" if bold else "Sans")
    fd.set_absolute_size(size * Pango.SCALE)
    layout.set_font_description(fd)
    layout.set_text(s, -1)
    return layout


def draw_text(cr, s, x, y, size, color=(1, 1, 1, 1), bold=False, align="left",
              width=None, shadow=True):
    layout = make_layout(cr, s, size, bold)
    if width is not None:
        layout.set_width(int(width * Pango.SCALE))
        layout.set_ellipsize(Pango.EllipsizeMode.END)
        layout.set_alignment(Pango.Alignment.CENTER)
    w, h = layout.get_pixel_size()
    if width is None:
        if align == "center":
            x -= w / 2
        elif align == "right":
            x -= w
    if shadow:
        cr.set_source_rgba(0, 0, 0, 0.55)
        cr.move_to(x + 2, y + 2)
        PangoCairo.show_layout(cr, layout)
    cr.set_source_rgba(*color)
    cr.move_to(x, y)
    PangoCairo.show_layout(cr, layout)
    return w, h


def draw_icon(cr, surf, x, y, size, native):
    """Önceden hazırlanmış simge yüzeyini çizer (native = mantıksal boyutu)."""
    if surf is None:
        return
    cr.save()
    cr.translate(x, y)
    if size != native:
        k = size / native
        cr.scale(k, k)
    cr.set_source_surface(surf, 0, 0)
    cr.paint()
    cr.restore()


def limb(cr, p1, p2, w1, w2, col):
    """Gölgeli, uçları yuvarlak bir uzuv (kol/bacak parçası)."""
    (x1, y1), (x2, y2) = p1, p2
    dx, dy = x2 - x1, y2 - y1
    L = math.hypot(dx, dy) or 1.0
    nx, ny = -dy / L, dx / L
    lx, ly = (nx, ny) if nx * LIGHT[0] + ny * LIGHT[1] > 0 else (-nx, -ny)
    mx, my = (x1 + x2) / 2, (y1 + y2) / 2
    w = max(w1, w2) / 2
    g = cairo.LinearGradient(mx + lx * w, my + ly * w, mx - lx * w, my - ly * w)
    g.add_color_stop_rgb(0, *shade(col, 1.2))
    g.add_color_stop_rgb(0.4, *col)
    g.add_color_stop_rgb(1, *shade(col, 0.66))
    cr.set_source(g)
    cr.move_to(x1 + nx * w1 / 2, y1 + ny * w1 / 2)
    cr.line_to(x2 + nx * w2 / 2, y2 + ny * w2 / 2)
    cr.line_to(x2 - nx * w2 / 2, y2 - ny * w2 / 2)
    cr.line_to(x1 - nx * w1 / 2, y1 - ny * w1 / 2)
    cr.close_path()
    cr.new_sub_path()
    cr.arc(x1, y1, w1 / 2, 0, 2 * math.pi)
    cr.new_sub_path()
    cr.arc(x2, y2, w2 / 2, 0, 2 * math.pi)
    cr.fill()


def ik(S, T, a, b, side, cx):
    """İki parçalı kol: omuz S, el hedefi T. Dirsek dışa doğru bükülür."""
    dx, dy = T[0] - S[0], T[1] - S[1]
    d = math.hypot(dx, dy) or 1.0
    dd = max(abs(a - b) + 1.0, min(a + b - 0.5, d))
    ux, uy = dx / d, dy / d
    T = (S[0] + ux * dd, S[1] + uy * dd)
    cosA = (a * a + dd * dd - b * b) / (2 * a * dd)
    A = math.acos(max(-1.0, min(1.0, cosA)))
    base = math.atan2(uy, ux)
    e1 = (S[0] + a * math.cos(base + A), S[1] + a * math.sin(base + A))
    e2 = (S[0] + a * math.cos(base - A), S[1] + a * math.sin(base - A))
    E = e1 if (e1[0] - cx) * side > (e2[0] - cx) * side else e2
    return E, T


def load_icon(info, px):
    theme = Gtk.IconTheme.get_default()
    pb = None
    gicon = info.get_icon() if info else None
    if gicon is not None:
        try:
            ii = theme.lookup_by_gicon(gicon, px, Gtk.IconLookupFlags.FORCE_SIZE)
            if ii is not None:
                pb = ii.load_icon()
        except GLib.Error:
            pb = None
    if pb is None:
        try:
            pb = theme.load_icon("application-x-executable", px,
                                 Gtk.IconLookupFlags.FORCE_SIZE)
        except GLib.Error:
            return None
    if max(pb.get_width(), pb.get_height()) != px:
        from gi.repository import GdkPixbuf
        pb = pb.scale_simple(px, px, GdkPixbuf.InterpType.BILINEAR)
    return pb


def list_apps():
    apps = []
    for a in Gio.AppInfo.get_all():
        if not a.should_show() or a.get_id() == SELF_ID:
            continue
        apps.append(a)
    apps.sort(key=lambda a: a.get_display_name().casefold())
    return apps


class Ball:
    def __init__(self):
        self.x = self.y = self.vx = self.vy = 0.0
        self.angle = 0.0
        self.state = "held"        # held | flying
        self.scored = False
        self.bounces = 0
        self.time = 0.0
        self.min_d = 1e9
        self.app = None


class Game:
    def __init__(self, apps, scale=1, on_launch=None):
        self.apps = apps
        self.scale = scale
        self.on_launch = on_launch or (lambda app: None)
        self.icons = {}
        self.icon_px = 0
        self.size = None
        self.selected = None
        self.hover = None
        self.ball = Ball()
        self.dragging = False
        self.drag_start = (0, 0)
        self.pull = (0.0, 0.0)
        self.msg = ""
        self.msg_t = 0.0
        self.msg_color = (1, 1, 1)
        self.score = 0
        self.shots = 0
        self.particles = []
        self.swish = 0.0
        self.throw_t = 0.0
        self.throw_dir = (-0.7, -0.7)
        self.jump_t = 0.0
        self.celebrate_t = 0.0
        self.crouch = 0.0
        self.end_timer = 0.0
        self.clock = 0.0
        self.grid_open = False   # uygulama listesi açık mı
        self.grid_anim = 0.0     # 0 = kapalı, 1 = açık (kayma animasyonu)
        self.tab_rect = (0, 0, 0, 0)
        self.tab_hover = False
        self.bg_surf = None      # arka plan + pano: bir kez çizilir
        self.grid_surf = None    # uygulama listesi: sadece seçim değişince çizilir
        self.grid_key = None

    # ---------- yerleşim ----------
    def layout(self, W, H):
        if self.size == (W, H):
            return
        self.size = (W, H)
        self.W, self.H = W, H
        self.bg_surf = None
        self.grid_surf = None
        n = max(1, len(self.apps))
        m = 20
        cell_w = max(76.0, min(112.0, (W - 2 * m) / math.ceil(n / 3)))
        cols = max(1, int((W - 2 * m) // cell_w))
        cell_w = (W - 2 * m) / cols
        icon_px = int(min(48, cell_w * 0.5))
        cell_h = icon_px + 34
        self.cells = []
        for i in range(len(self.apps)):
            r, c = divmod(i, cols)
            self.cells.append((m + c * cell_w, m + r * cell_h, cell_w, cell_h))
        rows = math.ceil(len(self.apps) / cols)
        self.grid_bottom = m + rows * cell_h + 8
        if icon_px != self.icon_px:
            self.icon_px = icon_px
            self.icons = {}

        self.floor_y = H - 56
        self.man_h = max(160.0, min(250.0, H * 0.25))
        self.man_x = W * 0.70

        # pota (liste kapanıp açılınca yeri değişmesin diye listeden bağımsız)
        self.board_x = 46.0
        self.board_thick = 10.0
        self.rim_y = max(170.0, H * 0.40)
        self.rim_y = min(self.rim_y, self.floor_y - self.man_h - 60)
        self.rim_back_x = self.board_x + self.board_thick + 4
        self.rim_w = BALL_R * 2 * 1.75
        self.rim_front_x = self.rim_back_x + self.rim_w
        self.board_top = self.rim_y - 120
        self.board_bottom = self.rim_y + 30

        self.home = self.ball_home()
        if self.ball.state == "held":
            self.ball.x, self.ball.y = self.home

    # oyuncunun iskeleti – çizim ve top konumu aynı ölçüleri kullanır
    def body(self, crouch=0.0, jump=0.0, bob=0.0):
        h = self.man_h
        base = self.floor_y - jump
        hip_y = base - h * 0.47 + crouch * h * 0.07 + bob
        sh_y = hip_y - h * 0.29
        hr = h * 0.085
        head = (self.man_x - h * 0.005, sh_y - h * 0.135)
        head_top = head[1] - hr * 1.32
        return dict(h=h, base=base, hip_y=hip_y, sh_y=sh_y, hr=hr, head=head,
                    head_top=head_top)

    def ball_home(self):
        b = self.body()
        return (self.man_x - self.man_h * 0.01, b["head_top"] - BALL_R * 0.9)

    def icon(self, i):
        if i not in self.icons:
            pb = load_icon(self.apps[i], self.icon_px * self.scale)
            self.icons[i] = (Gdk.cairo_surface_create_from_pixbuf(pb, self.scale, None)
                             if pb is not None else None)
        return self.icons[i]

    def new_layer(self, w, h):
        s = cairo.ImageSurface(cairo.FORMAT_ARGB32, int(math.ceil(w * self.scale)),
                               int(math.ceil(h * self.scale)))
        s.set_device_scale(self.scale, self.scale)
        return s

    # ---------- uygulama listesi (çekmece) ----------
    def grid_offset(self):
        t = self.grid_anim
        e = 1 - (1 - t) ** 3            # yumuşak kayma
        return -(self.grid_bottom + 4) * (1 - e)

    def toggle_grid(self):
        self.grid_open = not self.grid_open
        if not self.grid_open:
            self.hover = None

    def in_tab(self, x, y):
        tx, ty, tw, th = self.tab_rect
        return tx <= x < tx + tw and ty <= y < ty + th

    # ---------- girdi ----------
    def cell_at(self, x, y):
        if self.grid_anim < 0.95:
            return None
        y -= self.grid_offset()
        for i, (cx, cy, cw, ch) in enumerate(self.cells):
            if cx <= x < cx + cw and cy <= y < cy + ch:
                return i
        return None

    def press(self, x, y):
        if self.in_tab(x, y):
            self.toggle_grid()
            return
        i = self.cell_at(x, y)
        if i is not None:
            self.selected = i
            self.say(f"{self.apps[i].get_display_name()} seçildi – şimdi basket at!", (1, .9, .4))
            return
        if self.grid_open and y < self.grid_offset() + self.grid_bottom:
            return   # liste panelinin boş yerine tıklandı
        if self.ball.state != "held":
            return
        if self.selected is None:
            self.say("Önce yukarıdaki oktan bir uygulama seç!", (1, .6, .6))
            return
        self.dragging = True
        self.drag_start = (x, y)
        self.pull = (0.0, 0.0)

    def motion(self, x, y):
        self.hover = self.cell_at(x, y)
        self.tab_hover = self.in_tab(x, y)
        if self.dragging:
            px, py = x - self.drag_start[0], y - self.drag_start[1]
            d = math.hypot(px, py)
            if d > MAX_PULL:
                px, py = px / d * MAX_PULL, py / d * MAX_PULL
            self.pull = (px, py)

    def release(self, x, y):
        if not self.dragging:
            return
        self.motion(x, y)
        self.dragging = False
        px, py = self.pull
        self.pull = (0.0, 0.0)
        if math.hypot(px, py) < 15:
            return
        self.throw(-px * POWER, -py * POWER)

    def throw(self, vx, vy):
        b = self.ball
        b.state = "flying"
        b.vx, b.vy = vx, vy
        b.scored = False
        b.bounces = 0
        b.time = 0.0
        b.min_d = 1e9
        b.app = self.selected
        self.shots += 1
        sp = math.hypot(vx, vy) or 1
        self.throw_dir = (vx / sp, vy / sp)
        self.throw_t = 0.55
        self.jump_t = JUMP_TIME
        self.end_timer = 0.0

    def recall(self):
        """Space: topu oyuncunun eline geri getir."""
        self.dragging = False
        self.pull = (0.0, 0.0)
        if self.ball.state == "held" or self.ball.scored:
            return
        self.reset_ball()
        self.end_timer = 0.0
        self.say("Top geri geldi!", (.6, .85, 1), 1.2)

    def say(self, text, color=(1, 1, 1), t=2.2):
        self.msg, self.msg_color, self.msg_t = text, color, t

    # ---------- fizik ----------
    def held_pos(self):
        hx, hy = self.home
        bob = 0.0
        drop = self.crouch * self.man_h * 0.07
        return hx + self.pull[0] * 0.12, hy + self.pull[1] * 0.12 + bob + drop

    def collide_segment(self, x1, y1, x2, y2, e, pad=0.0):
        b = self.ball
        dx, dy = x2 - x1, y2 - y1
        L2 = dx * dx + dy * dy
        t = 0.0 if L2 == 0 else max(0.0, min(1.0, ((b.x - x1) * dx + (b.y - y1) * dy) / L2))
        qx, qy = x1 + t * dx, y1 + t * dy
        ex, ey = b.x - qx, b.y - qy
        d = math.hypot(ex, ey)
        lim = BALL_R + pad
        if d >= lim:
            return False
        if d < 1e-6:
            ex, ey, d = 0.0, -1.0, 1.0
        nx, ny = ex / d, ey / d
        b.x, b.y = qx + nx * lim, qy + ny * lim
        vn = b.vx * nx + b.vy * ny
        if vn < 0:
            b.vx -= (1 + e) * vn * nx
            b.vy -= (1 + e) * vn * ny
            b.vx *= 0.96
            b.vy *= 0.96
        return True

    def physics(self, dt):
        b = self.ball
        b.vy += GRAVITY * dt
        py = b.y
        b.x += b.vx * dt
        b.y += b.vy * dt
        b.angle += b.vx * dt / BALL_R

        rim_cx = (self.rim_back_x + self.rim_front_x) / 2
        b.min_d = min(b.min_d, math.hypot(b.x - rim_cx, b.y - self.rim_y))

        if (not b.scored and b.vy > 0 and py < self.rim_y <= b.y
                and self.rim_back_x + 4 < b.x < self.rim_front_x - 4):
            self.on_score()

        edge = self.board_x + self.board_thick
        self.collide_segment(edge, self.board_top, edge, self.board_bottom, 0.65)
        self.collide_segment(self.board_x, self.board_top, edge, self.board_top, 0.5)
        for rx in (self.rim_front_x, self.rim_back_x):
            self.collide_segment(rx, self.rim_y, rx, self.rim_y, 0.5, pad=3)

        if b.y + BALL_R > self.floor_y:
            b.y = self.floor_y - BALL_R
            if b.vy > 0:
                if b.vy > 120:
                    b.bounces += 1
                b.vy = -b.vy * 0.62
                b.vx *= 0.85
        if b.x - BALL_R < 0:
            b.x = BALL_R
            b.vx = abs(b.vx) * 0.6
        if b.x + BALL_R > self.W:
            b.x = self.W - BALL_R
            b.vx = -abs(b.vx) * 0.6

    def on_score(self):
        b = self.ball
        b.scored = True
        self.score += 1
        self.swish = 1.0
        self.end_timer = 1.1
        self.celebrate_t = CELEBRATE_TIME
        name = self.apps[b.app].get_display_name() if b.app is not None else ""
        self.say(f"SAYI! {name} açılıyor…", (.5, 1, .5), 2.5)
        cx = (self.rim_back_x + self.rim_front_x) / 2
        for _ in range(80):
            a = random.uniform(-math.pi, 0)
            s = random.uniform(150, 650)
            self.particles.append(dict(
                x=cx, y=self.rim_y, vx=math.cos(a) * s, vy=math.sin(a) * s,
                life=random.uniform(0.8, 1.6), c=random.choice(CONFETTI),
                s=random.uniform(3, 7)))

    def reset_ball(self):
        self.ball = Ball()
        self.ball.x, self.ball.y = self.home

    def update(self, dt):
        if self.size is None:      # henüz ekran ölçülmedi
            return
        self.clock += dt
        self.msg_t = max(0.0, self.msg_t - dt)
        self.throw_t = max(0.0, self.throw_t - dt)
        self.jump_t = max(0.0, self.jump_t - dt)
        self.celebrate_t = max(0.0, self.celebrate_t - dt)
        self.swish = max(0.0, self.swish - dt * 1.5)
        target = 1.0 if self.grid_open else 0.0
        step = dt * 4.0
        if self.grid_anim < target:
            self.grid_anim = min(target, self.grid_anim + step)
        else:
            self.grid_anim = max(target, self.grid_anim - step)
        want = min(1.0, math.hypot(*self.pull) / MAX_PULL) if self.dragging else 0.0
        self.crouch += (want - self.crouch) * min(1.0, dt * 14)

        b = self.ball
        if b.state == "held":
            b.x, b.y = self.held_pos()
        else:
            steps = 6
            for _ in range(steps):
                self.physics(dt / steps)
            b.time += dt
            if b.scored:
                self.end_timer -= dt
                if self.end_timer <= 0:
                    app = self.apps[b.app] if b.app is not None else None
                    self.reset_ball()
                    if app is not None:
                        self.on_launch(app)
            elif self.end_timer > 0:
                self.end_timer -= dt
                if self.end_timer <= 0:
                    self.reset_ball()
            elif b.bounces >= 2 or b.time > 5:
                if b.min_d < 70:
                    self.say("Az kaldı! Bir daha dene", (1, .75, .3))
                else:
                    self.say("Olmadı! Tekrar dene", (1, .6, .6))
                self.end_timer = 0.7

        alive = []
        for p in self.particles:
            p["vy"] += 900 * dt
            p["x"] += p["vx"] * dt
            p["y"] += p["vy"] * dt
            p["life"] -= dt
            if p["life"] > 0:
                alive.append(p)
        self.particles = alive

    def busy(self):
        """Ekranda hareket eden bir şey var mı? Yoksa çizimi durdurup pil harcamayız."""
        want = min(1.0, math.hypot(*self.pull) / MAX_PULL) if self.dragging else 0.0
        target = 1.0 if self.grid_open else 0.0
        return (self.ball.state != "held" or self.dragging or self.msg_t > 0
                or self.throw_t > 0 or self.jump_t > 0 or self.celebrate_t > 0
                or self.swish > 0 or bool(self.particles) or self.grid_anim != target
                or abs(self.crouch - want) > 0.002)

    def set_apps(self, apps):
        """Uygulama yüklenince/silinince listeyi yenile."""
        name = self.apps[self.selected].get_id() if self.selected is not None else None
        self.apps = apps
        self.icons = {}
        self.size = None
        self.selected = next((i for i, a in enumerate(apps) if a.get_id() == name), None)
        self.hover = None

    # ---------- çizim ----------
    def draw(self, cr):
        if self.bg_surf is None:
            self.bg_surf = self.new_layer(self.W, self.H)
            c = cairo.Context(self.bg_surf)
            self.draw_background(c)
            self.draw_board(c)
        key = (self.hover, self.selected)
        if self.grid_anim > 0 and (self.grid_surf is None or self.grid_key != key):
            self.grid_surf = self.new_layer(self.W, self.grid_bottom)
            self.draw_grid(cairo.Context(self.grid_surf))
            self.grid_key = key

        cr.set_operator(cairo.OPERATOR_SOURCE)
        cr.set_source_surface(self.bg_surf, 0, 0)
        cr.paint()
        cr.set_operator(cairo.OPERATOR_OVER)
        self.draw_player(cr)
        self.draw_aim(cr)
        self.draw_ball(cr)
        self.draw_rim(cr)
        self.draw_particles(cr)
        off = self.grid_offset()
        if self.grid_anim > 0:
            cr.save()
            cr.translate(0, off)
            cr.set_source_surface(self.grid_surf, 0, 0)
            cr.rectangle(0, 0, self.W, self.grid_bottom)
            cr.fill()
            cr.restore()
        self.draw_tab(cr, off)
        self.draw_ui(cr, off)

    def draw_background(self, cr):
        W, H, fy = self.W, self.H, self.floor_y
        g = cairo.LinearGradient(0, 0, 0, fy)
        g.add_color_stop_rgb(0, 0.07, 0.08, 0.20)
        g.add_color_stop_rgb(1, 0.22, 0.16, 0.38)
        cr.set_source(g)
        cr.rectangle(0, 0, W, fy)
        cr.fill()
        for i in range(6):
            x = W * (i + 0.5) / 6
            rg = cairo.RadialGradient(x, 120, 0, x, 120, 300)
            rg.add_color_stop_rgba(0, 1, 1, 0.9, 0.08)
            rg.add_color_stop_rgba(1, 1, 1, 0.9, 0)
            cr.set_source(rg)
            cr.rectangle(0, 0, W, fy)
            cr.fill()
        cr.set_source_rgb(0.78, 0.52, 0.29)
        cr.rectangle(0, fy, W, H - fy)
        cr.fill()
        cr.set_source_rgba(0.45, 0.27, 0.12, 0.35)
        cr.set_line_width(1)
        for i in range(0, int(W), 90):
            cr.move_to(i + (20 if (i // 90) % 2 else 0), fy)
            cr.line_to(i + (20 if (i // 90) % 2 else 0), H)
        cr.move_to(0, fy + (H - fy) / 2)
        cr.line_to(W, fy + (H - fy) / 2)
        cr.stroke()
        cr.set_source_rgba(1, 1, 1, 0.8)
        cr.set_line_width(4)
        cr.move_to(0, fy + 2)
        cr.line_to(W, fy + 2)
        cr.stroke()

    def draw_board(self, cr):
        bx, t, bt, bb = self.board_x, self.board_thick, self.board_top, self.board_bottom
        cr.set_source_rgb(0.45, 0.47, 0.52)
        cr.rectangle(14, bt + 40, 14, self.floor_y - bt - 40)
        cr.fill()
        cr.rectangle(14, bt + 50, bx - 14, 10)
        cr.fill()
        cr.set_source_rgb(0.3, 0.32, 0.36)
        cr.rectangle(4, self.floor_y - 10, 34, 10)
        cr.fill()
        cr.set_source_rgb(0.95, 0.95, 0.97)
        rounded_rect(cr, bx - 6, bt, t + 6, bb - bt, 3)
        cr.fill()
        cr.set_source_rgb(0.85, 0.2, 0.15)
        cr.rectangle(bx - 6, self.rim_y - 50, t + 6, 50)
        cr.fill()
        cr.set_source_rgb(0.2, 0.2, 0.25)
        cr.set_line_width(2)
        rounded_rect(cr, bx - 6, bt, t + 6, bb - bt, 3)
        cr.stroke()

    def draw_rim(self, cr):
        x1, x2, ry = self.rim_back_x, self.rim_front_x, self.rim_y
        sw = math.sin(self.clock * 25) * 10 * self.swish
        depth = 60 + 15 * self.swish
        cr.set_source_rgba(1, 1, 1, 0.85)
        cr.set_line_width(1.6)
        n = 6
        bl = x1 + self.rim_w * 0.2 + sw
        br = x2 - self.rim_w * 0.2 + sw
        for i in range(n + 1):
            cr.move_to(x1 + (x2 - x1) * i / n, ry)
            cr.line_to(bl + (br - bl) * i / n, ry + depth)
        for i in range(n):
            cr.move_to(x1 + (x2 - x1) * i / n, ry)
            cr.line_to(bl + (br - bl) * (i + 1) / n, ry + depth)
            cr.move_to(x1 + (x2 - x1) * (i + 1) / n, ry)
            cr.line_to(bl + (br - bl) * i / n, ry + depth)
        cr.stroke()
        ellipse(cr, (x1 + x2) / 2, ry, self.rim_w / 2, 7)
        cr.set_source_rgb(0.95, 0.35, 0.1)
        cr.set_line_width(5)
        cr.stroke()

    # ---------- oyuncu ----------
    def player_pose(self):
        h = self.man_h
        jump = 0.0
        if self.jump_t > 0:
            p = 1 - self.jump_t / JUMP_TIME
            jump = math.sin(math.pi * p) * h * 0.20
        if self.celebrate_t > 0:
            jump = max(jump, abs(math.sin(self.celebrate_t * 8)) * h * 0.08)
        bob = 0.0
        return self.body(self.crouch, jump, bob), jump

    def draw_player(self, cr):
        P, jump = self.player_pose()
        h, fx = P["h"], self.man_x
        base, hip_y, sh_y = P["base"], P["hip_y"], P["sh_y"]
        c = self.crouch

        # yerdeki gölge
        k = max(0.4, 1 - jump / (h * 0.4))
        cr.set_source_rgba(0, 0, 0, 0.35 * k)
        ellipse(cr, fx, self.floor_y + 2, h * 0.2 * k, h * 0.028 * k)
        cr.fill()

        # bacaklar, çoraplar, ayakkabılar
        legs = []
        for s in (-1, 1):
            hip = (fx + s * h * 0.06, hip_y)
            knee = (fx + s * (h * 0.085 + c * h * 0.04), base - h * 0.235 + c * h * 0.03)
            ankle = (fx + s * h * 0.095, base - h * 0.035)
            legs.append((hip, knee, ankle))
            limb(cr, hip, knee, h * 0.088, h * 0.068, SKIN)
            limb(cr, knee, ankle, h * 0.066, h * 0.048, SKIN)
            sock_top = lerp(ankle, knee, 0.5)
            limb(cr, sock_top, ankle, h * 0.058, h * 0.052, WHITE)
            limb(cr, lerp(sock_top, ankle, 0.10), lerp(sock_top, ankle, 0.20),
                 h * 0.059, h * 0.058, TEAM)
            limb(cr, lerp(sock_top, ankle, 0.27), lerp(sock_top, ankle, 0.33),
                 h * 0.058, h * 0.058, TRIM)
            self.draw_shoe(cr, ankle[0], base, s, h)

        self.draw_shorts(cr, fx, h, hip_y, legs)

        # boyun ve göğüs (formanın altında kalan ten)
        hx, hy = P["head"]
        hr = P["hr"]
        top = sh_y - h * 0.015
        limb(cr, (fx, top + h * 0.03), (hx, hy + hr * 0.6), h * 0.06, h * 0.052, SKIN)
        cr.set_source_rgb(*SKIN)
        ellipse(cr, fx, top + h * 0.02, h * 0.055, h * 0.035)
        cr.fill()

        self.draw_jersey(cr, fx, h, top, sh_y, hip_y)

        # kollar
        a, bl = h * 0.19, h * 0.18
        targets = self.hand_targets(fx, h, sh_y, hip_y)
        for s in (-1, 1):
            S = (fx + s * h * 0.105, sh_y + h * 0.025)
            E, T = ik(S, targets[s], a, bl, s, fx)
            col = SLEEVE if s < 0 else SKIN      # sol kolda siyah kolluk
            cr.set_source_rgb(*shade(col, 1.05))
            cr.arc(S[0], S[1], h * 0.042, 0, 2 * math.pi)
            cr.fill()
            limb(cr, S, E, h * 0.072, h * 0.056, col)
            limb(cr, E, T, h * 0.056, h * 0.046, col)
            band = TRIM if s < 0 else TEAM
            limb(cr, lerp(E, T, 0.74), lerp(E, T, 0.92), h * 0.054, h * 0.052, band)
            g = cairo.RadialGradient(T[0] - h * 0.01, T[1] - h * 0.01, 0, T[0], T[1], h * 0.036)
            g.add_color_stop_rgb(0, *SKIN_L)
            g.add_color_stop_rgb(1, *SKIN_D)
            cr.set_source(g)
            cr.arc(T[0], T[1], h * 0.034, 0, 2 * math.pi)
            cr.fill()

        self.draw_head(cr, hx, hy, hr)

    def hand_targets(self, fx, h, sh_y, hip_y):
        b = self.ball
        t = {}
        for s in (-1, 1):
            S = (fx + s * h * 0.105, sh_y + h * 0.025)
            if self.celebrate_t > 0:
                wave = math.sin(self.celebrate_t * 8 + s) * h * 0.03
                t[s] = (fx + s * h * 0.26, sh_y - h * 0.30 + wave)
            elif b.state == "held":
                t[s] = (b.x + s * BALL_R * 0.88, b.y + BALL_R * 0.45)
            elif self.throw_t > 0:
                dx, dy = self.throw_dir
                r = h * 0.36
                t[s] = (S[0] + dx * r + s * h * 0.02, S[1] + dy * r)
            else:
                t[s] = (fx + s * h * 0.16, hip_y + h * 0.03)
        return t

    def draw_shoe(self, cr, ax, sole_y, s, h):
        cr.save()
        cr.translate(ax, sole_y)
        cr.scale(s, 1)      # burun dışa baksın
        # üst kısım (bilekli basket ayakkabısı)
        cr.move_to(-0.05 * h, -0.02 * h)
        cr.line_to(-0.052 * h, -0.098 * h)
        cr.curve_to(-0.03 * h, -0.105 * h, 0.0, -0.105 * h, 0.018 * h, -0.098 * h)
        cr.line_to(0.032 * h, -0.062 * h)
        cr.curve_to(0.06 * h, -0.058 * h, 0.09 * h, -0.045 * h, 0.088 * h, -0.02 * h)
        cr.close_path()
        g = cairo.LinearGradient(0, -0.1 * h, 0, 0)
        g.add_color_stop_rgb(0, 0.22, 0.22, 0.25)
        g.add_color_stop_rgb(1, 0.06, 0.06, 0.07)
        cr.set_source(g)
        cr.fill()
        # kırmızı şerit
        cr.set_source_rgb(*TEAM)
        cr.set_line_width(0.014 * h)
        cr.move_to(-0.046 * h, -0.035 * h)
        cr.curve_to(-0.01 * h, -0.035 * h, 0.03 * h, -0.05 * h, 0.07 * h, -0.044 * h)
        cr.stroke()
        # yaka
        cr.set_source_rgb(*TRIM)
        cr.set_line_width(0.008 * h)
        cr.move_to(-0.05 * h, -0.096 * h)
        cr.line_to(0.016 * h, -0.096 * h)
        cr.stroke()
        # bağcıklar
        cr.set_source_rgb(*WHITE)
        cr.set_line_width(0.006 * h)
        for i in range(3):
            x = 0.012 * h + i * 0.011 * h
            y = -0.078 * h + i * 0.009 * h
            cr.move_to(x - 0.007 * h, y)
            cr.line_to(x + 0.007 * h, y + 0.004 * h)
        cr.stroke()
        # taban
        cr.set_source_rgb(*WHITE)
        rounded_rect(cr, -0.055 * h, -0.022 * h, 0.148 * h, 0.022 * h, 0.008 * h)
        cr.fill()
        cr.set_source_rgb(0.6, 0.6, 0.65)
        cr.set_line_width(1)
        cr.move_to(-0.05 * h, -0.006 * h)
        cr.line_to(0.088 * h, -0.006 * h)
        cr.stroke()
        cr.restore()

    def draw_shorts(self, cr, fx, h, hip_y, legs):
        wy = hip_y - h * 0.04
        (hipL, kneeL, _), (hipR, kneeR, _) = legs
        hemL = lerp(hipL, kneeL, 0.72)
        hemR = lerp(hipR, kneeR, 0.72)
        hw = h * 0.07
        crotch = (fx, hip_y + h * 0.08)
        pts = [(fx - h * 0.125, wy), (hemL[0] - hw - h * 0.012, hemL[1]),
               (hemL[0] + hw, hemL[1] + h * 0.006), crotch,
               (hemR[0] - hw, hemR[1] + h * 0.006), (hemR[0] + hw + h * 0.012, hemR[1]),
               (fx + h * 0.125, wy)]
        cr.move_to(*pts[0])
        for p in pts[1:]:
            cr.line_to(*p)
        cr.close_path()
        g = cairo.LinearGradient(fx - h * 0.14, 0, fx + h * 0.14, 0)
        g.add_color_stop_rgb(0, *shade(TEAM, 0.8))
        g.add_color_stop_rgb(0.35, *shade(TEAM, 1.1))
        g.add_color_stop_rgb(1, *TEAM_D)
        cr.set_source(g)
        cr.fill()
        # yan şeritler ve paça
        cr.set_source_rgb(*TRIM)
        cr.set_line_width(h * 0.016)
        cr.move_to(fx - h * 0.12, wy + h * 0.03)
        cr.line_to(pts[1][0] + h * 0.008, pts[1][1] - h * 0.004)
        cr.move_to(fx + h * 0.12, wy + h * 0.03)
        cr.line_to(pts[5][0] - h * 0.008, pts[5][1] - h * 0.004)
        cr.stroke()
        cr.set_source_rgb(*WHITE)
        cr.set_line_width(h * 0.008)
        cr.move_to(*pts[1])
        cr.line_to(*pts[2])
        cr.move_to(*pts[4])
        cr.line_to(*pts[5])
        cr.stroke()
        # bel lastiği
        cr.set_source_rgb(*TEAM_D)
        rounded_rect(cr, fx - h * 0.125, wy - h * 0.005, h * 0.25, h * 0.032, h * 0.01)
        cr.fill()
        cr.set_source_rgb(*TRIM)
        cr.set_line_width(h * 0.005)
        cr.move_to(fx - h * 0.125, wy + h * 0.024)
        cr.line_to(fx + h * 0.125, wy + h * 0.024)
        cr.stroke()

    def jersey_path(self, cr, fx, h, top, sh_y, hip_y):
        cr.move_to(fx - h * 0.05, top)
        cr.line_to(fx - h * 0.095, top + h * 0.004)
        cr.curve_to(fx - h * 0.098, sh_y + h * 0.06, fx - h * 0.128, sh_y + h * 0.10,
                    fx - h * 0.12, sh_y + h * 0.125)
        cr.line_to(fx - h * 0.112, hip_y - h * 0.02)
        cr.line_to(fx + h * 0.112, hip_y - h * 0.02)
        cr.line_to(fx + h * 0.12, sh_y + h * 0.125)
        cr.curve_to(fx + h * 0.128, sh_y + h * 0.10, fx + h * 0.098, sh_y + h * 0.06,
                    fx + h * 0.095, top + h * 0.004)
        cr.line_to(fx + h * 0.05, top)
        cr.curve_to(fx + h * 0.035, top + h * 0.065, fx - h * 0.035, top + h * 0.065,
                    fx - h * 0.05, top)
        cr.close_path()

    def draw_jersey(self, cr, fx, h, top, sh_y, hip_y):
        self.jersey_path(cr, fx, h, top, sh_y, hip_y)
        g = cairo.LinearGradient(fx - h * 0.13, 0, fx + h * 0.13, 0)
        g.add_color_stop_rgb(0, *shade(TEAM, 0.85))
        g.add_color_stop_rgb(0.3, *shade(TEAM, 1.15))
        g.add_color_stop_rgb(1, *TEAM_D)
        cr.set_source(g)
        cr.fill()
        # yaka ve kol ağzı şeritleri
        cr.set_source_rgb(*TRIM)
        cr.set_line_width(h * 0.012)
        cr.move_to(fx + h * 0.05, top)
        cr.curve_to(fx + h * 0.035, top + h * 0.065, fx - h * 0.035, top + h * 0.065,
                    fx - h * 0.05, top)
        cr.move_to(fx - h * 0.095, top + h * 0.004)
        cr.curve_to(fx - h * 0.098, sh_y + h * 0.06, fx - h * 0.128, sh_y + h * 0.10,
                    fx - h * 0.12, sh_y + h * 0.125)
        cr.move_to(fx + h * 0.095, top + h * 0.004)
        cr.curve_to(fx + h * 0.098, sh_y + h * 0.06, fx + h * 0.128, sh_y + h * 0.10,
                    fx + h * 0.12, sh_y + h * 0.125)
        cr.stroke()
        # isim ve numara
        lay = make_layout(cr, PLAYER_NAME, h * 0.034, True)
        w, _ = lay.get_pixel_size()
        cr.set_source_rgb(*WHITE)
        cr.move_to(fx - w / 2, top + h * 0.06)
        PangoCairo.show_layout(cr, lay)
        lay = make_layout(cr, PLAYER_NUM, h * 0.12, True)
        w, _ = lay.get_pixel_size()
        cr.move_to(fx - w / 2, top + h * 0.085)
        PangoCairo.layout_path(cr, lay)
        cr.set_source_rgb(*TRIM)
        cr.set_line_width(h * 0.014)
        cr.stroke_preserve()
        cr.set_source_rgb(*WHITE)
        cr.fill()

    def draw_head(self, cr, cx, cy, hr):
        sx = -hr * 0.1      # yüz hafif sola (potaya) bakıyor
        # kulaklar
        for s in (-1, 1):
            cr.set_source_rgb(*SKIN_D)
            ellipse(cr, cx + s * hr * 0.92, cy + hr * 0.1, hr * 0.17, hr * 0.26)
            cr.fill()
        # kafa
        g = cairo.RadialGradient(cx - hr * 0.35, cy - hr * 0.35, hr * 0.1, cx, cy, hr * 1.1)
        g.add_color_stop_rgb(0, *SKIN_L)
        g.add_color_stop_rgb(0.6, *SKIN)
        g.add_color_stop_rgb(1, *SKIN_D)
        cr.set_source(g)
        ellipse(cr, cx, cy, hr * 0.9, hr * 1.05)
        cr.fill()
        # düz üst (flat-top) saç
        cr.move_to(cx - hr * 0.9, cy - hr * 0.2)
        cr.line_to(cx - hr * 0.9, cy - hr * 1.0)
        cr.curve_to(cx - hr * 0.88, cy - hr * 1.25, cx - hr * 0.75, cy - hr * 1.32,
                    cx - hr * 0.55, cy - hr * 1.32)
        cr.line_to(cx + hr * 0.55, cy - hr * 1.32)
        cr.curve_to(cx + hr * 0.75, cy - hr * 1.32, cx + hr * 0.88, cy - hr * 1.25,
                    cx + hr * 0.9, cy - hr * 1.0)
        cr.line_to(cx + hr * 0.9, cy - hr * 0.2)
        cr.curve_to(cx + hr * 0.75, cy - hr * 0.7, cx - hr * 0.75, cy - hr * 0.7,
                    cx - hr * 0.9, cy - hr * 0.2)
        cr.close_path()
        g = cairo.LinearGradient(0, cy - hr * 1.32, 0, cy - hr * 0.2)
        g.add_color_stop_rgb(0, 0.2, 0.14, 0.1)
        g.add_color_stop_rgb(1, *HAIR)
        cr.set_source(g)
        cr.fill()
        # saç bandı
        cr.save()
        ellipse(cr, cx, cy, hr * 0.93, hr * 1.4)
        cr.clip()
        cr.set_source_rgb(*TEAM)
        cr.rectangle(cx - hr, cy - hr * 0.66, hr * 2, hr * 0.26)
        cr.fill()
        cr.set_source_rgb(*TRIM)
        cr.rectangle(cx - hr, cy - hr * 0.66, hr * 2, hr * 0.05)
        cr.rectangle(cx - hr, cy - hr * 0.45, hr * 2, hr * 0.05)
        cr.fill()
        cr.restore()
        # güneş gözlüğü
        cr.set_source_rgb(0.05, 0.05, 0.06)
        cr.set_line_width(hr * 0.08)
        cr.move_to(cx - hr * 0.9, cy - hr * 0.12)
        cr.line_to(cx + hr * 0.9, cy - hr * 0.12)
        cr.stroke()
        for lx in (cx + sx - hr * 0.36, cx + sx + hr * 0.30):
            rounded_rect(cr, lx - hr * 0.29, cy - hr * 0.28, hr * 0.58, hr * 0.34, hr * 0.12)
            g = cairo.LinearGradient(lx - hr * 0.3, cy - hr * 0.28, lx + hr * 0.3, cy + hr * 0.06)
            g.add_color_stop_rgb(0, 0.25, 0.15, 0.45)
            g.add_color_stop_rgb(0.5, 0.05, 0.05, 0.1)
            g.add_color_stop_rgb(1, 0.1, 0.3, 0.45)
            cr.set_source(g)
            cr.fill()
            cr.set_source_rgba(1, 1, 1, 0.7)
            cr.set_line_width(hr * 0.05)
            cr.move_to(lx - hr * 0.16, cy - hr * 0.2)
            cr.line_to(lx - hr * 0.04, cy - hr * 0.08)
            cr.stroke()
        # burun
        cr.set_source_rgba(*SKIN_D, 0.8)
        cr.set_line_width(hr * 0.06)
        cr.move_to(cx + sx - hr * 0.02, cy + hr * 0.05)
        cr.curve_to(cx + sx - hr * 0.14, cy + hr * 0.22, cx + sx - hr * 0.1, cy + hr * 0.28,
                    cx + sx + hr * 0.04, cy + hr * 0.27)
        cr.stroke()
        # kendinden emin gülümseme
        cr.set_source_rgb(0.25, 0.1, 0.08)
        cr.set_line_width(hr * 0.08)
        cr.move_to(cx + sx - hr * 0.34, cy + hr * 0.5)
        cr.curve_to(cx + sx - hr * 0.12, cy + hr * 0.62, cx + sx + hr * 0.12, cy + hr * 0.58,
                    cx + sx + hr * 0.26, cy + hr * 0.4)
        cr.stroke()
        # keçi sakal
        cr.set_source_rgb(*HAIR)
        ellipse(cr, cx + sx - hr * 0.02, cy + hr * 0.84, hr * 0.14, hr * 0.09)
        cr.fill()

    def draw_ball(self, cr):
        b = self.ball
        r = BALL_R
        cr.save()
        cr.translate(b.x, b.y)
        cr.set_source_rgba(0, 0, 0, 0.25)
        cr.arc(2, 3, r, 0, 2 * math.pi)
        cr.fill()
        g = cairo.RadialGradient(-r * 0.35, -r * 0.35, r * 0.1, 0, 0, r)
        g.add_color_stop_rgb(0, 1.0, 0.65, 0.3)
        g.add_color_stop_rgb(1, 0.82, 0.38, 0.08)
        cr.set_source(g)
        cr.arc(0, 0, r, 0, 2 * math.pi)
        cr.fill()
        cr.save()
        cr.rotate(b.angle)
        cr.set_source_rgb(0.25, 0.12, 0.05)
        cr.set_line_width(1.8)
        cr.arc(0, 0, r, 0, 2 * math.pi)
        cr.stroke()
        cr.move_to(-r, 0)
        cr.line_to(r, 0)
        cr.move_to(0, -r)
        cr.line_to(0, r)
        cr.stroke()
        cr.arc(-r * 1.25, 0, r * 0.85, -0.85, 0.85)
        cr.stroke()
        cr.arc(r * 1.25, 0, r * 0.85, math.pi - 0.85, math.pi + 0.85)
        cr.stroke()
        cr.restore()
        app = b.app if b.state == "flying" else self.selected
        if app is not None:
            cr.set_source_rgba(1, 1, 1, 0.92)
            cr.arc(0, 0, r * 0.68, 0, 2 * math.pi)
            cr.fill()
            s = r * 1.05
            draw_icon(cr, self.icon(app), -s / 2, -s / 2, s, self.icon_px)
        cr.restore()

    def draw_aim(self, cr):
        if not self.dragging:
            return
        px, py = self.pull
        if math.hypot(px, py) < 15:
            return
        b = self.ball
        vx, vy = -px * POWER, -py * POWER
        for i in range(1, 11):
            t = HINT_TIME * i / 10
            x = b.x + vx * t
            y = b.y + vy * t + 0.5 * GRAVITY * t * t
            cr.set_source_rgba(1, 1, 1, 0.9 - i * 0.075)
            cr.arc(x, y, 5 - i * 0.3, 0, 2 * math.pi)
            cr.fill()
        p = math.hypot(px, py) / MAX_PULL
        x0, y0 = self.man_x + self.man_h * 0.32, self.floor_y - self.man_h * 0.9
        cr.set_source_rgba(0, 0, 0, 0.4)
        rounded_rect(cr, x0, y0, 16, self.man_h * 0.7, 6)
        cr.fill()
        hh = self.man_h * 0.7 * p
        cr.set_source_rgb(0.3 + 0.7 * p, 1 - 0.6 * p, 0.3)
        rounded_rect(cr, x0, y0 + self.man_h * 0.7 - hh, 16, hh, 6)
        cr.fill()

    def draw_particles(self, cr):
        for p in self.particles:
            cr.set_source_rgba(*p["c"], min(1.0, p["life"]))
            cr.rectangle(p["x"], p["y"], p["s"], p["s"])
            cr.fill()

    def draw_grid(self, cr):
        cr.set_source_rgba(0.04, 0.04, 0.10, 0.88)
        rounded_rect(cr, 10, -20, self.W - 20, self.grid_bottom + 18, 16)
        cr.fill()
        for i, (x, y, w, h) in enumerate(self.cells):
            if i == self.selected:
                cr.set_source_rgba(1, 0.8, 0.2, 0.45)
                rounded_rect(cr, x + 3, y + 3, w - 6, h - 6, 10)
                cr.fill()
                cr.set_source_rgb(1, 0.85, 0.3)
                cr.set_line_width(2)
                rounded_rect(cr, x + 3, y + 3, w - 6, h - 6, 10)
                cr.stroke()
            elif i == self.hover:
                cr.set_source_rgba(1, 1, 1, 0.15)
                rounded_rect(cr, x + 3, y + 3, w - 6, h - 6, 10)
                cr.fill()
            s = self.icon_px
            draw_icon(cr, self.icon(i), x + (w - s) / 2, y + 6, s, s)
            draw_text(cr, self.apps[i].get_display_name(), x + 4, y + s + 10, 11,
                      (1, 1, 1, 0.95), width=w - 8, shadow=False)

    def draw_tab(self, cr, off):
        tw, th = 190.0, 36.0
        tx = self.W / 2 - tw / 2
        ty = max(0.0, off + self.grid_bottom + 4)
        self.tab_rect = (tx, ty - 6, tw, th + 6)
        glow = 0.0
        if self.selected is None and not self.grid_open:
            glow = 0.8    # henüz seçim yoksa sekme dikkat çeksin
        base = 0.25 if self.tab_hover else 0.12
        cr.set_source_rgba(0.04, 0.04, 0.10, 0.88)
        rounded_rect(cr, tx, ty - 16, tw, th + 16, 14)
        cr.fill()
        cr.set_source_rgba(1, 0.85, 0.3, base + glow * 0.5)
        cr.set_line_width(2)
        rounded_rect(cr, tx, ty - 16, tw, th + 16, 14)
        cr.stroke()
        # ok
        ax, ay = tx + 26, ty + th / 2 - 2
        cr.set_source_rgb(1, 0.85, 0.3)
        if self.grid_open:
            cr.move_to(ax - 8, ay + 4)
            cr.line_to(ax, ay - 5)
            cr.line_to(ax + 8, ay + 4)
        else:
            cr.move_to(ax - 8, ay - 4)
            cr.line_to(ax, ay + 5)
            cr.line_to(ax + 8, ay - 4)
        cr.set_line_width(3.5)
        cr.set_line_cap(cairo.LINE_CAP_ROUND)
        cr.set_line_join(cairo.LINE_JOIN_ROUND)
        cr.stroke()
        label = "Kapat" if self.grid_open else "Uygulamalar"
        draw_text(cr, label, tx + 44, ty + 7, 16, (1, 1, 1, 1), True, shadow=False)

    def draw_ui(self, cr, off):
        W, H = self.W, self.H
        top = max(0.0, off + self.grid_bottom) + 56
        if self.msg_t > 0:
            a = min(1.0, self.msg_t * 2)
            draw_text(cr, self.msg, W / 2, top, 30, (*self.msg_color, a), True, "center")
        elif self.selected is None and not self.grid_open:
            draw_text(cr, "Yukarıdaki oka tıkla ve bir uygulama seç!", W / 2, top, 28,
                      (1, 1, 1, 0.9), True, "center")
        if self.selected is not None and self.ball.state == "held":
            name = self.apps[self.selected].get_display_name()
            draw_text(cr, name, self.ball.x, self.ball.y - BALL_R - 34, 18,
                      (1, .9, .4, 1), True, "center")
        bottom = self.floor_y + (H - self.floor_y) / 2 - 10
        help_text = "Topu fareyle geri çek, bırak ve at!  ·  Space: topu geri al  ·  Tab: uygulamalar"
        if "--masaustu" not in sys.argv:
            help_text += "  ·  Çıkış: Esc"
        draw_text(cr, help_text, 60, bottom, 15, (1, 1, 1, 0.9))
        draw_text(cr, f"Sayı: {self.score}   Atış: {self.shots}", W - 30, bottom, 17,
                  (1, 1, 1, 1), True, "right")




DESKTOP_MODE = "--masaustu" in sys.argv


class Window(Gtk.Window):
    def __init__(self, app):
        super().__init__(application=app, title="Basket Ekranı")
        self.set_default_size(1400, 900)
        self.area = Gtk.DrawingArea()
        self.area.set_can_focus(True)
        self.area.add_events(Gdk.EventMask.BUTTON_PRESS_MASK | Gdk.EventMask.BUTTON_RELEASE_MASK
                             | Gdk.EventMask.POINTER_MOTION_MASK)
        self.add(self.area)
        self.game = Game(list_apps(), scale=self.get_scale_factor(), on_launch=self.launch)
        self.area.connect("draw", self.on_draw)
        self.area.connect("button-press-event", self.on_press)
        self.area.connect("button-release-event", self.on_release)
        self.area.connect("motion-notify-event", self.on_motion)
        self.area.connect("size-allocate", lambda *_: self.wake())
        self.connect("key-press-event", self.on_key)
        self.connect("notify::scale-factor", self.on_scale)

        # yeni uygulama yüklenince/silinince listeyi yenile
        self.monitor = Gio.AppInfoMonitor.get()
        self.monitor.connect("changed", self.on_apps_changed)

        if DESKTOP_MODE:
            # boyutu ve yeri GNOME eklentisi ayarlar; çerçeve olmasın
            self.set_decorated(False)
        else:
            self.fs = True
            self.fullscreen()
        self.tick_id = None
        self.last = None
        self.wake()

    # Animasyon sadece bir şey hareket ederken çalışır; boştayken çizim durur.
    def wake(self):
        if self.tick_id is None:
            self.last = None
            self.tick_id = self.area.add_tick_callback(self.on_tick)

    def on_tick(self, widget, clock):
        now = clock.get_frame_time() / 1e6
        dt = 0.0 if self.last is None else min(0.033, now - self.last)
        self.last = now
        self.game.update(dt)
        widget.queue_draw()
        if self.game.size is not None and not self.game.busy():
            self.tick_id = None
            return GLib.SOURCE_REMOVE
        return GLib.SOURCE_CONTINUE

    def on_apps_changed(self, *_):
        self.game.set_apps(list_apps())
        self.wake()

    def on_scale(self, *_):
        self.game.scale = self.get_scale_factor()
        self.game.icons = {}
        self.game.size = None   # katmanları yeni ölçekte yeniden çiz
        self.wake()

    def on_draw(self, widget, cr):
        a = widget.get_allocation()
        self.game.layout(a.width, a.height)
        self.game.draw(cr)
        return True

    def on_press(self, w, e):
        self.area.grab_focus()
        if e.button == 1 and e.type == Gdk.EventType.BUTTON_PRESS:
            self.game.press(e.x, e.y)
        self.wake()
        return True

    def on_release(self, w, e):
        if e.button == 1:
            self.game.release(e.x, e.y)
        self.wake()
        return True

    def on_motion(self, w, e):
        old = (self.game.hover, self.game.tab_hover)
        self.game.motion(e.x, e.y)
        if self.game.dragging or old != (self.game.hover, self.game.tab_hover):
            self.wake()
        return True

    def on_key(self, w, e):
        k = e.keyval
        if k == Gdk.KEY_space:
            self.game.recall()
        elif k in (Gdk.KEY_Tab, Gdk.KEY_ISO_Left_Tab):
            self.game.toggle_grid()
        elif DESKTOP_MODE:
            return False          # masaüstü kapatılamaz / küçültülemez
        elif k == Gdk.KEY_Escape:
            self.close()
            return True
        elif k == Gdk.KEY_F11:
            self.fs = not self.fs
            (self.fullscreen if self.fs else self.unfullscreen)()
            return True
        else:
            return False
        self.wake()
        return True

    def launch(self, info):
        try:
            ctx = Gdk.Display.get_default().get_app_launch_context()
            info.launch([], ctx)
        except GLib.Error as err:
            self.game.say(f"Açılamadı: {err.message}", (1, .5, .5), 3)
            self.wake()
            return
        if not DESKTOP_MODE:
            # tam ekran modunda açılan uygulama öne gelsin
            GLib.timeout_add(300, lambda: (self.iconify(), False)[1])


class BasketApp(Gtk.Application):
    def __init__(self):
        flags = Gio.ApplicationFlags.FLAGS_NONE
        if DESKTOP_MODE:
            # masaüstü kopyası her zaman kendi penceresini açsın
            flags |= Gio.ApplicationFlags.NON_UNIQUE
        super().__init__(application_id="io.github.tarik.BasketEkrani", flags=flags)

    def do_activate(self):
        win = self.get_active_window()
        if win is None:
            win = Window(self)
        win.show_all()
        if not DESKTOP_MODE:
            win.deiconify()
            win.present()


if __name__ == "__main__":
    BasketApp().run(None)
