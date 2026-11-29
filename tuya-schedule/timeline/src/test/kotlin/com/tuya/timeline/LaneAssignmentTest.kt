package com.tuya.timeline

import com.tuya.scheduler.DayPlan
import com.tuya.scheduler.Slot
import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStatus
import com.tuya.scheduler.TaskStore
import com.tuya.scheduler.UserSettings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 滑道落位规则（用户指定）：
 *   第一滑道 = 上层靠轴；第二滑道 = 下层靠轴；第三 = 上层最外；第四 = 下层最外。
 *   无时间冲突 → 一律第一滑道；冲突依次下沉到二、三、四。
 */
class LaneAssignmentTest {

    private val date: LocalDate = LocalDate.of(2026, 11, 30)

    private fun task(id: String, minutes: Int) = Task(
        id = id, title = "任务$id", durationMinutes = minutes, status = TaskStatus.SCHEDULED,
    )

    private fun at(h: Int, m: Int = 0): LocalDateTime = LocalDateTime.of(date, LocalTime.of(h, m))

    private class FakeStore(private val map: Map<String, Task>) : TaskStore {
        override fun task(id: String): Task? = map[id]
        override fun upsert(task: Task) {}
        override fun todayTasks(): List<Task> = map.values.toList()
        override fun drafts(today: java.time.LocalDate): List<Task> = emptyList()
        override fun trash(): List<Task> = emptyList()
    }

    private fun lanesOf(plan: DayPlan, tasks: List<Task>): List<Int> =
        TimelineLayoutBuilder(UserSettings())
            .build(plan, FakeStore(tasks.associateBy { it.id }))
            .blocks.map { it.lane }

    @Test
    fun `无时间冲突时全部落在第一滑道`() {
        val tasks = listOf(task("a", 60), task("b", 30), task("c", 20))
        val plan = DayPlan(date, at(9), listOf(
            Slot("a", at(9), at(10)),
            Slot("b", at(10), at(10, 30)),
            Slot("c", at(11), at(11, 20)),
        ))
        assertEquals(listOf(0, 0, 0), lanesOf(plan, tasks))
    }

    @Test
    fun `完全重叠时依次下沉到第一二三四滑道`() {
        val tasks = listOf(task("a", 60), task("b", 60), task("c", 60), task("d", 60))
        val plan = DayPlan(date, at(9), listOf(
            Slot("a", at(9), at(10)),
            Slot("b", at(9), at(10)),
            Slot("c", at(9), at(10)),
            Slot("d", at(9), at(10)),
        ))
        assertEquals(listOf(0, 1, 2, 3), lanesOf(plan, tasks))
    }

    @Test
    fun `部分重叠只下沉一条`() {
        val tasks = listOf(task("a", 60), task("b", 30))
        val plan = DayPlan(date, at(9), listOf(
            Slot("a", at(9), at(10)),
            Slot("b", at(9, 30), at(10)),
        ))
        assertEquals(listOf(0, 1), lanesOf(plan, tasks))
    }

    @Test
    fun `前一条结束后下一个任务回到第一滑道`() {
        val tasks = listOf(task("a", 60), task("b", 60), task("c", 30))
        val plan = DayPlan(date, at(9), listOf(
            Slot("a", at(9), at(10)),
            Slot("b", at(9, 30), at(10, 30)),   // 与 a 冲突 → 第二滑道
            Slot("c", at(11), at(11, 30)),      // a、b 都已结束 → 回到第一滑道
        ))
        assertEquals(listOf(0, 1, 0), lanesOf(plan, tasks))
    }
}
