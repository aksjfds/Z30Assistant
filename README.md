# Z30Assistant

尼康 Z30 的个人 Android 工具。详细需求见 [开发方案](Nikon-Z30-Android-开发方案.md)。

[分阶段执行方案](Nikon-Z30-Android-分阶段执行方案.md) 中的 M0 已完成源码装配与静态核对，云端构建和设备验证尚未进行。

- 四个根页为相机、相册、传输、调色。真实版提供 USB 和 Wi-Fi 连接指引，模拟版显示模拟标记及未接入提示。当前不会访问相机、下载文件或申请麦克风权限。
- [AppContainer](app/src/main/java/local/z30/assistant/app/AppContainer.kt) 负责会话和数据库生命周期。[导航](app/src/main/java/local/z30/assistant/app/Navigation.kt) 使用独立的页签状态。M1-1 从模拟设备和会话状态机开始，M1-2 建立协议核心。

- 公共代码位于 `app/src/main`，模拟版和真机版分别位于 `app/src/mock` 与 `app/src/real`。按功能落地时在 real 源集注册所需权限和服务。
- [Android CI](.github/workflows/android.yml) 在 GitHub Actions 提供 JDK 17 和 Gradle 8.11.1，无需仓库内的 Gradle Wrapper。
- CI 负责构建两个调试变体、执行 JVM 测试与 Lint、编译模拟版仪器测试。通过后可下载 `z30-debug` 和 `android-reports`。
