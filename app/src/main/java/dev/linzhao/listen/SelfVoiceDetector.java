package dev.linzhao.listen;

import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Experimental speaker verification, NOT target-speaker separation. */
final class SelfVoiceDetector {
    static final String PROFILE_KEY = "selfVoiceProfile";
    static final int WINDOW = 60_000; // 1.25 seconds at 48 kHz
    static final int ENROLL_SAMPLES = 480_000;
    private final Object lock = new Object();
    private final SpeakerAudioWindow window = new SpeakerAudioWindow(WINDOW);
    private final SpeakerGate gate = new SpeakerGate();
    private final SharedPreferences prefs;
    private final AssetManager assets;
    private final Thread worker;
    private volatile boolean open = true, enabled, ready, enrolling;
    private volatile float threshold = 0.65f;
    private volatile String message = "自动压低已关闭";
    private float[] profile;
    private float[] enrollment;
    private int enrollmentSize;
    private long revision, enrollmentStarted;
    private float gain = 1;

    SelfVoiceDetector(AssetManager assets, SharedPreferences prefs) {
        this.assets = assets; this.prefs = prefs;
        profile = SpeakerProfile.decode(prefs.getString(PROFILE_KEY, ""));
        message = profile == null ? "尚未录入你的声音" : "已有本机声纹";
        worker = new Thread(this::run, "WowListen-SelfVoice");
        worker.start();
    }

    boolean hasProfile() { synchronized (lock) { return profile != null; } }
    boolean enrolling() { return enrolling; }
    String status() {
        return message;
    }

    void configure(boolean value, float matchThreshold) {
        synchronized (lock) {
            threshold = AudioProcessor.bound(matchThreshold, 0.45f, 0.85f);
            if (enabled == value) return;
            enabled = value; revision++; gate.clear(); window.clear();
            message = value ? "准备声纹识别…" : "自动压低已关闭";
        }
    }

    boolean startEnrollment() {
        synchronized (lock) {
            if (!open || enrolling) return false;
            revision++; gate.clear(); window.clear();
            enrollment = new float[ENROLL_SAMPLES]; enrollmentSize = 0;
            enrollmentStarted = SystemClock.elapsedRealtime(); enrolling = true;
            message = "准备声纹模型，请稍候…";
            return true;
        }
    }

    void cancelEnrollment() {
        synchronized (lock) {
            revision++; clearEnrollment(); window.clear(); gate.clear();
            message = "录入已取消，原声纹保留";
        }
    }

    boolean deleteProfile() {
        synchronized (lock) {
            // Only report successful deletion after the private preference is removed on disk.
            if (!removeSavedProfile(prefs)) return false;
            revision++; profile = null; enabled = false;
            clearEnrollment(); window.clear(); gate.clear();
            message = "声纹已删除";
            return true;
        }
    }

    static boolean removeSavedProfile(SharedPreferences prefs) {
        if (!prefs.edit().remove(PROFILE_KEY).putBoolean("selfVoiceEnabled", false).commit()) return false;
        return true;
    }

    void reloadSavedProfile() {
        synchronized (lock) {
            profile = SpeakerProfile.decode(prefs.getString(PROFILE_KEY, ""));
            revision++; gate.clear(); window.clear();
        }
    }

    void offer(float[] samples, long now) {
        if (!open || !ready) return;
        synchronized (lock) {
            if (enrolling && enrollment != null) {
                int count = Math.min(samples.length, enrollment.length - enrollmentSize);
                System.arraycopy(samples, 0, enrollment, enrollmentSize, count);
                enrollmentSize += count;
                message = "请独自朗读 · " + Math.min(10, enrollmentSize / 48_000) + "/10 秒";
            } else if (enabled && profile != null) window.append(samples, now);
        }
    }

    boolean suppress(long now) { return open && enabled && !enrolling && gate.suppress(now); }

    void applyGain(float[] output, boolean suppressed) {
        float target = suppressed ? 0.06f : 1;
        for (int i = 0; i < output.length; i++) {
            gain += (target - gain) * (suppressed ? 0.003f : 0.0003f);
            output[i] *= gain;
        }
    }

    private void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        SpeakerEmbeddingExtractor extractor = null;
        float[] samples = new float[WINDOW];
        long previousTime = -1;
        try {
            while (open) {
                if (!enrolling && (!enabled || !hasProfile())) { Thread.sleep(100); continue; }
                if (extractor == null) {
                    message = "加载本地声纹模型…";
                    extractor = new SpeakerEmbeddingExtractor(assets, new SpeakerEmbeddingExtractorConfig(
                            "models/speaker/model.onnx", 2, false, "cpu"));
                    synchronized (lock) {
                        if (!open) break;
                        if (profile != null && profile.length != extractor.dim()) {
                            profile = null;
                            message = "声纹版本不匹配，请重新录入";
                        }
                        ready = true;
                    }
                }
                float[] recording = null, reference;
                long ticket;
                boolean isEnrolling;
                synchronized (lock) {
                    ticket = revision; reference = profile; isEnrolling = enrolling;
                    if (enrolling && enrollment != null && enrollmentSize == ENROLL_SAMPLES) {
                        recording = enrollment; enrollment = null;
                        message = "正在生成本机声纹…";
                    } else if (enrolling && SystemClock.elapsedRealtime() - enrollmentStarted > 30_000) {
                        clearEnrollment();
                        message = "录入超时，请确认麦克风可用后重试";
                    }
                }
                if (recording != null) {
                    try {
                        float[] result = enroll(extractor, recording);
                        synchronized (lock) {
                            if (open && ticket == revision && enrolling) {
                                if (prefs.edit().putString(PROFILE_KEY, SpeakerProfile.encode(result)).commit()) {
                                    profile = result;
                                    message = "声纹录入完成，请勾选自动压低";
                                } else message = "声纹保存失败，请重试";
                                clearEnrollment(); window.clear(); gate.clear();
                            }
                        }
                    } catch (IllegalArgumentException poorAudio) {
                        synchronized (lock) {
                            if (open && ticket == revision) {
                                clearEnrollment(); message = poorAudio.getMessage();
                            }
                        }
                    } finally { Arrays.fill(recording, 0); }
                    continue;
                }
                if (isEnrolling || reference == null) { Thread.sleep(100); continue; }
                long sampleTime = window.copyLatest(samples);
                if (sampleTime < 0 || sampleTime == previousTime) { Thread.sleep(100); continue; }
                previousTime = sampleTime;
                float similarity = SpeakerAudioWindow.rms(samples) < 0.003 ? -1
                        : SpeakerProfile.cosine(reference, extract(extractor, samples));
                long now = SystemClock.elapsedRealtime();
                synchronized (lock) {
                    if (open && enabled && !enrolling && ticket == revision) {
                        gate.update(similarity, threshold, sampleTime, now);
                        message = now - sampleTime > SpeakerGate.FRESH_MS
                                ? "识别跟不上实时声音，暂不压低"
                                : gate.suppress(now) ? "检测到相似声纹 · 正在压低全部返听"
                                : "自动判断中 · 未检测到本人声纹";
                    }
                }
                Thread.sleep(250);
            }
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (RuntimeException | LinkageError error) {
            if (open) message = "声纹识别不可用，请停止后重试：" + error.getMessage();
        } finally {
            synchronized (lock) { ready = false; gate.clear(); clearEnrollment(); window.clear(); }
            Arrays.fill(samples, 0);
            if (extractor != null) extractor.release();
        }
    }

    private float[] enroll(SpeakerEmbeddingExtractor extractor, float[] recording) {
        List<float[]> embeddings = new ArrayList<>();
        float[] part = new float[WINDOW];
        try {
            for (int start = 0; start + WINDOW <= recording.length; start += WINDOW) {
                if (!open || !enrolling) throw new IllegalArgumentException("录入已取消");
                System.arraycopy(recording, start, part, 0, WINDOW);
                if (SpeakerAudioWindow.rms(part) >= 0.003) embeddings.add(SpeakerProfile.normalize(extract(extractor, part)));
            }
            if (embeddings.size() < 5) throw new IllegalArgumentException("声音太轻或停顿过长，请安静环境下重新朗读");
            float[] average = new float[extractor.dim()];
            for (float[] embedding : embeddings) for (int i = 0; i < average.length; i++) average[i] += embedding[i];
            average = SpeakerProfile.normalize(average);
            for (float[] embedding : embeddings) {
                if (SpeakerProfile.cosine(average, embedding) < 0.5f) {
                    throw new IllegalArgumentException("录入声音差异较大，请只由你一人连续朗读");
                }
            }
            return average;
        } finally { Arrays.fill(part, 0); }
    }

    private float[] extract(SpeakerEmbeddingExtractor extractor, float[] samples) {
        OnlineStream stream = extractor.createStream();
        try {
            stream.acceptWaveform(samples, AudioProcessor.SAMPLE_RATE);
            stream.inputFinished();
            if (!extractor.isReady(stream)) throw new IllegalArgumentException("声音片段不足，请重新录入");
            return extractor.compute(stream);
        } finally { stream.release(); }
    }

    private void clearEnrollment() {
        if (enrollment != null) Arrays.fill(enrollment, 0);
        enrollment = null; enrollmentSize = 0; enrolling = false;
    }

    void close() {
        synchronized (lock) {
            open = false; revision++; gate.clear(); window.clear(); clearEnrollment();
            profile = null;
        }
        worker.interrupt();
    }
}
