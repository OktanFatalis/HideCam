package com.hidecam.app;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.provider.Settings;
import android.util.Range;
import android.util.Size;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/** Pixel-style camera screen, built in code (no layout XML). */
public final class M extends Activity implements View.OnClickListener, View.OnTouchListener,
        View.OnApplyWindowInsetsListener, TextureView.SurfaceTextureListener, ServiceConnection,
        Handler.Callback, Runnable, ScaleGestureDetector.OnScaleGestureListener, GestureDetector.OnGestureListener {

    static final int TICK = 1, THUMB = 2, WHITE = 0xFFFFFFFF, BLACK = 0xFF000000, RED = 0xFFE8453C;
    final Handler h = new Handler(Looper.getMainLooper(), this);

    FrameLayout root;
    TextureView tv;
    View flash;
    TextView perm, recT, mPhoto, mVideo;
    LinearLayout top, recPill, bottom, zoomRow, modeRow;
    ImageButton setB, keyB, snapB, flipB;
    ImageView gal;
    B sh;

    S s;
    boolean bound, video, rec, asked;
    long recStart;
    float zoom = 1f, zMin = 1f, zMax = 1f, iconRot, dp;
    float[] zOpts = {};
    int topInset, lastSnap = -1, accDark, accLight;
    ScaleGestureDetector sg;
    GestureDetector gd;

    int d(float v) { return Math.round(v * dp); }

    static Drawable shape(int color, boolean oval, int stroke) {
        GradientDrawable g = new GradientDrawable();
        if (oval) g.setShape(GradientDrawable.OVAL); else g.setCornerRadius(10000);
        g.setColor(color);
        if (stroke > 0) g.setStroke(stroke, WHITE);
        return g;
    }

    static Drawable ripple(Drawable c) { return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), c, null); }

    ImageButton ib(int icon) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setBackground(ripple(shape(0x66262626, true, 0)));
        b.setOnClickListener(this);
        return b;
    }

    TextView text(String t, int sp) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(WHITE);
        return v;
    }

    TextView mode(String t) {
        TextView v = text(t, 15);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setPadding(d(20), d(8), d(20), d(8));
        v.setOnClickListener(this);
        modeRow.addView(v);
        return v;
    }

    FrameLayout.LayoutParams flp(int w, int hh, int g, int ms, int me) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, hh, g);
        p.setMarginStart(ms);
        p.setMarginEnd(me);
        return p;
    }

    LinearLayout.LayoutParams llp(int bottomMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.bottomMargin = bottomMargin;
        return p;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P.init(this);
        dp = getResources().getDisplayMetrics().density;
        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(0);
        w.setNavigationBarColor(0);
        w.setNavigationBarContrastEnforced(false);
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        accDark = getColor(android.R.color.system_accent1_900);
        accLight = getColor(android.R.color.system_accent1_100);

        root = new FrameLayout(this);
        root.setBackgroundColor(BLACK);
        tv = new TextureView(this);
        tv.setSurfaceTextureListener(this);
        tv.setOnTouchListener(this);
        root.addView(tv);
        flash = new View(this);
        flash.setBackgroundColor(BLACK);
        flash.setAlpha(0);
        root.addView(flash);

        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        setB = ib(R.drawable.ic_settings);
        top.addView(setB, d(44), d(44));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        recPill = new LinearLayout(this);
        recPill.setGravity(Gravity.CENTER_VERTICAL);
        recPill.setBackground(shape(RED, false, 0));
        recPill.setPadding(d(12), d(6), d(14), d(6));
        View dot = new View(this);
        dot.setBackground(shape(WHITE, true, 0));
        recPill.addView(dot, d(8), d(8));
        recT = text("00:00", 15);
        recT.setPadding(d(8), 0, 0, 0);
        recPill.addView(recT);
        recPill.setVisibility(View.GONE);
        top.addView(recPill);
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        keyB = ib(R.drawable.ic_volume);
        top.addView(keyB, d(44), d(44));
        root.addView(top, -1, -2);

        bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setOnTouchListener(this);
        zoomRow = new LinearLayout(this);
        bottom.addView(zoomRow, llp(d(16)));
        modeRow = new LinearLayout(this);
        modeRow.setBackground(shape(0x59000000, false, 0));
        modeRow.setPadding(d(4), d(4), d(4), d(4));
        mPhoto = mode("Фото");
        mVideo = mode("Видео");
        bottom.addView(modeRow, llp(d(22)));
        FrameLayout row = new FrameLayout(this);
        gal = new ImageView(this);
        gal.setScaleType(ImageView.ScaleType.CENTER_CROP);
        gal.setBackground(shape(0xFF333333, true, d(2)));
        gal.setPadding(d(2), d(2), d(2), d(2));
        gal.setClipToOutline(true);
        gal.setOnClickListener(this);
        row.addView(gal, flp(d(56), d(56), Gravity.START | Gravity.CENTER_VERTICAL, d(40), 0));
        snapB = ib(R.drawable.ic_camera);
        snapB.setVisibility(View.GONE);
        row.addView(snapB, flp(d(56), d(56), Gravity.START | Gravity.CENTER_VERTICAL, d(40), 0));
        sh = new B(this);
        sh.setOnClickListener(this);
        row.addView(sh, flp(d(84), d(84), Gravity.CENTER, 0, 0));
        flipB = ib(R.drawable.ic_flip);
        row.addView(flipB, flp(d(56), d(56), Gravity.END | Gravity.CENTER_VERTICAL, 0, d(40)));
        bottom.addView(row, -1, d(88));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        perm = text("Нужен доступ к камере и микрофону.\n\nНажмите, чтобы открыть настройки", 18);
        perm.setGravity(Gravity.CENTER);
        perm.setBackgroundColor(BLACK);
        perm.setOnClickListener(this);
        perm.setVisibility(View.GONE);
        root.addView(perm, -1, -1);

        root.setOnApplyWindowInsetsListener(this);
        setContentView(root);
        sg = new ScaleGestureDetector(this, this);
        gd = new GestureDetector(this, this);
        video = P.video();
        update();
    }

    @Override
    public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
        Insets sb = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        topInset = sb.top;
        top.setPadding(d(16), sb.top + d(8), d(16), d(8));
        bottom.setPadding(0, 0, 0, sb.bottom + d(28));
        layout();
        return in;
    }

    @Override protected void onStart() { super.onStart(); thumb(); }

    @Override
    protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            perm.setVisibility(View.GONE);
            if (!bound) {
                Intent i = new Intent(this, S.class);
                try { startForegroundService(i); } catch (Exception ignored) {}
                bound = bindService(i, this, BIND_AUTO_CREATE);
            }
        } else if (!asked) {
            asked = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            perm.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        h.removeMessages(TICK);
        if (s != null) {
            s.eng.setPreview(null, video);
            s.ui = null;
            s.uiVisible(false);
        }
        if (bound) { try { unbindService(this); } catch (Exception ignored) {} bound = false; }
        s = null;
    }

    @Override
    public void onServiceConnected(ComponentName n, IBinder b) {
        s = S.I;
        if (s == null) return;
        s.ui = this;
        s.uiVisible(true);
        rec = s.eng.recording;
        recStart = s.eng.recStart;
        if (rec) video = true;
        zoom = s.eng.zoom;
        chips();
        update();
        attach();
    }

    @Override public void onServiceDisconnected(ComponentName n) { s = null; }

    // ---------- preview ----------
    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int hh) { attach(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int hh) { if (s != null) s.eng.setPreview(st, video); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { if (s != null) s.eng.setPreview(null, video); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    void attach() {
        if (s != null && tv.isAvailable() && !layout()) s.eng.setPreview(tv.getSurfaceTexture(), video);
    }

    /** Sizes the preview to the capture aspect; true if the size changed (the size callback reattaches). */
    boolean layout() {
        int w = root.getWidth(), hh = root.getHeight();
        if (s == null || w == 0) return false;
        int ph = Math.round(w * s.eng.aspect(video));
        int t = Math.max(0, Math.min(topInset + d(60), (hh - ph) / 2));
        boolean changed = false;
        for (View v : new View[]{tv, flash}) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
            if (p.height != ph || p.width != w || p.topMargin != t) {
                if (v == tv && p.height != ph) changed = true;
                p.width = w;
                p.height = ph;
                p.topMargin = t;
                p.gravity = Gravity.TOP;
                v.setLayoutParams(p);
            }
        }
        return changed && tv.isAvailable();
    }

    void setMode(boolean v) {
        if (rec || v == video) return;
        video = v;
        P.put("vm", v);
        update();
        attach();
    }

    void flip() {
        if (s == null || rec) return;
        P.put("lf", !P.front());
        zoom = 1f;
        flipB.animate().rotationYBy(180f).setDuration(300).start();
        s.eng.lens();
        chips();
        attach();
    }

    // ---------- zoom ----------
    void chips() {
        if (s == null) return;
        Range<Float> r = s.eng.zoomRange();
        zMin = r.getLower();
        zMax = r.getUpper();
        float[] all = {zMin, 1f, 2f, 5f, 10f};
        int n = 0;
        float[] o = new float[5];
        for (int i = 0; i < all.length; i++) {
            float z = all[i];
            if ((i == 0 && z < 0.95f) || (i == 1) || (i > 1 && z <= zMax + 0.01f)) o[n++] = z;
        }
        zOpts = new float[n];
        System.arraycopy(o, 0, zOpts, 0, n);
        zoomRow.removeAllViews();
        zoomRow.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
        for (float z : zOpts) {
            TextView t = text("", 12);
            t.setGravity(Gravity.CENTER);
            t.setTag(z);
            t.setOnClickListener(this);
            t.setRotation(iconRot);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(d(40), d(40));
            p.setMargins(d(3), 0, d(3), 0);
            zoomRow.addView(t, p);
        }
        updChips();
    }

    static String fmt(float z) {
        return Math.abs(z - Math.round(z)) < 0.05f ? String.valueOf(Math.round(z)) : String.format(Locale.US, "%.1f", z);
    }

    void updChips() {
        int a = 0;
        for (int i = 0; i < zOpts.length; i++) if (zoom >= zOpts[i] - 0.05f) a = i;
        for (int i = 0; i < zoomRow.getChildCount(); i++) {
            TextView t = (TextView) zoomRow.getChildAt(i);
            boolean sel = i == a;
            t.setText(sel ? fmt(zoom) + "×" : fmt(zOpts[i]));
            t.setBackground(shape(sel ? accLight : 0x66000000, true, 0));
            t.setTextColor(sel ? accDark : WHITE);
        }
    }

    void zoomTo(float z) {
        if (s == null) return;
        zoom = Math.max(zMin, Math.min(zMax, z));
        s.eng.setZoom(zoom);
        updChips();
    }

    @Override public boolean onScale(ScaleGestureDetector g) { zoomTo(zoom * g.getScaleFactor()); return true; }
    @Override public boolean onScaleBegin(ScaleGestureDetector g) { return true; }
    @Override public void onScaleEnd(ScaleGestureDetector g) {}
    @Override public boolean onDown(MotionEvent e) { return true; }
    @Override public void onShowPress(MotionEvent e) {}
    @Override public boolean onSingleTapUp(MotionEvent e) { return false; }
    @Override public boolean onScroll(MotionEvent a, MotionEvent b, float x, float y) { return false; }
    @Override public void onLongPress(MotionEvent e) {}

    @Override
    public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
        if (Math.abs(vx) > Math.abs(vy) * 1.5f && Math.abs(vx) > 700) { setMode(vx < 0); return true; }
        return false;
    }

    @Override
    public boolean onTouch(View v, MotionEvent e) {
        if (v == tv) {
            sg.onTouchEvent(e);
            if (!sg.isInProgress()) gd.onTouchEvent(e);
        } else {
            gd.onTouchEvent(e);
        }
        return true;
    }

    // ---------- actions ----------
    @Override
    public void onClick(View v) {
        if (v == sh) shutter();
        else if (v == snapB) { if (s != null) s.photo(); blink(); }
        else if (v == flipB) flip();
        else if (v == gal) gallery();
        else if (v == setB) startActivity(new Intent(this, T.class));
        else if (v == keyB) {
            P.put("kb", !P.keys());
            if (s != null) s.updKeys();
            update();
            Toast.makeText(this, P.keys() ? "Кнопки громкости работают в фоне и при выключенном экране"
                    : "Фоновое управление кнопками выключено", Toast.LENGTH_SHORT).show();
        }
        else if (v == mPhoto) setMode(false);
        else if (v == mVideo) setMode(true);
        else if (v == perm) startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        else if (v.getTag() instanceof Float) zoomTo((Float) v.getTag());
    }

    void shutter() {
        if (s == null) return;
        if (video) s.eng.toggle();
        else { s.photo(); blink(); }
    }

    void blink() {
        flash.animate().cancel();
        flash.setAlpha(0.85f);
        flash.animate().alpha(0f).setDuration(220).start();
    }

    void gallery() {
        String u = P.last();
        if (u == null) { Toast.makeText(this, "Пока нет снимков", Toast.LENGTH_SHORT).show(); return; }
        Uri uri = Uri.parse(u);
        String type = null;
        try { type = getContentResolver().getType(uri); } catch (Exception ignored) {}
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type == null ? "image/*" : type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            Toast.makeText(this, "Нет приложения для просмотра", Toast.LENGTH_SHORT).show();
        }
    }

    void thumb() { new Thread(this).start(); }

    /** Background thumbnail loader. */
    @Override
    public void run() {
        String u = P.last();
        Bitmap b = null;
        if (u != null) try { b = getContentResolver().loadThumbnail(Uri.parse(u), new Size(200, 200), null); } catch (Exception ignored) {}
        h.obtainMessage(THUMB, b).sendToTarget();
    }

    @Override
    public boolean handleMessage(Message m) {
        if (m.what == THUMB) gal.setImageBitmap((Bitmap) m.obj);
        else if (m.what == TICK && rec) {
            long t = Math.max(0, (System.currentTimeMillis() - recStart) / 1000);
            recT.setText(t >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60)
                    : String.format(Locale.US, "%02d:%02d", t / 60, t % 60));
            h.sendEmptyMessageDelayed(TICK, 500);
        }
        return true;
    }

    // ---------- UI state ----------
    void styleMode(TextView t, boolean sel) {
        t.setBackground(sel ? shape(accLight, false, 0) : null);
        t.setTextColor(sel ? accDark : WHITE);
    }

    void update() {
        sh.set(video, rec);
        styleMode(mPhoto, !video);
        styleMode(mVideo, video);
        modeRow.setVisibility(rec ? View.INVISIBLE : View.VISIBLE);
        recPill.setVisibility(rec ? View.VISIBLE : View.GONE);
        gal.setVisibility(rec ? View.INVISIBLE : View.VISIBLE);
        snapB.setVisibility(rec ? View.VISIBLE : View.GONE);
        flipB.setVisibility(rec ? View.INVISIBLE : View.VISIBLE);
        setB.setVisibility(rec ? View.INVISIBLE : View.VISIBLE);
        boolean on = P.keys();
        keyB.setBackground(ripple(shape(on ? accLight : 0x66262626, true, 0)));
        keyB.setImageTintList(ColorStateList.valueOf(on ? accDark : WHITE));
        h.removeMessages(TICK);
        if (rec) h.sendEmptyMessage(TICK);
    }

    void orient(int o) {
        int snap = ((o + 45) / 90 * 90) % 360;
        if (snap == lastSnap) return;
        lastSnap = snap;
        float dlt = (-snap - iconRot) % 360f;
        if (dlt > 180f) dlt -= 360f;
        if (dlt < -180f) dlt += 360f;
        iconRot += dlt;
        View[] vs = {setB, keyB, gal, snapB, flipB};
        for (View v : vs) v.animate().rotation(iconRot).setDuration(250).start();
        for (int i = 0; i < zoomRow.getChildCount(); i++) zoomRow.getChildAt(i).animate().rotation(iconRot).setDuration(250).start();
    }

    // ---------- service callbacks ----------
    void onRec(boolean r, long t) {
        rec = r;
        recStart = t;
        update();
        if (!r) attach();
    }

    // ---------- keys ----------
    @Override
    public boolean onKeyDown(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_CAMERA) {
            if (e.getRepeatCount() == 0) {
                if (k == KeyEvent.KEYCODE_CAMERA || P.inApp()) shutter();
                else if (s != null) s.press(k == KeyEvent.KEYCODE_VOLUME_UP);
            }
            return true;
        }
        return super.onKeyDown(k, e);
    }

    @Override
    public boolean onKeyUp(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_CAMERA) return true;
        return super.onKeyUp(k, e);
    }
}
