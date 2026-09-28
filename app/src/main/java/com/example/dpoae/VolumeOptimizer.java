package com.example.dpoae;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Raises each test frequency's volume conservatively to the highest level
 * that stays free of distortion, with the probe in a coupler.
 *
 * Per frequency, starting from the current volumes: record f1 + f2
 * (STEP_SECONDS) and analyse it with ProbeAnalysis, then raise F1 and F2
 * together (keeping their level difference) in 1 dB steps, using F1/F2 vol
 * until one reaches 1.0 and then one Overall (stream volume) step. After
 * each step, stop at the first sign of trouble:
 *  - 2f1-f2 or 2f2-f1 detected (6 dB above noise);
 *  - a harmonic (2*f1, 2*f2) appears or rises > HARMONIC_GROWTH_DB re f1;
 *  - compression: a tone rises > COMPRESSION_DB less (or more) than the step;
 *  - mic input peak >= MAX_PEAK_FS.
 * Any failing check is measured again and only counts if it repeats (noise
 * alone flags a product ~6 % of the time). The result is one step below the
 * last clean step (a safety margin), never more than maxIncreaseDb above the
 * start.
 *
 * If the current volume is already too loud (confirmed on a repeat: mic
 * peak, 2f1-f2 or 2f2-f1 detected, or a harmonic above MAX_HARMONIC_DBC),
 * it is lowered instead: F1 and F2 vol together in 1 dB steps (up to
 * DIGITAL_DECREASE_STEPS), then Overall one step at a time (up to
 * OVERALL_DECREASE_STEPS), until two recordings in a row are clean. The
 * result keeps F1/F2 one more step below that (the same margin). If nothing
 * tried is clean the volume is left unchanged.
 */
final class VolumeOptimizer extends Thread {
    static final int STEP_SECONDS = 4;
    static final double STEP_DB = 1.0;
    static final double HARMONIC_GROWTH_DB = 2.0;
    static final double COMPRESSION_DB = 0.6;
    static final double MAX_PEAK_FS = 0.5;
    static final double MAX_HARMONIC_DBC = -40.0;   // 1 %, as in the probe check report
    static final int DIGITAL_DECREASE_STEPS = 6;
    static final int OVERALL_DECREASE_STEPS = 6;

    interface Callback {
        void onProgress(String what);

        void onFinished(List<FreqResult> results, boolean cancelled, String error);
    }

    /** Volumes for one frequency: Overall (stream) index and F1/F2 vol. */
    static final class Setting {
        int streamIndex;
        float v1, v2;

        Setting(int streamIndex, float v1, float v2) {
            this.streamIndex = streamIndex;
            this.v1 = v1;
            this.v2 = v2;
        }

        Setting copy() {
            return new Setting(streamIndex, v1, v2);
        }
    }

    static final class FreqResult {
        int index, f1, f2;
        float baseBefore, v1Before, v2Before, baseAfter, v1After, v2After;
        double gainDb;              // measured f1 level change, after vs before
        int cleanSteps;             // 1 dB steps that passed before stopping
        String stopReason;
        boolean changed;
    }

    private final Activity activity;
    private final double maxIncreaseDb;
    private final Callback callback;
    private final int streamMax;
    private volatile boolean cancelled;

    VolumeOptimizer(Activity activity, double maxIncreaseDb, Callback callback) {
        this.activity = activity;
        this.maxIncreaseDb = maxIncreaseDb;
        this.callback = callback;
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        this.streamMax = am.getStreamMaxVolume(AudioManager.STREAM_SYSTEM);
    }

    void cancel() {
        cancelled = true;
    }

    /** Overall vol that AudioStreamer turns into this stream index ((int)(max * vol)). */
    float baseFor(int streamIndex) {
        return (streamIndex + 0.5f) / streamMax;
    }

    @Override
    public void run() {
        List<FreqResult> results = new ArrayList<>();
        String error = null;
        try {
            for (int i = 0; i < Constants.octaves.size() && !cancelled; i++) {
                results.add(optimize(i));
            }
        } catch (Exception e) {
            error = e.toString();
        }
        final String err = error;
        final boolean wasCancelled = cancelled;
        activity.runOnUiThread(() -> callback.onFinished(results, wasCancelled, err));
    }

    private FreqResult optimize(int i) {
        int f2 = Constants.octaves.get(i);
        int f1 = Constants.freqLookup.get(f2);
        FreqResult fr = new FreqResult();
        fr.index = i; fr.f1 = f1; fr.f2 = f2;
        fr.baseBefore = Constants.vol1Lookup.get(f2);
        fr.v1Before = Constants.vol3Lookup.get(f1);
        fr.v2Before = Constants.vol3Lookup.get(f2);
        fr.baseAfter = fr.baseBefore; fr.v1After = fr.v1Before; fr.v2After = fr.v2Before;
        String name = String.format(Locale.US, "%.1f kHz", f2 / 1000f);

        // Baseline at the current volumes (their exact Overall value, not re-quantised).
        progress(name + ": measuring current volumes");
        ProbeAnalysis.Result base = measure(f1, f2, fr.v1Before, fr.v2Before, fr.baseBefore, i);
        if (base == null) { fr.stopReason = "cancelled"; return fr; }
        String baseProblem = tooLoud(base);
        if (baseProblem != null) {
            ProbeAnalysis.Result again = measure(f1, f2, fr.v1Before, fr.v2Before, fr.baseBefore, i);
            if (again == null) { fr.stopReason = "cancelled"; return fr; }
            if (tooLoud(again) != null) return lower(fr, base, baseProblem, name);
            base = again;
        }

        int k0 = (int) (streamMax * fr.baseBefore);
        List<Setting> accepted = new ArrayList<>();
        List<ProbeAnalysis.Result> acceptedResults = new ArrayList<>();
        Setting cur = new Setting(k0, fr.v1Before, fr.v2Before);
        accepted.add(cur.copy());
        acceptedResults.add(base);
        double g = Math.pow(10, STEP_DB / 20);
        int maxSteps = (int) Math.round(maxIncreaseDb / STEP_DB);

        for (int step = 1; step <= maxSteps && !cancelled; step++) {
            Setting next = cur.copy();
            boolean digital;
            if (cur.v1 * g <= 1f && cur.v2 * g <= 1f) {
                next.v1 = (float) (cur.v1 * g);
                next.v2 = (float) (cur.v2 * g);
                digital = true;
            } else if (cur.streamIndex < streamMax) {
                next.streamIndex = cur.streamIndex + 1;
                digital = false;
            } else {
                fr.stopReason = "stopped: at the hardware maximum";
                break;
            }
            progress(String.format(Locale.US, "%s: trying +%d dB", name, step));
            ProbeAnalysis.Result prev = acceptedResults.get(acceptedResults.size() - 1);
            ProbeAnalysis.Result m = measureSetting(f1, f2, next, i);
            if (m == null) break;

            // An Overall step can be several dB; trim with F1/F2 vol to about one step.
            if (!digital) {
                double jump = m.f1Tone.level - prev.f1Tone.level;
                if (jump > STEP_DB + 0.5) {
                    double trim = Math.pow(10, -(jump - STEP_DB) / 20);
                    next.v1 = (float) (next.v1 * trim);
                    next.v2 = (float) (next.v2 * trim);
                    m = measureSetting(f1, f2, next, i);
                    if (m == null) break;
                }
            }
            double expected = digital ? STEP_DB : Double.NaN;
            String p = problem(m, base, prev, !digital);
            if (p == null && digital) p = compression(m, prev, expected);
            if (p != null) {
                ProbeAnalysis.Result again = measureSetting(f1, f2, next, i);
                if (again == null) break;
                String p2 = problem(again, base, prev, !digital);
                if (p2 == null && digital) p2 = compression(again, prev, expected);
                if (p2 != null) {
                    fr.stopReason = "stopped at +" + step + " dB: " + p2;
                    break;
                }
                m = again;
            }
            accepted.add(next.copy());
            acceptedResults.add(m);
            cur = next;
            if (m.f1Tone.level - base.f1Tone.level >= maxIncreaseDb - 0.25) {
                fr.stopReason = String.format(Locale.US, "reached the +%.0f dB limit", maxIncreaseDb);
                break;
            }
        }
        if (cancelled) fr.stopReason = "cancelled";
        if (fr.stopReason == null) fr.stopReason = String.format(Locale.US, "reached the +%.0f dB limit", maxIncreaseDb);

        // Conservative: one step below the last clean step.
        fr.cleanSteps = accepted.size() - 1;
        int pick = Math.max(0, accepted.size() - 2);
        if (pick > 0 && !cancelled) {
            Setting s = accepted.get(pick);
            fr.baseAfter = baseFor(s.streamIndex);
            if (s.streamIndex == k0) fr.baseAfter = fr.baseBefore;   // Overall unchanged
            fr.v1After = s.v1;
            fr.v2After = s.v2;
            fr.gainDb = acceptedResults.get(pick).f1Tone.level - base.f1Tone.level;
            fr.changed = true;
        }
        return fr;
    }

    /**
     * The current volume is too loud: step F1 and F2 down together until two
     * recordings in a row are clean, then keep one more step below that.
     */
    private FreqResult lower(FreqResult fr, ProbeAnalysis.Result base, String why, String name) {
        double g = Math.pow(10, -STEP_DB / 20);
        int k0 = (int) (streamMax * fr.baseBefore);
        // Candidates, loudest first: F1/F2 vol down 1 dB at a time, then Overall
        // (the hardware volume, where amplifier distortion usually comes from)
        // down one step at a time with F1/F2 vol back at their starting values.
        List<Setting> tries = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        float v1 = fr.v1Before, v2 = fr.v2Before;
        for (int step = 1; step <= DIGITAL_DECREASE_STEPS; step++) {
            v1 = (float) (v1 * g);
            v2 = (float) (v2 * g);
            tries.add(new Setting(k0, v1, v2));
            labels.add(String.format(Locale.US, "F1/F2 -%d dB", step));
        }
        for (int k = k0 - 1; k >= Math.max(1, k0 - OVERALL_DECREASE_STEPS); k--) {
            tries.add(new Setting(k, fr.v1Before, fr.v2Before));
            labels.add(String.format(Locale.US, "Overall %.2f", baseFor(k)));
        }
        for (int t = 0; t < tries.size() && !cancelled; t++) {
            Setting s = tries.get(t);
            progress(String.format(Locale.US, "%s: %s; trying %s", name, why, labels.get(t)));
            ProbeAnalysis.Result m = measureSetting(fr.f1, fr.f2, s, fr.index);
            if (m == null) break;
            if (tooLoud(m) != null) continue;
            ProbeAnalysis.Result again = measureSetting(fr.f1, fr.f2, s, fr.index);
            if (again == null) break;
            if (tooLoud(again) != null) continue;
            // Clean twice: keep F1/F2 one more step down as a margin.
            fr.baseAfter = s.streamIndex == k0 ? fr.baseBefore : baseFor(s.streamIndex);
            fr.v1After = (float) (s.v1 * g);
            fr.v2After = (float) (s.v2 * g);
            fr.gainDb = m.f1Tone.level - base.f1Tone.level - STEP_DB;
            fr.cleanSteps = 0;
            fr.changed = true;
            fr.stopReason = String.format(Locale.US,
                    "lowered: %s at the starting volume; clean at %s, kept 1 dB below that", why, labels.get(t));
            return fr;
        }
        fr.stopReason = cancelled ? "cancelled" : "left unchanged: " + why
                + " at every lower setting tried (check the probe and coupler)";
        return fr;
    }

    /** Too loud on its own terms (no baseline to compare with), or null if acceptable. */
    private String tooLoud(ProbeAnalysis.Result m) {
        if (m.peakFs >= MAX_PEAK_FS) return String.format(Locale.US, "mic input peak %.2f FS", m.peakFs);
        if (m.dp1.detected) return "2f1-f2 detected";
        if (m.dp2.detected) return "2f2-f1 detected";
        for (ProbeAnalysis.Tone h : new ProbeAnalysis.Tone[]{m.harm2f1, m.harm2f2}) {
            if (h.detected && h.dbc > MAX_HARMONIC_DBC) {
                return String.format(Locale.US, "%s harmonic %.0f dBc", h.name, h.dbc);
            }
        }
        return null;
    }

    /** Distortion or clipping in m (compared with the baseline), or null if clean. */
    private String problem(ProbeAnalysis.Result m, ProbeAnalysis.Result base, ProbeAnalysis.Result prev,
                           boolean overallStep) {
        if (m.peakFs >= MAX_PEAK_FS) return String.format(Locale.US, "mic input peak %.2f FS", m.peakFs);
        if (m.dp1.detected) return "2f1-f2 appeared";
        if (m.dp2.detected) return "2f2-f1 appeared";
        for (ProbeAnalysis.Tone[] h : new ProbeAnalysis.Tone[][]{{m.harm2f1, base.harm2f1}, {m.harm2f2, base.harm2f2}}) {
            if (h[0].detected && (!h[1].detected || h[0].dbc > h[1].dbc + HARMONIC_GROWTH_DB)) {
                return h[0].name + " harmonic " + (h[1].detected ? "grew" : "appeared")
                        + String.format(Locale.US, " (%.0f dBc)", h[0].dbc);
            }
        }
        if (overallStep && prev != null) {
            double d1 = m.f1Tone.level - prev.f1Tone.level, d2 = m.f2Tone.level - prev.f2Tone.level;
            if (Math.abs(d1 - d2) > COMPRESSION_DB) return "f1 and f2 rose unequally (compression)";
        }
        return null;
    }

    private String compression(ProbeAnalysis.Result m, ProbeAnalysis.Result prev, double expectedDb) {
        double d1 = m.f1Tone.level - prev.f1Tone.level, d2 = m.f2Tone.level - prev.f2Tone.level;
        if (Math.abs(d1 - expectedDb) > COMPRESSION_DB || Math.abs(d2 - expectedDb) > COMPRESSION_DB) {
            return String.format(Locale.US, "tones rose %.1f/%.1f dB for a %.0f dB step (compression)", d1, d2, expectedDb);
        }
        return null;
    }

    private ProbeAnalysis.Result measureSetting(int f1, int f2, Setting s, int i) {
        return measure(f1, f2, s.v1, s.v2, baseFor(s.streamIndex), i);
    }

    private ProbeAnalysis.Result measure(int f1, int f2, float v1, float v2, float base, int i) {
        if (cancelled) return null;
        short[] rec = ToneIO.playAndRecord(activity, f1, f2, v1, v2, base,
                STEP_SECONDS * Constants.samplingRate, () -> cancelled);
        return rec == null ? null : ProbeAnalysis.analyze(rec, i, f1, f2, STEP_SECONDS, 1);
    }

    private void progress(String what) {
        activity.runOnUiThread(() -> callback.onProgress(what));
    }
}
