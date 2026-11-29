package com.tuya.scheduler

/** 任务存储的最小接口：data 模块给实现（内存版/将来 Room 版），引擎只认接口。 */
interface TaskStore {
    fun task(id: String): Task?
    fun upsert(task: Task)
    fun todayTasks(): List<Task>
    fun drafts(today: java.time.LocalDate): List<Task>   // 草稿池：只返回"昨天派给今天"的
    fun trash(): List<Task>           // 回收站
}
