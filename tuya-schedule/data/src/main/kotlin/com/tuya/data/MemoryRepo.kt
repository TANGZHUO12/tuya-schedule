package com.tuya.data

import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskStatus
import com.tuya.scheduler.TaskStore
import com.tuya.scheduler.TaskType
import com.tuya.scheduler.Urgency
import java.time.LocalDate

/**
 * 内存实现 + 可选本地持久化回调。
 * - initial：启动时从本地存储恢复的任务
 * - onChange：任何数据变化时回调，用来写回本地存储
 */
class MemoryRepo(
    initial: List<Task> = emptyList(),
    private val onChange: (List<Task>) -> Unit = {},
) : TaskStore {

    private val tasks = LinkedHashMap<String, Task>()
    private var seq: Int = 0

    init {
        initial.forEach { tasks[it.id] = it }
        // 接续已有 id，避免与恢复的数据冲突
        seq = initial.mapNotNull { it.id.removePrefix("t").toIntOrNull() }.maxOrNull() ?: 0
    }

    fun nextId(): String = "t${++seq}"

    override fun task(id: String) = tasks[id]

    override fun upsert(task: Task) {
        tasks[task.id] = task
        onChange(all())
    }

    override fun todayTasks() = tasks.values.filter {
        it.status != TaskStatus.DEFERRED && it.status != TaskStatus.DROPPED
    }

    /**
     * 草稿箱：只返回「昨天派给今天」的任务。
     * - 今天刚派给明天的，今天看不到（明天才出现）
     * - 前天及更早的，一律不显示（相当于每天自动清空）
     */
    override fun drafts(today: LocalDate): List<Task> {
        val expect = today.minusDays(1)
        return tasks.values.filter { it.status == TaskStatus.DEFERRED && it.deferredOn == expect }
    }

    override fun trash() = tasks.values.filter { it.status == TaskStatus.DROPPED }

    /**
     * 跨天清空：
     * - 普通任务全部删除
     * - 草稿箱只保留「昨天派给今天」的那批（今天打开还能看到）
     * - 更早的草稿物理删除（不长期堆着）
     */
    fun clearDay(today: LocalDate = LocalDate.now()) {
        val keep = tasks.filterValues { t ->
            val d = t.deferredOn
            t.status == TaskStatus.DEFERRED && d != null && !d.isBefore(today.minusDays(1))
        }
        tasks.clear()
        tasks.putAll(keep)
        onChange(all())
    }

    fun all() = tasks.values.toList()
}

/** 内置演示数据（仅供命令行测试台使用） */
object DemoData {
    fun seed(repo: MemoryRepo) {
        repo.upsert(Task(repo.nextId(), "季度报告初稿", owner = "张总", durationMinutes = 90,
            urgency = Urgency.RED, type = TaskType.FOCUS, deadline = LocalDate.now().plusDays(4),
            status = TaskStatus.DRAFT, note = "说了\"急\"，周五要"))
        repo.upsert(Task(repo.nextId(), "回老李：讲报销流程", owner = "老李", durationMinutes = 10,
            urgency = Urgency.GREEN, type = TaskType.COMM, status = TaskStatus.DRAFT))
        repo.upsert(Task(repo.nextId(), "周报框架", owner = "", durationMinutes = 20,
            urgency = Urgency.YELLOW, type = TaskType.FOCUS, status = TaskStatus.DRAFT))
        repo.upsert(Task(repo.nextId(), "收王姐的快递", owner = "王姐", durationMinutes = 15,
            urgency = Urgency.GREEN, type = TaskType.ERRAND, status = TaskStatus.DRAFT,
            note = "下午到货"))
        repo.upsert(Task(repo.nextId(), "给李姐发对账单", owner = "李姐", durationMinutes = 15,
            urgency = Urgency.ORANGE, type = TaskType.COMM, status = TaskStatus.DRAFT))
        repo.upsert(Task(repo.nextId(), "整理桌面文件", durationMinutes = 25,
            urgency = Urgency.BLUE, type = TaskType.ERRAND, status = TaskStatus.DRAFT))
    }
}
