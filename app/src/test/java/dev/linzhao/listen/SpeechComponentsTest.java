package dev.linzhao.listen;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SpeechComponentsTest {
    @Test public void captureBufferCopiesInputAndPreservesOrder() throws InterruptedException {
        AudioInbox inbox = new AudioInbox(2);
        float[] input = new float[AudioProcessor.HOP], output = new float[AudioProcessor.HOP];
        input[0] = 0.12f;
        assertTrue(inbox.offer(input));
        input[0] = 0.24f;
        assertTrue(inbox.offer(input));
        input[0] = 0;
        long first = inbox.take(output);
        assertEquals(0.12f, output[0], 0);
        assertEquals(first, inbox.take(output));
        assertEquals(0.24f, output[0], 0);
    }

    @Test public void captureOverflowDropsBacklogAndSignalsDiscontinuity() throws InterruptedException {
        AudioInbox inbox = new AudioInbox(2);
        float[] input = new float[AudioProcessor.HOP], output = new float[AudioProcessor.HOP];
        long original = inbox.generation();
        inbox.offer(input); inbox.offer(input);
        input[0] = 0.5f;
        assertFalse(inbox.offer(input));
        assertTrue(inbox.take(output) > original);
        assertEquals(0.5f, output[0], 0);
        assertEquals(-1, inbox.take(output));
    }

    @Test public void clearInvalidatesFramesAlreadyTakenByWorker() throws InterruptedException {
        AudioInbox inbox = new AudioInbox(2);
        float[] frame = new float[AudioProcessor.HOP];
        inbox.offer(frame);
        long token = inbox.take(frame);
        inbox.clear();
        assertNotEquals(token, inbox.generation());
    }

    @Test public void closedBufferRejectsNewAudio() throws InterruptedException {
        AudioInbox inbox = new AudioInbox(2);
        float[] frame = new float[AudioProcessor.HOP];
        inbox.offer(frame); inbox.close();
        assertFalse(inbox.offer(frame));
        assertEquals(-1, inbox.take(frame));
    }

    @Test public void utteranceBacklogKeepsOnlyTwoRecentSentences() {
        UtteranceQueue queue = new UtteranceQueue();
        queue.offer("第一句", 100, 1);
        queue.offer("第二句", 200, 1);
        queue.offer("第三句", 300, 1);
        assertEquals("第二句", queue.poll(400).text);
        assertEquals("第三句", queue.poll(400).text);
        assertNull(queue.poll(400));
        assertEquals(1, queue.skipped());
    }

    @Test public void expiredSpeechNeverPlays() {
        UtteranceQueue queue = new UtteranceQueue();
        queue.offer("过时信息", 100, 1);
        assertNull(queue.poll(10_101));
        assertEquals(1, queue.skipped());
    }

    @Test public void sentenceAlsoExpiresDuringSlowSynthesis() {
        UtteranceQueue queue = new UtteranceQueue();
        queue.offer("测试", 100, 7);
        UtteranceQueue.Utterance item = queue.poll(200);
        assertEquals(7, item.revision);
        assertFalse(item.expired(10_100));
        assertTrue(item.expired(10_101));
    }

    @Test public void clearCancelsAllQueuedSpeech() {
        UtteranceQueue queue = new UtteranceQueue();
        queue.offer("不应再播放", 0, 1);
        queue.clear();
        assertNull(queue.poll(0));
    }

    @Test public void repeatedRealSentencesAreNotDeduplicated() {
        UtteranceQueue queue = new UtteranceQueue();
        queue.offer("小心", 0, 1); queue.offer("小心", 200, 1);
        assertEquals("小心", queue.poll(300).text);
        assertEquals("小心", queue.poll(300).text);
    }

    @Test public void emptyOrExcessivelyLongSentencesAreNotSynthesized() {
        UtteranceQueue queue = new UtteranceQueue();
        queue.offer("  ", 0, 1);
        char[] longText = new char[81]; Arrays.fill(longText, '长');
        queue.offer(new String(longText), 0, 1);
        assertNull(queue.poll(1));
        assertEquals(1, queue.skipped());
    }

    @Test public void idleMixerPreservesEnvironmentExactly() {
        SpeechMixer mixer = new SpeechMixer();
        float[] environment = new float[AudioProcessor.HOP];
        Arrays.fill(environment, 0.05f);
        mixer.mix(environment, 1);
        for (float sample : environment) assertEquals(0.05f, sample, 0);
    }

    @Test public void speechMixDoesNotMuteAmbientSignal() {
        SpeechMixer mixer = new SpeechMixer();
        float[] voice = new float[16000], environment = new float[AudioProcessor.HOP];
        Arrays.fill(voice, 0.05f);
        assertTrue(mixer.enqueue(voice, 16000));
        for (int frame = 0; frame < 10; frame++) {
            Arrays.fill(environment, 0.05f);
            mixer.mix(environment, 1);
            for (float sample : environment) assertTrue(sample >= 0.05f);
        }
        assertTrue(environment[200] > 0.08f);
    }

    @Test public void mixingResamplesTo48kAndEndsAtCorrectTime() {
        SpeechMixer mixer = new SpeechMixer();
        assertTrue(mixer.enqueue(new float[2400], 24000));
        float[] output = new float[2400];
        mixer.mix(output, 1);
        assertTrue(mixer.busy());
        mixer.mix(output, 1);
        assertFalse(mixer.busy());
    }

    @Test public void clearImmediatelyRemovesPendingSpeech() {
        SpeechMixer mixer = new SpeechMixer();
        float[] voice = new float[1000], output = new float[256];
        Arrays.fill(voice, 1);
        mixer.enqueue(voice, 16000);
        mixer.clear();
        mixer.mix(output, 1);
        assertFalse(mixer.busy());
        for (float sample : output) assertEquals(0, sample, 0);
    }

    @Test public void mixedAudioIsFiniteAndPeakLimited() {
        SpeechMixer mixer = new SpeechMixer();
        float[] voice = new float[10000], output = new float[256];
        Arrays.fill(voice, 1); voice[200] = Float.NaN; voice[300] = Float.POSITIVE_INFINITY;
        mixer.enqueue(voice, 22050);
        for (int frame = 0; frame < 100; frame++) {
            Arrays.fill(output, 0.2f);
            mixer.mix(output, 2);
            for (float sample : output) {
                assertTrue(Float.isFinite(sample));
                assertTrue(Math.abs(sample) <= AudioProcessor.PEAK_LIMIT);
            }
        }
    }

    @Test public void mixerRejectsInvalidOrUnboundedAudio() {
        SpeechMixer mixer = new SpeechMixer();
        assertFalse(mixer.enqueue(new float[0], 16000));
        assertFalse(mixer.enqueue(new float[10], 0));
        assertFalse(mixer.enqueue(new float[160001], 8000));
        assertTrue(mixer.enqueue(new float[10], 16000));
        assertFalse(mixer.enqueue(new float[10], 16000));
    }
}
