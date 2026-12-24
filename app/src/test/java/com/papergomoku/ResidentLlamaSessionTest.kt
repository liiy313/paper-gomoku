package com.papergomoku

import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelRuntime
import com.papergomoku.llm.ResidentLlamaSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 用可执行协议探针验证常驻进程本身；不伪装成真实模型质量测试。 */
class ResidentLlamaSessionTest {
    @Test(timeout = 10_000)
    fun oneProcessServesTwoClearedRoundsAndReleasesOnClose() {
        ModelRuntime.resetForTest()
        val dir = Files.createTempDirectory("resident-cli-test").toFile()
        val exe = File(dir, "fake-llama-cli.sh")
        exe.writeText(
            """#!/bin/sh
printf '\n> '
while IFS= read -r line; do
  case "${'$'}line" in
    /clear) printf 'Chat history cleared.\n\n> ' ;;
    /exit) exit 0 ;;
    *) printf '[Start thinking]\n\nhidden reasoning\n[End thinking]\n\n正式回答：%s\n[ Prompt: 10.0 t/s | Generation: 2.0 t/s ]\n> ' "${'$'}line" ;;
  esac
done
""",
        )
        assertTrue(exe.setExecutable(true))
        val model = File(dir, "unused.gguf").apply { writeText("probe") }
        val spec = ModelCatalog.models.first()
        val session = ResidentLlamaSession.start(
            spec = spec,
            system = "test system",
            maxTokens = 64,
            threads = 2,
            exe = exe,
            model = model,
            workingDir = dir,
            nativeLibraryDir = null,
            timeoutMs = 2_000,
            isCancelled = { false },
            onCreated = {},
        )
        try {
            val first = session.generate("你好", 2_000) { false }
            val second = session.generate("第二句", 2_000) { false }
            assertTrue(first.raw.contains("正式回答：你好"))
            assertTrue(second.raw.contains("正式回答：第二句"))
            assertFalse(second.raw.contains("正式回答：你好"))
            assertEquals("正式回答：你好", LlamaCli.parseResidentOutput(first.raw, first.prompt).text)
            assertEquals("正式回答：第二句", LlamaCli.parseResidentOutput(second.raw, second.prompt).text)
            assertTrue(ModelRuntime.isActive(spec.id))
            assertFalse(ModelRuntime.isGenerating(spec.id))
        } finally {
            session.close()
        }
        assertFalse(session.isAlive)
        assertFalse(ModelRuntime.isActive(spec.id))
        dir.deleteRecursively()
    }
}
