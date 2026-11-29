package com.tuya.scheduler

import java.time.LocalDateTime

/**
 * 编辑指令（领域层）：AI 翻译官的输出与本地快路径共用同一指令语言。
 * AI 只产出命令，执行权在引擎侧的 EditExecutor —— "AI 可以写说明，绝不能直接改数据"。
 */
sealed class EditCommand {
    abstract val taskId: String
    abstract val reason: String          // 每条指令必须带理由，diff 页原样展示
    abstract val confidence: Double      // 低置信(<0.8)时执行器强制走确认

    /** 改开始时间（一定是开始时间；结束 = 开始 + 时长） */
    data class Move(
        override val taskId: String,
        val newStart: LocalDateTime,
        override val reason: String = "",
        override val confidence: Double = 1.0,
        val toOvertime: Boolean = false, // 落点在下班线后 → 走请示
        val toTomorrow: Boolean = false, // 拖进"明天口袋" → 进草稿池
    ) : EditCommand()

    /** 改时长（分钟，clamp 5..240） */
    data class Resize(
        override val taskId: String, val minutes: Int,
        override val reason: String = "", override val confidence: Double = 1.0,
    ) : EditCommand()

    /** 改紧急度（五色环） */
    data class Recolor(
        override val taskId: String, val urgency: Urgency,
        override val reason: String = "", override val confidence: Double = 1.0,
    ) : EditCommand()

    /** 拖进回收站：软删除 */
    data class Drop(
        override val taskId: String,
        override val reason: String = "", override val confidence: Double = 1.0,
    ) : EditCommand()

    /** 顺延：明天口袋/以后 → 草稿池（noDate=true 时变蓝色弹性） */
    data class Defer(
        override val taskId: String, val noDate: Boolean = false,
        override val reason: String = "", override val confidence: Double = 1.0,
    ) : EditCommand()

    /** 附注（说明员：只许说明，不改任务内容） */
    data class Annotate(
        override val taskId: String, val text: String,
        override val reason: String = "说明员备注", override val confidence: Double = 1.0,
    ) : EditCommand()
}

/** 指令执行结果：给 diff 确认页用 */
data class CommandOutcome(val ok: Boolean, val message: String, val needsConfirm: Boolean = false)

/**
 * 指令执行器：权限的代码层落地。
 * - 直接生效（配合撤销条）：Resize / Recolor / Move(当天内) / Defer / Annotate —— 低风险
 * - 必须确认：Move 到加班区（走请示卡）、Drop（回收站软删除，可恢复所以也算低风险，但保守起见归确认）
 * - 永不执行：引用不存在的任务、时长越界（clamp 而非拒绝）、已完成块（只读）
 */
class EditExecutor(
    private val repo: TaskStore,
    private var plan: DayPlan,
    private val scheduler: Scheduler,
    private val undo: UndoStack,
) {
    val currentPlan: DayPlan get() = plan

    /** 外部重排后把新计划塞回来（UI/REPL 的统一刷新入口） */
    fun setPlan(p: DayPlan) { plan = p }

    /** 应用一批指令；低置信或高风险指令返回 needsConfirm，由调用方走 diff 确认。 */
    fun execute(cmds: List<EditCommand>, autoApply: Boolean): Pair<List<CommandOutcome>, List<EditCommand>> {
        val outcomes = mutableListOf<CommandOutcome>()
        val pendingConfirm = mutableListOf<EditCommand>()
        for (cmd in cmds) {
            val risky = cmd is EditCommand.Drop || (cmd is EditCommand.Move && (cmd.toOvertime || cmd.toTomorrow))
            val lowConf = cmd.confidence < 0.8
            if (autoApply && !risky && !lowConf) {
                outcomes += apply(cmd)
            } else {
                pendingConfirm += cmd
            }
        }
        return outcomes to pendingConfirm
    }

    /** 真正落盘（autoApply 命中 或 用户在 diff 页点了应用） */
    fun apply(cmd: EditCommand): CommandOutcome {
        val task = repo.task(cmd.taskId)
            ?: return CommandOutcome(false, "任务不存在：${cmd.taskId}（AI 不得发明任务）")
        if (task.status == TaskStatus.DONE) return CommandOutcome(false, "「${task.title}」已完成，只读不改")

        val slot = plan.slotOf(cmd.taskId)
        when (cmd) {
            is EditCommand.Resize -> {
                // 改时长：开始时间不动，只把结束时间往后/往前拉
                val clamped = Scheduler.clampDuration(cmd.minutes)
                repo.upsert(task.copy(durationMinutes = clamped))
                undo.push(plan, "「${task.title}」时长改为 $clamped 分钟")
                plan = if (slot != null) {
                    plan.copy(slots = plan.slots.map {
                        if (it.taskId == task.id) it.copy(end = slot.start.plusMinutes(clamped.toLong())) else it
                    })
                } else plan
                return CommandOutcome(true, "「${task.title}」时长已改为 $clamped 分钟（开始时间不变）")
            }
            is EditCommand.Recolor -> {
                // 改色只改颜色：任务留在原位，绝不消失
                repo.upsert(task.copy(urgency = cmd.urgency))
                undo.push(plan, "「${task.title}」改${cmd.urgency.label}色")
                plan = if (plan.slotOf(task.id) == null) {
                    scheduler.reschedule(plan, repo.todayTasks())
                } else plan
                return CommandOutcome(true, "「${task.title}」改为${cmd.urgency.label}色")
            }
            is EditCommand.Move -> {
                if (cmd.toTomorrow) return apply(EditCommand.Defer(cmd.taskId, reason = cmd.reason))
                // 不再询问加班：用户想排在几点就排在几点（下班线后照排）
                if (slot != null && slot.locked) return CommandOutcome(false, "「${task.title}」已锁定，不能挪")
                repo.upsert(task.copy(status = TaskStatus.SCHEDULED))
                undo.push(plan, "移动「${task.title}」开始时间")
                // 用户指定的时间就是用户想要的：直接落位，**不推别人、不重排**。
                // 与别的任务撞了由滑道规则处理（第二、三、四滑道依次承接），绝不改动其他任务的时间。
                val start = cmd.newStart
                val end = start.plusMinutes(task.durationMinutes.toLong())
                plan = plan.copy(
                    slots = plan.slots.filterNot { it.taskId == task.id } +
                        Slot(task.id, start, end, inOvertime = cmd.toOvertime),
                )
                return CommandOutcome(
                    true,
                    "「${task.title}」已排在 ${"%02d:%02d".format(start.hour, start.minute)}-${"%02d:%02d".format(end.hour, end.minute)}",
                )
            }
            is EditCommand.Drop -> {
                repo.upsert(task.copy(status = TaskStatus.DROPPED))
                undo.push(plan, "「${task.title}」进了回收站（可恢复）")
                plan = scheduler.reschedule(plan, repo.todayTasks())
                return CommandOutcome(true, "「${task.title}」已进回收站（7 天内可恢复）")
            }
            is EditCommand.Defer -> {
                // 草稿箱语义：只能派给明天，不带任何具体时间
                repo.upsert(task.copy(status = TaskStatus.DEFERRED, deferredOn = plan.date, preferredStart = null))
                undo.push(plan, "将「${task.title}」放进草稿箱")
                plan = scheduler.reschedule(plan, repo.todayTasks())
                return CommandOutcome(true, "「${task.title}」已放进草稿箱（明天的事，无具体时间）")
            }
            is EditCommand.Annotate -> {
                repo.upsert(task.copy(note = cmd.text))
                return CommandOutcome(true, "已附注：「${cmd.text}」")
            }
        }
        undo.push(plan, "修改「${task.title}」")
        plan = scheduler.reschedule(plan, repo.todayTasks())
        return CommandOutcome(true, "已应用：${cmd.reason.ifBlank { cmd.javaClass.simpleName }}")
    }

    /** 撤销栈弹出 */
    fun undoLast(): String = undo.pop()?.let { plan = it.plan; it.description } ?: "没有可撤销的操作"

    /** 恢复回收站任务（当天误删） */
    fun restore(taskId: String): CommandOutcome {
        val t = repo.task(taskId) ?: return CommandOutcome(false, "任务不存在")
        repo.upsert(t.copy(status = TaskStatus.DRAFT))
        plan = scheduler.reschedule(plan, repo.todayTasks())
        return CommandOutcome(true, "「${t.title}」已从回收站恢复")
    }
}

/** 撤销栈（命令模式：每个操作前的计划快照 + 描述） */
class UndoStack(private val limit: Int = 20) {
    data class Entry(val plan: DayPlan, val description: String)
    private val stack = ArrayDeque<Entry>()
    fun push(plan: DayPlan, description: String) {
        stack.addLast(Entry(plan, description))
        if (stack.size > limit) stack.removeFirst()
    }
    fun pop(): Entry? = stack.removeLastOrNull()
}
