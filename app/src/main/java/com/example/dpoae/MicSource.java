package com.example.dpoae;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.util.Log;

/**
 * Chooses the least-processed recording source for DPOAE measurements and
 * turns off input effects.
 *
 * AudioSource.DEFAULT (what the app used unless Constants.AGC was set) has no
 * guarantees: the vendor audio HAL may filter or process it, and it can
 * differ between phones and firmware. UNPROCESSED is required to be flat with
 * no filtering or noise reduction; VOICE_RECOGNITION (always available) has
 * AGC and noise reduction off by default.
 */
final class MicSource {
    private MicSource() {
    }

    static int preferred(Context context) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        boolean unprocessed = am != null
                && am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) != null;
        int source = unprocessed
                ? MediaRecorder.AudioSource.UNPROCESSED
                : MediaRecorder.AudioSource.VOICE_RECOGNITION;
        Log.e("micsource", "using " + name(source));
        return source;
    }

    static String name(int source) {
        switch (source) {
            case MediaRecorder.AudioSource.UNPROCESSED: return "UNPROCESSED";
            case MediaRecorder.AudioSource.VOICE_RECOGNITION: return "VOICE_RECOGNITION";
            case MediaRecorder.AudioSource.DEFAULT: return "DEFAULT";
            case MediaRecorder.AudioSource.MIC: return "MIC";
            default: return "source " + source;
        }
    }

    /**
     * Explicitly disable any AGC, noise suppressor or echo canceller the
     * platform offers on this recording session (AGC only if agcOn is false).
     */
    static void disableEffects(int sessionId, boolean agcOn) {
        if (AutomaticGainControl.isAvailable()) {
            AutomaticGainControl agc = AutomaticGainControl.create(sessionId);
            if (agc != null) agc.setEnabled(agcOn);
        }
        if (NoiseSuppressor.isAvailable()) {
            NoiseSuppressor ns = NoiseSuppressor.create(sessionId);
            if (ns != null) ns.setEnabled(false);
        }
        if (AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler aec = AcousticEchoCanceler.create(sessionId);
            if (aec != null) aec.setEnabled(false);
        }
    }
}
