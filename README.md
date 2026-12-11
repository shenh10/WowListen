# WowListen

Android 声音增强实验应用：手机麦克风拾音，经本机处理后输出到耳机。支持 Android 9 及以上，目前原生模型包仅构建 ARM64，目标设备为小米 15。

## 当前代码状态

- 实时频谱降噪、人声频段增强、环境原声混合、数字限幅。
- 手机麦克风与耳机输出路由检查、前台服务、耳机断开停止。
- 实验性中文流式字幕和短句 ASR → TTS 复述；仅内存保存最近字幕，不上传录音。
- 识别和合成独立线程，队列有长度与过期限制，复述混入同一耳机输出通道。

当前默认是直接聆听。复述使用 AISHELL3 VITS 固定合成音色，清晰度仍需改进，并不还原原说话人的音色或语气。自动去除本人返音、无需预录的神经网络通用人声增强尚未实现。暂停返听的内部逻辑尚未接入用户控件。

蓝牙与录放音会产生延迟，自己的声音也可能被延迟回放。环境声混合不能保证鸣笛等警示声完整保留，不能依赖本应用判断道路安全。本项目是实验原型，不能替代验配助听器；数字限幅不等于耳内声压安全。

## 构建

需要 JDK 17、Android SDK（平台 35，Build Tools 34.0.0）、curl、tar。设置 `JAVA_HOME` 和 `ANDROID_HOME`，或通过 Android Studio 配置 SDK。

```sh
bash scripts/prepare-models.sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

APK 输出：`app/build/outputs/apk/debug/app-debug.apk`。

模型与 sherpa-onnx AAR 不进入 Git。准备脚本下载固定版本并验证 SHA-256；可设置 `QINGTING_MODEL_CACHE` 指定下载缓存。应用本身无联网权限，下载仅发生在构建准备阶段。Gradle Wrapper 也配置了发行包校验和。

## 模型与依赖

- [sherpa-onnx 2.0.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4)，Apache-2.0。
- [中文流式 Zipformer](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-2025-06-30)，采用 2025-06-30 INT8 转换版本；模型卡标注 Apache-2.0。
- [AISHELL3 VITS](https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html#aishell3-chinese-multi-speaker-174-speakers)，使用官方转换包；[训练数据来源](https://www.openslr.org/93/)。
- ONNX Runtime、Kotlin 的许可文本位于 `app/src/main/assets/licenses/`。

## 验证范围

单元测试覆盖 DSP、路由判定、识别输入队列、过期复述丢弃、混音与重采样。桌面模型推理测试不能替代手机测试；小米 15 上的蓝牙总延迟、锁屏运行、发热、真实噪声下的识别效果仍需实测。
