package io.github.mangi.eta.ui.components.coui

import com.itos.coui.effect.CouiFloatingRenderer

/**
 * COUI 悬浮材质渲染器的可用性判定，进程内只问一次。
 *
 * 库的渲染器在构造时就当场编译原生片段（刻意设计：失败要在创建时报出来，不在绘制时吞掉），
 * 所以「这台机器能不能用」只能靠真建一个来问。凡是只为问一句就建一个再扔掉的地方，
 * 都应该走这里，否则每开一次带材质的界面就白造一对渲染器。
 *
 * 只缓存结论，不缓存实例：渲染器与绘制节点绑定、内部带可变 uniform 状态，不能跨节点复用。
 */
internal object CouiFloatingCapability {

    /** 成对渲染器（搜索槽 + 取消钮）是否可用。 */
    val pairSupported: Boolean by lazy { probe { CouiFloatingRenderer.pair() } }

    /** 单主体渲染器是否可用。 */
    val standaloneSupported: Boolean by lazy { probe { CouiFloatingRenderer.standalone() } }

    private inline fun probe(create: () -> Any): Boolean = runCatching { create() }.isSuccess
}
