package dev.linzhao.listen;

/** Fixed storage: the audio producer never waits for inference or allocates frames. */
final class AudioInbox {
    private final float[][] frames;
    private int head, size;
    private long generation;
    private boolean closed;

    AudioInbox(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        frames = new float[capacity][AudioProcessor.HOP];
    }

    synchronized boolean offer(float[] samples) {
        if (closed) return false;
        boolean overflow = size == frames.length;
        if (overflow) clear(); // Discontinuous audio must reset the recognizer.
        System.arraycopy(samples, 0, frames[(head + size) % frames.length], 0, AudioProcessor.HOP);
        size++;
        notifyAll();
        return !overflow;
    }

    synchronized long take(float[] target) throws InterruptedException {
        if (size == 0 && !closed) wait(100);
        if (size == 0) return -1;
        System.arraycopy(frames[head], 0, target, 0, AudioProcessor.HOP);
        head = (head + 1) % frames.length;
        size--;
        return generation;
    }

    synchronized long generation() { return generation; }
    synchronized void clear() { head = 0; size = 0; generation++; }
    synchronized void close() { closed = true; clear(); notifyAll(); }
}
