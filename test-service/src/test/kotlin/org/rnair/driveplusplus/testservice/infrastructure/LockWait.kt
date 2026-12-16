package org.rnair.driveplusplus.testservice.infrastructure

import java.time.Duration

/** Polls until a connection is blocked on [holderPid], i.e. a competitor waits on the holder's row lock. */
fun awaitBlockedBy(
    holderPid: Int,
    blockedCount: () -> Int,
) {
    val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
    while (System.nanoTime() < deadline) {
        if (blockedCount() > 0) return
        Thread.sleep(50)
    }
    error("nothing ever waited on the holder's lock")
}
