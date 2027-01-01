# 场记 Android 与云端开发交接 V3.1

2026 年 12 月 18 日。以同目录 [需求规格](场记_需求规格说明书_V3.1.docx) 的 CJ01 至 CJ18 为验收依据，[技术路线](场记_项目方案与技术路线汇总_V3.1.docx) 解释取舍。本文是待实施设计。不要把旧稿中“只允许点选、校验时禁拍、后端禁用、必须逐卡勾完、首版十秒局部重渲”带入新工程。

## 1　第一条必须跑通的路径

用户进入首页看见取景区、主录制键、一个可选输入框、模式切换和相册入口。无登录、强制创建项目或选模式步骤。已授权用户直接拍，未授权按动作申请。首次拍摄自动建临时草稿。相机被拒保留导入，拒绝收音允许静音。录制过程中不弹模式和分析弹窗。

1. 输入“我在拍摄影社招新。剪半分钟。想突出作品。”可一次粘贴或按住说话。保留原文，显示“摄影社招新 / 30 秒 / 作品”三个可改标签。缺字段展示通用活动、30 秒、现场氛围。只说“拍作品”同样可用。中文数字、半分钟和手改冲突单测覆盖。
2. 听写只用可用的本机中文服务，先检查 [SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer) 的端侧服务与语言支持。失败不静默换联网语音，不把语音文件发给团队网关。用户点录制时释放听写资源。听写和视频录音的使用目的分开说明。
3. 本机立即给首条临时提示。授权后并发请求云规划，网络不得控制录制键。云建议无效或未到达，仍可修改计划、自由拍摄、导入、关联和导出。用户可直接拍完后补充意图。
4. 性能档由用户选片并确认本批帧后才请求云视觉。看候选时能跳到原片时间点，用户可批量确认、改选、拒绝。确认结果和依据保存在手机。
5. 不需要等每张卡片完成。检查实际可用时长，允许缩短。编辑预览、确认并保存到相册，重新打开项目后仍能继续修改。

## 2　代码边界与数据

- Android 14 起，minSdk 34。Kotlin、Compose、Room、CameraX、Media3、OkHttp。建项锁定 JDK、Gradle、编译与目标 SDK、依赖及模型版本，记录红米与 OPPO 的实际环境。
- 分成界面、业务规则、媒体、存储、云适配器五个模块。云接口返回建议，不得调用摄像头、相册写入、导出和项目删除。离线实现不依赖网关初始化。
- 团队网关可选 Ktor。客户端不保存供应商长期密钥。网关验证短期受限凭证、用量和请求结构，供应商适配器只接收白名单字段。首期无需用户账号。真实服务未接通前，测试桩只在开发构建中出现并明确标识。

| 数据 | 建议字段 | 不变量 |
|---|---|---|
| Project | id、mode、modeEpoch、inputRev、stage、intent、targetMs、consentRev | 新项目 QUICK，阶段区分现场和已撤场。模式、权限变化使在途请求失效 |
| Plan / Task | planRev、taskId、goal、reason、priority、captureMs、useMs、locked、state | 建议拍摄秒数与入片秒数独立。原始关键任务另存快照 |
| Asset / Sample | assetId、projectId、uri、owned、durationMs、rotation、audio、assetRev、frameId、ptsMs | 资产属项目，可尚未绑定到任务。抽样记录实际时间，时间不由模型生成 |
| Quality / Match | assetRev、taskId、frameIds、reason、source、modelRev、state | 画质风险独立于候选，无法判定用 UNKNOWN，抽帧失败不算缺失 |
| Decision | taskId、assetId、inMs、outMs、choice、revision | 人工决定优先，强制采用保留风险提示，跳过不计原任务完成 |
| EditPlan / RenderJob | edlRev、segments、title、canvas、status、outputUri、error | 只渲染确定版本。旧作业不能覆盖最新剪辑表 |
| CloudRequest | requestId、projectId、inputRev、planRev、modeEpoch、consentRev、op、deadline、status | 绑定输入版本和获准帧清单。日志不落原文、图片、路径或密钥 |

操作使用项目内事务。删除项目时先标记失效、取消作业，再清除私有媒体与缓存。不能删除用户导入的相册原件或已导出成片。失败清理可再次执行。

## 3　模式路由

| 操作 | 快速 QUICK | 性能 PERFORMANCE | 本机回退 |
|---|---|---|---|
| 提交意图 | 已授权则调用 /v1/plan | 同一输入复用规划 | 本地关键词、模板与可编辑任务 |
| 录制和落盘 | 本机 | 本机 | 本机 |
| 检查素材 | 画质、时长、手动选片 | 左侧能力加主动发起的 /v1/match | 保留人工确认和未检查状态 |
| 排片 | 按确认任务和时长预算 | 首版相同。P1 可主动调用 /v1/order | 本地排片 |
| 预览和保存 | 手机 | 手机 | 手机 |

文字许可与本批图像许可分开。匹配需要两者。未授权、断网、超时、配额耗尽或服务失效立即保留可用的本地流程。切换模式只改后续路由，取消旧代次，绝不自动上传历史素材。无图像分析时界面不能显示“AI 已识别作品”。

```text
submit(text):
    local = draft(text, manualOverrides)
    showEditableDraft(local)
    if allowed(PLAN) and online and withinBudget: launchPlanAsync()

apply(reply) in transaction:
    reject unless request is pending, before deadline and project still exists
    reject unless inputRev, planRev, modeEpoch and consentRev still match
    reject unless current permission, dependencies, schema and evidence are valid
    store as suggestion only
    if user has edited or started shooting: show differences at next idle point
    require confirmation before replacing tasks, selections or edit points
```

## 4　服务接口与实例

请求都带 schemaVersion、requestId、随机项目 ID、inputRev、planRev、modeEpoch、consentRev。网关原样回传关联字段，独立核验请求体、配额和幂等键。超时从请求发起到完整响应，使用单调时钟。错误码至少区分 OFFLINE、TIMEOUT、RATE_LIMIT、BUDGET、INVALID、STALE、CANCELLED。恢复联网不自动补发。

**规划**　POST /v1/plan，3 秒，传已同意的文本和用户显式锁定值。完整示例请求如下。

```json
{"schemaVersion":1,"requestId":"r1","projectId":"p1","inputRev":1,"planRev":1,"modeEpoch":0,"consentRev":1,"text":"拍摄影社招新。半分钟。重点是作品。","overrides":{"targetMs":30000}}
```

响应业务体示例。任务默认 6 项，允许用户修改。服务输出需与手动锁定值一致，秒数转整数毫秒处理。

```json
{"occasion":"摄影社招新","focus":"作品","targetMs":30000,"tasks":[
{"id":"t1","goal":"展台全景","reason":"交代地点","key":false,"captureMs":6000,"useMs":4000},
{"id":"t2","goal":"作品全貌","reason":"看清主体","key":true,"captureMs":9000,"useMs":7000},
{"id":"t3","goal":"作品细节","reason":"突出纹理","key":true,"captureMs":9000,"useMs":7000},
{"id":"t4","goal":"观看者","reason":"显示反应","key":false,"captureMs":6000,"useMs":4000},
{"id":"t5","goal":"同学交流","reason":"衔接人物","key":false,"captureMs":6000,"useMs":4000},
{"id":"t6","goal":"展台收尾","reason":"结束叙事","key":false,"captureMs":6000,"useMs":4000}]}
```

**匹配**　POST /v1/match，每批 8 秒。发送任务简述、获准的 JPEG 文件与帧清单，优先 multipart。清单含 frameId、匿名 assetId、assetRev、ptsMs。最多两段、每段三帧，每帧压缩目标 60 KB，长片先选不超过 15 秒的区间。去掉位置与无关元数据，发送前展示实际缩略图。每个候选必须引用本批同一素材的证据帧，校验失败不写入任务。

```json
{"candidates":[{"taskId":"t3","assetId":"a3","frameIds":["f2"],"reason":"画面中心是作品的局部纹理","state":"REVIEW"}],"unknownTaskIds":["t2"]}
```

f2 若源自 4200 ms，则回看原片该位置，剪入区间必须覆盖命中点或由用户手动改选。证据不足只返回 UNKNOWN。禁止用画质好替代内容匹配，不推断身份或比赛结果。

**顺序优化**　POST /v1/order，P1，5 秒。仅发送授权的已确认任务摘要、锁定区间和目标时长。返回区间标识、顺序与建议秒数。越界、重复、违反锁定或者没有收益时保留本地时间线。

**初始试验上限**　每个项目 3 次规划、3 批图像、2 次顺序优化，累计出站请求体 3 MB。限制按操作独立计数，累计字节限制共享，网关另控总日预算。预计发送超过 4 秒先提示减帧或只用文字。未知带宽先小批，不能排队阻止新录制。模型服务地域、费用、留存与删除政策未核实前，不接入真实用户内容。

## 5　媒体和恢复

- 录制优先。处理 [CameraX Finalize](https://developer.android.com/media/camera/camerax/video-capture) 后检查视频可读性。结束失败的片段尽力恢复并显式标记。下一次录制无需等画质；抽帧单任务有界排队，恢复后补查。仅本机读帧，不长期保存发往云端的临时图片。
- [系统相册选择器](https://developer.android.com/training/data-storage/shared/photo-picker) 优先。能持久访问则保留授权，否则征得用户同意后复制到私有目录，空间不足提示重选。处理旋转、无声轨、时长不明、编码不兼容与权限撤回。
- 不自动重用同一时间区间。先用足已确认片段，合计 18 秒时如实显示缺 12 秒。剪辑表示例如下，区间左闭右开，时间单位为毫秒。

```json
{"edlRev":3,"canvas":{"w":1080,"h":1920,"fps":30},"segments":[{"taskId":"t3","assetId":"a3","inMs":1000,"outMs":8000}],"title":"摄影社招新","durationMs":7000}
```

- 用 [Media3 Composition](https://developer.android.com/media/media3/transformer/composition) 构建预览与导出。先验证两段不同方向、一段无声、中文标题，再扩展。输出 MP4，视频 H.264，有声时 AAC。检查音画同步与实际输出尺寸，不能把竖屏高度误设为 1080。失败保留 EDL，用户可选 720p 重试。保存到 MediaStore 后用系统相册回放。
- 预览、导出分开计时。渲染任务标记输入版本，进程中断清理半成品。初期不做分段缓存。后续缓存依赖必须覆盖源版本、入出点、画布、字幕、音轨和编码参数。

## 6　交付顺序

1. 先做 CJ01、07、13、15、16、17 的真机最短路径，飞行模式完成直拍和成片。
2. 补 CJ02 至 CJ06，验证一次输入、规划服务和过期响应。实现 CJ08、12、14，完善导入和编辑。
3. 完成 CJ09 至 CJ11 的真实授权关键帧分析。相同素材比较本机、快速和性能。P0 通过后再考虑 CJ18。
4. 用例结果按设备、网络和权限状态分开，登记首拍、落盘、建议可见、导出可播时间，记录服务端实际费用、错误与人工改选。严禁将测试桩、预渲片或未测性能写成结果。
