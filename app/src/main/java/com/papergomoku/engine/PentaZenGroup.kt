package com.papergomoku.engine

import android.content.Context
import com.papergomoku.model.Move
import java.io.File

/**
 * PentaZen 0.4.18 验证引擎封装（15×15）。
 *
 * 说明：上游源码虽保留 BOARD_SIDE_EQUALS_20 编译开关，但其棋形表仍按 15 路生成，
 * 直接以 20 路模式运行会因查表越界崩溃；因此本项目只内置并声明经过真实验证的 15×15 二进制，
 * 其他尺寸一律明确跳过并记录原因，不伪造兼容性。
 */
class PentaZenGroup(
    context: Context,
    binary15Override: File? = null,
    @Suppress("UNUSED_PARAMETER") binary20Override: File? = null
) : GomokuEngine {
    private val e15 = PentaZenEngine(context, 15, binary15Override)

    fun compatibility(cols: Int, rows: Int, stones: List<Move>, analyzingColor: Int): Pair<Boolean, String> {
        if (cols != 15 || rows != 15) {
            return false to "仅支持 15×15 正方形（当前 ${cols}×${rows}）"
        }
        return e15.compatibility(cols, rows, stones, analyzingColor)
    }

    fun binariesPresent(context: Context): Boolean {
        val dir = context.applicationInfo.nativeLibraryDir
        return File(dir, "libpentazen15.so").isFile
    }

    override suspend fun analyze(
        request: AnalysisRequest,
        onProgress: (completed: Int, total: Int) -> Unit
    ): Recommendation {
        val (ok, reason) = compatibility(request.cols, request.rows, request.stones, request.analyzingColor)
        if (!ok) throw EngineException("PentaZen 不适用：$reason")
        return e15.analyze(request, onProgress)
    }
}
