package dev.linzhao.listen;

import java.util.ArrayDeque;

/** Short, bounded backlog. An expired sentence must never be read as current speech. */
final class UtteranceQueue {
    static final long MAX_AGE_MS = 10_000;
    static final class Utterance {
        final String text;
        final long created, revision;
        Utterance(String text, long created, long revision) {
            this.text = text; this.created = created; this.revision = revision;
        }
        boolean expired(long now) { return now - created > MAX_AGE_MS; }
    }
    private final ArrayDeque<Utterance> items = new ArrayDeque<>();
    private int skipped;

    synchronized void offer(String text, long now, long revision) {
        if (text.trim().isEmpty()) return;
        if (text.codePointCount(0, text.length()) > 80) { skipped++; return; }
        if (items.size() == 2) { items.removeFirst(); skipped++; }
        items.addLast(new Utterance(text, now, revision));
    }

    synchronized Utterance poll(long now) {
        while (!items.isEmpty()) {
            Utterance result = items.removeFirst();
            if (!result.expired(now)) return result;
            skipped++;
        }
        return null;
    }

    synchronized int skipped() { return skipped; }
    synchronized void skip() { skipped++; }
    synchronized void clear() { items.clear(); skipped = 0; }
}
