package org.rnair.driveplusplus.paymentservice.core.models

import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import java.math.BigDecimal
import java.math.RoundingMode

object MonetaryAmount {
    val largestPositive: BigDecimal = BigDecimal("99999999.99")
    private val minimum = BigDecimal("-99999999.99")
    private val oneCent = BigDecimal("0.01")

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
        if (amount.signum() == 0) return BigDecimal("0.00")
        val digitsLeftOfDecimal = amount.precision().toLong() - amount.scale()
        if (digitsLeftOfDecimal > 8) throw InvalidMonetaryAmountException("Amount is outside the supported range")
        val compact = if (amount.scale() > 2) amount.stripTrailingZeros() else amount
        if (compact.scale() > 2 || compact.abs().compareTo(oneCent) < 0) {
            throw InvalidMonetaryAmountException("Amount must be exact to the cent")
        }
        val exact =
            try {
                compact.setScale(2, RoundingMode.UNNECESSARY)
            } catch (_: ArithmeticException) {
                throw InvalidMonetaryAmountException("Amount must be exact to the cent")
            }
        if (exact.compareTo(minimum) < 0 || exact.compareTo(largestPositive) > 0) {
            throw InvalidMonetaryAmountException("Amount is outside the supported range")
        }
        return exact
    }
}
