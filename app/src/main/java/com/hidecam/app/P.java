package com.hidecam.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings: every value is stored as a string. */
final class P {
    static SharedPreferences sp;

    static void init(Context c) { if (sp == null) sp = c.getApplicationContext().getSharedPreferences("s", 0); }

    static String s(String k, String d) { return sp.getString(k, d); }
    static int i(String k, int d) { try { return Integer.parseInt(sp.getString(k, null)); } catch (Exception e) { return d; } }
    static boolean b(String k, boolean d) { String v = sp.getString(k, null); return v == null ? d : v.equals("1"); }
    static void put(String k, String v) { sp.edit().putString(k, v).apply(); }
    static void put(String k, boolean v) { put(k, v ? "1" : "0"); }

    static boolean front() { return b("lf", false); }
    static boolean video() { return b("vm", false); }
    static int vh() { return i("vh", 1080); }
    static int fps() { return i("fps", 30); }
    static int br() { return i("br", 0); }
    static boolean hevc() { return "hevc".equals(s("codec", "avc")); }
    static boolean audio() { return b("au", true); }
    static int ak() { return i("ak", 192); }
    static boolean stab() { return b("st", true); }
    static int jq() { return i("jq", 95); }
    static String ps() { return s("ps", "max43"); }
    static boolean snd() { return b("snd", false); }
    static boolean keys() { return b("kb", true); }
    static String dbl() { return s("dbl", "v"); }
    static String up() { return s("up", "n"); }
    static String down() { return s("dn", "p"); }
    static int iv() { return i("iv", 450); }
    static boolean offOnly() { return b("off", false); }
    static boolean inApp() { return b("ia", true); }
    static boolean vib() { return b("vib", true); }
    static String last() { return s("last", null); }
}
