package com.tuya.data

import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStatus
import com.tuya.scheduler.TaskType
import com.tuya.scheduler.Urgency
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime

/** 本地存储用的任务 DTO（字段全部可空，兼容旧数据） */
@Serializable
data class TaskDto(
    val id: String = "",
    val title: String = "",
    val owner: String = "",
    val note: String = "",
    val durationMinutes: Int = 15,
    val urgency: String = "黄",
    val type: String = "杂务",
    val deadline: String? = null,       // yyyy-MM-dd
    val preferredStart: String? = null, // HH:mm
    val deferredOn: String? = null,     // yyyy-MM-dd
    val status: String = "DRAFT",
)

object TaskCodec {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    fun encode(tasks: List<Task>): String = json.encodeToString(
        kotlinx.serialization.builtins.ListSerializer(TaskDto.serializer()),
        tasks.map { it.toDto() },
    )

    fun decode(raw: String): List<Task> = runCatching {
        json.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(TaskDto.serializer()), raw,
        ).map { it.toTask() }
    }.getOrDefault(emptyList())

    private fun Task.toDto() = TaskDto(
        id = id, title = title, owner = owner, note = note,
        durationMinutes = durationMinutes,
        urgency = urgency.label, type = type.label,
        deadline = deadline?.toString(),
        preferredStart = preferredStart?.toString(),
        deferredOn = deferredOn?.toString(),
        status = status.name,
    )

    private fun TaskDto.toTask() = Task(
        id = id.ifBlank { "t${System.nanoTime()}" },
        title = title.ifBlank { "未命名" },
        owner = owner, note = note,
        durationMinutes = durationMinutes.coerceIn(5, 240),
        urgency = Urgency.entries.find { it.label == urgency } ?: Urgency.YELLOW,
        type = TaskType.entries.find { it.label == type } ?: TaskType.ERRAND,
        deadline = deadline?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        preferredStart = preferredStart?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
        deferredOn = deferredOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        status = TaskStatus.entries.find { it.name == status } ?: TaskStatus.DRAFT,
    )
}
