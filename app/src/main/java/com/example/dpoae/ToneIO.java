package com.example.dpoae;

import android.app.Activity;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;

import java.util.function.BooleanSupplier;

/** Play f1 + f2 (as a measurement does) while recording, for the probe check and volume optimizer. */
final class ToneIO {
    private ToneIO() {
    }

    /**
     * Loop a 1 s f1 + f2 buffer (whole-Hz tones loop seamlessly) at the given
     * F1/F2 vol and Overall vol, and record `samples` from the least-processed
     * mic source. Returns null if cancelled.
     */
    static short[] playAndRecord(Activity activity, int f1, int f2, float v1, float v2, float base, int samples,
                                 BooleanSupplier cancelled) {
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
            while (got < samples && !cancelled.getAsBoolean()) {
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
