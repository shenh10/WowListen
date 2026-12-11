package dev.linzhao.listen;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SelfVoiceTest {
    @Test public void profileRoundtripPreservesDirection() {
        float[] embedding = new float[192];
        for (int i = 0; i < embedding.length; i++) embedding[i] = i - 90;
        float[] decoded = SpeakerProfile.decode(SpeakerProfile.encode(embedding));
        assertNotNull(decoded);
        assertEquals(1, SpeakerProfile.cosine(embedding, decoded), 0.000001);
        assertEquals(1, SpeakerProfile.cosine(decoded, decoded), 0.000001);
    }

    @Test public void invalidProfileFailsClosed() {
        assertNull(SpeakerProfile.decode(null));
        assertNull(SpeakerProfile.decode(""));
        assertNull(SpeakerProfile.decode("old-model,1,2,3"));
        StringBuilder zeros = new StringBuilder(SpeakerProfile.MODEL);
        for (int i = 0; i < 192; i++) zeros.append(",0");
        assertNull(SpeakerProfile.decode(zeros.toString()));
        assertNull(SpeakerProfile.decode(zeros + ",NaN"));
        assertNull(SpeakerProfile.decode(zeros + ",Infinity"));
    }

    @Test public void cosineRejectsInvalidVectorsAndDistinguishesDirections() {
        assertEquals(1, SpeakerProfile.cosine(new float[]{1, 0}, new float[]{4, 0}), 0);
        assertEquals(0, SpeakerProfile.cosine(new float[]{1, 0}, new float[]{0, 1}), 0);
        assertEquals(-1, SpeakerProfile.cosine(new float[]{1}, new float[]{-1}), 0);
        assertEquals(-1, SpeakerProfile.cosine(new float[]{0}, new float[]{0}), 0);
        assertEquals(-1, SpeakerProfile.cosine(new float[]{Float.NaN}, new float[]{1}), 0);
        assertEquals(-1, SpeakerProfile.cosine(new float[]{1, 2}, new float[]{1}), 0);
    }

    @Test public void gateHasHysteresisAndRestoresOnDifferentSpeaker() {
        SpeakerGate gate = new SpeakerGate();
        gate.update(0.7f, 0.65f, 1000, 1100);
        assertTrue(gate.suppress(1100));
        gate.update(0.6f, 0.65f, 1200, 1250);
        assertTrue(gate.suppress(1250));
        gate.update(0.5f, 0.65f, 1300, 1350);
        assertFalse(gate.suppress(1350));
    }

    @Test public void staleDecisionsCannotLeavePlaybackSuppressed() {
        SpeakerGate gate = new SpeakerGate();
        gate.update(0.9f, 0.65f, 1000, 1100);
        assertTrue(gate.suppress(1800));
        assertFalse(gate.suppress(1801));
        gate.update(0.9f, 0.65f, 1000, 2000);
        assertFalse(gate.suppress(2000));
        gate.update(0.6f, 0.65f, 2100, 2200);
        assertFalse(gate.suppress(2200));
    }

    @Test public void olderResultCannotOverrideNewerSpeakerDecision() {
        SpeakerGate gate = new SpeakerGate();
        gate.update(0.1f, 0.65f, 2000, 2100);
        gate.update(0.9f, 0.65f, 1900, 2150);
        assertFalse(gate.suppress(2150));
        gate.update(Float.NaN, 0.65f, 2200, 2250);
        assertFalse(gate.suppress(2250));
    }

    @Test public void clearingGateImmediatelyRestoresAudio() {
        SpeakerGate gate = new SpeakerGate();
        gate.update(1, 0.65f, 0, 0);
        assertTrue(gate.suppress(0));
        gate.clear();
        assertFalse(gate.suppress(0));
    }

    @Test public void slidingWindowAlwaysReturnsLatestAudioInTimeOrder() {
        SpeakerAudioWindow window = new SpeakerAudioWindow(4);
        float[] output = new float[4];
        window.append(new float[]{0.1f, 0.2f}, 10);
        assertEquals(-1, window.copyLatest(output));
        window.append(new float[]{0.3f, 0.4f, 0.5f}, 20);
        assertEquals(20, window.copyLatest(output));
        assertArrayEquals(new float[]{0.2f, 0.3f, 0.4f, 0.5f}, output, 0);
        window.append(new float[]{0.6f, 0.7f, 0.8f, 0.9f, 1}, 30);
        assertEquals(30, window.copyLatest(output));
        assertArrayEquals(new float[]{0.7f, 0.8f, 0.9f, 1}, output, 0);
    }

    @Test public void clearingWindowRequiresFreshAudio() {
        SpeakerAudioWindow window = new SpeakerAudioWindow(4);
        float[] output = new float[4];
        window.append(new float[]{1, 1, 1, 1}, 10);
        window.clear();
        assertEquals(-1, window.copyLatest(output));
        window.append(new float[]{0, 0, 0, 0}, 20);
        assertEquals(20, window.copyLatest(output));
        assertArrayEquals(new float[4], output, 0);
    }

    @Test public void sampleWindowClampsMalformedAudio() {
        SpeakerAudioWindow window = new SpeakerAudioWindow(4);
        float[] output = new float[4];
        window.append(new float[]{Float.NaN, Float.POSITIVE_INFINITY, 2, -2}, 10);
        window.copyLatest(output);
        assertArrayEquals(new float[]{0, 0, 1, -1}, output, 0);
        Arrays.fill(output, 0);
        assertEquals(0, SpeakerAudioWindow.rms(output), 0);
    }
}
