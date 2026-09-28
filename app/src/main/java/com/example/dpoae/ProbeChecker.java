package com.example.dpoae;

import android.app.Activity;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;

/**
 * Runs the probe check in the background: for each tone length, `runs`
 * times, each test frequency plays f1 + f2 at the current volumes (as a
 * measurement would) while recording, then ProbeAnalysis scores it.
 * Callbacks arrive on the UI thread.
 */
final class ProbeChecker extends Thread {
    interface Callback {
        void onProgress(int done, int total, String what);

        void onResult(ProbeAnalysis.Result result);

        void onFinished(boolean cancelled, String error);
    }

    private final Activity activity;
    private final int[] lengths;
    private final int runs;
    private final Callback callback;
    private volatile boolean cancelled;

    ProbeChecker(Activity activity, int[] lengths, int runs, Callback callback) {
        this.activity = activity;
        this.lengths = lengths;
        this.runs = runs;
        this.callback = callback;
    }

    void cancel() {
        cancelled = true;
    }

    @Override
    public void run() {
        int fs = Constants.samplingRate;
        int n = Constants.octaves.size();
        int total = lengths.length * runs * n;
        int done = 0;
        String error = null;
        try {
            for (int length : lengths) {
                for (int run = 1; run <= runs && !cancelled; run++) {
                    for (int i = 0; i < n && !cancelled; i++) {
                        int f2 = Constants.octaves.get(i);
                        int f1 = Constants.freqLookup.get(f2);
                        post(done, total, String.format("%d s, run %d/%d: f2 = %d Hz", length, run, runs, f2));
                        short[] rec = playAndRecord(f1, f2, Constants.vol3Lookup.get(f1),
                                Constants.vol3Lookup.get(f2), Constants.vol1Lookup.get(f2), length * fs);
                        if (rec == null) break;
                        final ProbeAnalysis.Result r = ProbeAnalysis.analyze(rec, i, f1, f2, length, run);
                        activity.runOnUiThread(() -> callback.onResult(r));
                        done++;
                    }
                }
                if (cancelled) break;
            }
        } catch (Exception e) {
            error = e.toString();
        }
        final String err = error;
        final boolean wasCancelled = cancelled;
        post(done, total, "");
        activity.runOnUiThread(() -> callback.onFinished(wasCancelled, err));
    }

    private void post(int done, int total, String what) {
        activity.runOnUiThread(() -> callback.onProgress(done, total, what));
    }

    /** Loop a 1 s f1 + f2 buffer (whole-Hz tones loop seamlessly) and record `samples`. */
    private short[] playAndRecord(int f1, int f2, float v1, float v2, float base, int samples) {
        int fs = Constants.samplingRate;
        short[] pulse = SignalGenerator.sine2speaker(f1, f2, fs, fs, v1, v2);
        AudioStreamer sp = new AudioStreamer(activity, pulse, pulse.length, fs,
                AudioManager.STREAM_SYSTEM, base, true);
        AudioRecord rec = null;
        try {
            sp.play(-1);
            int min = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MicSource.preferred(activity), fs, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, fs));
            MicSource.disableEffects(rec.getAudioSessionId(), false);
            short[] out = new short[samples];
            rec.startRecording();
            int got = 0;
            while (got < samples && !cancelled) {
                int r = rec.read(out, got, Math.min(4800, samples - got));
                if (r < 0) throw new IllegalStateException("AudioRecord.read error " + r);
                got += r;
            }
            return got == samples ? out : null;
        } finally {
            if (rec != null) {
                if (rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) rec.stop();
                rec.release();
            }
            sp.stopit();
            sp.track1.release();   // AudioStreamer doesn't release its track
        }
    }
}
