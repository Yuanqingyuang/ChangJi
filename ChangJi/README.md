# 场记 Android

0.1.0 调试版，包名 cn.changji.studio，最低 Android 14。工程按现有视觉原型与 V3.3 产品验收要求编写。安装包使用本机调试签名，正式发布前须配置独立发布签名。不要将调试签名视为更新承诺。

## 从手机开始

1. 安装 APK，接受首次说明。未授权时可以直接选系统相册视频。相机与麦克风分开授权，第一次需要收音时点右上角麦克风。
2. 拍摄后点「已存入素材库」回看，选择取用区间。也可以在素材库多选。原片留在应用私有目录，清除数据或卸载会删除这些原片，重要作品请先导出。
3. 点场记，输入“我在拍摄影社招新。剪半分钟。想突出作品。”。确认场合、重点和可选秒数。点镜头名称可调整、拆出细节、合并下一项或跳过。离场后选择「已撤场」。
4. 进入预览，点缩略图，裁剪后点「应用裁剪」。修改标题后保存。音量与配乐在「声音与配乐」内调整。人声闪避依靠本机声音特征估算，容易受音乐和环境噪声干扰，请试听。
5. 点导出，核对时长、画质提示和未选项后保存。导出期间让页面保持打开。系统相册目录为 Movies/场记。失败时可切换 720p 重试。
6. 「我的」可以新建、恢复或删除草稿，管理授权。应用无强制账号，也不保存原型中的演示素材。

## Windows 构建

本机使用 JDK 21.0.10、Gradle 8.11.1、AGP 8.9.2、Kotlin 2.1.20、SDK 35、Build Tools 35.0.0。主要依赖为 Compose BOM 2025.04.01、CameraX 1.4.2、Room 2.7.1、Media3 1.9.2、OkHttp 4.12.0。版本见 app/build.gradle。源码与配置采用 UTF-8。

- 本机 PowerShell 从工程目录执行 `.\验证构建.ps1 -Offline -Lint`。脚本通过本机用户缓存的英文联接访问项目，解决 Windows 测试类路径问题。首次换机请使用英文工程路径，配置 JDK 与 SDK，去掉 -Offline。
- 标准构建可在 Android Studio 打开本目录，或执行 `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`。首次解析依赖和 Robolectric 运行时需要联网。不要在同一个输出目录并行运行两次构建。
- APK 输出在 app/build/outputs/apk/debug/app-debug.apk。单元与模拟环境报告在 app/build/reports/tests/testDebugUnitTest，静态报告在 app/build/reports/lint-results-debug.html。
- 网关在 gateway 目录。执行 `python -m unittest -v`，使用 Python 3 标准库，无模型调用。服务说明见 [网关配置](gateway/README.md)。

## 代码入口

| 区域 | 文件和职责 |
|---|---|
| 应用 | MainActivity.kt 处理主题、导航、首次说明和选片。Studio.kt 管理状态、写入顺序和请求取消。 |
| 采集 | Capture.kt 使用 CameraX。Storage.kt 管理 Room、可读性、单帧画质抽查和本地文件。 |
| 计划 | Planner.kt 与 Model.kt 处理中文输入、模板、选段去重与锁定。Notes.kt 管理清单与本机听写。 |
| 剪辑 | Edit.kt 处理素材、播放和预览。Media.kt 让预览与导出使用相同的剪辑数据。 |
| 声音 | Speech.kt 处理选段音频、时间映射和闪避。Captions.kt 处理字幕审核。 |
| 网络 | Gateway.kt 校验帧和建议，Profile.kt 提供服务设置和逐批授权。默认不连接外部服务。 |

## 当前边界

首版实现以人工确认区间为准。自动取舍使用模板、人工决定和重叠区间规则，没有完整场景语义剪辑或跨文件相似镜头检测。本地画质为抽样结果。每段可选一个至多 15 秒的画面取样窗口。裁剪时可点「查找画面变化点」，它依据抽样亮度变化提供建议，不能判断动作或说话是否结束。端侧听写依赖设备离线中文服务。Media3 CompositionPlayer 仍为实验接口。不同机型的色彩、字幕时序、声音闪避与相册播放需真机验证。语音转写和云规划没有预置账户、密钥或演示响应。

本机数据库由结构 1 迁移至结构 2 时新增待清理表。删除草稿或私有片段后，如果文件清理被中断，下次启动会重试。授权、用量和后导入的素材不会随剪辑撤销而还原。

REDMI K80 Pro 已完成后置实拍、裁剪调序、中文标题、1080p 编码、草稿读回及小米系统播放器回放。荣耀 50 的 USB 连接不稳定。长时间后台中断、其他机型与真实模型仍待验证。真机证据见 [复测记录](../交付_0.1.0/真机证据/RedmiK80Pro/真机复测.md)。

## 真机检查

遇到间歇性掉线，先运行 `.\检查USB稳定性.ps1 -Model 24122RKC7C -Vendor 18D1 -Seconds 70`。此处参数对应本轮 REDMI K80 Pro。其他机型请使用 adb devices -l 的 model 字段和设备管理器的 USB 厂商编号。看整段采样是否持续在线、连接编号有无变化，并核对同时段 Windows 设备移除记录。

## 真机拍摄回归

测试入口是 app/src/androidTest 下的 CameraExportTest。只在测试手机解锁、已进入过场记且允许使用相机后执行。它会新建草稿，实际录制两段，使用应用的选片和编辑控件，再把带中文标题的成片写进系统相册。测试结果会留在手机上。麦克风沿用应用现有授权。

1. 先构建 `.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest`。将同一构建的 app-debug.apk 和 app-debug-androidTest.apk 安装在测试机上。
2. 运行 `adb shell am instrument -w -e recordCamera yes -e class cn.changji.studio.CameraExportTest cn.changji.studio.test/androidx.test.runner.AndroidJUnitRunner`。省略 recordCamera 参数时测试跳过。检查测试结果和 CjDeviceRun 日志，核对文件路径、编码、时长、解码、播放与草稿读回结果。
3. 测完可用 `adb uninstall cn.changji.studio.test` 仅移除测试组件。主应用包名是 cn.changji.studio，卸载主应用会删除应用内草稿和原片。

有声和静音混剪可在命令中加 `-e mixedAudio yes`。先在场记中授权麦克风。测试将第一段设为有声，切换到静音后录第二段，再对调两段，检查后半段 AAC 音频。只有测试开关和实际权限均满足时才执行该混剪用例。

在小米设备上，如果测试开始后一直停在桌面，且日志明确显示后台启动被拒，可在第二个终端执行 `adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10008000 -n cn.changji.studio/.MainActivity`。如果退出测试时出现“场记想要打开 cn.changji.studio.test”，确认目标后点“本次允许”，等待最终 AndroidJUnitRunner 报告。

## 连接与安装脚本

在本目录运行 ` .\真机检查.ps1 ` 可检查已连接且授权调试的 Android 设备、系统版本与场记版本。它默认不安装、不启动。明确需要安装并打开当前构建时运行 ` .\真机检查.ps1 -Install -Launch `。可添加 -Serial 选择设备，-Apk 指定交付文件。安装使用 adb install -r，签名不匹配时停止，不自动卸载或清数据。请单独记录首屏、收音、预览和导出结果。
