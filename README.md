# Z30Assistant

尼康 Z30 的个人 Android 工具。详细需求见 [开发方案](Nikon-Z30-Android-开发方案.md)。

[分阶段执行方案](Nikon-Z30-Android-分阶段执行方案.md) 中的 M0 已提交（`5a0d896`），M1 已完成只读连接代码与静态核对。GitHub Actions 未验证，USB、Wi-Fi 和 Android 系统交互待实机测试。

- 模拟版从相机页连接本地样本，共 2,000 个媒体对象。JPEG 按需生成，NEF 使用 TIFF 测试夹具，MOV 仅有目录信息和模拟缩略图。
- 真实版由用户选择 USB 或相机热点。USB 优先使用系统 MTP，必要时尝试一次原始 PTP。Wi-Fi 要求先手动加入热点，命令与事件通道均绑定该网络。不会保存热点密码。
- [会话管理](app/src/main/java/local/z30/assistant/camera/CameraSessionManager.kt) 串行读取并隔离旧句柄。仅在可确认设备身份时尝试有限重连，可随时停止。
- 已接通 C01–C03，进入相册、传输或调色页仍只显示阶段提示。列目录、读缩略图和原件输出接口供 M2 使用。未开放拍摄、改参数、删除或向手机相册发布文件。

- 公共代码位于 `app/src/main`，模拟版和真机版分别位于 `app/src/mock` 与 `app/src/real`。按功能落地时在 real 源集注册所需权限和服务。
- [Android CI](.github/workflows/android.yml) 在 GitHub Actions 提供 JDK 17 和 Gradle 8.11.1，无需仓库内的 Gradle Wrapper。
- CI 负责构建两个调试变体、执行 JVM 测试与 Lint、编译模拟版仪器测试。通过后可下载 `z30-debug` 和 `android-reports`。
