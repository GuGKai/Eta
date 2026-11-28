package io.github.mangi.eta.agent.subagent

/**
 * fork 挂载点：自定义 Subagent 列表的内存快照。
 *
 * 页面首帧可直接复用上次扫描结果，避免「还没加载完」被当成「确实没有」
 * 而先画空态占位卡；打开页面时仍会后台扫盘刷新，工具路径（subagent_profile
 * 保存/删除）造成的滞后会在下次打开时自愈。
 */
internal object SubagentProfileCacheLocal {

    private val lock = Any()

    @Volatile
    private var cached: List<SubagentProfile>? = null

    /** 首帧用：上次扫描的结果；null 表示还没扫过（冷启动）。 */
    fun snapshot(): List<SubagentProfile>? = cached

    /** 扫盘并更新快照；调用方负责切到 IO 线程。 */
    fun refresh(): List<SubagentProfile> = synchronized(lock) {
        val fresh = SubagentProfileCatalog.listCustom()
        cached = fresh
        fresh
    }
}
