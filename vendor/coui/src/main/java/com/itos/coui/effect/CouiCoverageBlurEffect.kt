package com.itos.coui.effect

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.ceil

/** 随显示密度缓存平台模糊, 不在滚动时重建滤镜。 */
class CouiCoverageBlurEffect(radiusPx: Float) {
    val padding: Float = ceil(radiusPx)
    private val blur = RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.DECAL)

    val effect: RenderEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        normalizeCoverage(blur)
    } else {
        blur
    }
}

/**
 * 归一化片段没有 uniform、只读 content 通道，编译一次即可全局复用；
 * 各调用处都是「取到就立刻快照成 RenderEffect」，不存在串味的窗口。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object SharedCoverageResources {
    val shader: RuntimeShader by lazy {
        RuntimeShader(
            """
                uniform shader content;

                float4 main(float2 coord) {
                    float4 blurred = content.eval(coord);
                    if (blurred.a > 0.0) {
                        return float4(blurred.rgb / blurred.a, 1.0);
                    }
                    return float4(0.0);
                }
            """.trimIndent(),
        )
    }
}

/**
 * 顶部栏采样包含不透明页面背景, 平台模糊在屏幕边缘会混入透明外沿。
 * 在渐隐遮罩之前恢复有效样本的颜色与覆盖度, 避免原始正文从顶边透出。
 * 此处只读取一次已模糊结果, 卷积与降采样均交由平台执行。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun normalizeCoverage(blur: RenderEffect): RenderEffect = RenderEffect.createChainEffect(
    RenderEffect.createRuntimeShaderEffect(SharedCoverageResources.shader, "content"),
    blur,
)
