package io.github.tarik.basket;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.window.OnBackInvokedDispatcher;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Telefonun ana ekranı: basket oyunu. */
public class MainActivity extends Activity implements GameView.Host {
    private GameView game;
    private SharedPreferences prefs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean appsDirty = true;

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // uygulama yüklendi / silindi / güncellendi: listeyi yenile
            loadApps();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("basket", MODE_PRIVATE);

        // oyun bütün ekranı kaplasın, sistem çubukları üstünde şeffaf dursun
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        game = new GameView(this, this);
        game.restore(prefs.getString("secili", null), prefs.getInt("sayi", 0), prefs.getInt("atis", 0));
        setContentView(game);

        game.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                top = i.top;
                bottom = i.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            game.setInsets(top, bottom);
            return insets;
        });

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> game.onBack());
        }

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(packageReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(packageReceiver, f);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (appsDirty) {
            appsDirty = false;
            loadApps();
        }
        game.wake();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // ana ekran kapanmasın; geri tuşu sadece listeyi kapatır / topu geri getirir
        game.onBack();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // ana ekran tuşuna basıldı
        game.onHome();
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(packageReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        worker.shutdownNow();
        super.onDestroy();
    }

    private void loadApps() {
        final int iconPx = Math.round(56 * getResources().getDisplayMetrics().density);
        worker.execute(() -> {
            PackageManager pm = getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> infos = pm.queryIntentActivities(q, 0);
            List<AppEntry> list = new ArrayList<>();
            for (ResolveInfo ri : infos) {
                if (ri.activityInfo == null || getPackageName().equals(ri.activityInfo.packageName)) {
                    continue;
                }
                String label = String.valueOf(ri.loadLabel(pm)).trim();
                Bitmap icon = toBitmap(ri.loadIcon(pm), iconPx);
                list.add(new AppEntry(label,
                        new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name), icon));
            }
            Collator c = Collator.getInstance(new Locale("tr", "TR"));
            list.sort((a, b) -> c.compare(a.label, b.label));
            ui.post(() -> game.setApps(list));
        });
    }

    private static Bitmap toBitmap(Drawable d, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        if (d != null) {
            Canvas c = new Canvas(b);
            d.setBounds(0, 0, px, px);
            d.draw(c);
        }
        return b;
    }

    // ---------- GameView.Host ----------
    @Override
    public void launchApp(AppEntry app) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception e) {
            game.say("Açılamadı: " + app.label, 0xFFFF8080, 3f);
        }
    }

    @Override
    public void openHomeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    @Override
    public void saveState(String selectedKey, int score, int shots) {
        prefs.edit()
                .putString("secili", selectedKey)
                .putInt("sayi", score)
                .putInt("atis", shots)
                .apply();
    }
}
