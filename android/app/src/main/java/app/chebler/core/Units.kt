package app.chebler.core

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/** Token quantities are base-unit integers; floating point is never used. */
object Units {
    val U64_MAX: BigInteger = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE)
    private val BASE_RE = Regex("^(0|[1-9][0-9]{0,19})$")

    fun parseBase(s: String): BigInteger {
        require(BASE_RE.matches(s)) { "invalid base-unit string" }
        val v = BigInteger(s)
        require(v <= U64_MAX) { "amount exceeds u64" }
        return v
    }

    /** "600.5" with 6 decimals → 600500000. Rejects excess precision. */
    fun toBase(human: String, decimals: Int): BigInteger {
        val clean = human.trim().replace(",", "")
        require(Regex("^[0-9]+(\\.[0-9]+)?$").matches(clean)) { "Enter a number like 600 or 600.5" }
        val bd = BigDecimal(clean)
        require(bd.scale() <= decimals) { "At most $decimals decimal places" }
        val v = bd.movePointRight(decimals).toBigIntegerExact()
        require(v <= U64_MAX) { "Amount is too large" }
        return v
    }

    /** Exact display with grouping, trailing zeros trimmed: 10,000.123 */
    fun format(v: BigInteger, decimals: Int, maxFraction: Int = decimals): String {
        val bd = BigDecimal(v, decimals).setScale(minOf(decimals, maxFraction), RoundingMode.DOWN).stripTrailingZeros()
        val plain = bd.toPlainString()
        val (whole, frac) = plain.split('.').let { it[0] to it.getOrNull(1) }
        val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
        return if (frac.isNullOrEmpty()) grouped else "$grouped.$frac"
    }

    /** Indicative value of an amount at a decimal price string, rounded down. Display only. */
    fun valueAt(amount: BigInteger, decimals: Int, price: String, places: Int = 2): String =
        BigDecimal(amount, decimals).multiply(BigDecimal(price)).setScale(places, RoundingMode.DOWN).toPlainString()
}
