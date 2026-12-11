package dev.linzhao.listen;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRouting;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;

public final class ListeningService extends Service {
    public static final String STOP = "dev.linzhao.listen.STOP";
    public static volatile boolean active;
    public static volatile String status = "准备好后，连接耳机开始聆听";
    public static volatile float level;
    public static volatile SelfVoiceDetector selfVoice;
    private SelfVoiceDetector voiceDetector;
    public static volatile SpeechPipeline speech;
    private SpeechPipeline pipeline;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object outputLock = new Object();
    private volatile boolean running;
    private volatile ListeningSettings settings;
    private AudioManager manager;
    private AudioFocusRequest focus;
    private SharedPreferences prefs;
    private PowerManager.WakeLock wakeLock;
    private AudioTrack track;
    private int selectedId;
    private volatile boolean routeConfirmed;
    private boolean focusHeld;
    private boolean stopping;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener =
            (p, key) -> {
                settings = new ListeningSettings(p);
                if (pipeline != null) pipeline.configure(settings.speechMode, settings.speechRate);
                if (voiceDetector != null) voiceDetector.configure(settings.selfVoiceEnabled, settings.selfVoiceThreshold);
                if (voiceDetector != null && SelfVoiceDetector.PROFILE_KEY.equals(key)) voiceDetector.reloadSavedProfile();
            };
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            for (AudioDeviceInfo device : removed) {
                if (device.getId() == selectedId) { finish("耳机已断开，聆听已停止"); break; }
            }
        }
    };
    private final AudioRouting.OnRoutingChangedListener routing = audio -> {
        if (!running || !routeConfirmed) return;
        AudioDeviceInfo actual = audio.getRoutedDevice();
        if (actual == null || actual.getId() != selectedId) finish("音频输出发生变化，请重新选择耳机");
    };

    public static boolean isHeadphone(AudioDeviceInfo device) {
        int type = device.getType();
        if (type == AudioDeviceInfo.TYPE_BLE_HEADSET) return Build.VERSION.SDK_INT >= 31;
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                || type == AudioDeviceInfo.TYPE_USB_HEADSET
                || type == AudioDeviceInfo.TYPE_HEARING_AID;
    }

    public static List<AudioDeviceInfo> headphones(AudioManager manager) {
        List<AudioDeviceInfo> devices = new ArrayList<>();
        for (AudioDeviceInfo device : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (isHeadphone(device)) devices.add(device);
        }
        return devices;
    }

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(AudioManager.class);
        prefs = getSharedPreferences("listening", MODE_PRIVATE);
        settings = new ListeningSettings(prefs);
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener);
        manager.registerAudioDeviceCallback(devices, main);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("listening", "正在聆听", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finish("聆听已停止");
            return START_NOT_STICKY;
        }
        // A stop/start burst must never resurrect a worker that is still shutting down.
        if (stopping) { stopSelf(); return START_NOT_STICKY; }
        if (running) return START_NOT_STICKY;
        try {
            Notification notification = notification();
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else startForeground(1, notification);
            selectedId = intent.getIntExtra("device", -1);
            AudioDeviceInfo selected = null;
            for (AudioDeviceInfo device : headphones(manager)) {
                if (device.getId() == selectedId) selected = device;
            }
            if (selected == null) throw new IllegalStateException("请先连接蓝牙媒体耳机或有线耳机");
            AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes).setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change != AudioManager.AUDIOFOCUS_GAIN) finish("其他音频或通话占用声音，聆听已停止");
                    }, main).build();
            focusHeld = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            if (!focusHeld) throw new IllegalStateException("无法获取音频焦点，请结束通话或其他播放后重试");
            wakeLock = getSystemService(PowerManager.class).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "wowlisten:listening");
            wakeLock.acquire(10 * 60 * 1000L);
            running = true;
            active = true;
            voiceDetector = new SelfVoiceDetector(getAssets(), prefs);
            voiceDetector.configure(settings.selfVoiceEnabled, settings.selfVoiceThreshold);
            selfVoice = voiceDetector;
            pipeline = new SpeechPipeline(getAssets());
            pipeline.configure(settings.speechMode, settings.speechRate);
            speech = pipeline;
            status = "正在确认手机麦克风和耳机输出…";
            AudioDeviceInfo output = selected;
            new Thread(() -> runAudio(output, attributes), "WowListen-Audio").start();
        } catch (RuntimeException failure) {
            finish("无法开始：" + failure.getMessage());
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, ListeningService.class)
                .setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "listening").setContentTitle("WowListen · 手机麦克风正在使用")
                .setContentText("声音仅在本机处理 · 点击停止可结束聆听")
                .setSmallIcon(dev.linzhao.listen.R.drawable.ic_notification)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "停止聆听", stop).build()).build();
    }

    private void runAudio(AudioDeviceInfo outputDevice, AudioAttributes attributes) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        AudioRecord recorder = null;
        AudioTrack playback = null;
        String failureMessage = null;
        try {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("请先允许麦克风权限");
            }
            AudioDeviceInfo microphone = null;
            for (AudioDeviceInfo device : manager.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) { microphone = device; break; }
            }
            if (microphone == null) throw new IllegalStateException("未找到手机麦克风");
            int inputMin = AudioRecord.getMinBufferSize(AudioProcessor.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT);
            int outputMin = AudioTrack.getMinBufferSize(AudioProcessor.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
            if (inputMin <= 0 || outputMin <= 0) throw new IllegalStateException("设备不支持 48 kHz 音频格式");
            AudioFormat inputFormat = new AudioFormat.Builder().setSampleRate(AudioProcessor.SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
            AudioFormat outputFormat = new AudioFormat.Builder().setSampleRate(AudioProcessor.SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
            recorder = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(inputFormat).setBufferSizeInBytes(Math.max(inputMin, 4096)).build();
            playback = new AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(outputFormat)
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(outputMin, 2048))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED
                    || playback.getState() != AudioTrack.STATE_INITIALIZED) {
                throw new IllegalStateException("音频设备初始化失败");
            }
            if (!recorder.setPreferredDevice(microphone) || !playback.setPreferredDevice(outputDevice)) {
                throw new IllegalStateException("系统不支持指定的麦克风或耳机路由");
            }
            synchronized (outputLock) {
                if (!running) return;
                track = playback;
                playback.addOnRoutingChangedListener(routing, main);
                playback.play();
            }
            recorder.startRecording();
            AudioProcessor processor = new AudioProcessor();
            float[] input = new float[AudioProcessor.HOP], output = new float[AudioProcessor.HOP];
            long started = SystemClock.elapsedRealtime(), renewed = started;
            RouteGuard guard = new RouteGuard(selectedId, started);
            boolean wasPaused = false;
            boolean wasEnrolling = false;
            while (running) {
                int offset = 0;
                while (offset < input.length && running) {
                    int count = recorder.read(input, offset, input.length - offset, AudioRecord.READ_BLOCKING);
                    if (count <= 0) throw new IllegalStateException("麦克风读取中断（" + count + "）");
                    offset += count;
                }
                if (!running) break;
                AudioDeviceInfo actualInput = recorder.getRoutedDevice();
                AudioDeviceInfo actualOutput = playback.getRoutedDevice();
                RouteGuard.Action action = guard.update(
                        actualInput != null && actualInput.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC,
                        actualOutput == null ? -1 : actualOutput.getId(), SystemClock.elapsedRealtime());
                if (action == RouteGuard.Action.STOP) {
                    throw new IllegalStateException("系统未保持手机拾音与指定耳机输出，请检查蓝牙媒体音频设置");
                }
                boolean ready = action == RouteGuard.Action.PLAY;
                long now = SystemClock.elapsedRealtime();
                if (ready) voiceDetector.offer(input, now);
                boolean enrolling = voiceDetector.enrolling();
                boolean suppressed = voiceDetector.suppress(now);
                boolean paused = enrolling || suppressed;
                if (paused != wasPaused) {
                    pipeline.setPaused(paused);
                    wasPaused = paused;
                }
                if (enrolling != wasEnrolling) {
                    synchronized (outputLock) {
                        if (!running) break;
                        playback.setVolume(enrolling ? 0 : 1);
                        playback.pause(); playback.flush(); playback.play();
                    }
                    wasEnrolling = enrolling;
                }
                if (enrolling) Arrays.fill(input, 0);
                ListeningSettings config = settings;
                processor.process(input, output, config.reduction, config.environment, config.voice,
                        ready ? config.volume : 0);
                if (ready) {
                    if (!paused) {
                        pipeline.offer(input);
                        pipeline.mix(output, config.volume * config.speechVolume);
                    }
                    if (enrolling) Arrays.fill(output, 0);
                    else voiceDetector.applyGain(output, suppressed);
                    routeConfirmed = true;
                    status = enrolling ? "正在录入声纹 · 全部回放已暂停"
                            : suppressed ? "匹配到本人声纹 · 已压低全部返听"
                            : "正在聆听 · " + outputDevice.getProductName();
                    level = processor.inputLevel();
                }
                int written = 0;
                long writeStarted = SystemClock.elapsedRealtime();
                while (written < output.length && running) {
                    int count;
                    synchronized (outputLock) {
                        if (!running) break;
                        AudioDeviceInfo route = playback.getRoutedDevice();
                        if (routeConfirmed && (route == null || route.getId() != selectedId)) {
                            throw new IllegalStateException("耳机输出已改变，聆听已停止");
                        }
                        count = playback.write(output, written, output.length - written, AudioTrack.WRITE_NON_BLOCKING);
                    }
                    if (count < 0) throw new IllegalStateException("耳机播放中断（" + count + "）");
                    written += count;
                    if (SystemClock.elapsedRealtime() - writeStarted > 250) {
                        throw new IllegalStateException("耳机播放阻塞，请重新连接后重试");
                    }
                    if (count == 0) Thread.sleep(2);
                }
                // Renew only while audio is live, so an abandoned worker cannot hold a lock forever.
                if (SystemClock.elapsedRealtime() - renewed > 60000) {
                    synchronized (outputLock) {
                        if (running && wakeLock != null) {
                            if (wakeLock.isHeld()) wakeLock.release();
                            wakeLock.acquire(10 * 60 * 1000L);
                        }
                    }
                    renewed = SystemClock.elapsedRealtime();
                }
            }
        } catch (RuntimeException | InterruptedException failure) {
            if (running) failureMessage = "已停止：" + failure.getMessage();
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
        } finally {
            if (recorder != null) {
                if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) recorder.stop();
                recorder.release();
            }
            synchronized (outputLock) {
                if (playback != null) {
                    playback.removeOnRoutingChangedListener(routing);
                    playback.release();
                }
                track = null;
            }
            String reason = failureMessage;
            main.post(() -> { if (running) finish(reason == null ? "聆听已停止" : reason); });
        }
    }

    private void finish(String message) {
        stopping = true;
        running = false;
        active = false;
        level = 0;
        status = message;
        if (pipeline != null) pipeline.close();
        if (voiceDetector != null) voiceDetector.close();
        silence();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void silence() {
        synchronized (outputLock) {
            if (track != null && track.getState() == AudioTrack.STATE_INITIALIZED) {
                track.setVolume(0);
                track.pause();
                track.flush();
            }
        }
    }

    @Override public void onDestroy() {
        if (running) status = "后台服务已停止，请手动重新开始";
        running = false;
        active = false;
        level = 0;
        if (pipeline != null) pipeline.close();
        if (voiceDetector != null) voiceDetector.close();
        if (selfVoice == voiceDetector) selfVoice = null;
        if (speech == pipeline) speech = null;
        silence();
        manager.unregisterAudioDeviceCallback(devices);
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        if (focusHeld) manager.abandonAudioFocusRequest(focus);
        synchronized (outputLock) {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
