package dev.eryalabs.nenya.order

import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.payment.PaymentException
import dev.eryalabs.nenya.payment.PaymentRejection
import dev.eryalabs.nenya.seam.FakeClock
import dev.eryalabs.nenya.seam.OrderId
import dev.eryalabs.nenya.settlement.AcceptedPaymentRequest
import dev.eryalabs.nenya.settlement.PaymentReceipt
import dev.eryalabs.nenya.settlement.PaymentRequest
import dev.eryalabs.nenya.settlement.PaymentRequestStore
import dev.eryalabs.nenya.settlement.Settlement
import dev.eryalabs.nenya.settlement.SettlementException
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.settlement.SettlementRejection
import dev.eryalabs.nenya.tag.NenyaKind
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * §8.8, §9.2 and §11.2, revision `1.18`: a verified payment to the provider makes an order `paid` from
 * `committed` too, and nothing else does.
 *
 * A fee-bearing order waits in `committed` for the fee's request. A buyer's new device and the
 * provider's own copy may never see that request, so an order the provider was paid for stayed
 * `committed`, where a cancellation or the clock could still end it. The wait is for the time before
 * any payment, and this file holds both of its ends: the payment that ends it, and everything near that
 * payment which does not.
 */
class CommittedToPaidTest {

    private val index = OrderFixtures.ORDER_INDEX
    private val machine = OrderFixtures.machineBeforeDeadlines()
    private val committed = OrderFixtures.orders().getValue(OrderState.COMMITTED)
    private val providerReceipt = OrderFixtures.receipt(Payee.PROVIDER)
    private val feeReceipt = OrderFixtures.receipt(Payee.FEE)

    private fun verified(vararg receipts: Settlement.Evidenced): OrderEvent =
        OrderEvent.ReceiptsVerified(receipts.toSet())

    private fun paid(): Order = OrderFixtures.advanced(machine, committed, verified(providerReceipt))

    /** [event] is refused for [expected] by [order], which is handed back as it was. */
    private fun assertStays(expected: TransitionRejection, event: OrderEvent, what: String, order: Order = committed) {
        val refusal = OrderFixtures.refusal(machine, order, event)
        assertEquals(expected, refusal.reason, what)
        assertSame(order, refusal.order, what)
    }

    @JsName("a_verified_payment_to_the_provider_makes_a_committed_order_paid")
    @Test
    fun `a verified payment to the provider makes a committed order paid`() {
        assertTrue(committed.terms.split.feePayeeRequired, "the order still waits for a fee request")
        val paid = paid()
        assertEquals(OrderState.PAID, paid.state)
        assertEquals(providerReceipt.payment.paymentHash, paid.providerPaymentHash)
        assertEquals(OrderFixtures.BEFORE_DEADLINES, paid.paidAt)
        assertEquals(providerReceipt.checksPerformed, paid.paymentChecksPerformed)
        assertEquals(emptySet(), paid.paymentChecksNotPerformedHere)
        assertTrue(paid.feeOpen, "and no fee receipt has come")

        val released = OrderFixtures.advanced(
            machine,
            paid,
            OrderEvent.DeliverableReleased(OrderFixtures.matchingRelease(), Party.PROVIDER),
        )
        val settled = OrderFixtures.advanced(machine, released, OrderEvent.DeliveryVerified(OrderFixtures.evidence()))
        assertEquals(OrderState.SETTLED, settled.state, "the rest of the order is as from `awaiting_payment`")

        val feeless = OrderFixtures.orders(OrderFixtures.absentFeeTerms).getValue(OrderState.COMMITTED)
        val order = OrderFixtures.advanced(machine, feeless, verified(providerReceipt))
        assertEquals(OrderState.PAID, order.state, "an order without a fee takes the same step")
        assertFalse(order.feeOpen)
    }

    @JsName("nothing_but_the_verified_payment_to_the_provider_leads_from_committed_to_paid")
    @Test
    fun `nothing but the verified payment to the provider leads from committed to paid`() {
        assertStays(
            TransitionRejection.PAYMENT_REQUESTS_INCOMPLETE,
            OrderEvent.PaymentRequestsReceived(setOf(OrderFixtures.chain().request(Payee.PROVIDER))),
            "the provider's accepted request, with no receipt",
        )
        assertStays(TransitionRejection.RECEIPTS_INCOMPLETE, verified(), "no receipt at all")
        assertStays(TransitionRejection.RECEIPTS_INCOMPLETE, verified(feeReceipt), "the fee's receipt alone")
        val recorded = assertIs<OrderOutcome.Refused>(machine.recordFeeReceipt(committed, feeReceipt))
        assertEquals(TransitionRejection.WRONG_STATE_FOR_EVENT, recorded.reason, "nor is it recorded there (§8.5)")
        assertStays(
            TransitionRejection.RECEIPT_FOR_ANOTHER_ORDER,
            verified(OrderFixtures.receipt(Payee.PROVIDER, index = OrderFixtures.OTHER_ORDER_INDEX)),
            "another order's proof",
        )
        for (author in listOf(
            SettlementFixtures.provider(index),
            SettlementFixtures.feeRecipient(index),
            SettlementFixtures.stranger(index),
        )) {
            assertStays(
                TransitionRejection.RECEIPT_NOT_FROM_BUYER,
                verified(OrderFixtures.receiptSealedBy(author)),
                "a proof by somebody else than the buyer",
            )
        }
        assertStays(
            TransitionRejection.STATUS_UPDATE_DECIDES_NOTHING,
            OrderEvent.StatusUpdate(OrderState.PAID, Party.PROVIDER),
            "the provider saying it was paid",
        )
        assertEquals(OrderState.PAID, paid().state, "and the one thing that does lead there")
    }

    /**
     * A request from a key that is not the provider's reaches a store only under an acceptance somebody
     * resolved wrongly. The receipt for it is the buyer's own and right in every check, and the order is
     * what knows better: from `committed` it was never handed the request to compare.
     */
    @JsName("a_payment_of_a_stranger_s_bill_does_not_count_as_the_provider_s")
    @Test
    fun `a payment of a stranger's bill does not count as the provider's`() {
        val bill = OrderFixtures.providerRequestUnderAStranger()
        val held = object : PaymentRequestStore {
            override fun store(accepted: AcceptedPaymentRequest): AcceptedPaymentRequest = accepted
            override fun find(order: OrderId, payee: Payee): AcceptedPaymentRequest? =
                bill.takeIf { order == bill.order && payee == bill.payee }
        }
        val messages = OrderFixtures.messages(index, stream = 0)
        val settled = assertIs<Settlement.Evidenced>(
            Settlement.verify(
                messages.receipt(Payee.PROVIDER),
                held,
                OrderFixtures.TERMS.split,
                SettlementFixtures.buyer(index),
            ),
        )
        assertEquals(SettlementFixtures.stranger(index), settled.requestSealedBy)
        for (state in listOf(OrderState.COMMITTED, OrderState.AWAITING_PAYMENT)) {
            assertStays(
                TransitionRejection.PROVIDER_REQUEST_NOT_FROM_PROVIDER,
                verified(settled),
                "a stranger's bill at $state",
                OrderFixtures.orders().getValue(state),
            )
        }
        assertEquals(committed.provider, providerReceipt.requestSealedBy, "the provider's own names its key")
    }

    /**
     * The evidence itself: with no accepted request, with a bill for another amount or with the proof of
     * another payment there is none to offer, whatever state the order is in.
     */
    @JsName("no_evidence_exists_without_an_accepted_bill_for_exactly_the_price")
    @Test
    fun `no evidence exists without an accepted bill for exactly the price`() {
        val messages = OrderFixtures.messages(index, stream = 0)
        val receipt = messages.receipt(Payee.PROVIDER)
        val buyer = SettlementFixtures.buyer(index)
        val split = OrderFixtures.TERMS.split

        val empty = PaymentRequestStore.inMemory()
        assertEquals(
            SettlementRejection.NO_STORED_REQUEST,
            assertFailsWith<SettlementException> { Settlement.verify(receipt, empty, split, buyer) }.reason,
            "no bill was accepted",
        )
        for (wrong in listOf(-1L, 1L)) {
            val padded = PaymentRequest.decode(
                messages.paddedRequestRumor(Payee.PROVIDER, OrderFixtures.PRICE.millisatoshis + wrong),
                split,
            )
            val refused = assertFailsWith<SettlementException> {
                AcceptedPaymentRequest.accept(padded, messages.accepted, empty, FakeClock(SettlementFixtures.ACCEPTED_AT))
            }
            assertEquals(SettlementRejection.INVOICE_AMOUNT_MISMATCH, refused.reason, "a bill $wrong msat off")
            assertNull(empty.find(OrderFixtures.ORDER_ID, Payee.PROVIDER), "is not stored")

            // The same bill in a store that holds it under other terms: the receipt path asks again.
            assertEquals(
                SettlementRejection.INVOICE_AMOUNT_MISMATCH,
                assertFailsWith<SettlementException> {
                    Settlement.verify(
                        receipt,
                        messages.store,
                        SettlementFixtures.split(priceMsat = OrderFixtures.PRICE.millisatoshis + wrong),
                        buyer,
                    )
                }.reason,
                "a payment $wrong msat off this order's price",
            )
        }
        val otherProof = PaymentReceipt.decode(
            SettlementFixtures.boundSealedBy(
                buyer,
                SettlementFixtures.receiptTags(
                    index = index,
                    payment = SettlementFixtures.paymentTag(
                        OrderFixtures.chain().requestInvoice(Payee.PROVIDER),
                        OrderFixtures.preimageHex(index, stream = 1),
                    ),
                ),
                NenyaKind.RECEIPT,
            ),
        )
        assertEquals(
            PaymentRejection.PREIMAGE_MISMATCH,
            assertFailsWith<PaymentException> { Settlement.verify(otherProof, messages.store, split, buyer) }.reason,
            "the proof of another payment",
        )
    }

    /** A free order shows no payment, so it goes through `awaiting_payment` as before. */
    @JsName("a_free_order_does_not_become_paid_from_committed")
    @Test
    fun `a free order does not become paid from committed`() {
        val free = OrderFixtures.orders(OrderFixtures.freeTerms())
        val waiting = free.getValue(OrderState.COMMITTED)
        assertStays(TransitionRejection.WRONG_STATE_FOR_EVENT, verified(), "with no receipt", waiting)
        assertStays(TransitionRejection.RECEIPT_NOT_REQUIRED, verified(providerReceipt), "with one", waiting)
        assertEquals(
            OrderState.PAID,
            OrderFixtures.advanced(machine, free.getValue(OrderState.AWAITING_PAYMENT), verified()).state,
        )
    }

    /** The control runs the same events on the waiting order, which each of them ends. */
    @JsName("after_the_payment_a_cancellation_and_the_clock_change_nothing")
    @Test
    fun `after the payment a cancellation and the clock change nothing`() {
        val paid = paid()
        for (party in listOf(Party.BUYER, Party.PROVIDER)) {
            val cancel = OrderEvent.StatusUpdate(OrderState.CANCELLED, party)
            assertStays(TransitionRejection.CANCELLATION_TOO_LATE, cancel, "the $party cancels a paid order", paid)
            assertEquals(OrderState.CANCELLED, OrderFixtures.advanced(machine, committed, cancel).state, "control")
        }
        val late = OrderMachine(FakeClock(OrderFixtures.EXPIRATION))
        val refusal = OrderFixtures.refusal(late, paid, OrderEvent.ClockChecked)
        assertEquals(TransitionRejection.DEADLINE_NOT_PASSED, refusal.reason, "`expiration` is not a paid order's")
        assertSame(paid, refusal.order)
        assertEquals(OrderState.EXPIRED, OrderFixtures.advanced(late, committed, OrderEvent.ClockChecked).state, "control")
    }

    /**
     * §8.5: the fee can be paid late. The fee's request is accepted into the store once, and its receipt
     * recorded, in every state the order can be in by then, and neither moves the state.
     */
    @JsName("a_fee_request_and_a_fee_receipt_after_the_payment_are_accepted_and_move_no_state")
    @Test
    fun `a fee request and a fee receipt after the payment are accepted and move no state`() {
        val chain = OrderFixtures.chain()
        val messages = OrderFixtures.messages(index, stream = 0)
        val clock = FakeClock(SettlementFixtures.ACCEPTED_AT)
        val paid = paid()
        val released = OrderFixtures.advanced(
            machine,
            paid,
            OrderEvent.DeliverableReleased(OrderFixtures.matchingRelease(), Party.PROVIDER),
        )
        val settled = OrderFixtures.advanced(machine, released, OrderEvent.DeliveryVerified(OrderFixtures.evidence()))

        for (order in listOf(paid, released, settled)) {
            val store = PaymentRequestStore.inMemory()
            fun accept(payee: Payee) = AcceptedPaymentRequest.accept(
                chain.paymentRequest(payee),
                chain.accepted,
                store,
                clock,
                chain.signedPoints(),
                order,
            )
            val requests = setOf(accept(Payee.PROVIDER), accept(Payee.FEE))
            assertNotNull(store.find(chain.accepted.order, Payee.FEE), "the late fee request is accepted")
            assertEquals(
                SettlementRejection.REQUEST_ALREADY_STORED,
                assertFailsWith<SettlementException> { accept(Payee.FEE) }.reason,
                "once",
            )
            assertStays(
                if (order.state.isTerminal) {
                    TransitionRejection.STATE_IS_TERMINAL
                } else {
                    TransitionRejection.WRONG_STATE_FOR_EVENT
                },
                OrderEvent.PaymentRequestsReceived(requests),
                "and moves no state from ${order.state}",
                order,
            )

            val receipt = assertIs<Settlement.Evidenced>(
                Settlement.verifyFeeReceipt(messages.receipt(Payee.FEE), store, order, messages.earlierPoints),
            )
            val after = when (val outcome = machine.recordFeeReceipt(order, receipt)) {
                is OrderOutcome.Advanced -> outcome.order
                is OrderOutcome.Refused -> fail("${order.state}: ${outcome.reason} — ${outcome.detail}")
            }
            assertEquals(order.state, after.state)
            assertTrue(order.feeOpen && !after.feeOpen, "the late fee is recorded")
        }
    }
}
