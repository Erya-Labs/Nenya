package dev.eryalabs.nenya.settlement

import dev.eryalabs.nenya.order.Section11
import dev.eryalabs.nenya.settlement.FeeRecipientCopyRuleTest.CopyRule
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * Revision `1.18`'s text: what a buyer's `paid` waits for, whose receipts count, which of two bills
 * with one payment hash is refused, what a message with another fee term does, what happens to a
 * message after it is accepted, and what a provider compares before it accepts, bills and releases.
 *
 * Each sentence is held to its home section, stated exactly once in the whole document, through
 * [CopyRule.occurrences], as [FeeNotEnforcedRuleTest] holds revision `1.15`'s.
 */
class PaidOrderRulesTest {

    /** Each sentence with the heading prefix of the section it belongs to. */
    private val sentences: List<Pair<String, String>> = listOf(
        "### 7.1 " to "An accepted message keeps counting.",
        "### 7.1 " to "An implementation MUST keep the accepted messages that its orders' states rest on.",
        "### 7.1 " to "With each one it MUST keep the time at which it first saw the message, and the order in " +
            "which the messages were accepted.",
        "### 7.1 " to "It MUST judge a message at the time it first saw it, also one that it can accept only later.",
        "### 7.1 " to "A state rebuilt from kept messages MUST be computed in that order and at those times, not at " +
            "the time of the rebuild: an invoice that was live when it was first seen (§9.2 check 5) still counts " +
            "after it has expired.",
        "### 7.1 " to "A client MUST NOT use disappearing messages for an order.",
        "### 7.4 " to "An order id belongs to the first `type=1` that used it.",
        "### 7.4 " to "An implementation MUST reject a `type=1` whose order id any other order of its user already " +
            "uses, whether the user is the buyer or the provider there, whoever sealed the new one, and also when " +
            "the other order has ended.",
        "### 7.4 " to "The same rumor received again is not a second `type=1`.",
        "#### 7.5 " to "A request (`30404`) is ordered on by its author alone: a `type=1` that names one and whose " +
            "seal (`kind:13`) `pubkey` is not the request's author MUST be rejected.",
        "#### 7.5 " to "An implementation MUST NOT propose or accept an order whose `deliver_by` has passed (§4.6).",
        "#### 7.6 " to "Before accepting, an implementation MUST compare it with the price the provider asks for: " +
            "the price of its offer, of the bid it made on the request, or of a counter-offer it agreed to.",
        "#### 7.6 " to "It MUST NOT accept a different price, `0` included, unless the provider was shown that " +
            "price and agreed to it.",
        "### 8.4 " to "A message that diverges at any point MUST be rejected and changes no state of the order, and " +
            "the divergence MUST be surfaced to the user as a terms mismatch, not as a transient error.",
        "### 8.4 " to "Before the provider is paid, the user MAY cancel (§11.2).",
        "### 8.4 " to "A message from the fee recipient never ends the provider's order, and no diverging message " +
            "ends an order that is `paid`, with a fee or without one.",
        "### 8.5 " to "A fee receipt is accepted while the order is `awaiting_payment`, `paid`, `released` or " +
            "`settled` (§9.2 check 6).",
        "### 8.5 " to "Where the order became `paid` from `committed` without one (§8.8), it is accepted once while " +
            "the order is `paid`, `released` or `settled`.",
        "### 8.5 " to "It then moves no state, and the buyer can still pay the fee.",
        "### 8.6 " to "Where it is the fee recipient's, the fee can no longer be paid through that order, the " +
            "provider's payment is unaffected, and an implementation SHOULD NOT go on asking the buyer for the fee.",
        "### 8.6 " to "Where a fee request and a provider request on one order have invoices with the same payment " +
            "hash (Appendix C), the fee request is the one that MUST be rejected, whichever arrived first.",
        "### 8.6 " to "A fee request that was accepted before the provider's arrived MUST give way to it and counts " +
            "as never accepted, unless a fee receipt for it was recorded: then the provider's request MUST be " +
            "rejected.",
        "### 8.6 " to "Where the `type=2` already stored for that order id is not its own request for that order, " +
            "the provider MUST stop the order: it MUST NOT send a request, and MUST NOT release a deliverable " +
            "for it.",
        "### 8.8 " to "A verified payment to the provider ends it: the order becomes `paid` from `committed` (§9.2, " +
            "§11.2).",
        "### 9.2 " to "A receipt counts only when its seal (§7.2) is the order's buyer's: the key that the order's " +
            "`type=1` is attributed to.",
        "### 9.2 " to "A receipt sealed by any other key, the provider's and the fee recipient's included, MUST be " +
            "rejected.",
        "### 9.2 " to "An implementation that does not know the buyer of an order MUST NOT count a receipt for it: " +
            "one whose sender was compared with nobody may be the payee's own.",
        "### 9.2 " to "The receipt itself is sealed by the buyer, as every receipt is.",
        "### 9.2 " to "A buyer's order becomes `paid` when the receipt for its `payee=provider` payment request is " +
            "verified, whether the order is `awaiting_payment` or still `committed` (§8.8).",
        "### 9.2 " to "A fee receipt is verified and recorded separately, before or after that.",
        "### 9.2 " to "An order MUST NOT be kept from `paid` by a fee payment request that is missing, or by a fee " +
            "receipt that is missing or fails a check.",
        "### 9.2 " to "That request MUST be one the provider sealed itself: a receipt for a request that any " +
            "other key sealed, the buyer's included, releases nothing.",
        "### 11.3 " to "Nothing a fee recipient sends, or fails to send, keeps an order from `paid` once the buyer's " +
            "payment to the provider is verified, and nothing it sends ends an order.",
        "## 17. " to "takes an order id once (§7.4), takes an order on a request from its author alone and no order " +
            "whose `deliver_by` has passed (§7.5), and compares the price before it accepts (§7.6);",
        "## 17. " to "stops an order of its own whose stored payment request is not its own (§8.6);",
        "## 17. " to "releases only on a receipt for a payment request that it sealed itself (§9.2);",
        "## 18. " to "a `type=1` under an order id that the user already bought under, and one under an order id " +
            "that the user already sold under, each also after that order has ended (§7.4);",
        "## 18. " to "an acceptance of a price the provider does not ask for, with `0` as a named case (§7.6);",
        "## Appendix B" to "A later revision MUST NOT rely on it once programs that implement this document are in use.",
    )

    /** Sentences these rules replaced, which the document must not state anywhere any more. */
    private val replaced: List<String> = listOf(
        "It MUST abort the order",
        "MUST abort the order",
        "does not pass `committed` without the fee request",
        "the sealing key MUST be the fee recipient's (§8.7)",
        "SHOULD show that the fee is still open",
        "the time at which it first accepted",
        "at the times it first accepted them",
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

    @JsName("the_document_states_none_of_the_sentences_these_rules_replaced")
    @Test
    fun `the document states none of the sentences these rules replaced`() {
        for (sentence in replaced) {
            assertEquals(emptyList(), CopyRule.occurrences(spec, sentence), sentence)
        }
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
