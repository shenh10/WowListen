package dev.linzhao.listen;

import org.junit.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.Assert.*;

public class AudioProcessorTest {
    private static final int H = AudioProcessor.HOP;

    @Test public void silenceDoesNotCreateSound() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H];
        for (int frame = 0; frame < 400; frame++) {
            dsp.process(input, output, 1, 0.2f, 1, 2);
            for (float sample : output) assertEquals(0, sample, 0);
        }
    }

    @Test public void unprocessedSignalReconstructsAcrossFrameBoundaries() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H], last = new float[H];
        Random random = new Random(12);
        for (int frame = 0; frame < 400; frame++) {
            for (int i = 0; i < H; i++) input[i] = (random.nextFloat() - 0.5f) * 0.08f;
            dsp.process(input, output, 0, 0.2f, 0, 1);
            if (frame > 300) for (int i = 0; i < H; i++) assertEquals(last[i], output[i], 0.00002);
            System.arraycopy(input, 0, last, 0, H);
        }
    }

    @Test public void fullEnvironmentMixBypassesSpectralFiltering() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H], last = new float[H];
        Random random = new Random(18);
        for (int frame = 0; frame < 400; frame++) {
            for (int i = 0; i < H; i++) input[i] = (random.nextFloat() - 0.5f) * 0.1f;
            dsp.process(input, output, 1, 1, 1, 1);
            if (frame > 300) for (int i = 0; i < H; i++) assertEquals(last[i], output[i], 0.00002);
            System.arraycopy(input, 0, last, 0, H);
        }
    }

    @Test public void impulseKeepsOneHopDelayAndDoesNotDuplicate() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H];
        for (int i = 0; i < 400; i++) dsp.process(input, output, 0, 1, 0, 1);
        input[37] = 0.1f;
        dsp.process(input, output, 0, 1, 0, 1);
        for (float sample : output) assertEquals(0, sample, 0.000001);
        Arrays.fill(input, 0);
        dsp.process(input, output, 0, 1, 0, 1);
        for (int i = 0; i < H; i++) assertEquals(i == 37 ? 0.1 : 0, output[i], 0.00002);
        dsp.process(input, output, 0, 1, 0, 1);
        for (float sample : output) assertEquals(0, sample, 0.000001);
    }

    @Test public void loudAndInvalidInputNeverExceedsDigitalLimit() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H];
        Random random = new Random(23);
        for (int frame = 0; frame < 500; frame++) {
            for (int i = 0; i < H; i++) input[i] = (random.nextFloat() - 0.5f) * 8;
            input[7] = Float.NaN;
            input[100] = Float.POSITIVE_INFINITY;
            dsp.process(input, output, frame % 2, 0.2f, 1, 2);
            for (float sample : output) {
                assertTrue(Float.isFinite(sample));
                assertTrue(Math.abs(sample) <= AudioProcessor.PEAK_LIMIT);
            }
        }
    }

    @Test public void invalidInputIsSilence() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H];
        Arrays.fill(input, Float.NaN);
        for (int frame = 0; frame < 400; frame++) {
            dsp.process(input, output, 1, 0.2f, 1, 2);
            for (float sample : output) assertEquals(0, sample, 0);
        }
    }

    @Test public void stationaryNoiseEnergyIsReduced() {
        AudioProcessor filtered = new AudioProcessor(), reference = new AudioProcessor();
        float[] input = new float[H], output = new float[H], dry = new float[H];
        Random random = new Random(4);
        double wetEnergy = 0, dryEnergy = 0;
        for (int frame = 0; frame < 1200; frame++) {
            for (int i = 0; i < H; i++) input[i] = (float) (random.nextGaussian() * 0.015);
            filtered.process(input, output, 1, 0.2f, 0, 1);
            reference.process(input, dry, 0, 1, 0, 1);
            if (frame > 600) for (int i = 0; i < H; i++) {
                wetEnergy += output[i] * output[i]; dryEnergy += dry[i] * dry[i];
            }
        }
        assertTrue("Synthetic stationary noise should lose at least 20% energy", wetEnergy < dryEnergy * 0.8);
        assertTrue("Environment path must not be hard-gated", wetEnergy > dryEnergy * 0.03);
    }

    @Test public void syntheticHornOnsetRemainsAudibleWithEnvironmentMix() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H];
        Random random = new Random(5);
        double signalEnergy = 0;
        for (int frame = 0; frame < 700; frame++) {
            for (int i = 0; i < H; i++) {
                double time = (double) (frame * H + i) / AudioProcessor.SAMPLE_RATE;
                input[i] = (float) (random.nextGaussian() * 0.002
                        + (frame >= 600 ? 0.06 * Math.sin(2 * Math.PI * 440 * time) : 0));
            }
            dsp.process(input, output, 1, 0.45f, 0.4f, 1);
            if (frame > 605) for (float sample : output) signalEnergy += sample * sample;
        }
        assertTrue("Only a synthetic onset test, not a real horn detection guarantee",
                Math.sqrt(signalEnergy / (94 * H)) > 0.015);
    }

    @Test public void zeroGainEventuallyMutesAndGainRampsOnStart() {
        AudioProcessor dsp = new AudioProcessor();
        float[] input = new float[H], output = new float[H];
        Arrays.fill(input, 0.1f);
        dsp.process(input, output, 0, 1, 0, 2);
        dsp.process(input, output, 0, 1, 0, 2);
        for (float sample : output) assertTrue(Math.abs(sample) < 0.025);
        for (int frame = 0; frame < 400; frame++) dsp.process(input, output, 0, 1, 0, 0);
        for (float sample : output) assertEquals(0, sample, 0.000001);
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsInPlaceProcessing() {
        float[] same = new float[H];
        new AudioProcessor().process(same, same, 0, 1, 0, 1);
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsWrongFrameSize() {
        new AudioProcessor().process(new float[H - 1], new float[H], 0, 1, 0, 1);
    }
}
