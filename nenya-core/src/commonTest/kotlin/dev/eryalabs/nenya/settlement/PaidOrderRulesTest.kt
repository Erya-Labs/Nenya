package dev.eryalabs.nenya.settlement

import dev.eryalabs.nenya.order.Section11
import dev.eryalabs.nenya.settlement.FeeRecipientCopyRuleTest.CopyRule
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * Revision `1.18`'s text: which receipt a buyer's `paid` waits for, whose receipts count, and what
 * happens to a message after it is accepted.
 *
 * Each sentence is held to its home section, stated exactly once in the whole document, through
 * [CopyRule.occurrences], as [FeeNotEnforcedRuleTest] holds revision `1.15`'s.
 */
class PaidOrderRulesTest {

    /** Each sentence with the heading prefix of the section it belongs to. */
    private val sentences: List<Pair<String, String>> = listOf(
        "### 7.1 " to "An accepted message keeps counting.",
        "### 7.1 " to "An implementation MUST keep the accepted messages that its orders' states rest on.",
        "### 8.4 " to "It MUST abort the order, unless the order has accepted its fee payment request: from then on " +
            "such a message changes nothing (§8.6, §9.2).",
        "### 8.5 " to "From then on a fee receipt is accepted while the order is `awaiting_payment`, `paid`, " +
            "`released` or `settled` (§9.2 check 6).",
        "### 8.6 " to "a `type=2` whose invoice has the same payment hash (Appendix C) as one accepted for another " +
            "payee on the same order MUST be rejected.",
        "### 9.2 " to "A receipt counts only when its seal (§7.2) is the order's buyer's: the key that the order's " +
            "`type=1` is attributed to.",
        "### 9.2 " to "A receipt sealed by any other key, the provider's and the fee recipient's included, MUST be " +
            "rejected.",
        "### 9.2 " to "A buyer's order becomes `paid` when the receipt for its `payee=provider` payment request is " +
            "verified, or with no receipt when `price_msat` is `0`.",
        "### 9.2 " to "A fee receipt is verified and recorded separately, before or after that.",
        "### 9.2 " to "An order MUST NOT be kept from `paid` by a fee receipt that is missing or fails a check, and " +
            "an implementation SHOULD show that the fee is still open.",
    )

    private val spec: List<String> = Section11.specificationLines()

    /** Why [lines] does not state every sentence once, in its home section; `null` when it does. */
    private fun problem(lines: List<String>): String? {
        for ((home, sentence) in sentences) {
            val where = CopyRule.occurrences(lines, sentence)
            if (where.size != 1 || !where.single().startsWith(home)) {
                return "\"$sentence\" must be stated exactly once, under \"$home\"; found under $where"
            }
        }
        return null
    }

    @JsName("revision_1_18_s_sentences_are_each_stated_once_in_their_home_sections")
    @Test
    fun `revision 1_18's sentences are each stated once in their home sections`() {
        assertNull(problem(spec), "in ${Section11.specPath()}")
    }

    /** The control: a sentence stated nowhere, twice or in another section is reported. */
    @JsName("a_sentence_missing_repeated_or_moved_fails")
    @Test
    fun `a sentence missing, repeated or moved fails`() {
        val at = spec.indexOfFirst { it.startsWith("## 13. ") }
        for ((home, sentence) in sentences) {
            val repeated = spec.subList(0, at + 2) + sentence + "" + spec.subList(at + 2, spec.size)
            assertEquals(2, CopyRule.occurrences(repeated, sentence).size, sentence)
            assertNotEquals(null, problem(repeated), "\"$sentence\" repeated in §13")
            val homeAt = spec.indexOfFirst { it.startsWith(home) }
            val next = (homeAt + 1 until spec.size).first { spec[it].startsWith("#") }
            assertNotEquals(null, problem(spec.subList(0, homeAt) + spec.subList(next, spec.size)), "\"$home\" gone")
        }
    }
}
