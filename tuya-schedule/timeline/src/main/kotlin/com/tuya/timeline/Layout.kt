package com.tuya.timeline

import com.tuya.scheduler.DayPlan
import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStore
import com.tuya.scheduler.TaskType
import com.tuya.scheduler.UserSettings
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * 时间线上的一个任务块。
 * 约定：**块宽 = 预估时长**（宽度即时间，严格按比例），块内第一行永远是开始-结束时刻。
 */
data class PlacedBlock(
    val taskId: String,
    val x: Int, val y: Int, val w: Int, val h: Int,
    val lane: Int,                 // 0=上内 1=上外 2=下内 3=下外
    val colorLetter: String,
    val timeLabel: String,         // "09:00-09:45" —— 强烈的时间概念
    val lines: List<String>,
)

data class AxisTick(val x: Int, val label: String)
data class Marker(val x: Int, val kind: Kind, val label: String) {
    enum class Kind { NOW, LUNCH, WORK_START, WORK_END, POCKET }
}

data class TimelineLayout(
    val blocks: List<PlacedBlock>,
    val ticks: List<AxisTick>,
    val markers: List<Marker>,
    val axisY: Int = 500,
    val canvasSize: Int = 1000,          // 纵向虚拟尺寸
    val canvasW: Int = 3000,             // 横向虚拟尺寸（3 屏宽，可左右滑动）
    val flexBand: List<String>,
    val overtimeNote: String?,
)

class TimelineLayoutBuilder(private val settings: UserSettings) {

    companion object {
        const val AXIS_Y = 500
        /** 全天 0-24 点：轴总长 1440 分钟；每分钟像素数与之前一致，所以只是变长 */
        const val DAY_MINUTES = 1440
        /** 横向虚拟宽度 = 1440 分钟 × 4.96 px/分 ≈ 7143 */
        const val CANVAS_W = 7143
        /**
         * 四条滑道，按用户定义编号（与视觉位置一一对应）：
         *   第一滑道 = 上层·靠轴（内上）  y 345..475
         *   第二滑道 = 下层·靠轴（内下）  y 525..655
         *   第三滑道 = 上层·最外（外上）  y 195..325
         *   第四滑道 = 下层·最外（外下）  y 675..805
         *
         * 落道规则（用户指定的级联）：
         *   没有时间冲突 → 一律排第一滑道；
         *   与第一滑道冲突 → 排第二滑道；再冲突 → 第三；再冲突 → 第四。
         * 相对中轴严格对称：块高统一 130，内道距轴 25，外道距内道 20。
         */
        val LANE_Y = intArrayOf(345, 525, 195, 675)          // 索引即"第几滑道-1"
        /** 落道优先级：一 → 二 → 三 → 四 */
        val LANE_ORDER = intArrayOf(0, 1, 2, 3)
        /** 极短任务的可见下限（触摸区另做放大，不影响时间比例） */
        const val MIN_BLOCK_W = 42
        /** 块高度统一（用户要求：框高度一致，只用宽度表达时长） */
        const val BLOCK_H = 130
        /** 加班区预留（分钟）：只留够"看得见、放得下"的一点尾巴，把白天拉宽；真排进加班时轴域会自动延伸 */
        const val OVERTIME_RESERVE_MIN = 60L
    }

    fun build(plan: DayPlan, store: TaskStore): TimelineLayout {
        val workStart = settings.workStart
        val workEnd = settings.workEnd
        val overtimeEnd = plan.slots.filter { it.inOvertime }.maxOfOrNull { it.end.toLocalTime() }

        // 全天 0-24 点；比例与之前一致（每分钟像素数不变），只是轴更长
        val domainStart: LocalTime = LocalTime.MIDNIGHT
        val total = DAY_MINUTES.toLong()

        val x0 = 14.0
        val x1 = CANVAS_W.toDouble() - 14.0
        fun xOf(t: LocalTime): Int {
            val m = ChronoUnit.MINUTES.between(domainStart, t).toDouble().coerceIn(0.0, total.toDouble())
            return (x0 + m / total * (x1 - x0)).toInt()
        }
        /** 宽度严格 = 时长比例（极短任务给 MIN_BLOCK_W 可见下限） */
        fun wOf(start: LocalDateTime, end: LocalDateTime): Int {
            val m = ChronoUnit.MINUTES.between(start, end).coerceAtLeast(1)
            return (m.toDouble() / total * (x1 - x0)).toInt().coerceAtLeast(MIN_BLOCK_W)
        }

        val blocks = mutableListOf<PlacedBlock>()
        val laneFreeX = DoubleArray(4) { Double.NEGATIVE_INFINITY }   // 每条泳道已占用到的右边界

        for (slot in plan.slots.sortedBy { it.start }) {
            val task: Task = store.task(slot.taskId) ?: continue
            val bx = xOf(slot.start.toLocalTime())
            val bw = wOf(slot.start, slot.end)

            // 贪心落泳道：第一根没被占住的；四根都满则退到最早空出的（>4 件同时也不丢块）
            val lane = LANE_ORDER.firstOrNull { laneFreeX[it] <= bx.toDouble() }
                ?: LANE_ORDER.minByOrNull { laneFreeX[it] }!!
            laneFreeX[lane] = (bx + bw).toDouble()

            // 块高度统一：只让宽度表达时间，高度保持整齐
            val h = BLOCK_H

            blocks += PlacedBlock(
                taskId = task.id,
                x = bx, y = LANE_Y[lane], w = bw, h = h,
                lane = lane,
                colorLetter = task.urgency.name.first().toString(),
                timeLabel = "%s-%s".format(
                    slot.start.toLocalTime().toString().take(5),
                    slot.end.toLocalTime().toString().take(5),
                ),
                lines = listOf(
                    "${storeDisplayIdx(plan, task.id)} ${task.title}",
                    "${task.durationMinutes}min ${task.urgency.label}" +
                        (if (slot.inOvertime) " 请示" else "") +
                        (if (slot.locked) " 已完成" else ""),
                    task.owner,
                ).filter { it.isNotBlank() },
            )
        }

        // 轴刻度：整点，1 小时一格（轴够长，标得开）
        val ticks = mutableListOf<AxisTick>()
        for (h in 0..23) {
            ticks += AxisTick(xOf(LocalTime.of(h, 0)), "%02d:00".format(h))
        }

        val markers = buildList {
            add(Marker(xOf(plan.now.toLocalTime()), Marker.Kind.NOW, "现在 %02d:%02d".format(plan.now.hour, plan.now.minute)))
            add(Marker(xOf(settings.lunchStart), Marker.Kind.LUNCH, "午休"))
            add(Marker(xOf(workStart), Marker.Kind.WORK_START, "上班 %02d:%02d".format(workStart.hour, workStart.minute)))
            add(Marker(xOf(workEnd), Marker.Kind.WORK_END, "下班 %02d:%02d".format(workEnd.hour, workEnd.minute)))
            add(Marker(6900, Marker.Kind.POCKET, "明天口袋"))
        }

        val overtimeNote = plan.overtime.filter { !it.resolved }.takeIf { it.isNotEmpty() }
            ?.joinToString("、") { r -> "${store.task(r.taskId)?.title ?: "?"} ${r.minutes}min" }
            ?.let { "加班请示中：$it（18:00 未处理自动按拒绝）" }

        return TimelineLayout(
            blocks = blocks, ticks = ticks, markers = markers, axisY = AXIS_Y,
            canvasSize = 1000, canvasW = CANVAS_W,
            flexBand = plan.flexBand.mapNotNull { store.task(it)?.title },
            overtimeNote = overtimeNote,
        )
    }

    private fun storeDisplayIdx(plan: DayPlan, taskId: String): String {
        val idx = plan.slots.sortedBy { it.start }.indexOfFirst { it.taskId == taskId }
        return if (idx >= 0) "${idx + 1}." else "~"
    }
}
