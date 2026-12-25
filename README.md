# Z30Assistant

尼康 Z30 的个人 Android 工具。详细需求见 [开发方案](Nikon-Z30-Android-开发方案.md)。

当前为工程骨架，包含 Compose 启动页、基础主题、评分数据模型和测试样例。相机通信、选片、传输、拍摄及调色功能尚未实现。

- 公共代码位于 `app/src/main`，模拟版和真机版分别位于 `app/src/mock` 与 `app/src/real`。按功能落地时在 real 源集注册所需权限和服务。
- [Android CI](.github/workflows/android.yml) 在 GitHub Actions 提供 JDK 17 和 Gradle 8.11.1，无需仓库内的 Gradle Wrapper。
- CI 负责构建两个调试变体、执行 JVM 测试与 Lint、编译模拟版仪器测试。通过后可下载 `z30-debug` 和 `android-reports`。
