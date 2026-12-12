package com.example.teramera

import com.example.teramera.ui.addexpense.ExpenseFormCalc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Payer amounts survive edits that did not actually change anything.
 *
 * The bug this pins (found in review of #47): typing a keystroke that does not
 * change the amount — a rejected second ".", the digit cap, a deleted-then-retyped
 * digit — used to re-spread the payer amounts evenly, so saving an untouched
 * multi-payer expense silently moved money between the people who paid.
 */
class ExpenseFormCalcTest {

    private val uneven = mapOf("a" to 70_000L, "b" to 30_000L)
    private val even = mapOf("a" to 50_000L, "b" to 50_000L)

    @Test
    fun `an unchanged total never touches the payer split`() {
        assertEquals(uneven, ExpenseFormCalc.respreadPayers(uneven, 100_000, 100_000))
        assertEquals(even, ExpenseFormCalc.respreadPayers(even, 100_000, 100_000))
    }

    @Test
    fun `a hand-edited split is not silently re-spread when the total changes`() {
        assertEquals(uneven, ExpenseFormCalc.respreadPayers(uneven, 100_000, 60_000))
    }

    @Test
    fun `an even split follows the total`() {
        assertEquals(
            mapOf("a" to 25_000L, "b" to 25_000L),
            ExpenseFormCalc.respreadPayers(even, 100_000, 50_000),
        )
    }

    @Test
    fun `no payers stays no payers`() {
        assertEquals(emptyMap<String, Long>(), ExpenseFormCalc.respreadPayers(emptyMap(), 100_000, 50_000))
    }

    @Test
    fun `only a genuine even split counts as even`() {
        assertTrue(ExpenseFormCalc.isEvenSplit(even, 100_000))
        assertFalse(ExpenseFormCalc.isEvenSplit(uneven, 100_000))
        // 100001 over two people is 50001/50000, so an exact halves map is not "even".
        assertFalse(ExpenseFormCalc.isEvenSplit(even, 100_001))
        assertTrue(ExpenseFormCalc.isEvenSplit(mapOf("a" to 50_001L, "b" to 50_000L), 100_001))
        assertFalse(ExpenseFormCalc.isEvenSplit(emptyMap(), 100_000))
    }

    @Test
    fun `an even share-out always adds up, leftover paise first`() {
        assertEquals(mapOf("a" to 34L, "b" to 33L, "c" to 33L), ExpenseFormCalc.evenPayers(listOf("a", "b", "c"), 100))
        assertEquals(100L, ExpenseFormCalc.evenPayers(listOf("a", "b", "c"), 100).values.sum())
        assertEquals(mapOf("a" to 7L), ExpenseFormCalc.evenPayers(listOf("a"), 7))
        assertEquals(emptyMap<String, Long>(), ExpenseFormCalc.evenPayers(emptyList(), 7))
    }
}
