package com.tuya.data

import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStatus
import com.tuya.scheduler.TaskType
import com.tuya.scheduler.Urgency
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** 本地存储：序列化往返不能丢字段 */
class TaskCodecTest {

    @Test
    fun `任务序列化往返保持所有字段`() {
        val origin = listOf(
            Task(
                id = "t7", title = "季度报告初稿", owner = "张总", note = "急",
                durationMinutes = 90, urgency = Urgency.RED, type = TaskType.FOCUS,
                deadline = LocalDate.of(2026, 12, 4),
                preferredStart = LocalTime.of(9, 30),
                deferredOn = LocalDate.of(2026, 11, 29),
                status = TaskStatus.DEFERRED,
            ),
            Task(id = "t8", title = "回老李电话", durationMinutes = 10, urgency = Urgency.GREEN),
        )
        val restored = TaskCodec.decode(TaskCodec.encode(origin))

        assertEquals(origin.size, restored.size)
        val a = restored[0]
        assertEquals("t7", a.id)
        assertEquals("季度报告初稿", a.title)
        assertEquals("张总", a.owner)
        assertEquals(90, a.durationMinutes)
        assertEquals(Urgency.RED, a.urgency)
        assertEquals(TaskType.FOCUS, a.type)
        assertEquals(LocalDate.of(2026, 12, 4), a.deadline)
        assertEquals(LocalTime.of(9, 30), a.preferredStart)
        assertEquals(LocalDate.of(2026, 11, 29), a.deferredOn)
        assertEquals(TaskStatus.DEFERRED, a.status)
    }

    @Test
    fun `坏数据不会崩`() {
        assertEquals(emptyList(), TaskCodec.decode("not json"))
    }
}
