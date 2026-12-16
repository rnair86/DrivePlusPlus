package org.rnair.driveplusplus.testservice.infrastructure

import io.quarkus.narayana.jta.QuarkusTransaction
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Polls until a connection is blocked, i.e. a competitor waits on the holder's row lock. */
fun awaitBlockedBy(blockedCount: () -> Int) {
    val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
    while (System.nanoTime() < deadline) {
        if (blockedCount() > 0) return
        Thread.sleep(50)
    }
    error("nothing ever waited on the holder's lock")
}

/**
 * Runs [first] in a transaction that stays open until the competing [second] transaction is
 * blocked on its row lock, then lets [first] commit. [backendPid] and [awaitBlocked] must run
 * inside/outside [first]'s transaction respectively, as their names say. Returns [second]'s
 * result, or its root-cause failure.
 */
fun <T> raceFirstCommitWins(
    first: () -> Any?,
    second: () -> T,
    backendPid: () -> Int,
    awaitBlocked: (Int) -> Unit,
): Result<T> {
    val committed = CountDownLatch(1)
    val release = CountDownLatch(1)
    val executor = Executors.newFixedThreadPool(2)
    var holderPid = 0
    try {
        val holder =
            executor.submit {
                QuarkusTransaction.requiringNew().run {
                    first()
                    holderPid = backendPid()
                    committed.countDown()
                    check(release.await(20, TimeUnit.SECONDS)) { "holder was never released" }
                }
            }
        check(committed.await(20, TimeUnit.SECONDS)) { "holder never committed its work" }
        val competitor =
            executor.submit<T> {
                QuarkusTransaction.requiringNew().call { second() }
            }
        awaitBlocked(holderPid)
        release.countDown()
        holder.get(20, TimeUnit.SECONDS)
        return try {
            Result.success(competitor.get(20, TimeUnit.SECONDS))
        } catch (failure: ExecutionException) {
            Result.failure(generateSequence(failure as Throwable) { it.cause }.last())
        }
    } finally {
        release.countDown()
        executor.shutdownNow()
    }
}
