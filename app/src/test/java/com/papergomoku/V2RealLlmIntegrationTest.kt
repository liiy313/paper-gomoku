package com.papergomoku

import android.content.Context
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.service.LlmBenchmarkRunner
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.v3.chat.ChatContextBuilder
import com.papergomoku.v3.chat.ChatOutputGuard
import com.papergomoku.v3.chat.ChatQuestionKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * 真实本地语言模型实测（仅在显式提供 x64 llama-cli 与三模型目录时运行，平时自动跳过）：
 *   - LLAMA_CLI_TEST_BINARY：x64 llama-cli 路径
 *   - LLM_TEST_MODELS_DIR：包含三个 GGUF 文件的目录
 *   - LLM_TEST_REPORT：可选，把每个模型的真实实测记录写入 TSV
 * 用于验证 LlmBenchmarkRunner、LlamaCli 输出/速度/RSS 解析以及三个模型的真实小样本表现。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V2RealLlmIntegrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun x64Cli(): File? = (System.getProperty("llama.test.binary") ?: System.getenv("LLAMA_CLI_TEST_BINARY"))
        ?.let { File(it) }?.takeIf { it.isFile && it.canExecute() }

    private fun modelsDir(): File? = (System.getProperty("llm.test.models.dir") ?: System.getenv("LLM_TEST_MODELS_DIR"))
        ?.let { File(it) }?.takeIf { it.isDirectory }

    @Before
    fun cleanPrefs() {
        context.getSharedPreferences("paper_gomoku_llm", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun prepareModelFile(spec: com.papergomoku.llm.LocalModelSpec, srcDir: File) {
        val dm = ModelDownloadManager(context)
        val dir = File(context.filesDir, "llm-models").apply { mkdirs() }
        val target = File(dir, spec.fileName)
        val source = File(srcDir, spec.fileName)
        if (target.exists() || Files.isSymbolicLink(target.toPath())) target.delete()
        Files.createSymbolicLink(target.toPath(), source.toPath())
        File(dir, "${spec.id}.meta").writeText(dm.metaSignature(spec))
    }

    @Test
    fun realThreeModelsProduceMeasuredBenchmarkRecord() = runBlocking {
        val cli = x64Cli()
        val dir = modelsDir()
        assumeTrue("需要 LLAMA_CLI_TEST_BINARY 与 LLM_TEST_MODELS_DIR", cli != null && dir != null)
        assumeTrue("需要三个 GGUF 模型文件齐全", ModelCatalog.models.all { File(dir, it.fileName).isFile })
        val dm = ModelDownloadManager(context)
        val runner = LlmBenchmarkRunner(LlamaCli(context, cli), dm)
        val lines = ArrayList<String>()
        for (spec in ModelCatalog.models) {
            prepareModelFile(spec, dir!!)
            val started = System.currentTimeMillis()
            val record = runner.test(spec, threads = 2)
            val wall = System.currentTimeMillis() - started
            assertTrue("${spec.displayName} 应有真实耗时", record.avgMs > 0)
            assertTrue("${spec.displayName} 应解析出真实推理速度", (record.tokensPerSec ?: 0.0) > 0.0)
            assertNotNull("${spec.displayName} 应取得子进程峰值 RSS", record.peakRssMb?.takeIf { it > 0 })
            assertTrue("${spec.displayName} 应保存真实输出节选", record.excerpt.isNotBlank())
            assertTrue("${spec.displayName} 两题通过数应在 0..2", record.passedTasks in 0..2)
            if (spec.id == ModelCatalog.DEEPSEEK_ID) {
                assertTrue("DeepSeek 两道真实直答题都必须形成有效正文，实际=${record.excerpt}", record.passedTasks == 2)
            }
            val line = listOf(
                spec.displayName, record.termPass.toString(), record.dataPass.toString(),
                record.guardWarnings.toString(), record.avgMs.toString(),
                String.format(java.util.Locale.US, "%.1f", record.tokensPerSec ?: 0.0),
                record.peakRssMb.toString(), record.score.toString(), wall.toString(),
                record.excerpt.replace('\n', ' ').replace('\t', ' ')
            ).joinToString("\t")
            lines.add(line)
            println("[LLM-BENCH] $line")
        }
        val reportPath = System.getProperty("llm.test.report") ?: System.getenv("LLM_TEST_REPORT")
        if (!reportPath.isNullOrBlank()) {
            File(reportPath).writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    @Test
    fun realDeepSeekColdAndWarmChatProduceFormalAnswers() = runBlocking {
        val binary = x64Cli()
        val dir = modelsDir()
        val spec = ModelCatalog.byId(ModelCatalog.DEEPSEEK_ID)!!
        assumeTrue("需要 LLAMA_CLI_TEST_BINARY 与 LLM_TEST_MODELS_DIR", binary != null && dir != null)
        assumeTrue("需要真实 DeepSeek GGUF", File(dir, spec.fileName).isFile)
        prepareModelFile(spec, dir!!)
        val cli = LlamaCli(context, binaryOverride = binary!!, resident = true)
        val records = ArrayList<String>()
        try {
            listOf("你好", "hi", "现在该下哪里？").forEachIndexed { index, question ->
                val ctx = ChatContextBuilder.build(
                    state = GameState(15, 15),
                    tier = AnalysisTier.STANDARD,
                    matchRecommendation = null,
                    analysisResult = null,
                    priorMessages = emptyList(),
                    question = question,
                    model = spec,
                )
                val run = cli.generate(
                    spec = spec,
                    system = ctx.system + "\n简单问候只需极短思考；无论如何都必须在思考结束后给出直接、简短的正式回答。",
                    prompt = ctx.prompt,
                    maxTokens = 512,
                    timeoutMs = 150_000,
                    threads = 2,
                )
                val clean = ChatOutputGuard.sanitize(run.text, ctx.groundedEvidence, ctx.kind).text
                println("[DEEPSEEK-CHAT] $question => ${clean.replace('\n', ' ')}")
                assertTrue("第 ${index + 1} 轮必须有真实正式回答：$question", clean.isNotBlank())
                if (ctx.kind == ChatQuestionKind.BOARD) {
                    assertFalse("棋局问题不得只复述：$question，实际=$clean", clean.trim().trim('。', '！', '!', '？', '?') == question.trim().trim('。', '！', '!', '？', '?'))
                    assertTrue("棋局问题必须给出实质回应，实际=$clean", clean.length > question.trim().length + 2)
                }
                assertFalse("不得展示内部思考", clean.contains("thinking", ignoreCase = true) || clean.contains("内部思考"))
                assertFalse("不得把提示词复述冒充回答", clean.contains("请直接给出答案") || clean.contains("请直接、自然回答当前问题"))
                if (question == "你好") assertTrue("中文问候应得到自然回应", clean.contains("你好") || clean.contains("您好"))
                records.add(listOf(question, clean.replace('\n', ' '), run.elapsedMs, run.generationTps, run.peakRssMb).joinToString("\t"))
            }
        } finally {
            cli.close()
        }
        val reportPath = System.getProperty("deepseek.test.report") ?: System.getenv("DEEPSEEK_TEST_REPORT")
        if (!reportPath.isNullOrBlank()) File(reportPath).writeText(records.joinToString("\n", postfix = "\n"))
    }
}