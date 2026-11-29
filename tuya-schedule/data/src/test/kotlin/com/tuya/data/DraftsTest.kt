package com.tuya.data

import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStatus
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 草稿箱规则：
 *  - 只显示「昨天派给今天」的任务
 *  - 今天刚派给明天的，今天看不到
 *  - 前天及更早的自动不显示（等于每天清空）
 */
class DraftsTest {

    private val today = LocalDate.of(2026, 11, 30)

    private fun t(id: String, status: TaskStatus, deferredOn: LocalDate?) = Task(
        id = id, title = id, durationMinutes = 10, status = status, deferredOn = deferredOn,
    )

    @Test
    fun `零点之后只显示昨天派给今天的任务`() {
        val repo = MemoryRepo()
        repo.upsert(t("昨天派的", TaskStatus.DEFERRED, today.minusDays(1)))   // 应显示
        repo.upsert(t("今天派给明天", TaskStatus.DEFERRED, today))            // 不应显示
        repo.upsert(t("前天的", TaskStatus.DEFERRED, today.minusDays(2)))     // 应清空
        repo.upsert(t("今天普通任务", TaskStatus.SCHEDULED, null))            // 不应显示

        assertEquals(listOf("昨天派的"), repo.drafts(today).map { it.id })
    }

    @Test
    fun `第二天打开时昨晚派的会出现`() {
        val repo = MemoryRepo()
        repo.upsert(t("昨晚派的", TaskStatus.DEFERRED, today))
        // 今天看不到（是给明天的）
        assertEquals(emptyList(), repo.drafts(today).map { it.id })
        // 明天再看就有了
        assertEquals(listOf("昨晚派的"), repo.drafts(today.plusDays(1)).map { it.id })
        // 后天就清掉了
        assertEquals(emptyList(), repo.drafts(today.plusDays(2)).map { it.id })
    }

    @Test
    fun `跨天清空只留昨天派的草稿`() {
        val repo = MemoryRepo()
        repo.upsert(t("今天的活", TaskStatus.SCHEDULED, null))
        repo.upsert(t("昨天派的", TaskStatus.DEFERRED, today.minusDays(1)))
        repo.upsert(t("前天派的", TaskStatus.DEFERRED, today.minusDays(2)))

        repo.clearDay(today)

        assertEquals(setOf("昨天派的"), repo.all().map { it.id }.toSet())
    }
}
