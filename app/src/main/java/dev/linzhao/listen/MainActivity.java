package dev.linzhao.listen;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int INK = Color.rgb(30, 48, 42);
    private static final int GREEN = Color.rgb(35, 94, 80);
    private static final int MUTED = Color.rgb(97, 109, 102);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager audio;
    private SharedPreferences prefs;
    private Spinner devices;
    private List<AudioDeviceInfo> outputs = new ArrayList<>();
    private Button toggle;
    private TextView status, modeLabel;
    private TextView captions, speechStatus;
    private TextView selfVoiceStatus;
    private Switch selfVoiceSwitch;
    private Button enrollVoice;
    private boolean updatingSelfVoice;
    private ProgressBar meter;
    private SeekBar reduction, environment, voice, volume;
    private boolean awaitingStart;
    private AppUpdater updater;
    private TextView updateStatus;
    private Button updateAction, cancelUpdate;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            boolean active = ListeningService.active;
            toggle.setText(active ? "停止聆听" : "开始聆听");
            toggle.setEnabled(active || !outputs.isEmpty());
            devices.setEnabled(!active);
            status.setText(ListeningService.status);
            modeLabel.setText(active ? "LIVE  /  正在聆听" : "READY  /  等待开始");
            meter.setProgress(Math.min(100, (int) (ListeningService.level * 500)));
            SpeechPipeline pipeline = ListeningService.speech;
            String words = pipeline == null ? "" : pipeline.captions();
            String captionText = words.isEmpty() ? "等待对话…\n字幕仅在内存中显示，不保存。" : words;
            if (!captions.getText().toString().equals(captionText)) captions.setText(captionText);
            String speechText = pipeline == null ? "开始聆听后启用所选模式" : pipeline.status();
            if (!speechStatus.getText().toString().equals(speechText)) speechStatus.setText(speechText);
            SelfVoiceDetector detector = ListeningService.selfVoice;
            boolean hasVoice = detector != null ? detector.hasProfile()
                    : SpeakerProfile.decode(prefs.getString(SelfVoiceDetector.PROFILE_KEY, "")) != null;
            updatingSelfVoice = true;
            selfVoiceSwitch.setChecked(hasVoice && prefs.getBoolean("selfVoiceEnabled", false));
            selfVoiceSwitch.setEnabled(hasVoice && (detector == null || !detector.enrolling()));
            updatingSelfVoice = false;
            String voiceText = detector == null ? (hasVoice ? "已保存本机声纹" : "尚未录入你的声音") : detector.status();
            if (!selfVoiceStatus.getText().toString().equals(voiceText)) selfVoiceStatus.setText(voiceText);
            enrollVoice.setText(detector != null && detector.enrolling() ? "取消录入" : "录入 / 更新我的声音（10 秒）");
            updater.poll();
            updateStatus.setText(updater.status());
            updateAction.setEnabled(!updater.busy());
            updateAction.setText(updater.ready() ? "安装更新" : updater.downloading() ? "正在下载…"
                    : updater.release() != null ? "查看新版并下载" : "检查更新");
            cancelUpdate.setVisibility(updater.downloading() ? View.VISIBLE : View.GONE);
            cancelUpdate.setEnabled(!updater.busy());
            handler.postDelayed(this, 300);
        }
    };
    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] ignored) { refreshDevices(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] ignored) { refreshDevices(); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        audio = getSystemService(AudioManager.class);
        prefs = getSharedPreferences("listening", MODE_PRIVATE);
        if (!prefs.getBoolean("update040Migrated", false)) {
            SharedPreferences.Editor migration = prefs.edit().putBoolean("update040Migrated", true);
            if (prefs.getInt("speechMode", 0) == 2) migration.putInt("speechMode", 1);
            migration.apply();
        }
        updater = AppUpdater.get(this);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(245, 243, 237));
        LinearLayout root = column();
        root.setPadding(dp(24), dp(24), dp(24), dp(32));
        scroll.addView(root);
        // Android 15 enforces edge-to-edge: honor bars, cutouts and gesture insets.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
        scroll.requestApplyInsets();

        TextView brand = text("WowListen", 32, INK, true);
        root.addView(brand);
        root.addView(text("让对话近一点，也听见周围。", 15, MUTED, false));
        spacer(root, 24);

        LinearLayout card = column();
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        card.setBackground(background(GREEN, 24));
        root.addView(card);
        modeLabel = text("READY  /  等待开始", 12, Color.rgb(196, 220, 210), true);
        card.addView(modeLabel);
        spacer(card, 12);
        card.addView(text("把手机放近说话的人", 23, Color.WHITE, true));
        TextView detail = text("手机麦克风拾音  →  本机处理  →  耳机", 13, Color.rgb(219, 233, 224), false);
        card.addView(detail);
        spacer(card, 20);
        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);
        meter.setProgressTintList(ColorStateList.valueOf(Color.rgb(208, 232, 153)));
        meter.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(73, 122, 105)));
        meter.setContentDescription("麦克风输入电平");
        card.addView(meter, new LinearLayout.LayoutParams(-1, dp(8)));
        spacer(card, 10);
        status = text(ListeningService.status, 13, Color.WHITE, false);
        card.addView(status);
        spacer(root, 22);

        root.addView(text("声音输出", 16, INK, true));
        devices = new Spinner(this);
        devices.setContentDescription("选择播放耳机");
        root.addView(devices, new LinearLayout.LayoutParams(-1, dp(56)));
        root.addView(text("支持蓝牙媒体耳机和有线耳机。断开后停止聆听。", 12, MUTED, false));
        toggle = button("开始聆听", GREEN, Color.WHITE);
        LinearLayout.LayoutParams toggleLayout = new LinearLayout.LayoutParams(-1, dp(60));
        toggleLayout.topMargin = dp(16);
        root.addView(toggle, toggleLayout);
        toggle.setOnClickListener(view -> {
            if (ListeningService.active) {
                startService(new Intent(this, ListeningService.class).setAction(ListeningService.STOP));
            } else checkAndStart();
        });
        spacer(root, 26);

        root.addView(text("减少自己的返音", 18, INK, true));
        selfVoiceSwitch = new Switch(this);
        selfVoiceSwitch.setText("自动压低我的声音（实验）");
        selfVoiceSwitch.setTextColor(INK); selfVoiceSwitch.setTextSize(16);
        selfVoiceSwitch.setMinHeight(dp(52));
        selfVoiceSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!updatingSelfVoice) prefs.edit().putBoolean("selfVoiceEnabled", checked).apply();
        });
        root.addView(selfVoiceSwitch);
        selfVoiceStatus = text("尚未录入你的声音", 13, GREEN, false);
        root.addView(selfVoiceStatus);
        root.addView(text("先录入你自己的声音。匹配时整路返听都会变小，对方和环境声也会受影响；"
                + "判断需约 1.25 秒声音片段，开头可能仍有返音。不是只去除你的声轨。", 12, MUTED, false));
        spacer(root, 12);
        enrollVoice = button("录入 / 更新我的声音（10 秒）", Color.rgb(229, 233, 225), GREEN);
        enrollVoice.setOnClickListener(view -> {
            SelfVoiceDetector detector = ListeningService.selfVoice;
            if (detector == null || !ListeningService.active) {
                Toast.makeText(this, "请先连接耳机并开始聆听，再录入声音", Toast.LENGTH_LONG).show();
            } else if (detector.enrolling()) detector.cancelEnrollment();
            else showEnrollment();
        });
        root.addView(enrollVoice, new LinearLayout.LayoutParams(-1, dp(52)));
        spacer(root, 8);
        Button deleteVoice = button("删除本机声纹", Color.rgb(229, 233, 225), GREEN);
        deleteVoice.setOnClickListener(view -> new AlertDialog.Builder(this).setTitle("删除你的声纹？")
                .setMessage("删除后关闭自动压低；下次使用需要重新录入。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    deleteVoice.setEnabled(false);
                    new Thread(() -> {
                        SelfVoiceDetector detector = ListeningService.selfVoice;
                        boolean success = detector != null ? detector.deleteProfile()
                                : SelfVoiceDetector.removeSavedProfile(prefs);
                        handler.post(() -> {
                            if (isDestroyed()) return;
                            deleteVoice.setEnabled(true);
                            Toast.makeText(this, success ? "声纹已删除" : "删除失败，请重试", Toast.LENGTH_SHORT).show();
                        });
                    }, "WowListen-DeleteProfile").start();
                }).show());
        root.addView(deleteVoice, new LinearLayout.LayoutParams(-1, dp(48)));
        spacer(root, 12);
        slider(root, "selfVoiceThreshold", "声纹匹配门槛", "误压低别人时调高，漏掉自己时调低；数值不是识别准确率", 45, 85,
                new ListeningSettings(prefs).selfVoiceThreshold);
        spacer(root, 16);

        root.addView(text("听原声，或把对话读清楚", 18, INK, true));
        root.addView(text("中文离线识别 · 复述会增加延迟，并改变音色", 12, MUTED, false));
        RadioGroup speechModes = new RadioGroup(this);
        String[] modeNames = {"直接聆听 · 保留原始声音", "仅字幕 · 原声＋实时文字", "字幕＋复述 · 原声＋合成语音"};
        int selectedMode = new ListeningSettings(prefs).speechMode;
        for (int i = 0; i < modeNames.length; i++) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setTag(i);
            option.setText(modeNames[i]); option.setTextColor(INK); option.setTextSize(15);
            option.setMinHeight(dp(48));
            speechModes.addView(option);
            if (i == selectedMode) speechModes.check(option.getId());
        }
        speechModes.setOnCheckedChangeListener((group, checkedId) -> {
            View selected = group.findViewById(checkedId);
            if (selected != null && selected.getTag() instanceof Integer) {
                prefs.edit().putInt("speechMode", (Integer) selected.getTag()).apply();
            }
        });
        root.addView(speechModes);
        spacer(root, 10);
        LinearLayout subtitles = column();
        subtitles.setPadding(dp(18), dp(16), dp(18), dp(16));
        subtitles.setBackground(background(Color.WHITE, 16));
        speechStatus = text("开始聆听后启用所选模式", 12, MUTED, false);
        subtitles.addView(speechStatus);
        spacer(subtitles, 12);
        captions = text("等待对话…\n字幕仅在内存中显示，不保存。", 22, INK, false);
        subtitles.addView(captions);
        spacer(subtitles, 12);
        Button clearSpeech = button("清空字幕与复述", Color.rgb(229, 233, 225), GREEN);
        clearSpeech.setOnClickListener(view -> {
            SpeechPipeline pipeline = ListeningService.speech;
            if (pipeline != null) pipeline.clear();
        });
        subtitles.addView(clearSpeech, new LinearLayout.LayoutParams(-1, dp(48)));
        root.addView(subtitles);
        spacer(root, 16);
        ListeningSettings speechConfig = new ListeningSettings(prefs);
        slider(root, "speechRate", "复述语速", "只影响合成语音；使用固定音色，不模仿说话人", 80, 150, speechConfig.speechRate);
        slider(root, "speechVolume", "复述音量", "与环境声一起输出；总音量仍受下方声音增益控制", 0, 100, speechConfig.speechVolume);
        root.addView(text("识别可能听错。末行带省略号的是未确认文字，不会立即朗读。两路声音可能互相遮盖，可切换仅字幕。", 12, MUTED, false));
        spacer(root, 24);

        root.addView(text("选择适合当下的声音", 18, INK, true));
        spacer(root, 10);
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(presets);
        preset(presets, "面对面", 65, 35, 50);
        preset(presets, "环境优先", 25, 80, 20);
        preset(presets, "原声对照", 0, 100, 0);
        spacer(root, 16);
        ListeningSettings config = new ListeningSettings(prefs);
        reduction = slider(root, "reduction", "背景降噪", "减少持续噪声，过强会影响语音细节", 0, 100, config.reduction);
        voice = slider(root, "voice", "人声清晰度", "适度增强语言频段，不是人声分离", 0, 100, config.voice);
        environment = slider(root, "environment", "环境原声", "保留全频声音；建议至少 40%，不能保证保留鸣笛", 20, 100, config.environment);
        volume = slider(root, "volume", "声音增益", "先调低手机媒体音量，再缓慢增加", 0, 200, config.volume);
        spacer(root, 12);
        LinearLayout note = column();
        note.setPadding(dp(18), dp(16), dp(18), dp(16));
        note.setBackground(background(Color.rgb(235, 229, 211), 16));
        note.addView(text("环境原声 ≠ 安全警报保障", 14, INK, true));
        note.addView(text("蓝牙会有延迟，警示声也可能失真或遗漏。请勿依赖本应用判断道路安全。"
                + "这是声音增强原型，不能替代验配助听器；数字限幅不代表耳内声压安全。", 13, MUTED, false));
        root.addView(note);
        spacer(root, 16);
        Button help = button("使用说明与小米后台设置", Color.rgb(229, 233, 225), GREEN);
        help.setOnClickListener(view -> showHelp());
        root.addView(help, new LinearLayout.LayoutParams(-1, dp(52)));
        spacer(root, 16);
        root.addView(text("应用更新", 18, INK, true));
        Switch autoUpdate = new Switch(this);
        autoUpdate.setText("打开应用时自动检查更新"); autoUpdate.setTextColor(INK);
        autoUpdate.setMinHeight(dp(48)); autoUpdate.setChecked(updater.autoCheck());
        autoUpdate.setOnCheckedChangeListener((button, checked) -> updater.setAutoCheck(checked));
        root.addView(autoUpdate);
        updateStatus = text(updater.status(), 13, MUTED, false); root.addView(updateStatus);
        spacer(root, 8);
        updateAction = button("检查更新", GREEN, Color.WHITE);
        updateAction.setOnClickListener(view -> {
            if (updater.busy()) return;
            if (updater.ready()) updater.install(this);
            else if (!updater.downloading() && updater.release() != null) {
                UpdateRelease release = updater.release();
                new AlertDialog.Builder(this).setTitle("更新到 " + release.versionName)
                        .setMessage(release.notes + "\n\n安装包约 " + (release.size / 1024 / 1024)
                                + " MB，下载会消耗流量。下载后校验签名并由系统确认安装。")
                        .setNegativeButton("暂不更新", null)
                        .setPositiveButton("下载更新", (dialog, which) -> updater.download()).show();
            } else updater.check(true);
        });
        root.addView(updateAction, new LinearLayout.LayoutParams(-1, dp(52)));
        cancelUpdate = button("取消下载", Color.rgb(229, 233, 225), GREEN);
        cancelUpdate.setVisibility(View.GONE);
        cancelUpdate.setOnClickListener(view -> updater.cancel());
        root.addView(cancelUpdate, new LinearLayout.LayoutParams(-1, dp(48)));
        root.addView(text("自动检查间隔 6 小时。仅连接 GitHub 检查和下载更新；声音和声纹不上传。安装需系统确认。", 12, MUTED, false));
        spacer(root, 16);
        root.addView(text("音频本机处理 · 不保存原始录音 · 声纹可删除\n" + Build.MANUFACTURER + " " + Build.MODEL
                + " · Android " + Build.VERSION.RELEASE + " · v" + updater.version() + " · ARM64", 12, MUTED, false));
    }

    private void showEnrollment() {
        TextView instructions = text("请在安静环境中，只由你自己连续朗读约 10 秒。\n\n"
                + "可读：今天我想试一试这个声音辅助应用。我会用平时聊天的音量说话，把手机放在日常使用的位置。"
                + "之后它会尝试认出我的声音，让耳机里的返音轻一些。\n\n"
                + "录入期间暂停所有回放、字幕和复述。原始录音仅在内存中处理，完成后清除；"
                + "只在本机保存声纹特征，可随时删除，不上传。", 16, INK, false);
        instructions.setPadding(dp(20), dp(16), dp(20), dp(16));
        new AlertDialog.Builder(this).setTitle("录入你自己的声音").setView(instructions)
                .setNegativeButton("取消", null).setPositiveButton("开始录入", (dialog, which) -> {
                    SelfVoiceDetector detector = ListeningService.selfVoice;
                    if (detector != null && ListeningService.active) detector.startEnrollment();
                }).show();
    }

    private void preset(LinearLayout row, String name, int noise, int raw, int clarity) {
        Button button = button(name, Color.rgb(229, 233, 225), GREEN);
        button.setTextSize(13);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, dp(52), 1);
        layout.setMargins(0, 0, dp(5), 0);
        row.addView(button, layout);
        button.setOnClickListener(view -> {
            reduction.setProgress(noise);
            environment.setProgress(raw - 20);
            voice.setProgress(clarity);
        });
    }

    private SeekBar slider(LinearLayout root, String key, String title, String detail,
                           int min, int max, float initial) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(title, 16, INK, true);
        header.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = text("", 15, GREEN, true);
        header.addView(value);
        root.addView(header);
        root.addView(text(detail, 12, MUTED, false));
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(Math.round(initial * 100) - min);
        bar.setContentDescription(title);
        value.setText(format(key, bar.getProgress() + min));
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(48)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(format(key, progress + min));
                prefs.edit().putFloat(key, (progress + min) / 100f).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        spacer(root, 8);
        return bar;
    }

    private String format(String key, int value) {
        return key.equals("volume") || key.equals("speechRate")
                ? String.format(Locale.CHINA, "%.2f×", value / 100f) : value + "%";
    }

    private void checkAndStart() {
        if (!prefs.getBoolean("acknowledged", false)) {
            new AlertDialog.Builder(this).setTitle("先从低音量开始")
                    .setMessage("请先调低手机媒体音量，再佩戴耳机。\n\n蓝牙存在延迟；鸣笛等提醒可能失真或遗漏，"
                            + "不能依赖本应用判断道路安全。它不是医疗助听器。若出现刺耳、耳鸣或不适，请立即停止。")
                    .setPositiveButton("知道了，继续", (dialog, which) -> {
                        prefs.edit().putBoolean("acknowledged", true).apply();
                        checkAndStart();
                    }).setNegativeButton("取消", null).show();
            return;
        }
        List<String> permissions = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notificationAsked", false)) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
            prefs.edit().putBoolean("notificationAsked", true).apply();
        }
        if (!permissions.isEmpty()) {
            awaitingStart = true;
            requestPermissions(permissions.toArray(new String[0]), 10);
        } else startListening();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 10 && awaitingStart) {
            awaitingStart = false;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening();
            else new AlertDialog.Builder(this).setTitle("需要麦克风权限")
                    .setMessage("WowListen需要使用手机麦克风。你可以在应用设置中允许；音频不会上传或保存。")
                    .setPositiveButton("打开设置", (dialog, which) -> appSettings())
                    .setNegativeButton("取消", null).show();
        }
    }

    private void startListening() {
        int index = devices.getSelectedItemPosition();
        if (index < 0 || index >= outputs.size()) {
            Toast.makeText(this, "请先连接耳机，并启用蓝牙媒体音频", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startForegroundService(new Intent(this, ListeningService.class).putExtra("device", outputs.get(index).getId()));
        } catch (RuntimeException failure) {
            Toast.makeText(this, "启动失败：" + failure.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void refreshDevices() {
        int previous = devices.getSelectedItemPosition();
        int id = previous >= 0 && previous < outputs.size() ? outputs.get(previous).getId() : -1;
        outputs = ListeningService.headphones(audio);
        List<String> names = new ArrayList<>();
        int selection = 0;
        for (int i = 0; i < outputs.size(); i++) {
            AudioDeviceInfo device = outputs.get(i);
            names.add(device.getProductName().toString());
            if (device.getId() == id) selection = i;
        }
        if (names.isEmpty()) names.add("尚未连接耳机 · 请先在系统蓝牙设置连接");
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        devices.setAdapter(adapter);
        devices.setSelection(selection);
    }

    private void showHelp() {
        new AlertDialog.Builder(this).setTitle("开始一次更清楚的对话")
                .setMessage("1. 在系统蓝牙设置连接耳机，开启媒体音频。\n"
                        + "2. 调低手机媒体音量，把手机放近说话的人，保持麦克风无遮挡。\n"
                        + "3. 点击开始聆听，先试“面对面”，用“原声对照”比较效果。\n"
                        + "4. 需要更多环境声时，选“环境优先”。原声对照仍保留增益和限幅。\n\n"
                        + "直接聆听用传统频谱降噪与频段增强，保留原音色，但不会专门识别鸣笛或警笛。原声混合也会保留一部分噪声。"
                        + "手机麦克风和耳机麦克风的距离不同，本版只用手机麦克风。\n\n"
                        + "字幕与复述：内置 sherpa-onnx 2.0.4、中文 Zipformer 流式识别和 AISHELL3 VITS 合成模型。"
                        + "首次加载需要等待；只朗读停顿后或约八秒分段确认的文字，识别错误也可能被读出。复述使用固定音色，并不还原说话人。"
                        + "长句或过时内容会跳过朗读，界面会提示。环境声不会因复述而自动静音。\n\n"
                        + "字幕只留最近三段和当前未确认文字，停止聆听即清空。模型随安装包提供，音频处理不联网；应用更新会连接 GitHub。\n\n"
                        + "蓝牙延迟取决于手机、耳机及编解码，无法靠应用消除；如回声或口型不同步明显，可试有线/USB耳机。\n\n"
                        + "小米后台：若锁屏后停止，可在系统应用设置中允许后台运行，并将电池策略设为不限制（名称随 HyperOS 版本变化）。"
                        + "保持聆听通知可见。通话、耳机断开或系统收回音频时需要手动重新开始。")
                .setPositiveButton("明白了", null)
                .setNeutralButton("应用设置", (dialog, which) -> appSettings()).show();
    }

    private void appSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    @Override protected void onResume() {
        super.onResume();
        audio.registerAudioDeviceCallback(deviceCallback, handler);
        refreshDevices();
        handler.post(refresh);
        updater.check(false);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        audio.unregisterAudioDeviceCallback(deviceCallback);
        super.onPause();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(String text, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(text); label.setTextSize(size); label.setTextColor(color);
        label.setLineSpacing(dp(4), 1);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    private Button button(String title, int fill, int color) {
        Button button = new Button(this);
        button.setText(title); button.setTextSize(16); button.setTextColor(color);
        button.setAllCaps(false); button.setMinWidth(0); button.setMinimumWidth(0);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setBackgroundTintList(null);
        button.setBackground(background(fill, 14));
        return button;
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color); drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private void spacer(LinearLayout root, int height) { root.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height))); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
