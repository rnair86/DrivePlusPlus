package org.rnair.driveplusplus.paymentservice.core.models

import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import java.math.BigDecimal
import java.math.RoundingMode

object MonetaryAmount {
    private val minimum = BigDecimal("-99999999.99")
    private val maximum = BigDecimal("99999999.99")

    fun requirePositiveCents(amount: BigDecimal): BigDecimal {
        val exact = exactCents(amount)
        if (exact.signum() <= 0) throw InvalidMonetaryAmountException("Amount must be positive")
        return exact
    }

    fun enrollmentPrice(amount: BigDecimal): BigDecimal? {
        val exact = exactCents(amount)
        if (exact.signum() == 0) return null
        if (exact.signum() < 0) throw InvalidMonetaryAmountException("Amount must be positive")
        return exact
    }

    private fun exactCents(amount: BigDecimal): BigDecimal {
        val exact =
            try {
                amount.setScale(2, RoundingMode.UNNECESSARY)
            } catch (_: ArithmeticException) {
                throw InvalidMonetaryAmountException("Amount must be exact to the cent")
            }
        if (exact.compareTo(minimum) < 0 || exact.compareTo(maximum) > 0) {
            throw InvalidMonetaryAmountException("Amount is outside the supported range")
        }
        return exact
    }
}
