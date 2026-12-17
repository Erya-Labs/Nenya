package dev.eryalabs.nenya.settlement

import dev.eryalabs.nenya.order.OrderEvent
import dev.eryalabs.nenya.order.OrderFixtures
import dev.eryalabs.nenya.order.OrderOutcome
import dev.eryalabs.nenya.order.OrderState
import dev.eryalabs.nenya.order.TransitionRejection
import dev.eryalabs.nenya.payment.Payee
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * §9.2, revision `1.18`: a receipt counts only when its seal is the order's buyer's.
 *
 * The payee makes the invoice, so it holds the preimage before anybody pays and can write a receipt
 * that passes all six numbered checks. Each forged receipt here does pass them, through plain
 * `Settlement.verify` with no buyer named, which is the negative control: what refuses it is the
 * question about the sender and nothing else.
 *
 * An order can be opened in two ways. From the buyer's `type=1` it knows its buyer and asks the question
 * itself. From typed values it knows none, and takes only a receipt of which the question was asked when
 * it was verified.
 */
class ReceiptSenderTest {

    private val index = OrderFixtures.ORDER_INDEX
    private val buyer = SettlementFixtures.buyer(index)
    private val messages = OrderFixtures.messages(index, stream = 0)
    private val machine = OrderFixtures.machineBeforeDeadlines()

    /** Every key of the order but the buyer's, and one that is in no role. */
    private val others = listOf(
        "the provider" to SettlementFixtures.provider(index),
        "the fee recipient" to SettlementFixtures.feeRecipient(index),
        "a stranger" to SettlementFixtures.stranger(index),
    )

    private fun receipt(payee: Payee, author: String): PaymentReceipt =
        PaymentReceipt.decode(messages.receiptRumor(payee, author))

    private fun verify(receipt: PaymentReceipt, buyer: String?): Settlement =
        Settlement.verify(receipt, messages.store, OrderFixtures.TERMS.split, buyer)

    @JsName("a_receipt_the_provider_sealed_itself_is_refused_when_the_buyer_is_named")
    @Test
    fun `a receipt the provider sealed itself is refused when the buyer is named`() {
        for ((who, author) in others) {
            val forged = receipt(Payee.PROVIDER, author)
            val unasked = assertIs<Settlement.Evidenced>(verify(forged, buyer = null), "$who: passes the six checks")
            assertEquals(author, unasked.sender, "$who: and the settlement says who sealed it")
            assertFalse(unasked.buyerChecked, "$who: and that nobody compared it")

            val refused = assertFailsWith<SettlementException>(who) { verify(forged, buyer) }
            assertEquals(SettlementRejection.RECEIPT_NOT_FROM_BUYER, refused.reason, who)
            assertNull(refused.tag, "the seal is no tag")
            assertTrue(author !in refused.message.orEmpty(), "§12 item 2: the refusal names no key")
        }
    }

    /** The buyer's own receipt, with its key in either case (§4.3). */
    @JsName("the_buyer_s_own_receipt_evidences_when_the_buyer_is_named")
    @Test
    fun `the buyer's own receipt evidences when the buyer is named`() {
        for (named in listOf(buyer, buyer.uppercase())) {
            val settlement = assertIs<Settlement.Evidenced>(verify(receipt(Payee.PROVIDER, buyer), named))
            assertEquals(buyer, settlement.sender)
            assertTrue(settlement.buyerChecked)
            assertEquals(emptySet(), settlement.checksNotPerformedHere)
        }
    }

    /** The sender is asked about first, so a forged receipt is named as one whatever else is wrong with it. */
    @JsName("the_sender_is_asked_about_before_the_stored_request")
    @Test
    fun `the sender is asked about before the stored request`() {
        val refused = assertFailsWith<SettlementException> {
            Settlement.verify(
                receipt(Payee.PROVIDER, SettlementFixtures.provider(index)),
                PaymentRequestStore.inMemory(),
                OrderFixtures.TERMS.split,
                buyer,
            )
        }
        assertEquals(SettlementRejection.RECEIPT_NOT_FROM_BUYER, refused.reason)
    }

    /** The fee door reads the buyer off the order, so nothing has to be named. */
    @JsName("a_fee_receipt_the_fee_recipient_sealed_itself_is_refused_at_the_fee_door")
    @Test
    fun `a fee receipt the fee recipient sealed itself is refused at the fee door`() {
        val order = OrderFixtures.orders().getValue(OrderState.AWAITING_PAYMENT)
        assertEquals(buyer, order.buyer, "the order was opened from the buyer's `type=1`")
        fun check(author: String) =
            Settlement.verifyFeeReceipt(receipt(Payee.FEE, author), messages.store, order, messages.earlierPoints)

        for ((who, author) in others) {
            val refused = assertFailsWith<SettlementException>(who) { check(author) }
            assertEquals(SettlementRejection.RECEIPT_NOT_FROM_BUYER, refused.reason, who)
        }
        val own = assertIs<Settlement.Evidenced>(check(buyer), "and the buyer's evidences")
        assertTrue(own.buyerChecked, "the order named its buyer")
    }

    /** The order asks again, so a caller that never named the buyer still cannot move it. */
    @JsName("an_order_refuses_evidence_its_buyer_did_not_seal")
    @Test
    fun `an order refuses evidence its buyer did not seal`() {
        val awaiting = OrderFixtures.orders().getValue(OrderState.AWAITING_PAYMENT)
        for ((who, author) in others) {
            val refused = OrderFixtures.refusal(
                machine,
                awaiting,
                OrderEvent.ReceiptsVerified(setOf(OrderFixtures.receiptSealedBy(author))),
            )
            assertEquals(TransitionRejection.RECEIPT_NOT_FROM_BUYER, refused.reason, who)
            assertEquals(OrderState.AWAITING_PAYMENT, refused.order.state, who)
        }
    }

    /**
     * Both ways of opening an order, in both states a payment is counted in. The receipt nobody asked
     * about is refused where no buyer is known, the provider's forgery and the buyer's own alike; with the
     * buyer named the buyer's own counts, and the forgery evidences nothing to offer. The order opened from
     * the buyer's `type=1` compares the seal itself, so there the buyer's own counts unasked.
     */
    @JsName("an_order_that_knows_no_buyer_refuses_a_receipt_whose_sender_nobody_compared")
    @Test
    fun `an order that knows no buyer refuses a receipt whose sender nobody compared`() {
        val typed = OrderFixtures.typedOrders()
        assertEquals(setOf(OrderState.COMMITTED, OrderState.AWAITING_PAYMENT), typed.keys)
        for ((state, order) in typed) {
            assertNull(order.buyer, "$state: typed values name no buyer")
            for (author in listOf(SettlementFixtures.provider(index), buyer)) {
                val unasked = OrderFixtures.receiptSealedBy(author)
                assertFalse(unasked.buyerChecked)
                val refused = OrderFixtures.refusal(machine, order, OrderEvent.ReceiptsVerified(setOf(unasked)))
                assertEquals(TransitionRejection.RECEIPT_SENDER_NOT_CHECKED, refused.reason, "$state")
                assertEquals(state, refused.order.state)
            }
            val asked = assertIs<Settlement.Evidenced>(verify(receipt(Payee.PROVIDER, buyer), buyer))
            assertEquals(
                OrderState.PAID,
                OrderFixtures.advanced(machine, order, OrderEvent.ReceiptsVerified(setOf(asked))).state,
                "$state: with the buyer named the same receipt counts",
            )

            val known = OrderFixtures.orders().getValue(state)
            assertEquals(buyer, known.buyer, "$state: the `type=1` names it")
            val unasked = OrderEvent.ReceiptsVerified(setOf(OrderFixtures.receiptSealedBy(buyer)))
            assertEquals(OrderState.PAID, OrderFixtures.advanced(machine, known, unasked).state)
        }
    }

    /** The same for the fee's receipt, recorded on its own and offered beside the provider's. */
    @JsName("a_fee_receipt_whose_sender_nobody_compared_is_not_recorded_on_an_order_that_knows_no_buyer")
    @Test
    fun `a fee receipt whose sender nobody compared is not recorded on an order that knows no buyer`() {
        val order = OrderFixtures.typedOrders().getValue(OrderState.AWAITING_PAYMENT)
        fun check(author: String, named: String?) = Settlement.verifyFeeReceipt(
            receipt(Payee.FEE, author),
            messages.store,
            order,
            messages.earlierPoints,
            named,
        )
        for (author in listOf(SettlementFixtures.feeRecipient(index), buyer)) {
            val unasked = assertIs<Settlement.Evidenced>(check(author, named = null))
            assertFalse(unasked.buyerChecked)
            val refused = assertIs<OrderOutcome.Refused>(machine.recordFeeReceipt(order, unasked))
            assertEquals(TransitionRejection.RECEIPT_SENDER_NOT_CHECKED, refused.reason)

            val provider = assertIs<Settlement.Evidenced>(verify(receipt(Payee.PROVIDER, buyer), buyer))
            val paid = OrderFixtures.advanced(machine, order, OrderEvent.ReceiptsVerified(setOf(provider, unasked)))
            assertEquals(OrderState.PAID, paid.state, "the provider's still counts")
            assertTrue(paid.feeOpen, "and the fee's is left out")
        }
        val asked = assertIs<Settlement.Evidenced>(check(buyer, named = buyer))
        val recorded = assertIs<OrderOutcome.Advanced>(machine.recordFeeReceipt(order, asked))
        assertTrue(recorded.order.feeReceiptVerified, "with the buyer named it is recorded")
    }
}
