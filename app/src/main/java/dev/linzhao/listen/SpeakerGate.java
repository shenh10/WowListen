package dev.linzhao.listen;

/** Identity estimates expire instead of leaving playback suppressed on a stalled worker. */
final class SpeakerGate {
    static final long FRESH_MS = 800;
    private boolean matched;
    private long measuredAt = Long.MIN_VALUE;

    synchronized void update(float similarity, float threshold, long sampleTime, long now) {
        if (sampleTime > now || now - sampleTime > FRESH_MS || sampleTime < measuredAt) return;
        if (measuredAt == Long.MIN_VALUE || now - measuredAt > FRESH_MS) matched = false;
        float limit = matched ? threshold - 0.08f : threshold;
        matched = Float.isFinite(similarity) && similarity >= limit;
        measuredAt = sampleTime;
    }

    synchronized boolean suppress(long now) {
        return matched && now >= measuredAt && now - measuredAt <= FRESH_MS;
    }

    synchronized void clear() { matched = false; measuredAt = Long.MIN_VALUE; }
}
