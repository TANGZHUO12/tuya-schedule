package com.tuya.cli

import com.tuya.ai.AiConfig
import com.tuya.ai.CommandTranslator
import com.tuya.ai.LlmClient
import com.tuya.ai.TaskParser
import com.tuya.data.DemoData
import com.tuya.data.MemoryRepo
import com.tuya.scheduler.DayPlan
import com.tuya.scheduler.EditCommand
import com.tuya.scheduler.EditExecutor
import com.tuya.scheduler.OvertimeRequest
import com.tuya.scheduler.Scheduler
import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStatus
import com.tuya.scheduler.UndoStack
import com.tuya.scheduler.UserSettings
import com.tuya.timeline.TermRender
import com.tuya.timeline.TimelineLayoutBuilder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

/**
 * 「涂鸦日程」逻辑架子 · macOS 终端测试台（无 UI）。
 * 全部核心逻辑跑在平台无关模块里，这个 REPL 只负责喂命令、看输出。
 */
fun main(args: Array<String>) {
    val repo = MemoryRepo()
    var settings = UserSettings()
    val undo = UndoStack()
    var scheduler = Scheduler(settings)
    var config = AiConfig()
    val client = LlmClient(config)
    val parser = TaskParser(config, client)
    val translator = CommandTranslator(config, client)

    var now: LocalDateTime = LocalDateTime.of(LocalDate.now(), LocalTime.of(9, 0)).let { real ->
        val t = LocalDateTime.now().withSecond(0).withNano(0)
        if (t.toLocalDate() == real.toLocalDate() && t.toLocalTime().isAfter(settings.workStart) &&
            t.toLocalTime().isBefore(settings.workEnd)
        ) t else real
    }
    var plan: DayPlan = DayPlan(LocalDate.now())
    var executor = EditExecutor(repo, plan, scheduler, undo)
    var pendingTasks: List<Task> = emptyList()
    var pendingCmds: List<EditCommand> = emptyList()

    val hm = DateTimeFormatter.ofPattern("HH:mm")

    fun reschedule() { plan = scheduler.schedule(repo.todayTasks(), now.toLocalDate(), now); executor.setPlan(plan) }
    fun rebuild() { scheduler = Scheduler(settings); executor = EditExecutor(repo, plan, scheduler, undo) }
    fun render() {
        println(TermRender.render(TimelineLayoutBuilder(settings).build(executor.currentPlan, repo)))
        println("〔计划块数 ${executor.currentPlan.slots.size} ｜ 加班请示 ${executor.currentPlan.overtime.size} ｜ 库内 ${repo.all().size}〕")
    }
    fun short(task: Task) = "${task.title}(${task.durationMinutes}min ${task.urgency.label}${if (task.owner.isNotBlank()) "·" + task.owner else ""})"

    /** 按时间线序号或标题片段找任务 */
    fun pick(query: String): Task? {
        val slots = executor.currentPlan.slots.sortedBy { it.start }
        query.toIntOrNull()?.let { n ->
            slots.getOrNull(n - 1)?.let { return repo.task(it.taskId) }
        }
        return repo.all().find { it.title.contains(query) || it.id == query }
    }

    println("== 涂鸦日程 · 逻辑架子 ==")
    println("输入 帮助 看命令；输入 demo 先跑一把内置示例。")
    if (args.contains("demo")) repo.let { DemoData.seed(it) }.also { reschedule(); render(); println("提示：试试  拖 1 色环 红 ｜ 拖 2 时钟 15:30 ｜ 拖 3 明天 ｜ 拖 4 说明 改成20分钟") }

    loop@ while (true) {
        print("\n涂鸦> ")
        val line = readLine()?.trim() ?: break
        if (line.isEmpty()) continue
        val sp = line.split(" ", limit = 2)
        val cmd = sp[0]; val rest = if (sp.size > 1) sp[1].trim() else ""

        when (cmd) {
            "帮助", "help" -> println(
                """
                demo                  载入内置示例并排程
                说 <唠叨>             早晨唠叨 → 解析任务卡（模拟/真AI）
                确认                  确认解析结果，进排程
                排 | 看板             重新排程 / 渲染中轴时间线
                拖 <n|名> 时钟 HH:MM  改开始时间（结束=开始+时长）
                拖 <n|名> 色环 红橙黄绿蓝   改紧急度
                拖 <n|名> 回收站      软删除（撤销/恢复可回）
                拖 <n|名> 明天|以后   草稿池 / 转蓝色弹性
                拖 <n|名> 说明 <话>   说明框：快路径秒回 / AI翻译 → diff
                应用 | 算了           diff 确认
                撤销 | 恢复 <n|名>
                现在 HH:MM            模拟当前时间（测时间感知）
                设置 上下班 9 18 ｜ 设置 午休 12 13.5 ｜ 设置 加班 问|愿意|从不
                模型                  查看模型配置
                模型 key <KEY> ｜ 模型 极速 <模型名> ｜ 模型 精准 <模型名>
                模型 思考 关|low|中|high ｜ 模型 自动 开|关
                测试                  DeepSeek 连通性测试
                退出""".trimIndent()
            )

            "demo" -> { DemoData.seed(repo); reschedule(); render(); println("提示：拖 1 色环 红 ／ 拖 2 时钟 15:30 ／ 拖 3 明天 ／ 拖 4 说明 改成20分钟") }

            "说" -> {
                if (rest.isBlank()) { println("用法：说 张总让我周五前出报告初稿，急"); continue@loop }
                val p = parser.parse(rest, now, settings.workStart, settings.workEnd) { repo.nextId() }
                p.warn?.let { println("⚠ $it") }
                pendingTasks = p.tasks
                println(if (p.viaAi) "AI 解析完成（${p.elapsedMs}ms）：" else "模拟解析（未配 Key，模型 命令可配 DeepSeek）：")
                p.tasks.forEach { t ->
                    println("  ┌ ${short(t)}${t.deadline?.let { " ｜ 截止 $it" } ?: ""}")
                    t.note.takeIf { it.isNotBlank() }?.let { println("  └ $it") }
                }
                println("输入 确认 排进去（AI 理解不准？那是架子阶段的常态，字段将来在确认页点改）")
            }

            "确认" -> {
                if (pendingTasks.isEmpty()) { println("没有待确认的解析结果"); continue@loop }
                val added = pendingTasks
                added.forEach { repo.upsert(it) }
                pendingTasks = emptyList()
                reschedule()
                added.forEach { t ->
                    executor.currentPlan.slotOf(t.id)?.let {
                        println("〔新增 ${t.title} → ${it.start.toLocalTime()}-${it.end.toLocalTime()}〕")
                    }
                }
                render()
                println("已确认 ${repo.all().size} 个任务在库")
            }

            "排", "看板" -> { reschedule(); render() }

            "拖" -> {
                val parts = rest.split(" ", limit = 3)
                if (parts.size < 2) { println("用法：拖 <n|名> 时钟 15:30｜色环 红｜回收站｜明天｜以后｜说明 <话>"); continue@loop }
                val target = parts[0]; val goal = parts[1]; val arg = if (parts.size > 2) parts[2] else ""
                val task = pick(target)
                if (task == null) { println("找不到任务：$target"); continue@loop }

                val cmds: List<EditCommand> = when (goal) {
                    "时钟" -> {
                        val t = arg.split(":")
                        val st = try {
                            LocalDateTime.of(now.toLocalDate(), LocalTime.of(t[0].toInt(), t.getOrElse(1) { "0" }.toInt()))
                        } catch (e: Exception) { println("时间格式：时钟 15:30"); continue@loop }
                        val ot = st.toLocalTime().isAfter(settings.workEnd)
                        println("翻牌： ${executor.currentPlan.slotOf(task.id)?.start?.toLocalTime()?.format(hm) ?: "--:--"} ▶▶ ${st.format(hm)}   （一定是开始时间；结束 = 开始 + 时长）")
                        listOf(EditCommand.Move(task.id, st, reason = "拖到时钟改开始时间", toOvertime = ot, toTomorrow = false))
                    }
                    "色环" -> {
                        val u = com.tuya.scheduler.Urgency.entries.find { it.label == arg }
                        if (u == null) { println("五色：红 橙 黄 绿 蓝"); continue@loop }
                        println("AI说明（架子阶段为模板文案）：「${short(task)}」改${u.label}色。影响：${when (u) {
                            com.tuya.scheduler.Urgency.RED -> "抢占上午高能时段，其他块让路"
                            com.tuya.scheduler.Urgency.BLUE -> "蓝色＝最不着急，仍占时间，只是排在最后"
                            else -> "按等级重排落位"
                        }}；任务内容一字未动。")
                        listOf(EditCommand.Recolor(task.id, u, reason = "拖色环改${u.label}", confidence = 1.0))
                    }
                    "回收站" -> listOf(EditCommand.Drop(task.id, reason = "拖进回收站", confidence = 0.95))
                    "明天" -> listOf(EditCommand.Defer(task.id, noDate = false, reason = "拖进明天口袋", confidence = 0.95))
                    "以后" -> listOf(EditCommand.Defer(task.id, noDate = true, reason = "拖进\"以后\"，转蓝色弹性", confidence = 0.95))
                    "说明" -> {
                        if (arg.isBlank()) { println("用法：拖 2 说明 改成20分钟"); continue@loop }
                        val tr = translator.translate(arg, task.id, repo, now, settings.workStart, settings.workEnd,
                            executor.currentPlan.slotOf(task.id)?.start?.toLocalTime())
                        println(if (tr.viaFastPath) "快路径（0ms，未走AI）：" else "AI翻译（${tr.elapsedMs}ms）：")
                        tr.warn?.let { println("⚠ $it") }
                        tr.commands
                    }
                    else -> { println("拖拽目标：时钟 / 色环 / 回收站 / 明天 / 以后 / 说明"); continue@loop }
                }
                if (cmds.isEmpty()) continue@loop
                val (outcomes, pending) = executor.execute(cmds, config.autoApply)
                executor.currentPlan.slotOf(task.id)?.let {
                    println("〔落位 ${it.start.toLocalTime()}-${it.end.toLocalTime()}〕")
                }
                outcomes.forEach { println(if (it.ok) "✔ ${it.message}" else "✘ ${it.message}") }
                pendingCmds = pending
                if (pending.isNotEmpty()) {
                    println("── 待确认 diff ──")
                    pending.forEach { c ->
                        when (c) {
                            is EditCommand.Move -> println("· 移动 ${short(task)}：开始 → ${c.newStart.format(hm)}${if (c.toOvertime) "（加班区，走请示）" else ""}｜${c.reason}")
                            is EditCommand.Drop -> println("· 删除 ${short(task)}｜${c.reason}")
                            else -> println("· $c")
                        }
                    }
                    println("输入 应用 落盘 / 算了 放弃")
                }
                render()
            }

            "应用" -> {
                pendingCmds.forEach { c -> val r = executor.apply(c); println(if (r.ok) "✔ ${r.message}" else "✘ ${r.message}") }
                pendingCmds = emptyList(); render()
            }
            "算了" -> { pendingCmds = emptyList(); println("已放弃") }
            "撤销" -> println(executor.undoLast()).also { render() }
            "恢复" -> { pick(rest)?.let { println(executor.restore(it.id).message) } ?: println("找不到：$rest"); render() }

            "现在" -> {
                val t = rest.split(":")
                try {
                    now = LocalDateTime.of(now.toLocalDate(), LocalTime.of(t[0].toInt(), t.getOrElse(1) { "0" }.toInt()))
                    println("模拟时钟 → ${now.format(hm)}（AI 的每次调用都会以此时间为锚）")
                    reschedule(); render()
                } catch (e: Exception) { println("格式：现在 15:42") }
            }

            "设置" -> {
                val p = rest.split(" ")
                when (p.getOrNull(0)) {
                    "上下班" -> settings = settings.copy(workStart = LocalTime.of(p[1].toInt(), 0), workEnd = LocalTime.of(p[2].toInt(), 0))
                    "午休" -> settings = settings.copy(lunchStart = LocalTime.of(p[1].toInt(), 0), lunchEnd = LocalTime.of(p[2].toInt(), 0))
                    "加班" -> settings = settings.copy(overtimePref = UserSettings.OvertimePref.entries.find { it.label == p[1] || it.name == p[1] } ?: UserSettings.OvertimePref.ASK)
                    else -> println("设置项：上下班 9 18 ｜ 午休 12 13 ｜ 加班 问|愿意|从不")
                }
                rebuild(); reschedule(); render()
            }

            "模型" -> {
                if (rest.isBlank()) { println(config.summary()); continue@loop }
                val p = rest.split(" ", limit = 2)
                when (p[0]) {
                    "key" -> { config = config.copy(apiKey = p.getOrElse(1) { "" }.trim()); println("Key 已设置") }
                    "极速" -> { config = config.copy(fastModel = p.getOrElse(1) { "" }.trim()) }
                    "精准" -> { config = config.copy(preciseModel = p.getOrElse(1) { "" }.trim()) }
                    "思考" -> {
                        val m = AiConfig.ThinkingMode.parse(p.getOrElse(1) { "" })
                        if (m == null) println("档位：关 | low | 中 | high")
                        else { config = config.copy(fastThinking = m, preciseThinking = m); println("思考档位 → ${m.label}") }
                    }
                    "自动" -> { config = config.copy(autoApply = p.getOrElse(1) { "开" } != "关"); println("分级自动应用 → ${config.autoApply}") }
                    else -> println("子命令：key / 极速 / 精准 / 思考 / 自动")
                }
                println(config.summary())
            }

            "测试" -> println(if (config.apiKey.isBlank()) "先 模型 key <你的DeepSeek Key>（申请：${AiConfig.DeepSeek.CONSOLE}）" else LlmClient.ping(config))

            "退出", "exit" -> exitProcess(0)
            else -> println("没听懂。输入 帮助 看命令。")
        }
    }
}
