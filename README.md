# Z30Assistant

尼康 Z30 的个人 Android 工具。详细需求见 [开发方案](Nikon-Z30-Android-开发方案.md)。

[分阶段执行方案](Nikon-Z30-Android-分阶段执行方案.md) 中的 M0 已提交（`5a0d896`），M1 已提交（`a11dc83`），M2 已提交（`cb134e2`）。M3 已接入遥控参数、预设、独立对焦、单次拍摄和回看。GitHub Actions 未验证，USB、Wi-Fi 和 Android 系统交互待实机测试。

- 模拟版从相机页连接本地样本，共 2,000 个媒体对象。JPEG 按需生成，NEF 使用 TIFF 测试夹具，MOV 仅有目录信息和模拟缩略图。
- 真实版由用户选择 USB 或相机热点。USB 优先使用系统 MTP，必要时尝试一次原始 PTP。Wi-Fi 要求先手动加入热点，命令与事件通道均绑定该网络。不会保存热点密码。
- [会话管理](app/src/main/java/local/z30/assistant/camera/CameraSessionManager.kt) 串行读取并隔离旧句柄。仅在可确认设备身份时尝试有限重连，可随时停止。
- 从 C03「浏览相册」进入 A01，切到 JPEG，长按选片，点「下载所选」，在 T02 核对清单和目录。T01 的「历史」可进入 T03 查看 URI 与校验依据。API 26–28 需先选 SAF 目录。模拟版确认下载也会在手机上生成实际文件。
- [相册](app/src/main/java/local/z30/assistant/ui/album/AlbumScreen.kt) 支持格式和日期分组、选片、评分、临时预览与双图对比。真实机身缺少可靠卡和对象身份时，重新连接需手动重选，不继承不确定的评分。
- [传输队列](app/src/main/java/local/z30/assistant/transfer/QueueRunner.kt) 依次执行私有暂存、校验、创建目标、写入、回读、完成发布。SAF 提供方可能在复制完成前就显示新文档。目标不明时保留待核对，禁止自动覆盖或重建。
- 真实版的通知可以定位传输批次、请求本文件完成后暂停或取消当前项。通知被拒时可在 T01 操作。T03 可为受阻批次重新指定目录，暂停状态保留。断线后无法唯一识别来源时需重新选片。
- 高清预览经确认读取私有临时文件，支持取消、放大分区解码和 NEF 内嵌 JPEG 查看。JPEG 压缩副本在手机上生成，不节省从相机读取原件的流量。
- C03「遥控拍摄」进入 C04。USB 连接若为系统 MTP，将尝试切换到原始 PTP。相机声明能力和参数约束通过核对后，点击应用或快门会向真实机身发出指令。首次体验建议使用模拟版。
- C05 提供参数草稿、拍摄预设和缩略图回看。请使用单张释放模式。响应丢失不会自动补拍，先检查机身再决定是否重新拍摄。无实时取景。
- A05 删除仅在模拟版当前会话生效。真实删除保持禁用。高级拍摄工具和调色由后续阶段接入。

- 公共代码位于 `app/src/main`，模拟版和真机版分别位于 `app/src/mock` 与 `app/src/real`。按功能落地时在 real 源集注册所需权限和服务。
- [Android CI](.github/workflows/android.yml) 在 GitHub Actions 提供 JDK 17 和 Gradle 8.11.1，无需仓库内的 Gradle Wrapper。
- CI 负责构建两个调试变体、执行 JVM 测试与 Lint、编译模拟版仪器测试。通过后可下载 `z30-debug` 和 `android-reports`。
