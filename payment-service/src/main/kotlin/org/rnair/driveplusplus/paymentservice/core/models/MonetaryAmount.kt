package org.rnair.driveplusplus.paymentservice.core.models

import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import java.math.BigDecimal
import java.math.RoundingMode

object MonetaryAmount {
    val largestPositive: BigDecimal = BigDecimal("99999999.99")
    private val minimum = BigDecimal("-99999999.99")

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
        val digitsLeftOfDecimal = amount.precision().toLong() - amount.scale()
        if (digitsLeftOfDecimal > 8) throw InvalidMonetaryAmountException("Amount is outside the supported range")
        val compact = if (amount.scale() > 2) amount.stripTrailingZeros() else amount
        if (compact.scale() > 2) throw InvalidMonetaryAmountException("Amount must be exact to the cent")
        val exact = compact.setScale(2, RoundingMode.UNNECESSARY)
        if (exact.compareTo(minimum) < 0 || exact.compareTo(largestPositive) > 0) {
            throw InvalidMonetaryAmountException("Amount is outside the supported range")
        }
        return exact
    }
}
