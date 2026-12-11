package dev.linzhao.listen;

import android.content.SharedPreferences;

final class ListeningSettings {
    final float reduction, environment, voice, volume;
    final int speechMode;
    final float speechRate, speechVolume;
    final boolean selfVoiceEnabled;
    final float selfVoiceThreshold;

    ListeningSettings(SharedPreferences prefs) {
        reduction = AudioProcessor.bound(prefs.getFloat("reduction", 0.6f), 0, 1);
        environment = AudioProcessor.bound(prefs.getFloat("environment", 0.45f), 0.2f, 1);
        voice = AudioProcessor.bound(prefs.getFloat("voice", 0.4f), 0, 1);
        volume = AudioProcessor.bound(prefs.getFloat("volume", 0.35f), 0, 2);
        speechMode = Math.max(0, Math.min(2, prefs.getInt("speechMode", 0)));
        speechRate = AudioProcessor.bound(prefs.getFloat("speechRate", 1), 0.8f, 1.5f);
        speechVolume = AudioProcessor.bound(prefs.getFloat("speechVolume", 0.6f), 0, 1);
        selfVoiceEnabled = prefs.getBoolean("selfVoiceEnabled", false);
        selfVoiceThreshold = AudioProcessor.bound(prefs.getFloat("selfVoiceThreshold", 0.65f), 0.45f, 0.85f);
    }
}
