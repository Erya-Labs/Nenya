package dev.eryalabs.nenya.order

import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.settlement.Settlement
import dev.eryalabs.nenya.settlement.SettlementFixtures
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * §9.2 and §11.2, revision `1.18`: a buyer's order becomes `paid` on the provider's receipt, and the
 * fee receipt is recorded separately, before or after that, by [OrderMachine.recordFeeReceipt].
 *
 * Until `1.18` `paid` waited for both, so a fee recipient whose invoice nobody could pay kept a buyer
 * that had paid the provider in `awaiting_payment`. Here the fee's receipt is missing, late, early,
 * for the wrong order, from the wrong sender or for the provider's payment, and none of it holds or
 * undoes the provider's.
 */
class FeeReceiptRecordTest {

    private val machine = OrderFixtures.machineBeforeDeadlines()
    private val orders = OrderFixtures.orders()
    private val awaiting = orders.getValue(OrderState.AWAITING_PAYMENT)
    private val providerReceipt = OrderFixtures.receipt(Payee.PROVIDER)
    private val feeReceipt = OrderFixtures.receipt(Payee.FEE)

    private fun recorded(order: Order, receipt: Settlement.Evidenced = feeReceipt): Order =
        when (val outcome = machine.recordFeeReceipt(order, receipt)) {
            is OrderOutcome.Advanced -> outcome.order
            is OrderOutcome.Refused -> fail("${order.state} must record it: ${outcome.reason} — ${outcome.detail}")
        }

    private fun refused(order: Order, receipt: Settlement.Evidenced = feeReceipt): OrderOutcome.Refused {
        val outcome = assertIs<OrderOutcome.Refused>(machine.recordFeeReceipt(order, receipt), "at ${order.state}")
        assertSame(order, outcome.order, "a refusal hands the same order back")
        return outcome
    }

    /** [awaiting] moved by the provider's receipt alone, then released and settled, no fee receipt anywhere. */
    private fun unpaidFeeChain(): List<Order> {
        val paid = OrderFixtures.advanced(machine, awaiting, OrderEvent.ReceiptsVerified(setOf(providerReceipt)))
        val released = OrderFixtures.advanced(
            machine,
            paid,
            OrderEvent.DeliverableReleased(OrderFixtures.matchingRelease(), Party.PROVIDER),
        )
        val settled = OrderFixtures.advanced(machine, released, OrderEvent.DeliveryVerified(OrderFixtures.evidence()))
        return listOf(paid, released, settled)
    }

    @JsName("the_provider_s_receipt_alone_reaches_paid_and_the_fee_receipt_is_recorded_after_it")
    @Test
    fun `the provider's receipt alone reaches paid and the fee receipt is recorded after it`() {
        assertTrue(awaiting.feeOpen, "the fee is owed and nothing is recorded")
        val chain = unpaidFeeChain()
        assertEquals(listOf(OrderState.PAID, OrderState.RELEASED, OrderState.SETTLED), chain.map { it.state })

        for (order in chain) {
            assertTrue(order.feeOpen, "${order.state}: the fee is still open")
            assertFalse(order.feeReceiptVerified)
            assertEquals(providerReceipt.payment.paymentHash, order.providerPaymentHash)
            assertNull(order.feePaymentHash)
            assertEquals(emptySet(), order.paymentChecksNotPerformedHere, "${order.state}: every check the provider's receipt has")

            val after = recorded(order)
            assertEquals(order.state, after.state, "recording moves nothing")
            assertTrue(after.feeReceiptVerified)
            assertFalse(after.feeOpen)
            assertEquals(feeReceipt.payment.paymentHash, after.feePaymentHash)
            assertEquals(order.paidAt, after.paidAt)
            assertEquals(order.releasedAt, after.releasedAt)
            assertEquals(order.commitment, after.commitment)
            assertEquals(order.paymentChecksPerformed, after.paymentChecksPerformed)
            assertFalse(feeReceipt.payment.paymentHash.toHex() in after.toString(), "§12: no payment hash is printed")
            assertFalse(providerReceipt.payment.paymentHash.toHex() in after.toString())
        }
    }

    @JsName("a_fee_receipt_recorded_first_stays_recorded_when_the_order_reaches_paid")
    @Test
    fun `a fee receipt recorded first stays recorded when the order reaches paid`() {
        val early = recorded(awaiting)
        assertEquals(OrderState.AWAITING_PAYMENT, early.state, "the fee alone moves nothing")
        assertFalse(early.feeOpen)
        for (set in listOf(emptySet(), setOf(feeReceipt))) {
            assertEquals(
                TransitionRejection.RECEIPTS_INCOMPLETE,
                OrderFixtures.refusal(machine, early, OrderEvent.ReceiptsVerified(set)).reason,
                "the provider's receipt is what is missing",
            )
        }

        val paid = OrderFixtures.advanced(machine, early, OrderEvent.ReceiptsVerified(setOf(providerReceipt)))
        assertEquals(OrderState.PAID, paid.state)
        assertTrue(paid.feeReceiptVerified, "what was recorded stays recorded")
        assertFalse(paid.feeOpen)
    }

    @JsName("both_receipts_in_one_set_reach_paid_with_the_fee_recorded_and_recording_again_changes_nothing")
    @Test
    fun `both receipts in one set reach paid with the fee recorded, and recording again changes nothing`() {
        val paid = OrderFixtures.advanced(machine, awaiting, OrderEvent.ReceiptsVerified(OrderFixtures.bothReceipts()))
        assertTrue(paid.feeReceiptVerified)
        assertFalse(paid.feeOpen)
        val again = recorded(paid, OrderFixtures.receipt(Payee.FEE, stream = 1))
        assertEquals(paid.feePaymentHash, again.feePaymentHash)
        assertEquals(OrderState.PAID, again.state)
    }

    /**
     * The fee's receipt is the fee recipient's to spoil, so nothing about it refuses a set that holds
     * the provider's. The order is `paid`, the spoiled receipt is left out, and a good one still counts.
     */
    @JsName("a_fee_receipt_that_would_not_be_recorded_never_refuses_the_provider_s_beside_it")
    @Test
    fun `a fee receipt that would not be recorded never refuses the provider's beside it`() {
        val spoiled = listOf(
            OrderFixtures.receipt(Payee.FEE, index = OrderFixtures.OTHER_ORDER_INDEX),
            OrderFixtures.receiptSealedBy(SettlementFixtures.feeRecipient(OrderFixtures.ORDER_INDEX), Payee.FEE),
            OrderFixtures.receiptThroughVerify(Payee.FEE),
            OrderFixtures.receipt(Payee.FEE, stream = OrderFixtures.PROVIDERS_PAYMENT),
        )
        val alone = OrderFixtures.advanced(machine, awaiting, OrderEvent.ReceiptsVerified(setOf(providerReceipt)))
        for (fee in spoiled) {
            refused(awaiting.takeUnless { fee === spoiled.last() } ?: alone, fee)
            val paid = OrderFixtures.advanced(machine, awaiting, OrderEvent.ReceiptsVerified(setOf(providerReceipt, fee)))
            assertEquals(OrderState.PAID, paid.state)
            assertTrue(paid.feeOpen, "and it is not recorded")
            assertEquals(alone.paymentChecksPerformed, paid.paymentChecksPerformed, "nor are its checks")
            assertEquals(emptySet(), paid.paymentChecksNotPerformedHere)
            assertEquals(providerReceipt.payment.paymentHash, paid.providerPaymentHash)
            assertFalse(recorded(paid).feeOpen, "a good one still counts")
        }

        val both = OrderFixtures.advanced(
            machine,
            awaiting,
            OrderEvent.ReceiptsVerified(spoiled.toSet() + providerReceipt + feeReceipt),
        )
        assertTrue(both.feeReceiptVerified, "a good one among them is recorded")
        assertEquals(feeReceipt.payment.paymentHash, both.feePaymentHash)
    }

    /**
     * §8.6's one payment for two, both ways round. Recorded after the provider's it is refused.
     * Recorded before, it does not hold the provider's receipt back, and then counts as no fee.
     */
    @JsName("the_provider_s_own_payment_never_counts_as_the_fee_and_never_holds_paid_back")
    @Test
    fun `the provider's own payment never counts as the fee and never holds paid back`() {
        val same = OrderFixtures.receipt(Payee.FEE, stream = OrderFixtures.PROVIDERS_PAYMENT)
        assertEquals(providerReceipt.payment.paymentHash, same.payment.paymentHash, "one payment, claimed twice")

        for (order in unpaidFeeChain()) {
            val refusal = refused(order, same)
            assertEquals(TransitionRejection.RECEIPT_PAYMENT_DUPLICATED, refusal.reason)
            assertTrue(refusal.order.feeOpen)
        }

        val paid = OrderFixtures.advanced(
            machine,
            recorded(awaiting, same),
            OrderEvent.ReceiptsVerified(setOf(providerReceipt)),
        )
        assertEquals(OrderState.PAID, paid.state, "the provider was paid")
        assertFalse(paid.feeReceiptVerified, "and that payment is not the fee's")
        assertTrue(paid.feeOpen)
    }

    @JsName("a_fee_receipt_is_recorded_in_no_state_but_the_four_that_have_reached_awaiting_payment")
    @Test
    fun `a fee receipt is recorded in no state but the four that have reached awaiting_payment`() {
        val recording =
            setOf(OrderState.AWAITING_PAYMENT, OrderState.PAID, OrderState.RELEASED, OrderState.SETTLED)
        for ((state, order) in orders) {
            if (state in recording) {
                assertEquals(state, recorded(order).state)
            } else {
                assertEquals(TransitionRejection.WRONG_STATE_FOR_EVENT, refused(order).reason, "at $state")
                assertFalse(order.feeOpen, "$state: there is no fee to show as open")
            }
        }
        assertEquals(OrderState.entries.toSet(), orders.keys, "every state was asked")
    }

    @JsName("a_receipt_that_is_not_this_order_s_fee_from_its_buyer_is_not_recorded")
    @Test
    fun `a receipt that is not this order's fee from its buyer is not recorded`() {
        val paid = unpaidFeeChain().first()
        val feeRecipient = SettlementFixtures.feeRecipient(OrderFixtures.ORDER_INDEX)
        for ((expected, receipt) in listOf(
            TransitionRejection.RECEIPT_FOR_ANOTHER_ORDER to
                OrderFixtures.receipt(Payee.FEE, index = OrderFixtures.OTHER_ORDER_INDEX),
            TransitionRejection.RECEIPT_NOT_FROM_BUYER to OrderFixtures.receiptSealedBy(feeRecipient, Payee.FEE),
            TransitionRejection.RECEIPT_NOT_REQUIRED to providerReceipt,
        )) {
            for (order in listOf(awaiting, paid)) {
                assertEquals(expected, refused(order, receipt).reason, "at ${order.state}")
            }
        }

        val skipped = assertIs<OrderOutcome.Refused.ChecksNotPerformed>(
            refused(paid, OrderFixtures.receiptThroughVerify(Payee.FEE)),
        )
        assertEquals(TransitionRejection.PAYMENT_CHECKS_NOT_PERFORMED, skipped.reason)
        assertEquals(OrderFixtures.CHECK_SIX_UNPERFORMED, skipped.missing)
    }

    /** A free order and an order whose fee computes to zero behave as before and have no fee to show. */
    @JsName("an_order_that_owes_no_fee_is_never_open_and_records_none")
    @Test
    fun `an order that owes no fee is never open and records none`() {
        for (terms in listOf(OrderFixtures.freeTerms(), OrderFixtures.zeroFeeTerms, OrderFixtures.absentFeeTerms)) {
            for ((state, order) in OrderFixtures.orders(terms)) {
                assertFalse(order.feeOpen, "$state")
                assertFalse(order.feeReceiptVerified, "$state")
            }
            val paid = OrderFixtures.orders(terms).getValue(OrderState.PAID)
            assertEquals(TransitionRejection.RECEIPT_NOT_REQUIRED, refused(paid).reason)
        }
        val free = OrderFixtures.orders(OrderFixtures.freeTerms()).getValue(OrderState.AWAITING_PAYMENT)
        val paid = OrderFixtures.advanced(machine, free, OrderEvent.ReceiptsVerified(emptySet()))
        assertEquals(OrderState.PAID, paid.state, "a free order still needs no receipt")
        assertNull(paid.providerPaymentHash)
    }
}
