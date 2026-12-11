package dev.linzhao.listen;

import java.util.Arrays;

/** A latest-only sliding window; inference cannot accumulate an audio backlog. */
final class SpeakerAudioWindow {
    private final float[] ring;
    private int next, size;
    private long lastTime;

    SpeakerAudioWindow(int capacity) { ring = new float[capacity]; }

    synchronized void append(float[] frame, long now) {
        for (float sample : frame) {
            ring[next] = Float.isFinite(sample) ? Math.max(-1, Math.min(1, sample)) : 0;
            next = (next + 1) % ring.length;
            if (size < ring.length) size++;
        }
        lastTime = now;
    }

    synchronized long copyLatest(float[] destination) {
        if (destination.length != ring.length) throw new IllegalArgumentException("Window size mismatch");
        if (size < ring.length) return -1;
        int first = ring.length - next;
        System.arraycopy(ring, next, destination, 0, first);
        System.arraycopy(ring, 0, destination, first, next);
        return lastTime;
    }

    synchronized void clear() { Arrays.fill(ring, 0); next = 0; size = 0; lastTime = 0; }

    static double rms(float[] samples) {
        double sum = 0;
        for (float value : samples) sum += value * (double) value;
        return Math.sqrt(sum / samples.length);
    }
}
