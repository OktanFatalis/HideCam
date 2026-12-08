package com.hidecam.app;

import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaRecorder;
import android.util.Range;
import android.util.Size;
import java.util.ArrayList;

/** Camera / codec capability helpers. */
final class C {
    static final String AVC = "video/avc", HEVC = "video/hevc";
    static final int[] VH = {2160, 1440, 1080, 720, 480};
    static final int[] FPS = {24, 25, 30, 50, 60};
    static MediaCodecInfo[] codecs;

    static String id(CameraManager m, boolean front) {
        int want = front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
        try {
            String[] ids = m.getCameraIdList();
            for (String i : ids) {
                Integer f = m.getCameraCharacteristics(i).get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == want) return i;
            }
            return ids.length > 0 ? ids[0] : null;
        } catch (Exception e) { return null; }
    }

    static CameraCharacteristics ch(CameraManager m, boolean front) {
        String i = id(m, front);
        try { return i == null ? null : m.getCameraCharacteristics(i); } catch (Exception e) { return null; }
    }

    static StreamConfigurationMap map(CameraCharacteristics c) { return c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP); }
    static float ratio(Size s) { return (float) Math.max(s.getWidth(), s.getHeight()) / Math.min(s.getWidth(), s.getHeight()); }
    static long area(Size s) { return (long) s.getWidth() * s.getHeight(); }
    static boolean same(Size s, float r) { return Math.abs(ratio(s) - r) < 0.02f; }

    static ArrayList<Size> videoSizes(CameraCharacteristics c) {
        ArrayList<Size> out = new ArrayList<>();
        Size[] all = map(c).getOutputSizes(MediaRecorder.class);
        if (all == null) return out;
        for (int h : VH) {
            Size best = null;
            for (Size s : all)
                if (s.getHeight() == h && s.getWidth() > h
                        && (best == null || Math.abs(ratio(s) - 1.7778f) < Math.abs(ratio(best) - 1.7778f))) best = s;
            if (best != null && (enc(AVC, best) || enc(HEVC, best))) out.add(best);
        }
        if (out.isEmpty() && all.length > 0) out.add(all[0]);
        return out;
    }

    static Size videoSize(CameraCharacteristics c, int h) {
        ArrayList<Size> l = videoSizes(c);
        for (Size s : l) if (s.getHeight() <= h) return s;
        return l.isEmpty() ? new Size(1920, 1080) : l.get(l.size() - 1);
    }

    static ArrayList<Integer> fpsOptions(CameraCharacteristics c, Size s) {
        ArrayList<Integer> o = new ArrayList<>();
        Range<Integer>[] rs = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (rs != null) {
            long md = 0;
            try { md = map(c).getOutputMinFrameDuration(MediaRecorder.class, s); } catch (Exception ignored) {}
            int maxF = md > 0 ? Math.round(1e9f / md) : 30;
            for (int f : FPS) {
                if (f > maxF) continue;
                for (Range<Integer> r : rs) if (r.getUpper() == f) { o.add(f); break; }
            }
        }
        if (o.isEmpty()) o.add(30);
        return o;
    }

    static int clampFps(CameraCharacteristics c, Size s, int want) {
        ArrayList<Integer> o = fpsOptions(c, s);
        int best = -1;
        for (int f : o) if (f <= want && f > best) best = f;
        return best > 0 ? best : o.get(0);
    }

    static Range<Integer> fpsRange(CameraCharacteristics c, int fps) {
        Range<Integer>[] rs = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> b = null;
        if (rs != null) for (Range<Integer> r : rs)
            if (r.getUpper() == fps && (b == null || r.getLower() > b.getLower())) b = r;
        return b;
    }

    /** JPEG sizes, largest first. */
    static Size[] jpeg(CameraCharacteristics c) {
        Size[] a = map(c).getOutputSizes(ImageFormat.JPEG);
        if (a == null) return new Size[0];
        for (int i = 1; i < a.length; i++) {
            Size k = a[i];
            int j = i - 1;
            while (j >= 0 && area(a[j]) < area(k)) { a[j + 1] = a[j]; j--; }
            a[j + 1] = k;
        }
        return a;
    }

    static Size first(Size[] a, float r, long maxArea, Size def) {
        for (Size s : a) if (same(s, r) && area(s) <= maxArea) return s;
        return def;
    }

    static Size photoSize(CameraCharacteristics c, String p) {
        Size[] a = jpeg(c);
        if (a.length == 0) return new Size(1920, 1080);
        if ("max169".equals(p)) return first(a, 1.7778f, Long.MAX_VALUE, a[0]);
        if (!"max43".equals(p)) try {
            Size q = Size.parseSize(p);
            for (Size s : a) if (s.equals(q)) return s;
            Size r = first(a, ratio(q), area(q), null);
            if (r != null) return r;
        } catch (Exception ignored) {}
        return first(a, 1.3333f, Long.MAX_VALUE, a[0]);
    }

    static Size preview(CameraCharacteristics c, float aspect) {
        Size[] a = map(c).getOutputSizes(SurfaceTexture.class);
        Size best = null, any = null;
        for (Size s : a) {
            if (Math.max(s.getWidth(), s.getHeight()) > 1920 || Math.min(s.getWidth(), s.getHeight()) > 1080) continue;
            if (any == null || area(s) > area(any)) any = s;
            if (same(s, aspect) && (best == null || area(s) > area(best))) best = s;
        }
        return best != null ? best : any != null ? any : a[a.length - 1];
    }

    static Size snap(CameraCharacteristics c, Size v) {
        Size[] a = jpeg(c);
        Size r = first(a, ratio(v), area(v), null);
        return r != null ? r : a.length > 0 ? a[a.length - 1] : v;
    }

    static Size yuv(CameraCharacteristics c) {
        Size[] a = map(c).getOutputSizes(ImageFormat.YUV_420_888);
        Size b = null;
        if (a != null) for (Size s : a) if (s.getWidth() >= 320 && (b == null || area(s) < area(b))) b = s;
        return b != null ? b : new Size(640, 480);
    }

    static Range<Float> zoom(CameraCharacteristics c) {
        Range<Float> z = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        if (z != null) return z;
        Float mx = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        return new Range<>(1f, mx == null ? 1f : mx);
    }

    private static MediaCodecInfo.VideoCapabilities[] caps(String mime) {
        if (codecs == null) codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        ArrayList<MediaCodecInfo.VideoCapabilities> l = new ArrayList<>();
        for (MediaCodecInfo ci : codecs) {
            if (!ci.isEncoder()) continue;
            for (String t : ci.getSupportedTypes())
                if (t.equalsIgnoreCase(mime)) {
                    try { l.add(ci.getCapabilitiesForType(mime).getVideoCapabilities()); } catch (Exception ignored) {}
                }
        }
        return l.toArray(new MediaCodecInfo.VideoCapabilities[0]);
    }

    static boolean hasEnc(String mime) { return caps(mime).length > 0; }

    static boolean enc(String mime, Size s) {
        for (MediaCodecInfo.VideoCapabilities v : caps(mime)) if (v != null && v.isSizeSupported(s.getWidth(), s.getHeight())) return true;
        return false;
    }

    static int clampBr(String mime, int br) {
        int up = 0;
        for (MediaCodecInfo.VideoCapabilities v : caps(mime)) if (v != null) up = Math.max(up, v.getBitrateRange().getUpper());
        if (up > 0) br = Math.min(br, up);
        return Math.max(500000, br);
    }

    static int autoBr(Size s, int fps, boolean hevc) {
        double v = (double) s.getWidth() * s.getHeight() * fps * (hevc ? 0.11 : 0.18);
        return (int) Math.max(2e6, Math.min(1e8, v));
    }
}
