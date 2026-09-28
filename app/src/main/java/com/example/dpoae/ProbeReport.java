package com.example.dpoae;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Turns probe-check results into a verdict and a readable report, averaged
 * over runs for each tone length and test frequency.
 *
 * Rules (probe in a coupler, so any distortion product is the hardware):
 * FAIL  clipping; a probe tone missing; 2f1-f2 detected (the measured
 *       frequency: it would fake a response in every ear).
 * WARN  2f2-f1 detected; a harmonic above -40 dBc (1 %); tone level more
 *       than 3 dB from the saved reference; noise above the measurement's
 *       "noisy" limit.
 * With several runs a product counts as detected when found in more than
 * 20 % of them (about 6 % of noise-only runs pass by chance); with one run
 * any detection counts, and the report suggests a detailed check.
 */
final class ProbeReport {
    static final String PASS = "PASS", WARN = "WARN", FAIL = "FAIL";
    private static final double MAX_REF_DIFF_DB = 3.0;
    private static final double MAX_HARMONIC_DBC = -40.0;
    private static final double DETECT_FRACTION = 0.2;

    String verdict = PASS;
    String text = "";
    /** Mean f1/f2 levels at the longest length, to store as a calibration's reference. */
    double[] refF1 = new double[4], refF2 = new double[4];
    int refLengthSec;
    boolean openAir;
    /** Per tone length (s): one row per test frequency, for the results table and plot. */
    final TreeMap<Integer, List<Row>> rows = new TreeMap<>();
    final List<String> issues = new ArrayList<>();

    /** Averages for one test frequency at one tone length. */
    static final class Row {
        int f1, f2, dp1Freq, dp2Freq, runs;
        String status;
        List<String> notes;
        double f1Level, f1Sd, f2Level, f2Sd;
        Double f1VsRef, f2VsRef;          // null without a saved reference
        double dp1Snr, dp1Sd, dp1Dbc, dp2Snr, dp2Sd, dp2Dbc, h1Dbc, h2Dbc;
        int dp1Det, dp2Det, h1Det, h2Det;
        double noise, noiseLimit, peak;
    }

    private ProbeReport() {
    }

    static ProbeReport build(List<ProbeAnalysis.Result> results, ProbeProfiles.Profile reference, String profileName,
                             boolean openAir) {
        ProbeReport rep = new ProbeReport();
        rep.openAir = openAir;
        double[] refF1 = reference == null ? null : reference.refF1(openAir);
        double[] refF2 = reference == null ? null : reference.refF2(openAir);
        StringBuilder sb = new StringBuilder();
        List<String> issues = new ArrayList<>();
        TreeMap<Integer, List<ProbeAnalysis.Result>> byLength = new TreeMap<>();
        for (ProbeAnalysis.Result r : results) {
            if (r.f1Tone == null) continue;
            byLength.computeIfAbsent(r.lengthSec, k -> new ArrayList<>()).add(r);
        }
        if (byLength.isEmpty()) {
            rep.verdict = FAIL;
            rep.text = "No complete runs.";
            return rep;
        }
        rep.refLengthSec = byLength.lastKey();
        sb.append("Probe: ").append(profileName).append('\n');
        sb.append("Setup: ").append(openAir ? "open air" : "enclosed tube")
                .append(refF1 != null ? " (vs saved reference)" : " (no saved reference for this setup)").append('\n');
        sb.append("Levels in app dB; dBc re f1. 'det' = runs\nwith the product 6 dB above noise;\n'n.d.' = not detected (below noise).\n");

        for (int length : byLength.keySet()) {
            List<ProbeAnalysis.Result> rs = byLength.get(length);
            int runs = 0;
            for (ProbeAnalysis.Result r : rs) runs = Math.max(runs, r.run);
            sb.append("\n== ").append(length).append(" s tones, ").append(runs).append(runs == 1 ? " run" : " runs").append(" ==\n");
            for (int i = 0; i < 4; i++) {
                List<ProbeAnalysis.Result> fr = new ArrayList<>();
                for (ProbeAnalysis.Result r : rs) if (r.index == i) fr.add(r);
                if (fr.isEmpty()) continue;
                ProbeAnalysis.Result first = fr.get(0);
                String status = PASS;
                List<String> notes = new ArrayList<>();
                String where = String.format(Locale.US, "%d s, f2 %d Hz", length, first.f2);

                double peak = 0;
                for (ProbeAnalysis.Result r : fr) peak = Math.max(peak, r.peakFs);
                double[] f1 = stats(fr, r -> r.f1Tone.level), f2 = stats(fr, r -> r.f2Tone.level);
                double[] f1snr = stats(fr, r -> r.f1Tone.snr), f2snr = stats(fr, r -> r.f2Tone.snr);
                double[] dp1 = stats(fr, r -> r.dp1.snr), dp1c = stats(fr, r -> r.dp1.dbc);
                double[] dp2 = stats(fr, r -> r.dp2.snr), dp2c = stats(fr, r -> r.dp2.dbc);
                double[] h1 = stats(fr, r -> r.harm2f1.dbc), h2 = stats(fr, r -> r.harm2f2.dbc);
                double[] noise = stats(fr, r -> r.dp1.noise);
                int dp1det = count(fr, r -> r.dp1.detected), dp2det = count(fr, r -> r.dp2.detected);
                int h1det = count(fr, r -> r.harm2f1.detected), h2det = count(fr, r -> r.harm2f2.detected);
                int n = fr.size();
                if (length == rep.refLengthSec) {
                    rep.refF1[i] = f1[0];
                    rep.refF2[i] = f2[0];
                }

                if (peak >= 0.99) { status = FAIL; notes.add("clipping"); issues.add(where + ": input clips (lower Overall vol or F1/F2 vol)"); }
                if (f1snr[0] < Constants.TONE_F1_MIN_THRESH || f2snr[0] < Constants.TONE_F2_MIN_THRESH) {
                    status = FAIL; notes.add("tone missing");
                    issues.add(where + ": a probe tone is weak or missing (speaker, wiring, or volume)");
                }
                if (flagged(dp1det, n)) {
                    status = FAIL; notes.add("2f1-f2 artifact");
                    issues.add(where + ": 2f1-f2 present with no ear (" + fmt(dp1c[0]) + " dBc); "
                            + "this probe would fake a response here");
                }
                if (flagged(dp2det, n)) {
                    status = worse(status, WARN); notes.add("2f2-f1");
                    issues.add(where + ": 2f2-f1 distortion (" + fmt(dp2c[0]) + " dBc); hardware nonlinearity, "
                            + "check levels, ground wiring, mic gain");
                }
                if ((flagged(h1det, n) && h1[0] > MAX_HARMONIC_DBC) || (flagged(h2det, n) && h2[0] > MAX_HARMONIC_DBC)) {
                    status = worse(status, WARN); notes.add("harmonics");
                    issues.add(where + ": harmonic distortion above 1 % (speaker or amp overdriven)");
                }
                if (refF1 != null) {
                    double d1 = f1[0] - refF1[i], d2 = f2[0] - refF2[i];
                    if (Math.abs(d1) > MAX_REF_DIFF_DB || Math.abs(d2) > MAX_REF_DIFF_DB) {
                        status = worse(status, WARN); notes.add("level vs ref");
                        issues.add(where + String.format(Locale.US, ": levels differ from the saved reference "
                                + "(f1 %+.1f, f2 %+.1f dB): blocked port, fit, or changed hardware", d1, d2));
                    }
                }
                if (noise[0] >= first.noiseLimit) {
                    status = worse(status, WARN); notes.add("noisy");
                    issues.add(where + ": noise above the measurement's limit");
                }
                rep.verdict = worse(rep.verdict, status);

                Row row = new Row();
                row.f1 = first.f1; row.f2 = first.f2; row.dp1Freq = first.dp1.freq; row.dp2Freq = first.dp2.freq;
                row.runs = n; row.status = status; row.notes = notes;
                row.f1Level = f1[0]; row.f1Sd = f1[1]; row.f2Level = f2[0]; row.f2Sd = f2[1];
                if (refF1 != null) {
                    row.f1VsRef = f1[0] - refF1[i];
                    row.f2VsRef = f2[0] - refF2[i];
                }
                row.dp1Snr = dp1[0]; row.dp1Sd = dp1[1]; row.dp1Dbc = dp1c[0]; row.dp1Det = dp1det;
                row.dp2Snr = dp2[0]; row.dp2Sd = dp2[1]; row.dp2Dbc = dp2c[0]; row.dp2Det = dp2det;
                row.h1Dbc = h1[0]; row.h2Dbc = h2[0]; row.h1Det = h1det; row.h2Det = h2det;
                row.noise = noise[0]; row.noiseLimit = first.noiseLimit; row.peak = peak;
                rep.rows.computeIfAbsent(length, k -> new ArrayList<>()).add(row);

                sb.append(String.format(Locale.US, "%d kHz  f1 %d  f2 %d Hz  %s\n",
                        Math.round(first.f2 / 1000f), first.f1, first.f2, status));
                sb.append(String.format(Locale.US, " tones  f1 %s  f2 %s\n", ms(f1, n), ms(f2, n)));
                if (refF1 != null) {
                    sb.append(String.format(Locale.US, "        vs ref f1 %+.1f  f2 %+.1f dB\n",
                            f1[0] - refF1[i], f2[0] - refF2[i]));
                }
                sb.append(String.format(Locale.US, " 2f1-f2 %5d Hz SNR %s  %d/%d det\n", first.dp1.freq, ms(dp1, n), dp1det, n));
                sb.append(String.format(Locale.US, " 2f2-f1 %5d Hz SNR %s  %d/%d det\n", first.dp2.freq, ms(dp2, n), dp2det, n));
                sb.append(String.format(Locale.US, "        %s; 2*f1 %s  2*f2 %s\n",
                        dbc(dp2c[0], dp2det), dbc(h1[0], h1det), dbc(h2[0], h2det)));
                sb.append(String.format(Locale.US, " noise %.1f (limit %.0f)  peak %.2f FS\n", noise[0], first.noiseLimit, peak));
                if (!notes.isEmpty()) sb.append(" -> ").append(String.join(", ", notes)).append('\n');
            }
        }

        sb.append("\n");
        if (issues.isEmpty()) {
            sb.append("No problems found.\n");
        } else {
            sb.append("Issues:\n");
            for (String s : issues) sb.append("- ").append(s).append('\n');
        }
        boolean singleRun = true;
        for (ProbeAnalysis.Result r : results) if (r.run > 1) singleRun = false;
        if (singleRun && !PASS.equals(rep.verdict)) {
            sb.append("\nA single run flags noise as a product about 6 % of the time; "
                    + "run a detailed check (5+ runs) to confirm.\n");
        }
        rep.text = sb.toString();
        rep.issues.addAll(issues);
        return rep;
    }

    /** Per-run results as CSV in the app's files folder; returns the file. */
    static File saveCsv(Context c, List<ProbeAnalysis.Result> results, String profileName, boolean openAir)
            throws IOException {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File f = new File(c.getExternalFilesDir(null),
                "probecheck-" + profileName.replaceAll("[^A-Za-z0-9_-]", "_") + "-" + stamp + ".csv");
        try (FileWriter w = new FileWriter(f)) {
            w.write("setup,run,length_s,index,f1,f2,f1_level,f1_snr,f2_level,f2_snr,"
                    + "dp1_freq,dp1_level,dp1_noise,dp1_snr,dp1_dbc,dp1_detected,"
                    + "dp2_freq,dp2_level,dp2_noise,dp2_snr,dp2_dbc,dp2_detected,"
                    + "h2f1_dbc,h2f1_detected,h2f2_dbc,h2f2_detected,peak_fs,segments_used,segments_total\n");
            for (ProbeAnalysis.Result r : results) {
                if (r.f1Tone == null) continue;
                w.write(openAir ? "open_air," : "tube,");
                w.write(String.format(Locale.US,
                        "%d,%d,%d,%d,%d,%.2f,%.2f,%.2f,%.2f,%d,%.2f,%.2f,%.2f,%.2f,%b,%d,%.2f,%.2f,%.2f,%.2f,%b,%.2f,%b,%.2f,%b,%.4f,%d,%d\n",
                        r.run, r.lengthSec, r.index, r.f1, r.f2, r.f1Tone.level, r.f1Tone.snr, r.f2Tone.level, r.f2Tone.snr,
                        r.dp1.freq, r.dp1.level, r.dp1.noise, r.dp1.snr, r.dp1.dbc, r.dp1.detected,
                        r.dp2.freq, r.dp2.level, r.dp2.noise, r.dp2.snr, r.dp2.dbc, r.dp2.detected,
                        r.harm2f1.dbc, r.harm2f1.detected, r.harm2f2.dbc, r.harm2f2.detected,
                        r.peakFs, r.segmentsUsed, r.segmentsTotal));
            }
        }
        return f;
    }

    private interface Metric {
        double of(ProbeAnalysis.Result r);
    }

    private interface Test {
        boolean of(ProbeAnalysis.Result r);
    }

    /** {mean, sample standard deviation} */
    private static double[] stats(List<ProbeAnalysis.Result> rs, Metric m) {
        double sum = 0;
        for (ProbeAnalysis.Result r : rs) sum += m.of(r);
        double mean = sum / rs.size();
        double ss = 0;
        for (ProbeAnalysis.Result r : rs) ss += (m.of(r) - mean) * (m.of(r) - mean);
        return new double[]{mean, rs.size() > 1 ? Math.sqrt(ss / (rs.size() - 1)) : 0};
    }

    private static int count(List<ProbeAnalysis.Result> rs, Test t) {
        int n = 0;
        for (ProbeAnalysis.Result r : rs) if (t.of(r)) n++;
        return n;
    }

    private static boolean flagged(int detections, int runs) {
        return runs == 1 ? detections == 1 : detections > DETECT_FRACTION * runs;
    }

    private static String worse(String a, String b) {
        int ra = a.equals(FAIL) ? 2 : a.equals(WARN) ? 1 : 0, rb = b.equals(FAIL) ? 2 : b.equals(WARN) ? 1 : 0;
        return ra >= rb ? a : b;
    }

    private static String ms(double[] s, int n) {
        return n > 1 ? String.format(Locale.US, "%.1f±%.1f", s[0], s[1]) : String.format(Locale.US, "%.1f", s[0]);
    }

    /** A product's level re f1, or "n.d." if it was never above the noise. */
    private static String dbc(double mean, int detections) {
        return detections == 0 ? "n.d." : String.format(Locale.US, "%.0f dBc", mean);
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.0f", v);
    }
}
