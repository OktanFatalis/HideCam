package com.hidecam.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaActionSound;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.PowerManager;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.VibratorManager;
import android.view.OrientationEventListener;
import android.widget.Toast;

/**
 * Foreground service: owns the camera engine and listens to volume keys while the screen is off.
 * A silent looping track keeps STREAM_MUSIC active so the system routes volume keys to it; the music
 * volume is polled every 40 ms, every change counts as one press and is reverted immediately.
 */
public final class S extends Service implements Handler.Callback {
    static S I;
    static final int POLL = 1, SINGLE = 2, REC = 3, SAVED = 4, ERR = 5;
    static final int MUSIC = AudioManager.STREAM_MUSIC;

    final Handler h = new Handler(Looper.getMainLooper(), this);
    M ui;
    E eng;
    boolean uiVis, fg, keysOn;
    PowerManager pm;
    PowerManager.WakeLock wl;
    OrientationEventListener ol;
    AudioManager am;
    AudioTrack track;
    int base, orig;
    MediaActionSound snd;

    @Override
    public void onCreate() {
        super.onCreate();
        P.init(this);
        I = this;
        pm = getSystemService(PowerManager.class);
        am = getSystemService(AudioManager.class);
        eng = new E(this);
        NotificationChannel c = new NotificationChannel("s", "Статус камеры", NotificationManager.IMPORTANCE_LOW);
        c.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
        ol = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int o) {
                if (o == ORIENTATION_UNKNOWN) return;
                eng.orientation = o;
                if (ui != null) ui.orient(o);
            }
        };
        ol.enable();
    }

    @Override public IBinder onBind(Intent i) { return new Binder(); }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        fgStart();
        String a = i == null ? null : i.getAction();
        if ("r".equals(a)) eng.toggle();
        else if ("p".equals(a)) photo();
        else if ("x".equals(a)) { exit(); return START_NOT_STICKY; }
        updKeys();
        return START_NOT_STICKY;
    }

    void fgStart() {
        if (fg) { notif(); return; }
        int t = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            t |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        try { startForeground(7, build(), t); fg = true; } catch (Exception ignored) {}
    }

    void uiVisible(boolean v) {
        uiVis = v;
        if (v) updKeys(); else maybeStop();
    }

    void updKeys() {
        boolean want = fg && P.keys();
        if (want && !keysOn) startKeys(); else if (!want && keysOn) stopKeys();
        notif();
    }

    int clampBase(int v) {
        int max = am.getStreamMaxVolume(MUSIC), min = am.getStreamMinVolume(MUSIC);
        int step = Math.max(1, (max - min) / 15);
        int m = Math.min(step * 2, Math.max(1, (max - min) / 2 - 1));
        return Math.max(min + m, Math.min(max - m, v));
    }

    void startKeys() {
        keysOn = true;
        orig = am.getStreamVolume(MUSIC);
        base = clampBase(orig);
        if (base != orig) am.setStreamVolume(MUSIC, base, 0);
        try {
            int n = 16000;
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(n).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(n * 2)
                    .build();
            track.write(new byte[n * 2], 0, n * 2);
            track.setLoopPoints(0, n, -1);
            track.play();
        } catch (Exception ignored) {}
        h.sendEmptyMessage(POLL);
    }

    void stopKeys() {
        keysOn = false;
        h.removeMessages(POLL);
        if (track != null) {
            try { track.stop(); } catch (Exception ignored) {}
            track.release();
            track = null;
        }
        try { if (am.getStreamVolume(MUSIC) == base) am.setStreamVolume(MUSIC, orig, 0); } catch (Exception ignored) {}
    }

    void poll() {
        int v;
        try { v = am.getStreamVolume(MUSIC); } catch (Exception e) { return; }
        if (v == base) return;
        if (pm.isInteractive() && (uiVis || P.offOnly())) {
            orig = v;
            base = clampBase(v);
            if (base != v) am.setStreamVolume(MUSIC, base, 0);
            return;
        }
        am.setStreamVolume(MUSIC, base, 0);
        press(v > base);
    }

    /** Single / double press detection; also used by the activity when "volume = shutter" is off. */
    void press(boolean up) {
        String d = P.dbl();
        if (h.hasMessages(SINGLE)) { h.removeMessages(SINGLE); act(d); return; }
        if ("n".equals(d)) { act(up ? P.up() : P.down()); return; }
        h.sendMessageDelayed(h.obtainMessage(SINGLE, up ? 1 : 0, 0), P.iv());
    }

    void act(String a) {
        if ("p".equals(a)) photo();
        else if ("v".equals(a)) eng.toggle();
    }

    void photo() {
        eng.photo();
        if (P.snd()) sound(MediaActionSound.SHUTTER_CLICK);
    }

    void sound(int t) {
        if (snd == null) snd = new MediaActionSound();
        snd.play(t);
    }

    void exit() {
        eng.stop();
        if (ui != null) ui.finish();
        shutdown();
    }

    void maybeStop() { if (!uiVis && !P.keys() && !eng.busy) shutdown(); }

    void shutdown() {
        if (keysOn) stopKeys();
        if (fg) stopForeground(STOP_FOREGROUND_REMOVE);
        fg = false;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (keysOn) stopKeys();
        ol.disable();
        if (wl != null && wl.isHeld()) wl.release();
        eng.release();
        I = null;
        super.onDestroy();
    }

    // ---------- engine callbacks (camera thread) ----------
    void onRec(boolean r, long t) { h.obtainMessage(REC, r ? 1 : 0, 0, t).sendToTarget(); }
    void onSaved(Uri u, boolean video) { h.obtainMessage(SAVED, video ? 1 : 0, 0, u).sendToTarget(); }
    void onErr(String m) { h.obtainMessage(ERR, m).sendToTarget(); }

    @Override
    public boolean handleMessage(Message m) {
        switch (m.what) {
            case POLL:
                if (keysOn) { poll(); h.sendEmptyMessageDelayed(POLL, 40); }
                break;
            case SINGLE:
                act(m.arg1 == 1 ? P.up() : P.down());
                break;
            case REC: {
                boolean r = m.arg1 == 1;
                if (r) {
                    if (wl == null) wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hidecam:rec");
                    wl.acquire(43200000L);
                    vib(250);
                    if (P.snd()) sound(MediaActionSound.START_VIDEO_RECORDING);
                } else {
                    if (wl != null && wl.isHeld()) wl.release();
                    vib(70, 120, 70);
                    if (P.snd()) sound(MediaActionSound.STOP_VIDEO_RECORDING);
                }
                notif();
                if (ui != null) ui.onRec(r, (Long) m.obj);
                if (!r) maybeStop();
                break;
            }
            case SAVED:
                P.put("last", m.obj.toString());
                if (m.arg1 == 0) vib(40);
                if (ui != null) ui.thumb();
                break;
            case ERR:
                vib(300, 150, 300);
                Toast.makeText(ui != null ? ui : this, (String) m.obj, Toast.LENGTH_SHORT).show();
                notif();
                maybeStop();
                break;
        }
        return true;
    }

    void vib(long... p) {
        if (!P.vib()) return;
        try {
            long[] t = new long[p.length + 1];
            System.arraycopy(p, 0, t, 1, p.length);
            getSystemService(VibratorManager.class).getDefaultVibrator().vibrate(VibrationEffect.createWaveform(t, -1),
                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM));
        } catch (Exception ignored) {}
    }

    // ---------- notification ----------
    Notification build() {
        boolean r = eng.recording;
        String a = P.dbl();
        String hint = !P.keys() ? "Фоновое управление кнопками выключено"
                : "v".equals(a) ? "2× кнопка громкости — видео"
                : "p".equals(a) ? "2× кнопка громкости — фото" : "Кнопки громкости активны";
        Notification.Builder b = new Notification.Builder(this, "s")
                .setSmallIcon(R.drawable.ic_camera)
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, M.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setCategory(Notification.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentTitle(r ? "Идёт запись видео" : "Камера готова")
                .setContentText(hint)
                .setShowWhen(r);
        if (r) b.setUsesChronometer(true).setWhen(eng.recStart);
        b.addAction(action(r ? "Стоп" : "Видео", "r", 1));
        b.addAction(action("Фото", "p", 2));
        b.addAction(action("Выход", "x", 3));
        return b.build();
    }

    Notification.Action action(String title, String a, int rc) {
        return new Notification.Action.Builder((Icon) null, title, PendingIntent.getService(this, rc,
                new Intent(this, S.class).setAction(a), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build();
    }

    void notif() {
        if (fg) try { getSystemService(NotificationManager.class).notify(7, build()); } catch (Exception ignored) {}
    }
}
