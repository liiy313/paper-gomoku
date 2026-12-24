package com.papergomoku

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.ModelRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/** 进程级协议回归：使用假 CLI 验证两轮解析和参数，不把它冒充真实模型质量实测。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeepSeekResidentRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test(timeout = 15_000)
    fun coldAndWarmRoundsShareDeepSeekParserAndReasoningBudget() {
        ModelRuntime.resetForTest()
        val dir = Files.createTempDirectory("deepseek-resident-regression").toFile()
        val argsFile = File(dir, "args.txt")
        val exe = File(dir, "fake-llama-cli.sh")
        exe.writeText(
            """#!/bin/sh
printf '%s\n' "${'$'}@" > '${argsFile.absolutePath}'
printf '\n> '
while IFS= read -r line; do
  case "${'$'}line" in
    /clear) printf 'Chat history cleared.\n\n> ' ;;
    /exit) exit 0 ;;
    *第三轮*) printf '[Start thinking]\n\n第三轮内部思考，不应进入错误卡\n[ Prompt: 10.0 t/s | Generation: 2.0 t/s ]\n> ' ;;
    *第二轮*) printf '第二轮内部思考，不应显示\n</think>\n正式回答：第二轮\n[ Prompt: 10.0 t/s | Generation: 2.0 t/s ]\n> ' ;;
    *) printf '[Start thinking]\n\n第一轮内部思考，不应显示\n[End thinking]\n\n正式回答：%s\n[ Prompt: 10.0 t/s | Generation: 2.0 t/s ]\n> ' "${'$'}line" ;;
  esac
done
""",
        )
        assertTrue(exe.setExecutable(true))
        val spec = ModelCatalog.byId(ModelCatalog.DEEPSEEK_ID)!!
        val dm = ModelDownloadManager(context)
        val modelDir = File(context.filesDir, "llm-models").apply { mkdirs() }
        val model = File(modelDir, spec.fileName).apply {
            // 协议探针只要求目录尺寸/元数据真实通过；稀疏文件不占用 924MB 实体磁盘，也不参与模型质量断言。
            RandomAccessFile(this, "rw").use { it.setLength(spec.sizeBytes) }
        }
        val meta = File(modelDir, "${spec.id}.meta").apply { writeText(dm.metaSignature(spec)) }
        val cli = LlamaCli(context, binaryOverride = exe, downloadManager = dm, resident = true)
        try {
            val first = runBlocking {
                cli.generate(spec, "system", "你好", maxTokens = 512, timeoutMs = 2_000, threads = 2)
            }
            val second = runBlocking {
                cli.generate(spec, "system", "第二轮", maxTokens = 512, timeoutMs = 2_000, threads = 2)
            }
            assertEquals("正式回答：你好", first.text)
            assertEquals("正式回答：第二轮", second.text)
            assertFalse(first.text.contains("内部思考"))
            assertFalse(second.text.contains("内部思考"))
            val failure = runCatching {
                runBlocking {
                    cli.generate(spec, "system", "第三轮", maxTokens = 512, timeoutMs = 2_000, threads = 2)
                }
            }.exceptionOrNull()
            assertTrue("真正未完成时仍应诚实失败", failure is java.io.IOException)
            assertFalse("错误卡不得泄漏原始思考", failure?.message?.contains("内部思考") == true)
            val args = argsFile.readLines()
            val budgetAt = args.indexOf("--reasoning-budget")
            assertTrue("DeepSeek 必须启用受控思考预算", budgetAt >= 0)
            assertEquals(LlamaCli.DEEPSEEK_REASONING_BUDGET.toString(), args[budgetAt + 1])
            val tempAt = args.indexOf("--temp")
            assertTrue(tempAt >= 0)
            assertEquals("0.0", args[tempAt + 1])
            assertFalse("必须保留 DeepSeek 原生模板", args.contains("--chat-template"))
        } finally {
            cli.close()
            model.delete()
            meta.delete()
            dir.deleteRecursively()
            ModelRuntime.resetForTest()
        }
    }
}
