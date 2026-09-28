package com.example.dpoae;

import java.util.Arrays;

/**
 * Analysis of one two-tone recording for the probe check, using noise-based
 * segment rejection: 1 s segments after the first second; a segment is
 * dropped only if its noise near 2f1-f2 (never the 2f1-f2 bin itself) is more
 * than REJECT_DB above the median segment; the rest are averaged. Unlike the
 * measurement's segment selection (keep a segment only if the SNR doesn't
 * drop), this doesn't bias the SNR upward, so noise rarely looks like a
 * response. On coupler recordings it gave ~6 % false detections at 6 dB,
 * against ~40 % for the measurement's method (tools/dpoae_debug/compare_detection.py).
 *
 * Levels are in the app's units (10*log10 of FFT power of 16-bit samples,
 * as Signal.calcSNR); dBc is relative to the f1 tone.
 */
final class ProbeAnalysis {
    static final double DETECT_SNR_DB = 6.0;
    static final double REJECT_DB = 6.0;

    static final class Tone {
        String name;
        int freq;
        double level, noise, snr, dbc;
        boolean detected;
    }

    static final class Result {
        int index, f1, f2, lengthSec, run, segmentsUsed, segmentsTotal;
        Tone f1Tone, f2Tone, dp1, dp2, harm2f1, harm2f2;
        double peakFs, noiseLimit;
    }

    private ProbeAnalysis() {
    }

    /** Noise level above which the measurement flags a frequency "noisy" (MeasureFragment). */
    static double noiseLimit(int lengthSec) {
        return 80 - 10 * Math.log10(Math.max(1, lengthSec - 1)) + 25;
    }

    static Result analyze(short[] rec, int index, int f1, int f2, int lengthSec, int run) {
        int fs = Constants.samplingRate;
        int trim = Constants.INIT_SIGNAL_TRIM_LENGTH;
        int nseg = Math.max(0, (rec.length - trim) / fs);
        int dp1 = (int) Math.round(2.0 * f1 - f2);
        int dp2 = 2 * f2 - f1;

        Result r = new Result();
        r.index = index; r.f1 = f1; r.f2 = f2; r.lengthSec = lengthSec; r.run = run;
        r.segmentsTotal = nseg;
        r.noiseLimit = noiseLimit(lengthSec);
        int peak = 0;
        for (short v : rec) peak = Math.max(peak, Math.abs((int) v));
        r.peakFs = peak / 32768.0;
        if (nseg == 0) return r;

        // Noise near 2f1-f2 in each segment (bins 3..202 Hz either side).
        double[][] segs = new double[nseg][fs];
        double[] noise = new double[nseg];
        for (int k = 0; k < nseg; k++) {
            for (int i = 0; i < fs; i++) segs[k][i] = rec[trim + k * fs + i];
            double[] p = power(segs[k]);
            double sum = 0;
            int n = 0;
            for (int b = dp1 - 202; b <= dp1 + 202; b++) {
                if (Math.abs(b - dp1) < 3 || b < 1) continue;
                sum += p[b];
                n++;
            }
            noise[k] = sum / n;
        }
        double[] sorted = noise.clone();
        Arrays.sort(sorted);
        double median = nseg % 2 == 1 ? sorted[nseg / 2] : (sorted[nseg / 2 - 1] + sorted[nseg / 2]) / 2;
        double limit = median * Math.pow(10, REJECT_DB / 10);

        double[] avg = new double[fs];
        int used = 0;
        for (int k = 0; k < nseg; k++) {
            if (noise[k] > limit) continue;
            for (int i = 0; i < fs; i++) avg[i] += segs[k][i];
            used++;
        }
        for (int i = 0; i < fs; i++) avg[i] /= used;
        r.segmentsUsed = used;

        double[] spec = power(avg);
        r.f1Tone = tone("f1", f1, spec, fs, null);
        r.f2Tone = tone("f2", f2, spec, fs, r.f1Tone);
        r.dp1 = tone("2f1-f2", dp1, spec, fs, r.f1Tone);
        r.dp2 = tone("2f2-f1", dp2, spec, fs, r.f1Tone);
        r.harm2f1 = tone("2*f1", 2 * f1, spec, fs, r.f1Tone);
        r.harm2f2 = tone("2*f2", 2 * f2, spec, fs, r.f1Tone);
        return r;
    }

    private static Tone tone(String name, int freq, double[] spec, int seglen, Tone ref) {
        double[] sn = Signal.calcSNR(spec, seglen, freq);
        Tone t = new Tone();
        t.name = name;
        t.freq = freq;
        t.level = sn[0];
        t.noise = sn[1];
        t.snr = sn[0] - sn[1];
        t.detected = t.snr >= DETECT_SNR_DB;
        t.dbc = ref == null ? 0 : t.level - ref.level;
        return t;
    }

    private static double[] power(double[] x) {
        double[] mag = MeasureFragment.fftnative(x, x.length);
        for (int i = 0; i < mag.length; i++) mag[i] = mag[i] * mag[i];
        return mag;
    }
}
