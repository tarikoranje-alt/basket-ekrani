// Basket Masaüstü: basket oyununu duvar kağıdının yerine, bütün pencerelerin
// arkasında duran bir masaüstü penceresi olarak çalıştırır.
//
// Ayarlar ~/.config/basket-masaustu/ klasöründe:
//   mod   -> "normal" (varsayılan): normal pencere, hep en altta tutulur
//            "desktop": pencere türü DESKTOP yapılır
//   tani  -> bu dosyaya dokunulunca (touch) tanı bilgisi günlüğe yazılır
// "mod" değişince oyun yeni yöntemle yeniden başlatılır.
import GLib from 'gi://GLib';
import Gio from 'gi://Gio';
import Meta from 'gi://Meta';

import * as Main from 'resource:///org/gnome/shell/ui/main.js';
import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';

const SCRIPT = GLib.build_filenamev([
    GLib.get_home_dir(), '.local', 'share', 'basket-ekrani', 'basket_ekrani.py',
]);
const CONF_DIR = GLib.build_filenamev([GLib.get_user_config_dir(), 'basket-masaustu']);

function readMode() {
    try {
        const [, bytes] = GLib.file_get_contents(GLib.build_filenamev([CONF_DIR, 'mod']));
        const m = new TextDecoder().decode(bytes).trim();
        if (m === 'desktop')
            return 'desktop';
    } catch {
        // dosya yoksa varsayılan
    }
    return 'normal';
}

export default class BasketDesktop extends Extension {
    enable() {
        this._stopping = false;
        this._client = null;
        this._proc = null;
        this._windows = new Map();
        this._restartId = 0;
        this._crashes = 0;
        this._lowering = false;
        this._mode = readMode();

        this._signals = [
            [global.display, global.display.connect('window-created',
                (_d, win) => this._onWindowCreated(win))],
            [global.display, global.display.connect('workareas-changed',
                () => this._placeAll())],
            [global.display, global.display.connect('restacked',
                () => this._keepAllAtBottom())],
            [Main.layoutManager, Main.layoutManager.connect('monitors-changed',
                () => this._placeAll())],
            [Main.overview, Main.overview.connect('hidden',
                () => this._diagAll('overview-hidden'))],
        ];

        GLib.mkdir_with_parents(CONF_DIR, 0o755);
        this._monitor = Gio.File.new_for_path(CONF_DIR).monitor_directory(
            Gio.FileMonitorFlags.NONE, null);
        this._monitor.connect('changed', (_m, file, _o, event) => {
            if (event !== Gio.FileMonitorEvent.CHANGES_DONE_HINT &&
                event !== Gio.FileMonitorEvent.CREATED &&
                event !== Gio.FileMonitorEvent.ATTRIBUTE_CHANGED)
                return;
            const name = file.get_basename();
            if (name === 'tani') {
                this._diagAll('istek');
            } else if (name === 'mod') {
                const m = readMode();
                if (m !== this._mode) {
                    console.log(`Basket Masaüstü: mod -> ${m}`);
                    this._mode = m;
                    this._crashes = 0;
                    this._proc?.force_exit();   // yeniden başlayınca yeni mod kullanılır
                }
            }
        });

        this._launch();
    }

    disable() {
        this._stopping = true;
        for (const [obj, id] of this._signals)
            obj.disconnect(id);
        this._signals = [];
        this._monitor?.cancel();
        this._monitor = null;
        if (this._restartId) {
            GLib.source_remove(this._restartId);
            this._restartId = 0;
        }
        for (const [win, ids] of this._windows) {
            for (const id of ids)
                win.disconnect(id);
        }
        this._windows.clear();
        this._proc?.force_exit();
        this._proc = null;
        this._client = null;
    }

    _launch() {
        try {
            const launcher = new Gio.SubprocessLauncher({flags: Gio.SubprocessFlags.NONE});
            this._client = Meta.WaylandClient.new_subprocess(
                global.context, launcher, ['python3', SCRIPT, '--masaustu']);
            this._proc = this._client.get_subprocess();
        } catch (e) {
            console.error(`Basket Masaüstü: başlatılamadı: ${e.message}`);
            return;
        }
        const started = GLib.get_monotonic_time();
        this._proc.wait_async(null, () => {
            this._client = null;
            this._proc = null;
            if (this._stopping)
                return;
            // çökerse yeniden başlat (çok hızlı çökmeye devam ederse vazgeç)
            const lived = (GLib.get_monotonic_time() - started) / 1e6;
            this._crashes = lived < 10 ? this._crashes + 1 : 0;
            if (this._crashes > 5) {
                console.error('Basket Masaüstü: oyun sürekli kapanıyor, yeniden başlatılmıyor');
                return;
            }
            this._restartId = GLib.timeout_add_seconds(GLib.PRIORITY_DEFAULT, 1, () => {
                this._restartId = 0;
                this._launch();
                return GLib.SOURCE_REMOVE;
            });
        });
    }

    _onWindowCreated(win) {
        if (!this._client || !this._client.owns_window(win))
            return;
        if (this._mode === 'desktop')
            win.set_type(Meta.WindowType.DESKTOP);
        win.hide_from_window_list();   // Alt+Tab ve genel bakışta görünmesin
        win.stick();                   // bütün çalışma alanlarında olsun
        const ids = [
            win.connect('shown', () => {
                this._place(win);
                for (const ms of [1000, 5000]) {
                    GLib.timeout_add(GLib.PRIORITY_DEFAULT, ms, () => {
                        this._diag(win, `${ms}ms`);
                        return GLib.SOURCE_REMOVE;
                    });
                }
            }),
            win.connect('raised', () => this._keepAtBottom(win)),
            win.connect('unmanaged', () => this._windows.delete(win)),
        ];
        this._windows.set(win, ids);
        this._place(win);
        console.log(`Basket Masaüstü: pencere yakalandı (mod=${this._mode})`);
    }

    _place(win) {
        const lm = Main.layoutManager;
        const wa = lm.getWorkAreaForMonitor(lm.primaryIndex);
        win.move_resize_frame(false, wa.x, wa.y, wa.width, wa.height);
        this._keepAtBottom(win);
    }

    _placeAll() {
        for (const win of this._windows.keys())
            this._place(win);
    }

    // Oyun penceresi her zaman diğer pencerelerin altında kalsın.
    _keepAtBottom(win) {
        if (this._lowering)
            return;
        this._lowering = true;
        try {
            if (this._mode !== 'desktop') {
                // sadece gerçekten en altta değilse indir (yoksa sonsuz döngü olur)
                const ws = global.workspace_manager.get_active_workspace();
                const stack = global.display.sort_windows_by_stacking(
                    ws.list_windows().filter(w => w === win ||
                        w.get_window_type() === Meta.WindowType.NORMAL ||
                        w.get_window_type() === Meta.WindowType.DIALOG));
                if (stack.length > 1 && stack[0] !== win)
                    win.lower();
            }
            const actor = win.get_compositor_private();
            const bg = Main.layoutManager._backgroundGroup;
            const group = global.window_group;
            if (actor && actor.get_parent() === group && bg?.get_parent() === group) {
                const kids = group.get_children();
                if (kids.indexOf(actor) < kids.indexOf(bg))
                    group.set_child_above_sibling(actor, bg);
            }
        } finally {
            this._lowering = false;
        }
    }

    _keepAllAtBottom() {
        for (const win of this._windows.keys())
            this._keepAtBottom(win);
    }

    _diagAll(tag) {
        for (const win of this._windows.keys())
            this._diag(win, tag);
    }

    _diag(win, tag) {
        try {
            const a = win.get_compositor_private();
            const r = win.get_frame_rect();
            const group = global.window_group;
            const kids = group.get_children();
            const bg = Main.layoutManager._backgroundGroup;
            const kidInfo = a ? a.get_children().map(c =>
                `${c.constructor.name}(vis=${c.visible},${c.width}x${c.height},op=${c.opacity})`).join(',') : '';
            console.log(`BASKETDIAG ${tag} mod=${this._mode} type=${win.get_window_type()} ` +
                `rect=${r.x},${r.y},${r.width}x${r.height} min=${win.minimized} ` +
                `hidden=${win.is_hidden()} showing=${win.showing_on_its_workspace()} ` +
                `skip=${win.is_skip_taskbar()} actor=${!!a} vis=${a?.visible} mapped=${a?.mapped} ` +
                `op=${a?.opacity} apos=${a?.x},${a?.y},${a?.width}x${a?.height} ` +
                `scale=${a?.scale_x},${a?.scale_y} idx=${kids.indexOf(a)} bgIdx=${kids.indexOf(bg)} ` +
                `n=${kids.length} wgVis=${group.visible} ovVis=${Main.overview.visible} ` +
                `kids=[${kidInfo}] order=${kids.map(k => k.constructor.name).join('|')}`);
        } catch (e) {
            console.log(`BASKETDIAG error ${e}`);
        }
    }
}
