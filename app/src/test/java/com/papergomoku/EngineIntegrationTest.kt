package com.papergomoku

import android.content.Context
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 引擎资源与 Rapfi 协议/适配逻辑的 JVM 集成测试。
 * 通过 -Drapfi.test.binary=/path/to/pbrain-rapfi（或环境变量 RAPFI_TEST_BINARY）
 * 指定可执行引擎；未指定时跳过依赖引擎二进制的用例。
 * 指定 qemu-aarch64 包装脚本时可直接验证打包的 arm64-v8a librapfi.so。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EngineIntegrationTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun engineBinary(): File? {
        val raw = System.getProperty("rapfi.test.binary") ?: System.getenv("RAPFI_TEST_BINARY") ?: return null
        return File(raw).takeIf { it.isFile && it.canExecute() }
    }

    private fun installFallback(): File {
        EngineAssets.installBundledFallback(context)
        assertTrue(EngineAssets.hasValidAssets(context))
        return EngineAssets.engineDir(context)
    }

    @Test
    fun bundledFallbackMatchesExactSizesAndSha256() {
        assertFalse(EngineAssets.hasValidAssets(context))
        val dir = installFallback()
        for ((name, expected) in EngineAssets.EXPECTED_FILES) {
            val f = File(dir, name)
            assertEquals(name, expected, f.length())
            assertEquals(name, EngineAssets.REQUIRED_SHA256.getValue(name), EngineAssets.sha256(f))
        }
        // 再次安装应可覆盖并保持有效
        EngineAssets.installBundledFallback(context)
        assertTrue(EngineAssets.hasValidAssets(context))
    }

    @Test
    fun networkDownloadPassesIntegrityCheckAndInstalls() {
        assumeTrue("设置 RAPFI_TEST_NETWORK=1 才执行真实网络下载测试", System.getenv("RAPFI_TEST_NETWORK") == "1")
        installFallback()
        val progressCalls = AtomicLong(0)
        var lastDownloaded = 0L
        EngineAssets.downloadAndInstall(context, onProgress = { done, _ ->
            progressCalls.incrementAndGet()
            lastDownloaded = done
        })
        assertTrue("应多次回报进度", progressCalls.get() > 10)
        assertEquals(EngineAssets.ASSET_SIZE, lastDownloaded)
        assertTrue(EngineAssets.hasValidAssets(context))
        for ((name, expected) in EngineAssets.REQUIRED_SHA256) {
            assertEquals(name, expected, EngineAssets.sha256(File(EngineAssets.engineDir(context), name)))
        }
    }

    @Test
    fun realEngineRecommendsInsideBoardForStandardAndCustomSizes() = runWithEngine { engine ->
        // 1) 15×15 空盘：坐标合法、为空位
        val empty = engine.analyze(AnalysisRequest.from(GameState(15, 15).apply { strength = Strength.EASY }))
        assertTrue("15×15 空盘落点应在棋盘内: ${empty.coord}", empty.x in 0 until 15 && empty.y in 0 until 15)
        assertFalse(empty.tiled)
        assertTrue(empty.modeDescription().contains("整盘"))

        // 1b) 极小 5×5、常用 10×10 与上限 22×22（单窗口）、23×23（触发分段）空盘均返回合法坐标
        for (n in listOf(5, 10, 22)) {
            val r = engine.analyze(AnalysisRequest.from(GameState(n, n).apply { strength = Strength.EASY }))
            assertTrue("${n}×${n} 空盘落点应合法：${r.x},${r.y}", r.x in 0 until n && r.y in 0 until n)
            if (n == 22) assertFalse("22×22 应由单窗口承载", r.tiled)
        }
        val r23 = engine.analyze(AnalysisRequest.from(GameState(23, 23).apply { strength = Strength.EASY }))
        assertTrue("23×23 空盘落点应合法：${r23.x},${r23.y}", r23.x in 0 until 23 && r23.y in 0 until 23)
        assertTrue("23×23 超出引擎上限应分段", r23.tiled)

        // 2) 15×15 黑棋横向四连（x=3..6,y=7）：必须下在 (2,7) 或 (7,7) 完成五连
        val s15 = GameState(15, 15).apply {
            strength = Strength.EASY
            for (x in 3..6) place(x, 7, GameState.BLACK)
            toMove = GameState.BLACK
        }
        val r15 = engine.analyze(AnalysisRequest.from(s15))
        assertTrue("四连应推荐两端之一，实际 ${r15.x},${r15.y}", (r15.x == 2 || r15.x == 7) && r15.y == 7)

        // 3) 12×18 非正方形：同样整盘精确分析；四连贴右边界 x=8..11,y=17，只能下 (7,17)
        val s12x18 = GameState(12, 18).apply {
            strength = Strength.EASY
            for (x in 8..11) place(x, 17, GameState.BLACK)
            toMove = GameState.BLACK
        }
        val r12x18 = engine.analyze(AnalysisRequest.from(s12x18))
        assertEquals(7, r12x18.x)
        assertEquals(17, r12x18.y)
        assertFalse(r12x18.tiled)
        assertTrue("12×18 应为整盘精确分析", r12x18.modeDescription().contains("整盘"))

        // 3b) 行棋方由「轮到」决定，与最后一手颜色无关：双方各有四连时，轮到谁谁应取胜
        val both = GameState(15, 15).apply {
            strength = Strength.EASY
            for (x in 3..6) place(x, 7, GameState.BLACK)
            for (x in 3..6) place(x, 10, GameState.WHITE)
            toMove = GameState.WHITE
        }
        val rWhite = engine.analyze(AnalysisRequest.from(both))
        assertTrue("轮到白棋应走白方取胜点，实际 ${rWhite.x},${rWhite.y}", (rWhite.x == 2 || rWhite.x == 7) && rWhite.y == 10)
        both.toMove = GameState.BLACK
        val rBlack = engine.analyze(AnalysisRequest.from(both))
        assertTrue("轮到黑棋应走黑方取胜点，实际 ${rBlack.x},${rBlack.y}", (rBlack.x == 2 || rBlack.x == 7) && rBlack.y == 7)

        // 4) 12×18 列方向四连贴底边 y=0..3,x=0：只能下 (0,4)，绝不能出现负坐标
        val s12x18b = GameState(12, 18).apply {
            strength = Strength.EASY
            for (y in 0..3) place(0, y, GameState.BLACK)
            toMove = GameState.BLACK
        }
        val r12x18b = engine.analyze(AnalysisRequest.from(s12x18b))
        assertEquals(0, r12x18b.x)
        assertEquals(4, r12x18b.y)

        // 5) 20×20（整盘承载）斜向四连
        val s20 = GameState(20, 20).apply {
            strength = Strength.EASY
            for (i in 0..3) place(5 + i, 5 + i, GameState.BLACK)
            toMove = GameState.BLACK
        }
        val r20 = engine.analyze(AnalysisRequest.from(s20))
        assertTrue(
            "20×20 斜向四连应推荐 (4,4) 或 (9,9)，实际 ${r20.x},${r20.y}",
            (r20.x == 4 && r20.y == 4) || (r20.x == 9 && r20.y == 9)
        )
        assertFalse(r20.tiled)
    }

    @Test
    fun realEngineTiledAnalysisStaysInsideLargeBoard() = runWithEngine { engine ->
        // 40×40 边缘横向四连 x=36..39,y=20：右侧没有空位，100% 必须推荐 (35,20)
        val s40 = GameState(40, 40).apply {
            strength = Strength.EASY
            for (x in 36..39) place(x, 20, GameState.BLACK)
            toMove = GameState.BLACK
        }
        var progressDone = 0
        var progressTotal = 0
        val req = AnalysisRequest.from(s40)
        val r40 = runBlocking {
            engine.analyze(req) { done, total -> progressDone = done; progressTotal = total }
        }
        assertEquals(35, r40.x)
        assertEquals(20, r40.y)
        assertTrue(r40.tiled)
        assertTrue("应分段标注", r40.modeDescription().contains("分段"))
        assertEquals(2, progressTotal)
        assertEquals(2, progressDone)
        assertTrue(r40.x in 0 until 40 && r40.y in 0 until 40)

        // 40×40 空盘：居中 22×22 窗口，落点必须仍在整盘有效区
        val emptyReq = AnalysisRequest.from(GameState(40, 40).apply { strength = Strength.EASY })
        val rEmpty = engine.analyze(emptyReq)
        assertTrue(rEmpty.x in 0 until 40 && rEmpty.y in 0 until 40)
        assertTrue(rEmpty.tiled)

        // 5×40 窄长盘：黑棋 y=36..39 竖向四连，必须推荐 (2,35)
        val s5x40 = GameState(5, 40).apply {
            strength = Strength.EASY
            for (y in 36..39) place(2, y, GameState.BLACK)
            toMove = GameState.BLACK
        }
        val r5x40 = engine.analyze(AnalysisRequest.from(s5x40))
        assertEquals(2, r5x40.x)
        assertEquals(35, r5x40.y)
        assertTrue(r5x40.tiled)
    }

    private fun runWithEngine(block: suspend (RapfiEngine) -> Unit) {
        val binary = engineBinary()
        assumeTrue("未提供可执行的 RAPFI_TEST_BINARY，跳过引擎集成测试", binary != null)
        val dir = installFallback()
        val engine = RapfiEngine(context, binaryOverride = binary, engineDirOverride = dir)
        runBlocking { block(engine) }
    }
}