# 「场记」开发交接文档（给 AI 编程工具）

> 用途：把「场记」的产品定义、技术约束、数据模型、验收标准一次性交给编码助手（Cursor / Claude Code），让它按此生成可运行的 Android Beta。
> 版本：v1.0　日期：2026-12-13
> 对应赛事：第二十届全国大学生软件创新大赛 · AI+影像赛道 · 初赛

---

## 0. 一句话

**一个在拍摄现场替你盯着镜头的 Android App：问三个问题，给你 6–8 张分镜卡片，照着拍，拍完自动成片。**

不是剪辑软件，不替代剪映；解决的是"拍的时候没拍对"。

---

## 1. 产品定义

### 1.1 目标用户

- 高校里负责活动记录的**普通学生**（班委、社团、学生会、校媒），不是专业创作者
- 特征：会拍，不会剪；有手机，没电脑；活动结束后 24 小时内要出片

### 1.2 核心闭环（必须端到端跑通）

```
三问问卷 → 结构骨架 → 6–8 张分镜卡片 → 逐张拍摄+勾选 → 端侧质量校验
        → 自动成片 → 一句话微调 → 导出
```

### 1.3 用户调查依据（48 份问卷，41 位有效）

| 结论 | 数据 | 对设计的影响 |
|---|---|---|
| 拍之前不写清单是常态 | 83% 没写下来 | 不要表单，只给三个点选 |
| 素材不够多在拍完后才发现 | 66% 在整理/剪辑时才察觉 | 校验必须在拍摄现场做 |
| 成片发不出来的比例高 | 41% 未发布 | 价值落点是"发得出来"，不是"剪得好" |
| 最缺人物特写与细节 | 各 51% | 卡片景别配比向特写/细节倾斜 |
| 最耗时的是加字幕 | 49% | 自动字幕是主链路，不是附属 |

### 1.4 明确不做（写死，避免跑偏）

- ❌ 云渲染、云端剪辑、账号体系、社交
- ❌ 音乐曲库 / 第三方音乐版权联动（只允许导入本地音频）
- ❌ 专业调色、多轨时间轴、关键帧
- ❌ 自研编解码器（一律用系统硬编 + Media3）
- ❌ 拍完之后的"素材体检"（列入后续版本，MVP 不做）

---

## 2. 平台与技术选型

| 项 | 选择 | 说明 |
|---|---|---|
| 语言 / UI | Kotlin + Jetpack Compose | 单 Activity + Navigation Compose |
| minSdk | **34（Android 14）** | 团队测试机为红米 Note 14 Pro+ |
| targetSdk | 35 | |
| 相机 | CameraX（Camera2 无法满足录制+预览同步） | VideoCapture + Recorder |
| 渲染 | **Media3 Transformer**（端侧主力） | 拼接、裁剪、字幕叠加、分辨率缩放 |
| 兜底渲染 | 笔记本上的 FFmpeg 渲染器（非 App 内） | 读取同一份 EDL，用于演示兜底 |
| 数据库 | Room | 结构化数据 |
| 图像处理 | OpenCV（清晰度）+ ML Kit Face Detection（人脸） | 校验用 |
| 网络 | OkHttp + 可关闭的 LLM 调用 | 生成失败必须能走模板兜底 |
| 目标机 | 红米 Note 14 Pro+（主测/演示） | OPPO 于区域赛前补充适配 |

> 依赖版本用当前稳定版即可，不要用 alpha。Media3 以 `androidx.media3:media3-transformer` 与 `media3-effect` 为主。

---

## 3. 信息架构与页面

单 Activity，7 个页面（Navigation Compose）：

| # | 路由 | 页面 | 关键内容 |
|---|---|---|---|
| 1 | `home` | 项目列表 | 新建项目 / 最近项目 / 空状态引导 |
| 2 | `ask` | 三问问卷 | 三个单选组，一屏放下，底部"生成清单" |
| 3 | `skeleton` | 结构骨架 | 开场/发展/收尾三段，可换一种结构（3 选 1） |
| 4 | `list` | 分镜清单 | 卡片列表：序号、景别、时长、提示、状态（未拍/已拍/不合格） |
| 5 | `shoot/{cardId}` | 拍摄页 | 全屏预览、卡片提示浮层、录制按钮、倒计时、拍完即校验 |
| 6 | `result` | 成片页 | 播放器、播放/暂停、一句话微调输入、重渲进度、导出 |
| 7 | `export` | 导出页 | 保存到相册 / 分享 / 文件大小与时长信息 |

### 3.1 三问问卷（唯一输入）

| 问题 | 选项 |
|---|---|
| 什么场合 | 班会/讲座 · 社团活动 · 比赛/演出 · 聚会 · 其他 |
| 多长 | 15 秒 · 30 秒 · 60 秒 · 90 秒 |
| 最想让人记住 | 大家在一起 · 某个瞬间 · 成果本身 · 氛围/花絮 |

三个都是点选，**不允许 freetext**（83% 的人不愿意写）。

### 3.2 卡片字段（展示给用户的内容）

每张卡显示：`① 教室全景 · 5 秒` / `站在门口拍，能看清整间教室和人` / 状态。

### 3.3 时间预算三档

| 档位 | 总时长 | 卡片数 | 校验深度 | 导出规格 |
|---|---|---|---|---|
| 快速 | ≤30s | 6 | 只查亮度+时长 | 720p |
| 标准 | ≤60s | 8 | 亮度+清晰度+时长 | 1080p |
| 精修 | ≤90s | 8 | 全部 + 人脸 | 1080p |

---

## 4. 数据模型（Room）

```kotlin
@Entity
data class Project(
    @PrimaryKey val id: String,          // uuid
    val title: String,
    val occasion: String,                // 班会/社团/比赛/聚会/其他
    val targetDurationSec: Int,          // 15/30/60/90
    val focus: String,                   // 在一起/瞬间/成果/氛围
    val structureKind: String,           // 三段式 A/B/C
    val status: String,                  // DRAFT/GENERATING/READY/RENDERING/DONE
    val createdAt: Long,
    val edlJson: String?,                // 成片后写入
    val outputPath: String?              // 导出文件
)

@Entity
data class Card(
    @PrimaryKey val id: String,
    val projectId: String,
    val order: Int,
    val shotType: String,                // WIDE/MEDIUM/CLOSEUP/DETAIL/ENDING
    val durationSec: Int,
    val title: String,                   // "教室全景"
    val hint: String,                    // "站在门口拍，能看清整间教室和人"
    val state: String,                   // EMPTY/SHOOTING/FILLED/REJECTED
    val assetId: String?,                // 关联已拍片段
    val checkJson: String?               // 校验结果明细
)

@Entity
data class Asset(
    @PrimaryKey val id: String,
    val cardId: String,
    val filePath: String,
    val durationMs: Long,
    val width: Int, val height: Int,
    val checkJson: String?               // {"brightness":0.42,"sharpness":132,"face":true}
)

@Entity
data class RenderJob(
    @PrimaryKey val id: String,
    val projectId: String,
    val edlHash: String,
    val segmentIndex: Int?,              // null = 整片
    val state: String,                   // QUEUED/RUNNING/DONE/FAILED
    val progress: Int,
    val outputPath: String?,
    val error: String?
)
```

---

## 5. 生成逻辑：模板骨架 + LLM 填槽

**不要**让模型自由发挥生成整份分镜，**不要**在无网时失败。

### 5.1 流程

1. 三问 → 选中 `template_{occasion}_{duration}_{focus}.json`（预置 20 份以内，手写）
2. 模板给出：结构三段、卡片数量、景别序列、每卡时长
3. 调 LLM 只做"填槽"：把 hint 文案改写成贴合场合的一句话（可关闭）
4. LLM 失败/超时（>3s）→ 直接用模板里的通用 hint，**不允许阻塞**

### 5.2 景别配比（依据问卷结论）

标准档 8 张：`WIDE 2 · MEDIUM 2 · CLOSEUP 2 · DETAIL 1 · ENDING 1`
快速档 6 张：`WIDE 1 · MEDIUM 2 · CLOSEUP 1 · DETAIL 1 · ENDING 1`

### 5.3 请求格式（若接入）

```
POST /v1/chat/completions
{ "model": "…", "response_format": {"type":"json_object"},
  "messages": [{"role":"system","content":SYS},{"role":"user","content":slots}],
  "timeout": 3000 }
```

返回必须是：`{"cards":[{"id":"c1","hint":"…"}]}`，字段缺失则回退模板。

---

## 6. 拍摄与校验

### 6.1 拍摄规则

- CameraX `VideoCapture`，固定 1080p / 30fps（避免机型差异）
- 单卡录制上限 = 卡片时长的 2 倍，超时自动停止并提示
- 拍完立即落盘，**不允许内存缓冲整段视频**

### 6.2 校验（拍完 1 秒内出结果）

| 指标 | 算法 | 初始阈值 | 失败提示 |
|---|---|---|---|
| 亮度 | 抽 3 帧求平均亮度（0–255） | < 55 判"太暗"，> 225 判"过曝" | 太暗，建议重拍 |
| 清晰度 | 抽 1 帧转灰度，Laplacian 方差 | < 80 判"太抖/模糊" | 画面有点糊，稳住再拍 |
| 时长 | `MediaMetadataRetriever` | 少于卡片时长 60% 判短 | 太短了，再拍长一点 |
| 人脸 | ML Kit FaceDetection（精修档才开） | 预期有人的卡无人脸 | 没拍到人 |

> 阈值是初始值，标 `// TODO: 用红米实测数据校准`，并在设置里留一个隐藏的调试页显示实时指标。

### 6.3 失败处理

- 判不合格：卡片标黄，**保留素材但默认不参与成片**，用户可"使用这一条"强选
- 强选后卡片状态 `REJECTED`，成片时弹一次确认

---

## 7. 成片：EDL 与渲染

### 7.1 EDL（剪辑表）—— App 与兜底渲染器共用

```json
{
  "version": 1,
  "canvas": {"w": 1080, "h": 1920, "fps": 30},
  "timeline": [
    {"cardId": "c1", "src": "file:///…/c1.mp4", "inMs": 800, "outMs": 5800,
     "filter": {"scale": "cover", "fadeInMs": 200}}
  ],
  "captions": [
    {"text": "社团招新 · 九月", "startMs": 0, "endMs": 2200, "style": "title"}
  ],
  "audio": {"bgm": null, "originalVolume": 1.0, "bgmVolume": 0.6}
}
```

**同一份 JSON 必须能被 `renderer.py`（FFmpeg）消费**，用于演示兜底。

### 7.2 渲染实现要点

- Media3 `Transformer` + `Composition`，每个卡片一个 `EditedMediaItem`（`ClippingConfiguration` 截取 in/out）
- 字幕用 `OverlayEffect` + `CanvasOverlay.drawText`，不用 SSAI
- 输出 `H264 + AAC`，`ResolutionHeight(1080)` 或 720
- 进度通过 `transformer.getProgress()` 轮询 → 更新 `RenderJob.progress`

### 7.3 缓存键与局部重渲（关键差异化）

```
segmentKey = sha256(srcUri + inMs + outMs + filterJson + canvas + appVersion)
```

- 每段渲染产物缓存到 `cacheDir/segments/{key}.mp4`
- 修改一张卡片 → **只重渲该段**，其余读缓存，最后拼接
- 整片 key = 所有 segmentKey 的有序哈希
- 目标：替换一段 ≤10 秒（1080p，中端机）

### 7.4 导出

- 写入 `MediaStore`（Movies/场记/），不申请存储权限（用 MediaStore API）
- 完成后发通知（`POST_NOTIFICATIONS`）

---

## 8. 非功能要求

| 项 | 要求 |
|---|---|
| 权限 | 仅相机、麦克风、照片读取（READ_MEDIA_VIDEO）、通知；任一被拒降级为可用子集 |
| 隐私 | 首次启动展示隐私说明；本地处理，不上传视频；设置页提供"一键清除本地数据" |
| 性能 | 连续录制 10 分钟机身温升 ≤8℃；单次拍摄耗电 ≤8%；冷启动 ≤2s |
| 稳定性 | 试用期间不出现崩溃与 ANR；录制中来电/切后台自动保存已录片段 |
| 体积 | APK ≤40MB（OpenCV 用裁剪版，模型按需下载） |
| 匿名 | 包名 `com.changji.app` 一类中性命名；签名证书、代码注释、截图均不含学校与姓名 |

---

## 9. 代码组织建议

```
app/
 ├─ ui/home, ui/ask, ui/skeleton, ui/list, ui/shoot, ui/result
 ├─ domain/model/        Project, Card, Asset, Edl
 ├─ domain/usecase/      GenerateCards, ValidateShot, BuildEdl, RenderProject
 ├─ data/db/             Room entities + DAO
 ├─ data/media/          CameraRepository, ValidatorOpenCV, ValidatorMlKit
 ├─ render/              TransformerRenderer, SegmentCache, EdlCodec
 └─ di/                  Hilt
```

约定：
- 所有耗时操作在 `Dispatchers.IO`，UI 只订阅 `StateFlow`
- 渲染与校验各自单线程串行（避免中端机抢资源）
- 每个 UseCase 一个单元测试，重点测 `SegmentCache` 的 key 生成与命中

---

## 10. 里程碑（与赛程对齐）

| 阶段 | 时间 | 交付 |
|---|---|---|
| M1 | 12/13–12/26 | CameraX 录制 + 两段拼接跑通（Media3） |
| M2 | 12/27–1/9 | 三问→卡片→拍摄→勾选闭环（无渲染） |
| M3 | 1/10–2/10 | 自动成片 + 校验 + 导出（Beta 1） |
| M4 | 2/11–3/15 | 局部重渲 + 一句话微调（Beta 2） |
| M5 | 3/16–4/10 | 机型适配、性能与稳定性打磨 |

**M1 是硬门槛**：Media3 拼不通，后面全部推倒。先做它。

---

## 11. 验收清单（Definition of Done）

一个不认识团队的人，拿到 APK 后**不看说明**能完成：

- [ ] 装上并打开，无崩溃
- [ ] 点三个选项，10 秒内出现 6–8 张卡片
- [ ] 点第一张卡，进入拍摄，能录 5 秒
- [ ] 回到清单，该卡显示"已拍"
- [ ] 故意拍一条很暗的，卡片标黄并给出原因
- [ ] 全部拍完，点出片，60 秒内得到可播放视频
- [ ] 说一句"第二个镜头换成特写"，10 秒内只重渲该段
- [ ] 导出到相册，用系统相册能播放
- [ ] 断网状态下，上面流程除 LLM 填槽外全部可用

---

## 12. 给编码助手的硬性约束

1. **不要**自己实现编码器、不要把 FFmpeg 打进 App；渲染只用 Media3。
2. **不要**引入账号、后端、云存储；所有数据留在设备上。
3. **不要**为了"更专业"添加时间轴、多轨、关键帧。
4. **不要**让任何网络调用阻塞主流程；LLM 超时 3 秒必须回退模板。
5. **不要**用 alpha/beta 依赖。
6. 每完成一个页面，先保证"能走通"，再谈动效与美化。
7. 图标用 Material Icons，不要引入第三方 UI 库。
8. 所有面向用户的文案是中文、口语、短句；不要出现"赋能""闭环""抓手"。

---

## 13. 已知风险（写进 README 的"已知问题"）

| 风险 | 影响 | 当前对策 |
|---|---|---|
| 中端机 1080p 渲染慢 | 出片超 90 秒 | 分段渲染 + 缓存；必要时降 720p |
| 校验阈值不准 | 误判增加重拍 | 阈值可配置 + 调试页，用实测校准 |
| 用户不愿照卡片拍 | 核心假设不成立 | 卡片 ≤8 张、可跳过、可从相册选；1 月做 5 人纸面测试验证 |
| 机型差异 | 演示翻车 | 主测机型固定为红米 Note 14 Pro+，演示机与彩排机同一台 |
