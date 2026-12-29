package com.mutzini.flipclock;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** Settings the clock screen saves (JSON), read by the service and the activity. */
final class Prefs {
    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("clock", Context.MODE_PRIVATE);
    }

    static String raw(Context c) {
        return sp(c).getString("state", "");
    }

    static void save(Context c, String json) {
        sp(c).edit().putString("state", json == null ? "" : json).apply();
    }

    static JSONObject state(Context c) {
        try {
            String s = raw(c);
            return s.isEmpty() ? new JSONObject() : new JSONObject(s);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static boolean opt(Context c, String k, boolean def) {
        return state(c).optBoolean(k, def);
    }

    static boolean auto(Context c) {
        return opt(c, "auto", true);
    }

    static boolean autoClose(Context c) {
        return opt(c, "autoClose", true);
    }

    static boolean keep(Context c) {
        return opt(c, "keep", true);
    }

    static boolean floating(Context c) {
        return opt(c, "float", false);
    }
}
