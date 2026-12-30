# Fit 3.4.0

Fit 是一款以本地记录为主的 Android 力量训练应用。训练、历史记录、视觉分析和统计可离线使用。AI 教练默认关闭，可按需配置。

## 功能

- 自定义训练日和动作，支持超级组、三连组、群聚组、热身和等长保持。
- 查看训练日历、训练量、个人纪录和重量建议，测试记录可以排除在统计之外。
- 使用 CameraX 录制或导入视频，MediaPipe 在本机提取姿态。可查看逐次速度、幅度、节奏，指定起点并回看具体动作。详见[视觉复盘指南](docs/Fit-3.4-Vision.md)。
- 可选接入兼容 Chat Completions 的语言模型，预览本组文字摘要后请求复盘。速度是关节或相对躯干的估算值。

## 数据和配置

公开示例的起始负重为零或留空。请按需在应用内填写。Room schemas 只描述表结构及版本迁移。测试使用模拟数据。

训练记录和视觉报告保存在设备上。另存视频、导出备份会在所选位置产生独立副本。请勿将这些文件、真实训练资料、接口凭据或签名材料放入 Git。

AI 开启后，在设置中填写兼容接口地址、模型及自己的 API Key。应用使用 Android Keystore 管理的密钥加密保存 API Key，训练备份不包含该凭据。使用模型列表、连接测试或 AI 功能时会连接配置的服务，发送前请核对服务地址和数据范围。视觉复盘只发送文字摘要与指令。

## 构建

使用 JDK 21、Android SDK 37 和项目提供的 Gradle Wrapper，最低支持 Android 8.0。通过 Android Studio 或本机环境变量配置 SDK。

```sh
cd android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

发布构建可通过环境变量 `FIT_KEYSTORE`、`FIT_STORE_PASSWORD`、`FIT_KEY_ALIAS` 和 `FIT_KEY_PASSWORD` 提供自己的签名配置。请勿把实际值写入项目文件。
