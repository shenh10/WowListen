package dev.linzhao.listen;

/** Mix into the existing, route-checked AudioTrack; never opens another output. */
final class SpeechMixer {
    private float[] audio;
    private int sampleRate;
    private double position;
    private float gain;
    private double limiter = 1;

    synchronized boolean enqueue(float[] samples, int rate) {
        if (audio != null || rate < 8000 || rate > 96000 || samples.length == 0
                || samples.length > rate * 20L) return false;
        audio = samples;
        sampleRate = rate;
        position = 0;
        return true;
    }

    synchronized boolean busy() { return audio != null; }
    synchronized void clear() { audio = null; position = 0; gain = 0; limiter = 1; }

    synchronized void mix(float[] environment, float targetGain) {
        targetGain = AudioProcessor.bound(targetGain, 0, 2);
        for (int i = 0; i < environment.length; i++) {
            gain += (targetGain - gain) * 0.001f;
            double voice = 0;
            if (audio != null) {
                int left = (int) position;
                int right = Math.min(left + 1, audio.length - 1);
                double fraction = position - left;
                float a = Float.isFinite(audio[left]) ? audio[left] : 0;
                float b = Float.isFinite(audio[right]) ? audio[right] : 0;
                // Short edge fades prevent clicks when a generated sentence begins or ends.
                double fade = Math.min(1, Math.min(position + 1, audio.length - position) / (sampleRate * 0.005));
                voice = (a + (b - a) * fraction) * gain * fade;
                position += (double) sampleRate / AudioProcessor.SAMPLE_RATE;
                if (position >= audio.length) audio = null;
            }
            double ambient = Float.isFinite(environment[i]) ? environment[i] : 0;
            double sample = ambient + voice;
            double needed = Math.min(1, AudioProcessor.PEAK_LIMIT / (Math.abs(sample) + 1e-12));
            limiter = needed < limiter ? needed : limiter + (needed - limiter) * 0.0002;
            environment[i] = (float) Math.max(-AudioProcessor.PEAK_LIMIT,
                    Math.min(AudioProcessor.PEAK_LIMIT, sample * limiter));
        }
    }
}
