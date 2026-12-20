package kr.ericssam.dalbit

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * What this phone spent on the Claude API. The API has no balance endpoint, so the "remaining" figure is
 * the console balance the owner typed in, minus what this phone has spent since. Amounts are kept in
 * micro-dollars (Long) so small per-step costs don't round away.
 */
object Usage {
    const val DAY_STEPS = 300
    private const val FILE = "dalbit_usage"

    /** USD per million tokens. Cache writes use the 5-minute TTL (1.25 x input). */
    data class Price(val input: Double, val output: Double, val cacheRead: Double)

    fun price(model: String): Price = when {
        model.startsWith("claude-haiku-5-5") -> Price(0.10, 0.50, 0.01)
        model.startsWith("claude-sonnet-5-5") -> Price(2.0, 10.0, 0.10)
        model.startsWith("claude-sonnet-5") -> Price(2.0, 10.0, 0.20)
        model.startsWith("claude-opus-5-5") -> Price(4.0, 20.0, 0.20)
        else -> Price(5.0, 25.0, 0.50) // an older fallback model: price it high so the estimate errs on the safe side
    }

    fun cost(model: String, input: Long, output: Long, cacheWrite: Long, cacheRead: Long): Double {
        val p = price(model)
        return (input * p.input + cacheWrite * p.input * 1.25 + cacheRead * p.cacheRead + output * p.output) / 1_000_000.0
    }

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun day() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun micro(usd: Double) = (usd * 1_000_000.0).roundToLong()

    /** Start a new day / month when the date moved on. */
    private fun roll(c: Context) {
        val s = sp(c)
        val d = day()
        val e = s.edit()
        if (s.getString("day", "") != d) e.putString("day", d).putLong("day_micro", 0).putInt("day_steps", 0).putLong("day_tokens", 0)
        if (s.getString("month", "") != d.take(7)) e.putString("month", d.take(7)).putLong("month_micro", 0)
        e.apply()
    }

    /** Records one API call and returns its cost in USD. */
    @Synchronized
    fun record(c: Context, model: String, input: Long, output: Long, cacheWrite: Long, cacheRead: Long): Double {
        roll(c)
        val usd = cost(model, input, output, cacheWrite, cacheRead)
        val m = micro(usd)
        val s = sp(c)
        s.edit()
            .putLong("day_micro", s.getLong("day_micro", 0) + m)
            .putLong("month_micro", s.getLong("month_micro", 0) + m)
            .putLong("since_micro", s.getLong("since_micro", 0) + m)
            .putLong("day_tokens", s.getLong("day_tokens", 0) + input + output + cacheWrite + cacheRead)
            .putString("last_model", model)
            .apply()
        return usd
    }

    @Synchronized
    fun addStep(c: Context) {
        roll(c)
        val s = sp(c)
        s.edit().putInt("day_steps", s.getInt("day_steps", 0) + 1).apply()
    }

    data class Snap(
        val daySteps: Int,
        val dayUsd: Double,
        val monthUsd: Double,
        val balanceUsd: Double?,
        val balanceSetAt: String?,
        val remainingUsd: Double?,
        val budgetUsd: Double?,
    )

    @Synchronized
    fun snap(c: Context): Snap {
        roll(c)
        val s = sp(c)
        val bal = if (s.contains("balance_micro")) s.getLong("balance_micro", 0) / 1e6 else null
        val since = s.getLong("since_micro", 0) / 1e6
        val budget = if (s.contains("budget_micro")) s.getLong("budget_micro", 0) / 1e6 else null
        return Snap(
            s.getInt("day_steps", 0), s.getLong("day_micro", 0) / 1e6, s.getLong("month_micro", 0) / 1e6,
            bal, s.getString("balance_at", null), bal?.let { it - since }, budget,
        )
    }

    /** The owner typed the balance shown in the Claude console. Spending is counted from now on. */
    @Synchronized
    fun setBalance(c: Context, usd: Double?) {
        val e = sp(c).edit()
        if (usd == null) e.remove("balance_micro").remove("balance_at").putLong("since_micro", 0)
        else e.putLong("balance_micro", micro(usd)).putLong("since_micro", 0)
            .putString("balance_at", SimpleDateFormat("MM-dd HH:mm", Locale.KOREA).format(Date()))
        e.apply()
    }

    @Synchronized
    fun setBudget(c: Context, usd: Double?) {
        val e = sp(c).edit()
        if (usd == null || usd <= 0) e.remove("budget_micro") else e.putLong("budget_micro", micro(usd))
        e.apply()
    }

    /** The API said the credit balance is too low. */
    fun markEmpty(c: Context) = setBalance(c, 0.0)

    /** The remaining balance (console figure minus this phone's spend) is used up, or the API said so. */
    fun creditsOut(c: Context): Boolean = snap(c).remainingUsd?.let { it <= 0.0 } ?: false

    const val NO_CREDIT = "API 잔액을 다 써서 멈췄습니다. 콘솔에서 충전한 뒤 앱의 '남은 잔액'에 새 금액을 넣어 주세요"

    /** null when a new task may start; otherwise the Korean reason it may not. */
    fun blocker(c: Context): String? {
        val u = snap(c)
        if (creditsOut(c)) return NO_CREDIT
        if (u.daySteps >= DAY_STEPS) return "오늘 사용 한도(${DAY_STEPS}단계)를 다 썼습니다"
        if (u.budgetUsd != null && u.monthUsd >= u.budgetUsd) return "이번 달 예산(${usd(u.budgetUsd)})을 다 썼습니다"
        return null
    }

    /** Average cost of one step today, or null before the first step. */
    fun stepAverage(c: Context): Double? = snap(c).let { if (it.daySteps > 0) it.dayUsd / it.daySteps else null }

    fun usd(v: Double): String = when {
        abs(v) < 0.01 -> String.format(Locale.US, "$%.4f", v)
        abs(v) < 1 -> String.format(Locale.US, "$%.3f", v)
        else -> String.format(Locale.US, "$%.2f", v)
    }
}
