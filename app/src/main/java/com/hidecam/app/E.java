package com.hidecam.app;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Camera2 + MediaRecorder engine; all state is touched only on its own thread. */
@SuppressWarnings({"deprecation", "MissingPermission"})
final class E implements Handler.Callback, ImageReader.OnImageAvailableListener,
        MediaRecorder.OnInfoListener, MediaRecorder.OnErrorListener {

    static final int PREVIEW = 1, LENS = 2, PHOTO = 3, TOGGLE = 4, STOP = 5, ZOOM = 6, RELEASE = 7, FLUSH = 8, CAP_TIMEOUT = 9;
    static final long MAX_FILE = 3900000000L;

    final S svc;
    final CameraManager mgr;
    final HandlerThread th = new HandlerThread("cam");
    final Handler h;

    volatile int orientation;
    volatile boolean recording, busy;
    volatile long recStart;
    volatile float zoom = 1f;

    CameraDevice dev;
    CameraCharacteristics ch;
    boolean opening, configuring;
    long openedAt;
    CameraCaptureSession ses;
    int gen;

    SurfaceTexture tex;
    Surface prevS;
    boolean videoMode;

    ImageReader photoR, snapR, dummyR;
    String readersFor;

    MediaRecorder rec;
    Surface recS;
    boolean recStarted, noSnap;
    int recFps = 30;
    final ArrayList<F> files = new ArrayList<>();

    int queued, nextId;
    final ArrayList<Integer> inflight = new ArrayList<>();
    final DevCb devCb = new DevCb();
    final CapCb capCb = new CapCb();

    static final class F { Uri uri; ParcelFileDescriptor pfd; boolean started, done; }

    E(S s) {
        svc = s;
        mgr = s.getSystemService(CameraManager.class);
        th.start();
        h = new Handler(th.getLooper(), this);
    }

    // ---------- public API (any thread) ----------

    void setPreview(SurfaceTexture st, boolean video) {
        CountDownLatch l = st == null ? new CountDownLatch(1) : null;
        h.obtainMessage(PREVIEW, video ? 1 : 0, 0, new Object[]{st, l}).sendToTarget();
        if (l != null) try { l.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    void lens() { h.sendEmptyMessage(LENS); }
    void photo() { h.sendEmptyMessage(PHOTO); }
    void toggle() { h.sendEmptyMessage(TOGGLE); }
    void stop() { h.sendEmptyMessage(STOP); }
    void release() { h.sendEmptyMessage(RELEASE); }
    void setZoom(float z) { h.obtainMessage(ZOOM, z).sendToTarget(); }

    CameraCharacteristics cur() { return C.ch(mgr, P.front()); }

    Range<Float> zoomRange() {
        CameraCharacteristics c = cur();
        return c == null ? new Range<>(1f, 1f) : C.zoom(c);
    }

    float aspect(boolean video) {
        CameraCharacteristics c = cur();
        return c == null ? 4f / 3f : aspectFor(c, video);
    }

    static float aspectFor(CameraCharacteristics c, boolean v) {
        return v ? C.ratio(C.videoSize(c, P.vh())) : C.ratio(C.photoSize(c, P.ps()));
    }

    @Override
    public boolean handleMessage(Message m) {
        switch (m.what) {
            case PREVIEW: {
                Object[] a = (Object[]) m.obj;
                try {
                    SurfaceTexture st = (SurfaceTexture) a[0];
                    if (st != tex) {
                        drop();
                        if (prevS != null) prevS.release();
                        prevS = null;
                        tex = st;
                    }
                    videoMode = m.arg1 == 1;
                    ensure();
                } finally {
                    if (a[1] != null) ((CountDownLatch) a[1]).countDown();
                }
                break;
            }
            case LENS:
                if (rec == null) { zoom = 1f; ensure(); }
                break;
            case PHOTO:
                queued++;
                if (ses != null) flush();
                else if (!opening && !configuring) ensure();
                break;
            case TOGGLE:
                if (rec != null) stopRec(true); else startRec();
                break;
            case STOP:
                stopRec(true);
                break;
            case ZOOM: {
                Range<Float> r = zoomRange();
                zoom = Math.max(r.getLower(), Math.min(r.getUpper(), (Float) m.obj));
                repeating();
                break;
            }
            case RELEASE:
                tex = null;
                queued = 0;
                inflight.clear();
                stopRec(false);
                close();
                if (photoR != null) photoR.close();
                if (snapR != null) snapR.close();
                if (dummyR != null) dummyR.close();
                if (prevS != null) prevS.release();
                th.quitSafely();
                break;
            case FLUSH:
                if (m.arg1 == gen) flush();
                break;
            case CAP_TIMEOUT:
                if (inflight.remove(Integer.valueOf(m.arg1))) maybeClose();
                break;
        }
        return true;
    }

    // ---------- camera lifecycle ----------

    boolean need() { return tex != null || rec != null || queued > 0 || !inflight.isEmpty(); }
    void fail(String s) { svc.onErr(s); }
    void failAll(String s) { queued = 0; if (rec != null) stopRec(false); fail(s); }
    void maybeClose() { if (!need()) close(); }

    void ensure() {
        if (!need()) { close(); return; }
        String id = C.id(mgr, P.front());
        if (id == null) { failAll("Камера не найдена"); return; }
        if (dev != null && dev.getId().equals(id)) { reconfigure(); return; }
        if (opening) return;
        close();
        opening = true;
        try {
            mgr.openCamera(id, devCb, h);
        } catch (Exception e) {
            opening = false;
            failAll("Не удалось открыть камеру: " + e.getMessage());
        }
    }

    final class DevCb extends CameraDevice.StateCallback {
        @Override public void onOpened(CameraDevice d) {
            opening = false;
            dev = d;
            try { ch = mgr.getCameraCharacteristics(d.getId()); } catch (Exception ignored) {}
            openedAt = SystemClock.elapsedRealtime();
            ensure();
        }
        @Override public void onDisconnected(CameraDevice d) { lost(d, "Камера занята другим приложением"); }
        @Override public void onError(CameraDevice d, int e) { lost(d, "Ошибка камеры (" + e + ")"); }
    }

    void lost(CameraDevice d, String msg) {
        opening = false;
        try { d.close(); } catch (Exception ignored) {}
        if (dev == d || dev == null) {
            dev = null;
            ch = null;
            ses = null;
            gen++;
            configuring = false;
            inflight.clear();
            failAll(msg);
        }
    }

    void close() {
        drop();
        if (dev != null) try { dev.close(); } catch (Exception ignored) {}
        dev = null;
        ch = null;
    }

    void drop() {
        CameraCaptureSession s = ses;
        ses = null;
        gen++;
        configuring = false;
        if (s != null) {
            try { s.stopRepeating(); } catch (Exception ignored) {}
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    void readers(String id, CameraCharacteristics c) {
        Size ps = C.photoSize(c, P.ps());
        if (photoR == null || photoR.getWidth() != ps.getWidth() || photoR.getHeight() != ps.getHeight() || !id.equals(readersFor)) {
            if (photoR != null) photoR.close();
            photoR = ImageReader.newInstance(ps.getWidth(), ps.getHeight(), ImageFormat.JPEG, 3);
            photoR.setOnImageAvailableListener(this, h);
        }
        if (dummyR == null || !id.equals(readersFor)) {
            Size ys = C.yuv(c);
            if (dummyR != null) dummyR.close();
            dummyR = ImageReader.newInstance(ys.getWidth(), ys.getHeight(), ImageFormat.YUV_420_888, 3);
            dummyR.setOnImageAvailableListener(this, h);
        }
        readersFor = id;
    }

    void reconfigure() {
        CameraDevice d = dev;
        CameraCharacteristics c = ch;
        if (d == null || c == null) return;
        drop();
        readers(d.getId(), c);
        if (tex != null) {
            Size ps = C.preview(c, aspectFor(c, videoMode || recS != null));
            tex.setDefaultBufferSize(ps.getWidth(), ps.getHeight());
            if (prevS == null) prevS = new Surface(tex);
        }
        ArrayList<Surface> outs = new ArrayList<>();
        if (prevS != null) outs.add(prevS);
        if (recS != null) {
            outs.add(recS);
            if (!noSnap && snapR != null) outs.add(snapR.getSurface());
        } else {
            outs.add(photoR.getSurface());
            if (prevS == null) outs.add(dummyR.getSurface());
        }
        configuring = true;
        try {
            d.createCaptureSession(outs, new SessCb(gen, d), h);
        } catch (Exception e) {
            configuring = false;
            failAll("Ошибка камеры: " + e.getMessage());
        }
    }

    final class SessCb extends CameraCaptureSession.StateCallback {
        final int g;
        final CameraDevice d;
        SessCb(int g, CameraDevice d) { this.g = g; this.d = d; }

        @Override public void onConfigured(CameraCaptureSession s) {
            if (g != gen || dev != d) { try { s.close(); } catch (Exception ignored) {} return; }
            configuring = false;
            ses = s;
            repeating();
            if (rec != null && !recStarted) startNow();
            if (queued > 0) {
                boolean warm = SystemClock.elapsedRealtime() - openedAt > 1500;
                h.sendMessageDelayed(h.obtainMessage(FLUSH, g, 0), warm ? 50 : 900);
            }
        }

        @Override public void onConfigureFailed(CameraCaptureSession s) {
            if (g != gen) return;
            configuring = false;
            if (recS != null && !noSnap) { noSnap = true; reconfigure(); return; }
            failAll("Камера не поддерживает выбранную комбинацию параметров");
        }
    }

    final class CapCb extends CameraCaptureSession.CaptureCallback {
        @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure f) {
            Object t = r.getTag();
            if (t != null && inflight.remove(t)) { fail("Не удалось сделать снимок"); maybeClose(); }
        }
    }

    static boolean has(int[] a, int v) {
        if (a != null) for (int x : a) if (x == v) return true;
        return false;
    }

    void apply(CaptureRequest.Builder b, CameraCharacteristics c) {
        boolean v = recS != null || videoMode;
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        int af = v ? CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO : CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
        if (has(c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES), af)) b.set(CaptureRequest.CONTROL_AF_MODE, af);
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
        if (v) {
            int fps = recS != null ? recFps : C.clampFps(c, C.videoSize(c, P.vh()), P.fps());
            Range<Integer> r = C.fpsRange(c, fps);
            if (r != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, r);
            if (P.stab() && has(c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES),
                    CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON))
                b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON);
        }
        if (has(c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION), CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON))
            b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON);
        if (c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null) b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
    }

    void repeating() {
        CameraCaptureSession s = ses;
        CameraDevice d = dev;
        CameraCharacteristics c = ch;
        if (s == null || d == null || c == null) return;
        try {
            CaptureRequest.Builder b = d.createCaptureRequest(recS != null ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
            if (prevS != null) b.addTarget(prevS);
            if (recS != null) b.addTarget(recS);
            if (prevS == null && recS == null) b.addTarget(dummyR.getSurface());
            apply(b, c);
            s.setRepeatingRequest(b.build(), null, h);
        } catch (Exception ignored) {}
    }

    int rot(CameraCharacteristics c) {
        Integer so = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
        Integer lf = c.get(CameraCharacteristics.LENS_FACING);
        int dv = ((orientation + 45) / 90 * 90) % 360;
        if (lf != null && lf == CameraCharacteristics.LENS_FACING_FRONT) dv = -dv;
        return ((so == null ? 90 : so) + dv + 360) % 360;
    }

    // ---------- photo ----------

    void flush() {
        CameraCaptureSession s = ses;
        CameraDevice d = dev;
        CameraCharacteristics c = ch;
        if (s == null || d == null || c == null) return;
        while (queued > 0) {
            queued--;
            Surface rs = recS;
            if (rs != null && noSnap) { fail("Фото во время записи недоступно с этими настройками"); continue; }
            ImageReader rd = rs != null ? snapR : photoR;
            if (rd == null) continue;
            try {
                CaptureRequest.Builder b = d.createCaptureRequest(rs != null ? CameraDevice.TEMPLATE_VIDEO_SNAPSHOT : CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(rd.getSurface());
                if (prevS != null) b.addTarget(prevS);
                if (rs != null) b.addTarget(rs);
                apply(b, c);
                b.set(CaptureRequest.JPEG_QUALITY, (byte) P.jq());
                b.set(CaptureRequest.JPEG_ORIENTATION, rot(c));
                Integer id = nextId++;
                b.setTag(id);
                inflight.add(id);
                h.sendMessageDelayed(h.obtainMessage(CAP_TIMEOUT, id, 0), 6000);
                s.capture(b.build(), capCb, h);
            } catch (Exception e) {
                fail("Ошибка снимка: " + e.getMessage());
            }
        }
    }

    @Override
    public void onImageAvailable(ImageReader r) {
        Image img;
        try { img = r.acquireNextImage(); } catch (Exception e) { return; }
        if (img == null) return;
        if (r.getImageFormat() != ImageFormat.JPEG) { img.close(); return; }
        byte[] b;
        try {
            ByteBuffer buf = img.getPlanes()[0].getBuffer();
            b = new byte[buf.remaining()];
            buf.get(b);
        } finally {
            img.close();
        }
        if (!inflight.isEmpty()) inflight.remove(0);
        Uri u = savePhoto(b);
        if (u != null) svc.onSaved(u, false); else fail("Не удалось сохранить фото");
        maybeClose();
    }

    // ---------- video ----------

    void startRec() {
        if (rec != null) return;
        CameraCharacteristics c = cur();
        if (c == null) { fail("Камера не найдена"); return; }
        Size size = C.videoSize(c, P.vh());
        int fps = C.clampFps(c, size, P.fps());
        boolean hevc = P.hevc() && C.enc(C.HEVC, size);
        int br = C.clampBr(hevc ? C.HEVC : C.AVC, P.br() > 0 ? P.br() * 1000000 : C.autoBr(size, fps, hevc));
        boolean audio = P.audio() && svc.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        F f = newVideo();
        if (f == null) { fail("Не удалось создать файл видео"); return; }
        MediaRecorder r = new MediaRecorder(svc);
        try {
            if (audio) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setOutputFile(f.pfd.getFileDescriptor());
            r.setVideoEncodingBitRate(br);
            r.setVideoFrameRate(fps);
            r.setVideoSize(size.getWidth(), size.getHeight());
            r.setVideoEncoder(hevc ? MediaRecorder.VideoEncoder.HEVC : MediaRecorder.VideoEncoder.H264);
            if (audio) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                r.setAudioSamplingRate(48000);
                r.setAudioChannels(2);
                r.setAudioEncodingBitRate(P.ak() * 1000);
            }
            r.setOrientationHint(rot(c));
            r.setMaxFileSize(MAX_FILE);
            r.setOnInfoListener(this);
            r.setOnErrorListener(this);
            r.prepare();
        } catch (Exception e) {
            r.release();
            discard(f);
            fail("Не удалось подготовить запись: " + e.getMessage());
            return;
        }
        f.started = true;
        files.clear();
        files.add(f);
        rec = r;
        recS = r.getSurface();
        recStarted = false;
        recFps = fps;
        noSnap = false;
        busy = true;
        Size ss = C.snap(c, size);
        if (snapR != null) snapR.close();
        snapR = ImageReader.newInstance(ss.getWidth(), ss.getHeight(), ImageFormat.JPEG, 2);
        snapR.setOnImageAvailableListener(this, h);
        ensure();
    }

    void startNow() {
        try {
            rec.start();
            recStarted = true;
            recording = true;
            recStart = System.currentTimeMillis();
            svc.onRec(true, recStart);
        } catch (Exception e) {
            fail("Не удалось начать запись: " + e.getMessage());
            stopRec(true);
        }
    }

    @Override
    public void onInfo(MediaRecorder mr, int what, int extra) {
        if (rec == null) return;
        if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING) {
            F n = newVideo();
            if (n == null) return;
            try { rec.setNextOutputFile(n.pfd.getFileDescriptor()); files.add(n); } catch (Exception e) { discard(n); }
        } else if (what == MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED) {
            for (F f : files) if (f.started && !f.done) { publish(f); f.done = true; svc.onSaved(f.uri, true); break; }
            for (F f : files) if (!f.started) { f.started = true; break; }
        } else if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                || what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
            stopRec(true);
        }
    }

    @Override
    public void onError(MediaRecorder mr, int what, int extra) {
        fail("Ошибка записи (" + what + "/" + extra + ")");
        stopRec(true);
    }

    void stopRec(boolean reopen) {
        MediaRecorder r = rec;
        if (r == null) return;
        if (ses != null) try { ses.stopRepeating(); } catch (Exception ignored) {}
        boolean was = recStarted, ok = was;
        if (was) try { r.stop(); } catch (Exception e) { ok = false; }
        try { r.reset(); } catch (Exception ignored) {}
        try { r.release(); } catch (Exception ignored) {}
        rec = null;
        recS = null;
        recStarted = false;
        recording = false;
        busy = false;
        Uri last = null;
        for (F f : files) {
            if (f.done) continue;
            if (f.started && ok) { publish(f); last = f.uri; } else discard(f);
        }
        files.clear();
        if (was) svc.onRec(false, 0);
        if (last != null) svc.onSaved(last, true);
        if (was && !ok) fail("Видео слишком короткое и не сохранено");
        if (reopen) ensure(); else drop();
    }

    // ---------- MediaStore ----------

    static String stamp() { return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()); }

    static ContentValues cv(String name, String mime) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/HideCam");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        v.put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis());
        return v;
    }

    static ContentValues done() {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        return v;
    }

    F newVideo() {
        ContentResolver cr = svc.getContentResolver();
        try {
            Uri u = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv("VID_" + stamp() + ".mp4", "video/mp4"));
            if (u == null) return null;
            ParcelFileDescriptor p = null;
            try { p = cr.openFileDescriptor(u, "rw"); } catch (Exception ignored) {}
            if (p == null) { cr.delete(u, null, null); return null; }
            F f = new F();
            f.uri = u;
            f.pfd = p;
            return f;
        } catch (Exception e) { return null; }
    }

    void publish(F f) {
        try { f.pfd.close(); } catch (Exception ignored) {}
        try { svc.getContentResolver().update(f.uri, done(), null, null); } catch (Exception ignored) {}
    }

    void discard(F f) {
        try { f.pfd.close(); } catch (Exception ignored) {}
        try { svc.getContentResolver().delete(f.uri, null, null); } catch (Exception ignored) {}
    }

    Uri savePhoto(byte[] d) {
        ContentResolver cr = svc.getContentResolver();
        Uri u = null;
        try {
            u = cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv("IMG_" + stamp() + ".jpg", "image/jpeg"));
            if (u == null) return null;
            OutputStream o = cr.openOutputStream(u);
            o.write(d);
            o.close();
            cr.update(u, done(), null, null);
            return u;
        } catch (Exception e) {
            if (u != null) try { cr.delete(u, null, null); } catch (Exception ignored) {}
            return null;
        }
    }
}
