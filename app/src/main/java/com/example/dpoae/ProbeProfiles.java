package com.example.dpoae;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saved probe calibrations: per test frequency the f2, Overall vol, F1 vol
 * and F2 vol, plus optional reference tone levels from a probe check, so a
 * later check can tell if the probe's output has changed. Stored as JSON in
 * the default SharedPreferences under "probe_profiles".
 */
final class ProbeProfiles {
    private static final String KEY = "probe_profiles";
    private static final String ACTIVE = "active_probe";

    static final class Profile {
        int[] f2 = new int[4];
        float[] base = new float[4], f1v = new float[4], f2v = new float[4];
        // Reference tone levels (app units) from a probe check, per setup;
        // null if not recorded. The enclosed-tube ones keep the original keys.
        double[] refF1, refF2;
        double[] refF1Open, refF2Open;
        int refLengthSec;

        double[] refF1(boolean openAir) {
            return openAir ? refF1Open : refF1;
        }

        double[] refF2(boolean openAir) {
            return openAir ? refF2Open : refF2;
        }
        long savedAt;
    }

    private ProbeProfiles() {
    }

    static String defaultsName() {
        return "Phone defaults (" + Constants.phone + ")";
    }

    static List<String> names(Context c) {
        List<String> out = new ArrayList<>();
        JSONObject all = all(c);
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) out.add(it.next());
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        out.add(0, defaultsName());
        return out;
    }

    static String active(Context c) {
        return prefs(c).getString(ACTIVE, defaultsName());
    }

    /** The calibration currently in use (from the in-memory lookups). */
    static Profile current() {
        Profile p = new Profile();
        for (int i = 0; i < 4; i++) {
            int f2 = Constants.octaves.get(i);
            int f1 = Constants.freqLookup.get(f2);
            p.f2[i] = f2;
            p.base[i] = Constants.vol1Lookup.get(f2);
            p.f1v[i] = Constants.vol3Lookup.get(f1);
            p.f2v[i] = Constants.vol3Lookup.get(f2);
        }
        return p;
    }

    /**
     * True if the frequencies/volumes in use differ from the named
     * calibration (for the phone defaults: if any override is saved).
     */
    static boolean isModified(Context c, String name, Profile saved) {
        if (saved == null) {
            SharedPreferences sp = prefs(c);
            for (int i = 0; i < 4; i++) {
                if (sp.contains("f2Value_" + i) || sp.contains("volumeValue_" + i)
                        || sp.contains("volumeF1te_" + i) || sp.contains("volumeF2te_" + i)) return true;
            }
            return false;
        }
        Profile cur = current();
        for (int i = 0; i < 4; i++) {
            if (cur.f2[i] != saved.f2[i] || Math.abs(cur.base[i] - saved.base[i]) > 1e-4
                    || Math.abs(cur.f1v[i] - saved.f1v[i]) > 1e-4 || Math.abs(cur.f2v[i] - saved.f2v[i]) > 1e-4) {
                return true;
            }
        }
        return false;
    }

    static Profile get(Context c, String name) {
        try {
            JSONObject o = all(c).optJSONObject(name);
            if (o == null) return null;
            Profile p = new Profile();
            for (int i = 0; i < 4; i++) {
                p.f2[i] = o.getJSONArray("f2").getInt(i);
                p.base[i] = (float) o.getJSONArray("base").getDouble(i);
                p.f1v[i] = (float) o.getJSONArray("f1v").getDouble(i);
                p.f2v[i] = (float) o.getJSONArray("f2v").getDouble(i);
            }
            p.refF1 = readArray(o, "refF1");
            p.refF2 = readArray(o, "refF2");
            p.refF1Open = readArray(o, "refF1Open");
            p.refF2Open = readArray(o, "refF2Open");
            p.refLengthSec = o.optInt("refLengthSec", 6);
            p.savedAt = o.optLong("savedAt");
            return p;
        } catch (JSONException e) {
            return null;
        }
    }

    static void save(Context c, String name, Profile p) {
        save(c, name, p, true);
    }

    /** Save a calibration; makeActive=false keeps the one in use unchanged (for backups). */
    static void save(Context c, String name, Profile p, boolean makeActive) {
        try {
            JSONObject o = new JSONObject();
            JSONArray f2 = new JSONArray(), base = new JSONArray(), f1v = new JSONArray(), f2v = new JSONArray();
            for (int i = 0; i < 4; i++) {
                f2.put(p.f2[i]);
                base.put((double) p.base[i]);
                f1v.put((double) p.f1v[i]);
                f2v.put((double) p.f2v[i]);
            }
            o.put("f2", f2).put("base", base).put("f1v", f1v).put("f2v", f2v);
            writeArray(o, "refF1", p.refF1);
            writeArray(o, "refF2", p.refF2);
            writeArray(o, "refF1Open", p.refF1Open);
            writeArray(o, "refF2Open", p.refF2Open);
            o.put("refLengthSec", p.refLengthSec);
            o.put("savedAt", System.currentTimeMillis());
            JSONObject all = all(c);
            all.put(name, o);
            SharedPreferences.Editor e = prefs(c).edit().putString(KEY, all.toString());
            if (makeActive) e.putString(ACTIVE, name);
            e.commit();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double[] readArray(JSONObject o, String key) throws JSONException {
        JSONArray a = o.optJSONArray(key);
        if (a == null) return null;
        double[] out = new double[4];
        for (int i = 0; i < 4; i++) out[i] = a.getDouble(i);
        return out;
    }

    private static void writeArray(JSONObject o, String key, double[] v) throws JSONException {
        if (v == null) return;
        JSONArray a = new JSONArray();
        for (double d : v) a.put(d);
        o.put(key, a);
    }

    static void delete(Context c, String name) {
        JSONObject all = all(c);
        all.remove(name);
        SharedPreferences.Editor e = prefs(c).edit().putString(KEY, all.toString());
        if (name.equals(active(c))) e.putString(ACTIVE, defaultsName());
        e.commit();
    }

    /** Make a saved calibration the one in use (and saved for measurements). */
    static void apply(Context c, String name, Profile p) {
        SharedPreferences.Editor e = prefs(c).edit();
        for (int i = 0; i < 4; i++) {
            if (Constants.octaves.get(i) != p.f2[i]) Constants.setF2(c, i, p.f2[i]);
            e.putFloat("volumeValue_" + i, p.base[i]);
            e.putFloat("volumeF1te_" + i, p.f1v[i]);
            e.putFloat("volumeF2te_" + i, p.f2v[i]);
        }
        e.putString(ACTIVE, name).commit();
        reloadVolumes(c);
    }

    /** Set one frequency's Overall/F1/F2 vol for measurements (saved in preferences). */
    static void applyVolumes(Context c, int i, float base, float f1v, float f2v) {
        prefs(c).edit().putFloat("volumeValue_" + i, base).putFloat("volumeF1te_" + i, f1v)
                .putFloat("volumeF2te_" + i, f2v).commit();
        reloadVolumes(c);
    }

    /** Back to the phone profile's frequencies and volumes from Constants.java. */
    static void applyDefaults(Context c) {
        for (int i = 0; i < 4; i++) {
            if (Constants.octaves.get(i) != Constants.f2Defaults[i]) Constants.setF2(c, i, Constants.f2Defaults[i]);
        }
        SharedPreferences.Editor e = prefs(c).edit();
        for (int i = 0; i < 4; i++) {
            e.remove("f2Value_" + i).remove("volumeValue_" + i).remove("volumeF1te_" + i).remove("volumeF2te_" + i);
        }
        e.putString(ACTIVE, defaultsName()).commit();
        reloadVolumes(c);
    }

    private static void reloadVolumes(Context c) {
        int seal = Constants.SEAL_CHECK_THRESH;   // populateVolume() also resets this
        Constants.populateVolume(c);
        Constants.SEAL_CHECK_THRESH = seal;
    }

    private static JSONObject all(Context c) {
        try {
            return new JSONObject(prefs(c).getString(KEY, "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static SharedPreferences prefs(Context c) {
        return PreferenceManager.getDefaultSharedPreferences(c);
    }
}
