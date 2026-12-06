package org.rnair.driveplusplus.userservice.infrastructure.outbox

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** Plain tests of the proxy's own lifecycle. The broker tests restart it between every test. */
class TestRabbitProxyLifecycleTest {
    @AfterEach
    fun stopProxy() = TestRabbitProxy.stop()

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun accepts(port: Int) = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 2_000) } }.isSuccess

    /**
     * Before the fix a rebind straight after stop() failed with BindException about once in 60 restarts on Linux
     * (reproduced with 3000 restarts: 47 failures), because the accept loop still held the listener. 600 restarts
     * with a connection each make a regression fail on Linux with near certainty and pass on every restart now.
     */
    @Test
    fun restartingOnTheSamePortRightAfterStopNeverFailsToBind() {
        val port = freePort()
        TestRabbitProxy.start(port)

        repeat(600) {
            runCatching { Socket("127.0.0.1", port).use { it.getOutputStream().write(1) } }
            TestRabbitProxy.stop()
            TestRabbitProxy.start(port)
        }

        assertTrue(accepts(port), "still listening after the last restart")
    }

    @Test
    fun stopFreesThePortBeforeItReturns() {
        val port = freePort()
        TestRabbitProxy.start(port)

        TestRabbitProxy.stop()

        ServerSocket().use { it.bind(InetSocketAddress("127.0.0.1", port)) }
    }

    @Test
    fun startingOnAnotherPortMovesTheProxyInsteadOfKeepingTheOldOne() {
        val first = freePort()
        val second = freePort()
        TestRabbitProxy.start(first)

        TestRabbitProxy.start(second)

        assertTrue(accepts(second), "listens on the requested port")
        assertThrows(ConnectException::class.java) { Socket("127.0.0.1", first).close() }
    }

    @Test
    fun startingOnTheSamePortAgainKeepsListening() {
        val port = freePort()
        TestRabbitProxy.start(port)
        TestRabbitProxy.start(port)

        assertTrue(accepts(port))
    }
}

class RunAllCleanupsTest {
    @Test
    fun laterStepsStillRunWhenAnEarlierOneFailsAndTheFirstFailureIsRethrown() {
        val ran = mutableListOf<String>()

        val thrown =
            assertThrows(IllegalStateException::class.java) {
                runAllCleanups(
                    {
                        ran += "proxy"
                        error("cannot restart")
                    },
                    {
                        ran += "probe"
                        throw UnsupportedOperationException("probe")
                    },
                    { ran += "rows" },
                )
            }

        assertEquals(listOf("proxy", "probe", "rows"), ran)
        assertEquals("cannot restart", thrown.message)
        assertEquals(listOf("probe"), thrown.suppressed.map { it.message })
    }

    @Test
    fun nothingIsThrownWhenEveryStepSucceeds() {
        val ran = mutableListOf<Int>()

        runAllCleanups({ ran += 1 }, { ran += 2 })

        assertEquals(listOf(1, 2), ran)
    }
}
