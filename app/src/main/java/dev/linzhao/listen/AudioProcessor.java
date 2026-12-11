package dev.linzhao.listen;

import java.util.Arrays;

/** Streaming, allocation-free spectral attenuation. This is not a sound classifier. */
public final class AudioProcessor {
    public static final int SAMPLE_RATE = 48000;
    public static final int HOP = 256;
    public static final float PEAK_LIMIT = 0.25f;
    private static final int N = HOP * 2;
    private final double[] real = new double[N];
    private final double[] imaginary = new double[N];
    private final double[] window = new double[N];
    private final double[] noise = new double[HOP + 1];
    private final double[] smoothPower = new double[HOP + 1];
    private final double[] minimum = new double[HOP + 1];
    private final double[] spectralGain = new double[HOP + 1];
    private final double[] overlap = new double[HOP];
    private final float[] previous = new float[HOP];
    private int frames;
    private float volume;
    private float mix = 0.45f;
    private float strength = 0.6f;
    private float boost = 0.4f;
    private double limiter = 1;
    private volatile float inputLevel;

    public AudioProcessor() {
        for (int i = 0; i < N; i++) window[i] = Math.sin(Math.PI * i / N);
        Arrays.fill(minimum, Double.POSITIVE_INFINITY);
        Arrays.fill(spectralGain, 1);
    }

    public float inputLevel() { return inputLevel; }

    public static float bound(float value, float min, float max) {
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : min;
    }

    /** Output is delayed by one hop; dry and processed signals share that delay. */
    public void process(float[] input, float[] output, float reduction,
                        float environment, float voiceBoost, float targetVolume) {
        if (input.length != HOP || output.length != HOP || input == output) {
            throw new IllegalArgumentException("Use separate 256-sample input and output arrays");
        }
        reduction = bound(reduction, 0, 1);
        environment = bound(environment, 0.2f, 1);
        voiceBoost = bound(voiceBoost, 0, 1);
        targetVolume = bound(targetVolume, 0, 2);
        strength += (reduction - strength) * 0.08f;
        mix += (environment - mix) * 0.08f;
        boost += (voiceBoost - boost) * 0.08f;
        double energy = 0;
        for (int i = 0; i < HOP; i++) {
            float sample = bound(input[i], -1, 1);
            // Invalid floating-point samples are silence, never a full-scale signal.
            if (!Float.isFinite(input[i])) sample = 0;
            real[i] = previous[i] * window[i];
            real[i + HOP] = sample * window[i + HOP];
            energy += sample * sample;
        }
        inputLevel = (float) Math.sqrt(energy / HOP);
        Arrays.fill(imaginary, 0);
        fft(false);
        for (int k = 0; k <= HOP; k++) {
            double power = real[k] * real[k] + imaginary[k] * imaginary[k];
            if (frames == 0) {
                smoothPower[k] = power;
                noise[k] = power * 0.5;
            }
            smoothPower[k] = 0.8 * smoothPower[k] + 0.2 * power;
            minimum[k] = Math.min(minimum[k], smoothPower[k]);
            // Follow falling floors quickly and rising floors slowly, preserving transients.
            double estimate = Math.max(1e-12, minimum[k]);
            double rate = estimate < noise[k] ? 0.08 : 0.001;
            noise[k] += rate * (estimate - noise[k]);
            double attenuation = Math.sqrt(Math.max(0.04,
                    1 - strength * 1.8 * noise[k] / (smoothPower[k] + 1e-12)));
            double hz = (double) k * SAMPLE_RATE / N;
            // Gentle speech emphasis, only on the processed branch.
            double tone = hz < 160 ? 1 - 0.7 * strength
                    : hz > 6500 ? 1 - 0.6 * strength
                    : hz >= 700 && hz <= 3500 ? 1 + 0.55 * boost : 1;
            double desired = attenuation * tone;
            spectralGain[k] += 0.3 * (desired - spectralGain[k]);
            real[k] *= spectralGain[k];
            imaginary[k] *= spectralGain[k];
            if (k > 0 && k < HOP) {
                real[N - k] *= spectralGain[k];
                imaginary[N - k] *= spectralGain[k];
            }
        }
        if (++frames % 94 == 0) System.arraycopy(smoothPower, 0, minimum, 0, minimum.length);
        fft(true);
        for (int i = 0; i < HOP; i++) {
            double wet = real[i] * window[i] + overlap[i];
            overlap[i] = real[i + HOP] * window[i + HOP];
            volume += (targetVolume - volume) * 0.0002f;
            double sample = (previous[i] * mix + wet * (1 - mix)) * volume;
            double desired = Math.min(1, PEAK_LIMIT / (Math.abs(sample) + 1e-12));
            limiter = desired < limiter ? desired : limiter + (desired - limiter) * 0.0002;
            output[i] = (float) Math.max(-PEAK_LIMIT, Math.min(PEAK_LIMIT, sample * limiter));
            previous[i] = Float.isFinite(input[i]) ? bound(input[i], -1, 1) : 0;
        }
    }

    private void fft(boolean inverse) {
        for (int i = 1, j = 0; i < N; i++) {
            int bit = N >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double temp = real[i]; real[i] = real[j]; real[j] = temp;
                temp = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = temp;
            }
        }
        for (int length = 2; length <= N; length <<= 1) {
            double angle = 2 * Math.PI / length * (inverse ? 1 : -1);
            double stepR = Math.cos(angle), stepI = Math.sin(angle);
            for (int start = 0; start < N; start += length) {
                double wr = 1, wi = 0;
                for (int offset = 0; offset < length / 2; offset++) {
                    int a = start + offset, b = a + length / 2;
                    double tr = real[b] * wr - imaginary[b] * wi;
                    double ti = real[b] * wi + imaginary[b] * wr;
                    real[b] = real[a] - tr; imaginary[b] = imaginary[a] - ti;
                    real[a] += tr; imaginary[a] += ti;
                    double nextR = wr * stepR - wi * stepI;
                    wi = wr * stepI + wi * stepR; wr = nextR;
                }
            }
        }
        if (inverse) for (int i = 0; i < N; i++) { real[i] /= N; imaginary[i] /= N; }
    }
}
