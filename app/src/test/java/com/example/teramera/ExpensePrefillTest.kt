package com.example.teramera

import com.example.teramera.data.repository.SplitType
import com.example.teramera.ui.addexpense.ExpenseFormCalc
import com.example.teramera.ui.addexpense.ExpenseFormState
import com.example.teramera.ui.addexpense.ExpensePerson
import com.example.teramera.ui.addexpense.ExpensePrefill
import com.example.teramera.ui.addexpense.amountTextOf
import com.example.teramera.ui.addexpense.parseAmountMinor
import com.example.teramera.ui.addexpense.splitTypeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The prefill rules from #47. The contract they protect: the editor opens on the
 * stored split, and saving it untouched multiplies out to exactly the same shares,
 * so an unchanged save cannot move a single paisa.
 */
class ExpensePrefillTest {

    private val order = listOf("u1", "u2", "u3")

    private fun derive(type: SplitType, shares: Map<String, Long>, total: Long) =
        ExpensePrefill.derive(storedSplitType = type, order = order, shares = shares, totalMinor = total)

    /** What the editor would compute for a derived prefill, through the real engine. */
    private fun recompute(result: ExpensePrefill.Result, total: Long, people: List<String>): List<Pair<String, Long>>? =
        ExpenseFormCalc.shares(
            ExpenseFormState(
                amountText = amountTextOf(total),
                splitType = result.splitType,
                participantIds = result.participantIds,
                rawValues = result.rawValues,
                selfId = "u1",
                people = people.map { ExpensePerson(id = it, name = it) },
            ),
        )

    // ---- the round-trip guarantee ----

    @Test
    fun `exact split prefills exactly`() {
        val shares = mapOf("u1" to 10_000L, "u2" to 20_000L, "u3" to 30_000L)
        val result = derive(SplitType.EXACT, shares, 60_000)
        assertEquals(SplitType.EXACT, result.splitType)
        assertEquals(shares, result.rawValues)
        assertTrue(result.lossless)
        assertNull(result.note)
        assertEquals(shares, recompute(result, 60_000, order)?.toMap())
    }

    @Test
    fun `an equal split stays equal`() {
        val shares = mapOf("u1" to 10_000L, "u2" to 10_000L, "u3" to 10_000L)
        val result = derive(SplitType.EQUAL, shares, 30_000)
        assertEquals(SplitType.EQUAL, result.splitType)
        assertTrue(result.lossless)
        assertEquals(shares, recompute(result, 30_000, order)?.toMap())
    }

    @Test
    fun `an equal split whose remainder lands on the first person stays equal`() {
        // 30001 / 3 = 10000 each with one paisa left over for whoever is first.
        val shares = mapOf("u1" to 10_001L, "u2" to 10_000L, "u3" to 10_000L)
        val result = derive(SplitType.EQUAL, shares, 30_001)
        assertEquals(SplitType.EQUAL, result.splitType)
        assertTrue(result.lossless)
        assertEquals(shares, recompute(result, 30_001, order)?.toMap())
    }

    @Test
    fun `an equal split whose remainder landed on someone else falls back to exact`() {
        // Stored the other way round: the leftover paisa sits on u3, which EQUAL in
        // caller-first order can never reproduce — EXACT still can.
        val shares = mapOf("u1" to 10_000L, "u2" to 10_000L, "u3" to 10_001L)
        val result = derive(SplitType.EQUAL, shares, 30_001)
        assertEquals(SplitType.EXACT, result.splitType)
        assertTrue(result.lossless)
        assertEquals(shares, result.rawValues)
        assertEquals(shares, recompute(result, 30_001, order)?.toMap())
    }

    @Test
    fun `a percent split prefills as integers when they are exact`() {
        val shares = mapOf("u1" to 100_000L, "u2" to 300_000L)
        val result = derive(SplitType.PERCENT, shares, 400_000)
        assertEquals(SplitType.PERCENT, result.splitType)
        assertEquals(mapOf("u1" to 25L, "u2" to 75L), result.rawValues)
        assertTrue(result.lossless)
        assertEquals(shares, recompute(result, 400_000, order)?.toMap())
    }

    @Test
    fun `a percent split that cannot be exact falls back to exact instead of rebalancing`() {
        val shares = mapOf("u1" to 33_333L, "u2" to 33_334L, "u3" to 33_333L)
        val result = derive(SplitType.PERCENT, shares, 100_000)
        assertEquals(SplitType.EXACT, result.splitType)
        assertTrue(result.lossless)
        assertEquals(shares, recompute(result, 100_000, order)?.toMap())
    }

    @Test
    fun `a shares split prefills with the stored amounts as weights`() {
        val shares = mapOf("u1" to 20_000L, "u2" to 40_000L)
        val result = derive(SplitType.SHARES, shares, 60_000)
        assertEquals(SplitType.SHARES, result.splitType)
        assertEquals(shares, result.rawValues)
        assertTrue(result.lossless)
        assertEquals(shares, recompute(result, 60_000, order)?.toMap())
    }

    @Test
    fun `a zero share falls back to exact rather than being normalised away`() {
        // SHARES coerces weights to at least 1, so a 0-paise member shifts the split.
        val shares = mapOf("u1" to 0L, "u2" to 30_000L)
        val result = derive(SplitType.SHARES, shares, 30_000)
        assertEquals(SplitType.EXACT, result.splitType)
        assertTrue(result.lossless)
        assertEquals(shares, recompute(result, 30_000, listOf("u1", "u2"))?.toMap())
    }

    @Test
    fun `shares that do not add up to the total are flagged, not silently fixed`() {
        val shares = mapOf("u1" to 40_000L, "u2" to 40_000L)
        val result = derive(SplitType.EQUAL, shares, 100_000)
        assertEquals(SplitType.EXACT, result.splitType)
        assertEquals(shares, result.rawValues)
        assertFalse(result.lossless)
        assertNotNull(result.note)
    }

    @Test
    fun `opening the editor and saving unchanged reproduces every stored split`() {
        val fixtures = listOf(
            SplitType.EQUAL to (mapOf("u1" to 10_000L, "u2" to 10_000L, "u3" to 10_000L) to 30_000L),
            SplitType.EQUAL to (mapOf("u1" to 10_001L, "u2" to 10_000L, "u3" to 10_000L) to 30_001L),
            SplitType.EXACT to (mapOf("u1" to 1L, "u2" to 2L, "u3" to 3L) to 6L),
            SplitType.PERCENT to (mapOf("u1" to 100_000L, "u2" to 300_000L) to 400_000L),
            SplitType.PERCENT to (mapOf("u1" to 33_333L, "u2" to 33_334L, "u3" to 33_333L) to 100_000L),
            SplitType.SHARES to (mapOf("u1" to 20_000L, "u2" to 40_000L) to 60_000L),
            SplitType.SHARES to (mapOf("u1" to 5_000L, "u2" to 12_345L) to 17_345L),
            SplitType.EXACT to (mapOf("u1" to 333_333L) to 333_333L),
        )
        for ((storedType, fixture) in fixtures) {
            val (shares, total) = fixture
            val result = derive(storedType, shares, total)
            assertTrue(
                "$storedType $shares must prefill losslessly, got ${result.splitType} with note ${result.note}",
                result.lossless,
            )
            assertEquals(
                "saving $storedType $shares unchanged must keep the shares",
                shares,
                recompute(result, total, order)?.toMap(),
            )
        }
    }

    // ---- helpers the editor relies on ----

    @Test
    fun `percent values always total one hundred`() {
        val cases = listOf(
            mapOf("u1" to 10_000L, "u2" to 10_000L, "u3" to 10_000L) to 30_000L,
            mapOf("u1" to 1L, "u2" to 1L, "u3" to 1L) to 3L,
            mapOf("u1" to 99_999L, "u2" to 1L) to 100_000L,
            mapOf("a" to 7L, "b" to 11L, "c" to 13L) to 31L,
        )
        for ((shares, total) in cases) {
            assertEquals(100L, ExpensePrefill.percentValues(shares, total).values.sum())
        }
    }

    @Test
    fun `percent rounding goes to the largest remainder, ties by id`() {
        // 1/3 each: 33.33 → floors 33,33,33 and one point left for the biggest
        // remainder, which is a three-way tie broken by id: u1.
        val pct = ExpensePrefill.percentValues(
            mapOf("u1" to 1L, "u2" to 1L, "u3" to 1L),
            3,
        )
        assertEquals(mapOf("u1" to 34L, "u2" to 33L, "u3" to 33L), pct)
    }

    @Test
    fun `amount text round-trips through the keypad parser`() {
        for (minor in listOf(1L, 100L, 12_550L, 125_050L, 99_999_999L)) {
            assertEquals(minor, parseAmountMinor(amountTextOf(minor)))
        }
        assertEquals("1250", amountTextOf(125_000))
        assertEquals("1250.50", amountTextOf(125_050))
        assertEquals("0.05", amountTextOf(5))
    }

    @Test
    fun `stored split type strings parse`() {
        assertEquals(SplitType.PERCENT, splitTypeOf("percent"))
        assertEquals(SplitType.SHARES, splitTypeOf("SHARES"))
        assertNull(splitTypeOf("nonsense"))
        assertNull(splitTypeOf(null))
    }

    @Test
    fun `a participant who is no longer in the group is reported, not dropped`() {
        val state = ExpenseFormState(
            amountText = "300",
            splitType = SplitType.EQUAL,
            participantIds = setOf("u1", "gone"),
            people = listOf(ExpensePerson("u1", "You", isSelf = true)),
        )
        assertEquals(setOf("gone"), state.unknownParticipantIds)
        // The split itself still computes, so the UI can show the numbers and block saving.
        assertNotNull(ExpenseFormCalc.shares(state))
        assertFalse(ExpenseFormCalc.detailsValid(state.copy(title = "Dinner")))
    }

    @Test
    fun `multi payer totals must match the expense total`() {
        val state = ExpenseFormState(
            amountText = "300",
            title = "Dinner",
            participantIds = setOf("u1", "u2"),
            people = listOf(ExpensePerson("u1", "You", isSelf = true), ExpensePerson("u2", "Mihir")),
            selfId = "u1",
            payers = mapOf("u1" to 10_000L, "u2" to 20_001L),
        )
        assertNotNull(ExpenseFormCalc.payerError(state))
        assertNull(ExpenseFormCalc.payerError(state.copy(payers = mapOf("u1" to 10_000L, "u2" to 20_000L))))
        assertNull(ExpenseFormCalc.payerError(state.copy(payers = emptyMap())))
    }
}
