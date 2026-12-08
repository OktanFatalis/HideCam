package com.hidecam.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Locale;

/** Settings screen, built in code. Items: {type, key, title, values[], labels[], current}. */
public final class T extends Activity implements View.OnClickListener, DialogInterface.OnClickListener, Runnable {
    static final int CHOICE = 0, TOGGLE = 1, BATTERY = 2, DETAILS = 3;
    final ArrayList<Object[]> items = new ArrayList<>();
    LinearLayout list;
    ScrollView sv;
    int cur, scrollY;
    float dp;

    int d(int v) { return Math.round(v * dp); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P.init(this);
        dp = getResources().getDisplayMetrics().density;
        setTitle("Настройки");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, d(4), 0, d(40));
        sv = new ScrollView(this);
        sv.addView(list);
        setContentView(sv);
    }

    @Override protected void onResume() { super.onResume(); build(); }

    @Override
    public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(i);
    }

    static String[] nums(int[] v, String suffix, String[] labels) {
        String[] o = new String[v.length];
        for (int i = 0; i < v.length; i++) o[i] = labels == null ? String.valueOf(v[i]) : v[i] + suffix;
        return o;
    }

    void build() {
        scrollY = sv.getScrollY();
        items.clear();
        list.removeAllViews();
        CameraCharacteristics c = C.ch(getSystemService(CameraManager.class), false);

        header("Видео");
        if (c != null) {
            ArrayList<Size> vs = C.videoSizes(c);
            String[] v = new String[vs.size()], l = new String[vs.size()];
            for (int i = 0; i < v.length; i++) {
                Size s = vs.get(i);
                int hh = s.getHeight();
                v[i] = String.valueOf(hh);
                l[i] = (hh == 2160 ? "4K" : hh == 1440 ? "QHD" : hh == 1080 ? "Full HD" : hh == 720 ? "HD" : "SD")
                        + " (" + s.getWidth() + "×" + hh + ")";
            }
            Size cs = C.videoSize(c, P.vh());
            choice("vh", "Разрешение видео", v, l, String.valueOf(cs.getHeight()));
            ArrayList<Integer> fo = C.fpsOptions(c, cs);
            String[] fv = new String[fo.size()], fl = new String[fo.size()];
            for (int i = 0; i < fv.length; i++) { fv[i] = String.valueOf(fo.get(i)); fl[i] = fo.get(i) + " кадр/с"; }
            choice("fps", "Частота кадров", fv, fl, String.valueOf(C.clampFps(c, cs, P.fps())));
        }
        boolean hv = C.hasEnc(C.HEVC);
        choice("codec", "Кодек", hv ? new String[]{"avc", "hevc"} : new String[]{"avc"},
                hv ? new String[]{"H.264 (AVC) — максимальная совместимость", "H.265 (HEVC) — файлы меньше в ~2 раза"}
                        : new String[]{"H.264 (AVC)"}, P.hevc() ? "hevc" : "avc");
        int auto = 12;
        if (c != null) {
            Size cs = C.videoSize(c, P.vh());
            auto = C.autoBr(cs, C.clampFps(c, cs, P.fps()), P.hevc()) / 1000000;
        }
        int[] brs = {0, 4, 8, 12, 16, 20, 24, 32, 40, 50, 64, 80, 100};
        String[] brl = nums(brs, " Мбит/с", brs.length > 0 ? new String[0] : null);
        brl[0] = "Авто (≈" + auto + " Мбит/с)";
        choice("br", "Битрейт видео", nums(brs, "", null), brl, String.valueOf(P.br()));
        toggle("st", "Стабилизация", "Электронная стабилизация видео (если поддерживается)", P.stab());
        toggle("au", "Запись звука", "Видео со звуком с микрофона", P.audio());
        int[] aks = {96, 128, 192, 256, 320};
        choice("ak", "Битрейт звука (AAC)", nums(aks, "", null), nums(aks, " кбит/с", new String[0]), String.valueOf(P.ak()));

        header("Фото");
        if (c != null) {
            Size[] a = C.jpeg(c);
            int n = Math.min(a.length, 14);
            String[] v = new String[n + 2], l = new String[n + 2];
            v[0] = "max43"; l[0] = "Максимальное 4:3";
            v[1] = "max169"; l[1] = "Максимальное 16:9";
            for (int i = 0; i < n; i++) {
                Size s = a[i];
                float r = C.ratio(s);
                String rs = Math.abs(r - 4f / 3) < 0.02f ? "4:3" : Math.abs(r - 16f / 9) < 0.02f ? "16:9" : Math.abs(r - 1) < 0.02f ? "1:1" : String.format(Locale.US, "%.2f:1", r);
                v[i + 2] = s.toString();
                l[i + 2] = String.format(Locale.US, "%d×%d · %.1f МП · %s", s.getWidth(), s.getHeight(), C.area(s) / 1e6, rs);
            }
            choice("ps", "Разрешение фото", v, l, P.ps());
        }
        int[] jq = {100, 95, 90, 85, 80, 70};
        choice("jq", "Качество JPEG", nums(jq, "", null), nums(jq, "%", new String[0]), String.valueOf(P.jq()));
        toggle("snd", "Звук затвора", "Звук при фото и при старте/остановке видео", P.snd());

        header("Кнопки громкости");
        toggle("kb", "Работа в фоне и с выключенным экраном", "Сервис висит в шторке и слушает кнопки громкости", P.keys());
        String[] av = {"v", "p", "n"}, al = {"Видео: старт / стоп", "Сделать фото", "Ничего"};
        choice("dbl", "Двойное нажатие (любая кнопка)", av, al, P.dbl());
        choice("up", "Одно нажатие «Громкость +»", av, al, P.up());
        choice("dn", "Одно нажатие «Громкость −»", av, al, P.down());
        int[] iv = {250, 350, 450, 600, 800};
        choice("iv", "Интервал двойного нажатия", nums(iv, "", null), nums(iv, " мс", new String[0]), String.valueOf(P.iv()));
        toggle("off", "Только при выключенном экране", "При включённом экране кнопки работают как обычно (громкость)", P.offOnly());
        toggle("ia", "В приложении: громкость = затвор", "Как на Pixel: нажатие делает фото или запускает/останавливает видео", P.inApp());
        toggle("vib", "Вибрация-отклик", "Фото — короткая, старт записи — длинная, стоп — двойная", P.vib());

        header("Система");
        boolean ign = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        item(BATTERY, "Без ограничений батареи", ign ? "Включено ✓" : "Нажмите, чтобы система не убивала фоновую запись");
        item(DETAILS, "О приложении (Xiaomi: Автозапуск)", "HyperOS/MIUI: включите «Автозапуск» и «Контроль активности → Нет ограничений»");
        item(-1, "Совет для Xiaomi", "Отключите системный «Быстрый снимок» (двойное нажатие «Громкость −» при выключенном экране): Настройки → Дополнительные настройки → Кнопки и жесты.");
        item(-1, "Папка", "Внутренняя память / DCIM/HideCam");
        sv.post(this);
    }

    @Override public void run() { sv.scrollTo(0, scrollY); }

    boolean night() { return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }

    int attr(int a) {
        TypedArray t = obtainStyledAttributes(new int[]{a});
        int c = t.getColor(0, 0xFF888888);
        t.recycle();
        return c;
    }

    void header(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(getColor(night() ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600));
        t.setPadding(d(24), d(24), d(24), d(6));
        list.addView(t);
    }

    void row(String title, String sum, View end, int idx) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(d(24), d(14), d(20), d(14));
        r.setMinimumHeight(d(64));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(17);
        t.setTextColor(attr(android.R.attr.textColorPrimary));
        tx.addView(t);
        TextView s = new TextView(this);
        s.setText(sum);
        s.setTextSize(14);
        s.setTextColor(attr(android.R.attr.textColorSecondary));
        tx.addView(s);
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        if (end != null) r.addView(end);
        if (idx >= 0) {
            TypedValue tv = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            r.setBackgroundResource(tv.resourceId);
            r.setTag(idx);
            r.setOnClickListener(this);
        }
        list.addView(r);
    }

    void choice(String key, String title, String[] v, String[] l, String curV) {
        if (v.length == 0) return;
        int sel = 0;
        for (int i = 0; i < v.length; i++) if (v[i].equals(curV)) sel = i;
        items.add(new Object[]{CHOICE, key, title, v, l, sel});
        row(title, l[sel], null, items.size() - 1);
    }

    void toggle(String key, String title, String sum, boolean on) {
        Switch w = new Switch(this);
        w.setChecked(on);
        w.setClickable(false);
        w.setFocusable(false);
        items.add(new Object[]{TOGGLE, key, title, null, null, on});
        row(title, sum, w, items.size() - 1);
    }

    void item(int type, String title, String sum) {
        if (type >= 0) items.add(new Object[]{type});
        row(title, sum, null, type >= 0 ? items.size() - 1 : -1);
    }

    @Override
    public void onClick(View v) {
        cur = (Integer) v.getTag();
        Object[] it = items.get(cur);
        int type = (Integer) it[0];
        if (type == CHOICE) {
            new AlertDialog.Builder(this).setTitle((String) it[2])
                    .setSingleChoiceItems((String[]) it[4], (Integer) it[5], this)
                    .setNegativeButton("Отмена", null).show();
        } else if (type == TOGGLE) {
            P.put((String) it[1], !(Boolean) it[5]);
            build();
        } else {
            Uri u = Uri.parse("package:" + getPackageName());
            try {
                startActivity(new Intent(type == BATTERY ? Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                        : Settings.ACTION_APPLICATION_DETAILS_SETTINGS, u));
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onClick(DialogInterface dlg, int w) {
        Object[] it = items.get(cur);
        P.put((String) it[1], ((String[]) it[3])[w]);
        dlg.dismiss();
        build();
    }
}
