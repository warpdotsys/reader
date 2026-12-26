package io.legado.app.help

import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class SafeScriptEngineLimitsTest {

    @Test
    fun `instruction budget stops an infinite loop`() {
        val started = System.nanoTime()
        val result = SafeScriptEngine.evalDetailed(
            "while (true) {}",
            emptyMap(),
            SafeScriptEngine.ExecutionLimits(
                timeoutMillis = 5_000L,
                maxInstructions = 40_000L,
                observerInterval = 1_000
            )
        )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        val failure = assertInstanceOf(
            SafeScriptEngine.ExecutionException::class.java,
            result.failure
        )
        assertEquals(SafeScriptEngine.FailureKind.INSTRUCTION_LIMIT, failure.kind)
        assertTrue(elapsedMs < 3_000L, "budget took ${elapsedMs}ms")
    }

    @Test
    fun `wall clock timeout stops an endless loop before instruction budget`() {
        val started = System.nanoTime()
        val result = SafeScriptEngine.evalDetailed(
            "while (true) {}",
            emptyMap(),
            SafeScriptEngine.ExecutionLimits(
                timeoutMillis = 120L,
                maxInstructions = 1_000_000_000L,
                observerInterval = 1_000
            )
        )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        val failure = assertInstanceOf(
            SafeScriptEngine.ExecutionException::class.java,
            result.failure
        )
        assertEquals(SafeScriptEngine.FailureKind.TIMEOUT, failure.kind)
        assertTrue(elapsedMs < 3_000L, "timeout took ${elapsedMs}ms")
    }

    @Test
    fun `interpreter stack depth stops unbounded recursion without exhausting the heap`() {
        val started = System.nanoTime()
        val result = SafeScriptEngine.evalDetailed(
            "function recurse() { return recurse(); } recurse();",
            emptyMap(),
            SafeScriptEngine.ExecutionLimits(
                timeoutMillis = 5_000L,
                maxInstructions = 1_000_000_000L,
                observerInterval = 1_000,
                maxStackDepth = 128
            )
        )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(result.failure)
        assertTrue(elapsedMs < 3_000L, "stack limit took ${elapsedMs}ms")

        val bounded = SafeScriptEngine.evalDetailed(
            "function countdown(n) { return n <= 0 ? 0 : 1 + countdown(n - 1); } countdown(40);",
            emptyMap(),
            SafeScriptEngine.ExecutionLimits(maxStackDepth = 128)
        )
        assertTrue(bounded.isSuccess, bounded.failure?.toString() ?: "")
        assertEquals(40.0, bounded.value)
    }

    @Test
    fun `coroutine cancellation hook propagates through script execution`() {
        val checks = AtomicInteger()
        assertThrows(CancellationException::class.java) {
            SafeScriptEngine.evalDetailed(
                "while (true) {}",
                emptyMap(),
                SafeScriptEngine.ExecutionLimits(
                    timeoutMillis = 5_000L,
                    maxInstructions = 1_000_000L,
                    observerInterval = 500
                )
            ) {
                if (checks.incrementAndGet() >= 3) {
                    throw CancellationException("cancelled by caller")
                }
            }
        }
        assertTrue(checks.get() >= 3)
    }

    @Test
    fun `batch execution preserves mutable globals across iterations`() {
        val evaluations = SafeScriptEngine.evalBatch(
            js = "gInt = gInt + 1; index + ':' + title + ':' + gInt",
            bindings = mapOf("gInt" to 0),
            iterations = listOf(
                mapOf("index" to 1, "title" to "Alpha"),
                mapOf("index" to 2, "title" to "Beta")
            )
        )
        assertEquals(2, evaluations.size)
        assertEquals("1:Alpha:1", evaluations[0].value)
        assertEquals("2:Beta:2", evaluations[1].value)
    }

    @Test
    fun `sandbox denial is reported without bypassing normal null semantics`() {
        val detailed = SafeScriptEngine.evalDetailed(
            "Packages.java.lang.Runtime.getRuntime()",
            emptyMap()
        )
        assertNotNull(detailed.failure)
        assertEquals(
            null,
            SafeScriptEngine.eval("Packages.java.lang.Runtime.getRuntime()", emptyMap())
        )
    }

    @Test
    fun `library prelude shares functions with the evaluated script`() {
        val detailed = SafeScriptEngine.evalDetailed(
            "libraryAdd(2, 3)",
            emptyMap(),
            librarySources = listOf(
                "function libraryAdd(a, b) { return a + b; }"
            )
        )

        assertTrue(detailed.isSuccess)
        assertEquals(5.0, detailed.value)
    }

    @Test
    fun `explicit null bindings remain defined as javascript null`() {
        val detailed = SafeScriptEngine.evalDetailed(
            "result === null && (result || '') === ''",
            mapOf("result" to null)
        )

        assertTrue(detailed.isSuccess)
        assertEquals(true, detailed.value)
    }
}
