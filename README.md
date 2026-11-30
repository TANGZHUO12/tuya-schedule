# 涂鸦日程 · Tuya Schedule

> 嘴上唠叨一堆杂事，AI 排进一条清晰的时间线。不顺眼就拖——拖垃圾桶删除、拖色环改急缓、拖时钟改时间、拖到明天进草稿箱。
>
> Ramble about your day in plain words. AI turns it into one clear timeline. Not happy with it? Just drag — to the bin to delete, to the color ring to re-prioritize, to the clock to reschedule, to "tomorrow" to defer.

一个**手绘涂鸦风**的安卓日程应用：每天早晨用一句话把要做的事说清楚（谁吩咐的、做到什么程度、急不急），AI 负责理解，本地算法负责排程，晚上看着时间线一件件划掉。

A hand-drawn, doodle-styled Android day planner. Every morning you describe your tasks in one breath — who asked, how far it needs to go, how urgent — AI parses it, a local deterministic scheduler lays it out, and you cross things off along the timeline.

<p align="center">
  <img src="assets/doodle/ic_app.png" width="120" alt="icon">
</p>

---

## 中文

### 它长什么样

- **一条时间线**：0–24 点横贯全屏，可左右滑动；上班时段实线、上下班之外虚线；当前位置一根彩笔粗红线
- **五个手绘口袋**：回收站（不要了）、色环（分急缓）、时钟（改时间）、说明（说两句）、明天（放明天），都带角标提示
- **任务就是色块**：宽度等于预估时长，边框按紧急度着色（红/橙/黄/绿/蓝），点开是五色纸卡详情
- **涂鸦质感**：纸张底、马克笔标题、贴纸按钮、手绘纸卡弹窗，开机时「涂鸦日程」四个字从左到右写出来

### 核心设计

| 原则 | 说明 |
|---|---|
| **拖拽即命令** | 拖垃圾桶=删除、拖色环=改急缓、拖时钟=改时间，全部本地执行，0 延迟，不经过 AI |
| **语言只在说明框** | 全应用唯一说人话的地方；AI 只把话翻译成"修改清单"，用户确认后才生效 |
| **AI 只写说明，不改内容** | 改色后 AI 最多附一句影响说明，任务标题/时长/吩咐人绝不被动 |
| **时间就是宽度** | 块宽严格按时长比例；文字放不下就省略，时间信息不让步 |
| **冲突换滑道** | 时间撞车不推走谁，按第一→第二→第三→第四滑道依次承接 |

### AI 配置

应用**不内置任何 API Key**。首次使用请在「设置」里填入自己的 DeepSeek Key（[申请地址](https://platform.deepseek.com/api_keys)），点「测试连接」看到「连通 OK」即可。

- 默认模型：`deepseek-flash`（DeepSeek-V4.1-Flash），思考档位默认 `low`
- 支持任意 OpenAI 兼容接口（可换模型 / 换服务商）
- 不填 Key 也能用：说明框里的高频指令（改成 20 分钟 / 调到下午 3 点 / 明天再说 / 加急）由本地规则响应

### 构建

环境：JDK 21、Android SDK（compileSdk 35）。

```bash
cd tuya-schedule
./gradlew :app-android:assembleDebug
# 产物：app-android/build/outputs/apk/debug/app-android-debug.apk
```

可选：构建时注入演示 Key（**不要提交到仓库**）

```bash
./gradlew :app-android:assembleDebug -PdemoKey=sk-xxxx
```

### 模块结构

```
tuya-schedule/
├── scheduler/     排程引擎：分型/排序/装箱/连锁重排、指令执行器、撤销栈（纯 Kotlin，可单测）
├── data/          内存仓库 + 本地存储序列化（TaskCodec）
├── ai/            解析官/翻译官、本地快路径、模型分槽与思考档位
├── timeline/      中轴时间线布局（0-24 点、四滑道）+ 终端渲染
├── app-cli/       命令行测试台（开发用）
└── app-android/   Compose 界面
```

### 测试

```bash
cd tuya-schedule
./gradlew :scheduler:test :timeline:test :data:test
```

覆盖：滑道落位规则、草稿箱跨天规则、任务序列化往返。

### 安装包

`dist/涂鸦日程-v0.1.0.apk`（或到 Releases 页下载）。

### 文档

- `01-调研报告-腾讯AI接口·资质·竞品.md` — 腾讯 AI 接口、个人主体上架限制、竞品调研
- `02-产品设计与技术方案-安卓开源APP.md` — 交互与技术方案
- `03-开发进度日志.md` — 逐版本改动记录
- `04-涂鸦日程-整体逻辑方案.pdf` — 整体逻辑方案（PDF）
- `assets/prompts.md` — 涂鸦素材生成提示词

### 已知限制

- 无跨设备同步
- 草稿箱只保留「昨天派给今天」的任务，过期自动删除
- 涂鸦素材由 AI 生成，边缘可能残留淡投影

---

## English

### What it looks like

- **One timeline**: full 0–24h across the screen, scrollable horizontally. Solid line during work hours, dashed outside. A thick marker-red line marks "now".
- **Five hand-drawn pockets**: bin (drop it), color ring (re-prioritize), clock (reschedule), speech bubble (say it in words), tomorrow (defer), each with a tiny label.
- **Tasks are blocks**: block width equals estimated duration; border color encodes urgency (red/orange/yellow/green/blue); tap for a paper-card detail sheet.
- **Doodle aesthetic**: paper background, brush-lettered titles, sticker buttons, hand-drawn dialogs, and a title animation on launch.

### Design principles

| Principle | Detail |
|---|---|
| **Dragging is a command** | Drop on bin = delete, on ring = change urgency, on clock = change start time — all executed locally, zero latency, no AI involved |
| **Language only in the note box** | The single place you speak in plain words. AI translates it into a list of edits; nothing is applied until you confirm |
| **AI may explain, never edit content** | After a color change AI adds at most one sentence of impact; title / duration / requester are never touched |
| **Time is width** | Block width is strictly proportional to duration. Text gets ellipsized; time information never gives way |
| **Conflicts change lanes** | When two tasks overlap, nobody gets pushed away — they cascade into lane 2 → 3 → 4 |

### AI configuration

No API key is bundled. Open **Settings** and paste your own DeepSeek key ([get one](https://platform.deepseek.com/api_keys)), then hit **Test connection**.

- Default model: `deepseek-flash` (DeepSeek-V4.1-Flash), thinking level defaults to `low`
- Any OpenAI-compatible endpoint works (swap model or provider)
- Without a key the app still works: frequent short commands (resize to 20 min / move to 3 pm / defer to tomorrow / mark urgent) are handled by local rules

### Build

Requirements: JDK 21, Android SDK (compileSdk 35).

```bash
cd tuya-schedule
./gradlew :app-android:assembleDebug
# output: app-android/build/outputs/apk/debug/app-android-debug.apk
```

Optional demo key injection (never commit it):

```bash
./gradlew :app-android:assembleDebug -PdemoKey=sk-xxxx
```

### Modules

```
tuya-schedule/
├── scheduler/     Deterministic packing engine, command executor, undo stack (pure Kotlin, unit-tested)
├── data/          In-memory repository + local persistence codec (TaskCodec)
├── ai/            Task parser, command translator, local fast path, model slots & thinking levels
├── timeline/      0–24h axis layout with 4 lanes + terminal renderer
├── app-cli/       CLI test bench (development)
└── app-android/   Compose UI
```

### Tests

```bash
cd tuya-schedule
./gradlew :scheduler:test :timeline:test :data:test
```

Covers lane assignment, draft-box day rules, and task serialization round-trip.

### Download

`dist/TuyaSchedule-v0.1.0.apk` (or grab it from the Releases page).

### Known limitations

- No cross-device sync
- The draft box only keeps tasks deferred *yesterday for today*; expired ones are deleted
- Stickers are AI-generated; faint shadows may remain at the edges

---

## 许可证 · License

MIT License — see [LICENSE](LICENSE).

## 致谢 · Credits

UI stickers generated with libtv text-to-image (Seedream 5.5). Handwriting font reserved for 霞鹜文楷 (LXGW WenKai, OFL).
