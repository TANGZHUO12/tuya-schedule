package com.tuya.scheduler

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 排程引擎：确定性装箱算法，AI 永远不直接画时间线。
 *
 * 四步：分型 → 排序 → 落位 → 溢出生成加班请示。
 * 硬护栏内建于引擎：下班线硬边界、locked 块只读、时长 clamp、加班必须请示。
 */
class Scheduler(private val settings: UserSettings) {

    companion object {
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 240
        const val BUFFER_MINUTES = 10L   // 块间缓冲
        const val FOCUS_CHUNK = 45       // 长专注块切分粒度
        fun clampDuration(m: Int): Int = m.coerceIn(MIN_MINUTES, MAX_MINUTES)
    }

    /**
     * 把一批任务排进指定日期。已在 [fixed] 中的块视为 locked（只读）。
     * 返回 DayPlan（含加班请示与弹性带）。
     */
    fun schedule(tasks: List<Task>, date: LocalDate, now: LocalDateTime, fixed: List<Slot> = emptyList()): DayPlan {
        val clamp = { t: Task -> t.copy(durationMinutes = clampDuration(t.durationMinutes)) }

        // 所有任务都排进时间线（蓝色只是"最不着急"，不是"消失"）
        val active = tasks.filter { it.status != TaskStatus.DEFERRED && it.status != TaskStatus.DROPPED }
        val flex = emptyList<Task>()
        val toPlace = active.map(clamp)

        // 1+2. 排序：deadline 早 > 紧急度高 > 难事放上午 > 预估时长长
        val ordered = toPlace.sortedWith(
            compareBy(
                { it.deadline ?: LocalDate.MAX },
                { it.urgency.rank },
                { if (settings.hardFirst && it.type == TaskType.FOCUS) 0 else 1 },
                { -it.durationMinutes },
            )
        )

        // 可用区间：now(或上班点)~下班线；午休跳过；加班区只放已批准项
        val dayStart = LocalDateTime.of(date, settings.workStart)
        val workStart = if (now.isAfter(dayStart)) now else dayStart
        val lunchStart = LocalDateTime.of(date, settings.lunchStart)
        val lunchEnd = LocalDateTime.of(date, settings.lunchEnd)
        val workEnd = LocalDateTime.of(date, settings.workEnd)

        val occupied = mutableListOf<ClosedRange<LocalDateTime>>()
        val result = mutableListOf<Slot>()

        // 用户/解析指定了开始时刻的任务：直接钉在那儿。
        // 注意：**不占用 occupied**——别人可以排在同一时段，冲突由滑道（第二/三/四条）承接，
        // 绝不会把已有任务挤走或挤没。
        val pinned = active.filter { it.preferredStart != null }
        for (t in pinned) {
            val st = LocalDateTime.of(date, t.preferredStart!!)
            val en = st.plusMinutes(t.durationMinutes.toLong())
            result += Slot(t.id, st, en)
        }

        // locked 块（已完成等）原样保留、占位
        for (s in fixed.filter { it.locked }) {
            result += s
            occupied += s.start..s.end
        }

        val overtimeReq = mutableListOf<OvertimeRequest>()
        val pendingOvertime = mutableListOf<Task>()

        val orderedRest = ordered.filter { it.preferredStart == null }
        for (task in orderedRest) {
            var remaining = task.durationMinutes
            var cursor = workStart
            var fullyPlaced = true

            while (remaining > 0) {
                val need = minOf(remaining, if (task.type == TaskType.FOCUS) FOCUS_CHUNK else remaining).toLong()
                val gap = findGap(cursor, need, occupied, lunchStart, lunchEnd, workEnd)
                if (gap == null) { fullyPlaced = false; break }
                result += Slot(task.id, gap.start, gap.end)
                occupied += gap.start..gap.end
                remaining -= need.toInt()
                cursor = gap.end
            }
            if (!fullyPlaced && remaining > 0) {
                pendingOvertime += task.copy(durationMinutes = remaining)
            }
        }

        // 4. 溢出：直接顺次排到下班线后（用户要求取消加班询问，想加就加）
        var overflowCursor = workEnd
        for (t in pendingOvertime) {
            result += Slot(t.id, overflowCursor, overflowCursor.plusMinutes(t.durationMinutes.toLong()), inOvertime = true)
            overflowCursor = overflowCursor.plusMinutes(t.durationMinutes.toLong())
        }

        return DayPlan(
            date = date,
            now = now,
            slots = result.sortedBy { it.start },
            overtime = overtimeReq,
            flexBand = flex.map { it.id },
        )
    }

    /** 在 [from, workEnd] 内找第一段能容纳 need 分钟、避开午休/已占区间并留缓冲的缝隙。 */
    private fun findGap(
        from: LocalDateTime,
        need: Long,
        occupied: List<ClosedRange<LocalDateTime>>,
        lunchStart: LocalDateTime,
        lunchEnd: LocalDateTime,
        workEnd: LocalDateTime,
    ): Slot? {
        var s = from
        var guard = 0
        while (s.plusMinutes(need) <= workEnd && guard++ < 200) {
            val e = s.plusMinutes(need)
            val hit = occupied.find { s < it.endInclusive && e > it.start }
            when {
                s < lunchEnd && e > lunchStart -> s = lunchEnd                     // 撞午休 → 跳过午休
                hit != null -> s = hit.endInclusive.plusMinutes(                    // 撞已占块 → 跳到块尾+缓冲
                    if (settings.keepBuffer) BUFFER_MINUTES else 0L
                )
                else -> return Slot("", s, e)
            }
        }
        return null
    }

    /** 连锁重排：变更后只重排未锁定部分，已完成/锁定块原地不动。 */
    fun reschedule(current: DayPlan, tasks: List<Task>): DayPlan =
        schedule(tasks, current.date, current.now, current.slots.filter { it.locked })
}
