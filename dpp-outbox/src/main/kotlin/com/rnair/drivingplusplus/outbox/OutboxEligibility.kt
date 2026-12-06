package com.rnair.drivingplusplus.outbox

import io.quarkus.arc.DefaultBean
import jakarta.inject.Singleton

enum class Eligibility { SEND, SUPPRESS }

/**
 * Lets the owning service veto an event just before it is sent, for example a reminder whose
 * appointment was cancelled while the event waited. It runs inside the relay's claim transaction, so
 * the service can lock and read its own current state. The relay knows nothing about service types:
 * it only sees the stored row. A service replaces the default by declaring its own bean.
 * An exception is treated as a failed attempt and retried with backoff.
 * Suppression stops this relay from sending the row. It does not recall a copy already published.
 */
interface OutboxEligibility {
    fun evaluate(row: OutboxRow): Eligibility
}

@DefaultBean
@Singleton
class SendEveryEvent : OutboxEligibility {
    override fun evaluate(row: OutboxRow) = Eligibility.SEND
}
