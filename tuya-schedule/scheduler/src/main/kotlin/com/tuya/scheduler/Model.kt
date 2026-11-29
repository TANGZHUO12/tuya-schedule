package com.tuya.scheduler

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 紧急程度五色分级：红橙黄绿 = P1~P4，蓝 = 弹性（不占时刻） */
enum class Urgency(val label: String, val rank: Int) {
    RED("红", 1), ORANGE("橙", 2), YELLOW("黄", 3), GREEN("绿", 4), BLUE("蓝", 5)
}

/** 任务分型：专注块 / 杂务 / 沟通块 */
enum class TaskType(val label: String) { FOCUS("专注"), ERRAND("杂务"), COMM("沟通") }

/** 任务状态 */
enum class TaskStatus { DRAFT, SCHEDULED, DONE, DEFERRED, DROPPED }

/**
 * 任务：AI 解析或用户手建的原子事项。
 * durationMinutes 为预估时长；AI/用户可改；引擎 clamp 在 [5, 240]。
 */
data class Task(
    val id: String,
    val title: String,
    val owner: String = "",            // 吩咐人
    val note: String = "",             // AI 的修改说明 / 用户备注
    val durationMinutes: Int,
    val urgency: Urgency = Urgency.YELLOW,
    val type: TaskType = TaskType.ERRAND,
    val deadline: LocalDate? = null,   // 截止日（如"周五"）
    val preferredStart: LocalTime? = null, // 用户/解析明确指定的开始时刻（排程必须钉在这里）
    val deferredOn: LocalDate? = null,     // 哪一天被放进草稿箱（只保留昨天派给今天的）
    val status: TaskStatus = TaskStatus.DRAFT,
)

/** 用户设置：时间边界 + 倾向。引擎的硬约束来源。 */
data class UserSettings(
    val workStart: LocalTime = LocalTime.of(9, 0),
    val workEnd: LocalTime = LocalTime.of(18, 0),
    val lunchStart: LocalTime = LocalTime.of(12, 0),
    val lunchEnd: LocalTime = LocalTime.of(13, 30),
    val overtimePref: OvertimePref = OvertimePref.ASK,
    val hardFirst: Boolean = true,     // 难事放上午
    val keepBuffer: Boolean = true,    // 保留 15 分钟应急缓冲
    val showNowLine: Boolean = true,   // 时间线上是否显示"现在"红线
) {
    enum class OvertimePref(val label: String) { YES("愿意"), ASK("询问我"), NEVER("从不") }
}

/** 时间线上的一块：任务在当天的落位。 */
data class Slot(
    val taskId: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val inOvertime: Boolean = false,   // 落在下班线后（须经请示确认）
    val locked: Boolean = false,       // 已完成/用户手动锁定，引擎只读
)

/** 加班请示卡：溢出任务请求占用下班后时间，须用户拍板。 */
data class OvertimeRequest(
    val taskId: String,
    val minutes: Int,
    val approved: Boolean = false,
    val resolved: Boolean = false,     // false = 请示中；超时未处理按拒绝算
)

/** 一天的完整计划：引擎的输出与交互的输入。 */
data class DayPlan(
    val date: LocalDate,
    val now: LocalDateTime = LocalDateTime.of(date, LocalTime.of(9, 0)),
    val slots: List<Slot> = emptyList(),
    val overtime: List<OvertimeRequest> = emptyList(),
    val flexBand: List<String> = emptyList(),   // 蓝色弹性带：任务 id 列表，不占时刻
) {
    fun slotOf(taskId: String): Slot? = slots.find { it.taskId == taskId }
}
