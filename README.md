# WowListen

Android 声音增强实验应用：手机麦克风拾音，经本机处理后输出到耳机。支持 Android 9 及以上，目前原生模型包仅构建 ARM64，目标设备为小米 15。

## 当前代码状态

- 实时频谱降噪、人声频段增强、环境原声混合、数字限幅。
- 手机麦克风与耳机输出路由检查、前台服务、耳机断开停止。
- 实验性中文流式字幕和短句 ASR → TTS 复述；仅内存保存最近字幕，不上传录音。
- 识别和合成独立线程，队列有长度与过期限制，复述混入同一耳机输出通道。
- 实验性“自动压低我的声音”：先在安静环境录入自己的声音约 10 秒，再开启开关；本机声纹匹配时压低整路返听，暂停并清空待处理的字幕/复述输入。只保存归一化声纹特征，可删除，原始录入音频在内存处理后清除，不参与备份或上传。

当前默认是直接聆听。复述使用 AISHELL3 VITS 固定合成音色，清晰度仍需改进，并不还原原说话人的音色或语气。无需预录的神经网络通用人声增强尚未实现。

## 自动压低本人返音（0.3.0 实验功能）

1. 连接耳机并开始聆听，点击“录入 / 更新我的声音”，由自己连续朗读 10 秒。录入期间暂停全部回放和字幕/复述。
2. 完成后勾选“自动压低我的声音”。默认声纹余弦相似度门槛为 0.65，尚未针对小米实测标定；误压低别人时调高，漏掉自己时调低。这不是准确率或概率。
3. 点击“删除本机声纹”可删除参考特征并关闭功能。取消录入会保留旧声纹。

这是说话人验证与音量控制，**不是从混合录音里分离或删除本人声轨**。麦克风仍会采集自己，使用最近 1.25 秒音频每约 250 ms 加推理时间更新一次判断；开头可能漏返音，也可能漏判或误判。匹配期间整路返听约降至 6%（约 -24 dB），对方和鸣笛等环境声也受影响。识别结果超过 800 ms 未更新则自动恢复，避免模型卡住时持续压低。无需对方预录，不承诺完全不录到本人声音。

蓝牙与录放音会产生延迟，自己的声音也可能被延迟回放。环境声混合不能保证鸣笛等警示声完整保留，不能依赖本应用判断道路安全。本项目是实验原型，不能替代验配助听器；数字限幅不等于耳内声压安全。

## 构建

需要 JDK 17、Android SDK（平台 35，Build Tools 34.0.0）、curl、tar。设置 `JAVA_HOME` 和 `ANDROID_HOME`，或通过 Android Studio 配置 SDK。

```sh
bash scripts/prepare-models.sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

APK 输出：`app/build/outputs/apk/debug/app-debug.apk`。

模型与 sherpa-onnx AAR 不进入 Git。准备脚本下载固定版本并验证 SHA-256；可设置 `QINGTING_MODEL_CACHE` 指定下载缓存。音频处理离线，0.4.0 起仅应用更新功能联网。Gradle Wrapper 也配置了发行包校验和。

## 应用内更新（0.4.0 起）

打开应用时每隔至少 6 小时检查 GitHub 最新正式 Release，可关闭自动检查或手动检查。发现新版后显示说明与大小，由用户启动下载；系统 DownloadManager 处理下载，关闭应用后仍可继续。重新打开可恢复进度及校验。安装前验证 SHA-256、大小、包名、递增 versionCode 和当前签名；不一致时拒绝更新，避免覆盖错误应用或签名冲突。

首次安装带更新入口的版本需要手动操作，后续版本可在应用中下载。安装仍需 Android 系统确认及“允许安装未知应用”权限；安装前需停止聆听。关闭应用时不会定时检查，也不会静默安装。GitHub 不可达时显示可重试错误。

当前测试包沿用原电脑的调试签名，保持原版 0.3.0 的覆盖安装兼容。飞书会话打出的独立签名包不能用本包覆盖。后续发布须保存并使用同一密钥，不能让临时 CI 自动生成新调试密钥。密钥不得入库；更换正式签名需另行迁移。

发布步骤（JDK 17 / Android SDK / Node / gh）：

1. 修改 `app/build.gradle`，递增 `versionCode` 并设置 `versionName`。用相同密钥构建和验证 APK。
2. 将 APK 命名为 `dist/WowListen-VERSION-arm64.apk`，编写版本说明文本。
3. `node scripts/create-update.mjs dist/WowListen-VERSION-arm64.apk VERSION_CODE VERSION NOTES_FILE`
4. `gh release create vVERSION dist/WowListen-VERSION-arm64.apk dist/update.json --repo shenh10/WowListen --target COMMIT --title 'WowListen VERSION' --notes-file NOTES_FILE`

发布需包含 APK 与 `update.json`，不能是 draft/prerelease；版本标签为 `vVERSION`。客户端只接受本仓库 Release 地址。首次升级 0.4.0 会将旧“字幕＋复述”选择迁移至“仅字幕”，此后仍可手动重新启用复述。此版本并不宣称修好了本人返音。

## 模型与依赖

- [sherpa-onnx 2.0.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4)，Apache-2.0。
- [中文流式 Zipformer](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-2025-06-30)，采用 2025-06-30 INT8 转换版本；模型卡标注 Apache-2.0。
- [AISHELL3 VITS](https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html#aishell3-chinese-multi-speaker-174-speakers)，使用官方转换包；[训练数据来源](https://www.openslr.org/93/)。
- [3D-Speaker CAMPPlus 中文声纹](https://github.com/modelscope/3D-Speaker)，采用 sherpa-onnx 转换模型，Apache-2.0。准备脚本校验约 28 MB 模型文件。
- ONNX Runtime、Kotlin 的许可文本位于 `app/src/main/assets/licenses/`。

## 验证范围

单元测试覆盖 DSP、路由判定、识别输入队列、过期复述丢弃、混音与重采样。桌面模型推理测试不能替代手机测试；小米 15 上的蓝牙总延迟、锁屏运行、发热、真实噪声下的识别效果仍需实测。
