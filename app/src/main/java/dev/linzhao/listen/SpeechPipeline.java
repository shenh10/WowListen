package dev.linzhao.listen;

import android.content.res.AssetManager;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineStream;
import java.util.ArrayDeque;

/** One owner per native engine. Audio capture/output never calls inference. */
final class SpeechPipeline {
    private final AssetManager assets;
    private final AudioInbox inbox = new AudioInbox(96);
    private final UtteranceQueue utterances = new UtteranceQueue();
    private final SpeechMixer mixer = new SpeechMixer();
    private final Object stateLock = new Object();
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private final Thread recognitionThread, synthesisThread;
    private volatile boolean open = true, recognitionReady, paused;
    private volatile int mode;
    private volatile long revision;
    private volatile float rate = 1;
    private volatile String captions = "", recognitionStatus = "字幕已关闭", synthesisStatus = "";
    private volatile int droppedAudio;

    SpeechPipeline(AssetManager assets) {
        this.assets = assets;
        recognitionThread = new Thread(this::recognize, "WowListen-ASR");
        synthesisThread = new Thread(this::synthesize, "WowListen-TTS");
        recognitionThread.start();
        synthesisThread.start();
    }

    void configure(int newMode, float newRate) {
        synchronized (stateLock) {
            rate = AudioProcessor.bound(newRate, 0.8f, 1.5f);
            if (mode == newMode) return;
            mode = newMode;
            revision++;
            inbox.clear(); utterances.clear(); mixer.clear();
            captions = String.join("\n", history);
            recognitionStatus = mode == 0 ? "字幕已关闭" : "准备中文识别模型…";
            synthesisStatus = "";
        }
    }

    void offer(float[] microphone) {
        if (open && !paused && mode != 0 && recognitionReady && !inbox.offer(microphone)) droppedAudio++;
    }

    void mix(float[] output, float gain) { mixer.mix(output, gain); }
    String captions() { return captions; }
    String status() {
        if (paused) return "自己说话中 · 全部回放与识别已暂停";
        String extra = mode == 2 && !synthesisStatus.isEmpty() ? " · " + synthesisStatus : "";
        int skipped = utterances.skipped();
        return recognitionStatus + extra
                + (skipped > 0 ? "\n复述积压或过长：已跳过 " + skipped + " 句，请以字幕为准" : "")
                + (droppedAudio > 0 ? "\n识别曾跟不上实时音频，已重置 " + droppedAudio + " 次，可能漏字" : "");
    }

    void clear() {
        synchronized (stateLock) {
            revision++;
            history.clear(); captions = "";
            inbox.clear(); utterances.clear(); mixer.clear(); droppedAudio = 0;
            synthesisStatus = "";
        }
    }

    void setPaused(boolean value) {
        synchronized (stateLock) {
            if (paused == value) return;
            paused = value;
            revision++;
            inbox.clear(); utterances.clear(); mixer.clear();
            captions = String.join("\n", history);
            synthesisStatus = "";
        }
    }

    private void recognize() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        OnlineRecognizer recognizer = null;
        OnlineStream stream = null;
        long lastGeneration = -1;
        float[] frame = new float[AudioProcessor.HOP];
        try {
            while (open) {
                if (mode == 0 || paused) { Thread.sleep(100); continue; }
                if (recognizer == null) {
                    recognitionStatus = "首次加载中文识别模型…";
                    recognizer = SpeechModels.recognizer(assets);
                    stream = recognizer.createStream("");
                    inbox.clear();
                    recognitionReady = true;
                }
                long generation = inbox.take(frame);
                if (generation < 0 || !open || mode == 0 || paused) continue;
                if (generation != lastGeneration) {
                    recognizer.reset(stream);
                    lastGeneration = generation;
                }
                long ticket = revision;
                // sherpa performs its own anti-aliased resampling from 48 kHz to 16 kHz.
                stream.acceptWaveform(frame, AudioProcessor.SAMPLE_RATE);
                while (open && recognizer.isReady(stream)) recognizer.decode(stream);
                String text = recognizer.getResult(stream).getText().trim();
                boolean endpoint = recognizer.isEndpoint(stream);
                synchronized (stateLock) {
                    if (open && !paused && mode != 0 && ticket == revision && generation == inbox.generation()) {
                        recognitionStatus = "离线中文识别 · 末行可能修订";
                        if (endpoint && !text.isEmpty()) {
                            if (history.size() == 3) history.removeFirst();
                            history.addLast(text);
                            if (mode == 2) utterances.offer(text, SystemClock.elapsedRealtime(), ticket);
                        }
                        captions = String.join("\n", history);
                        if (!endpoint && !text.isEmpty()) captions += (captions.isEmpty() ? "" : "\n") + "… " + text;
                    }
                }
                if (endpoint) recognizer.reset(stream);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | LinkageError failure) {
            if (open) recognitionStatus = "识别不可用，请停止后重试：" + failure.getMessage();
        } finally {
            recognitionReady = false;
            if (stream != null) stream.release();
            if (recognizer != null) recognizer.release();
        }
    }

    private void synthesize() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        OfflineTts synthesizer = null;
        try {
            while (open) {
                if (mode != 2 || paused) { Thread.sleep(100); continue; }
                if (synthesizer == null) {
                    synthesisStatus = "加载中文合成音色…";
                    synthesizer = SpeechModels.synthesizer(assets);
                }
                if (mixer.busy()) { Thread.sleep(60); continue; }
                UtteranceQueue.Utterance item = utterances.poll(SystemClock.elapsedRealtime());
                if (item == null) {
                    synthesisStatus = "等待短句确认";
                    Thread.sleep(60);
                    continue;
                }
                if (item.revision != revision) continue;
                synthesisStatus = "正在合成复述";
                GeneratedAudio audio = synthesizer.generate(item.text, 0, rate);
                synchronized (stateLock) {
                    if (!open || paused || mode != 2 || item.revision != revision) continue;
                    if (item.expired(SystemClock.elapsedRealtime())
                            || !mixer.enqueue(audio.getSamples(), audio.getSampleRate())) {
                        utterances.skip();
                        continue;
                    }
                    synthesisStatus = "正在复述（固定合成音色）";
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | LinkageError failure) {
            if (open) synthesisStatus = "复述不可用，字幕继续：" + failure.getMessage();
        } finally {
            if (synthesizer != null) synthesizer.release();
        }
    }

    void close() {
        synchronized (stateLock) {
            open = false;
            revision++;
            history.clear(); captions = "";
            inbox.close(); utterances.clear(); mixer.clear();
        }
        recognitionThread.interrupt();
        synthesisThread.interrupt();
    }
}
