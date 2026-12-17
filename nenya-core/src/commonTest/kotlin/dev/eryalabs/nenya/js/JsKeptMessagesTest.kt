package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.order.OrderFixtures
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.settlement.SettlementRejection
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The guide's section on keeping messages (§17): an order rebuilt from kept messages, each judged at the
 * time it was first seen on this device, is the order it was.
 *
 * [rebuilt] is the guide's `rebuildOrder` in Kotlin, so that both targets run it. `GuideExampleTest` runs
 * the guide's own text over the same messages on JavaScript.
 */
class JsKeptMessagesTest {

    /** One kept message: what `open` answered, and the kept time. */
    internal class Kept(val rumor: JsRumor, val seenAt: Long)

    internal companion object {

        const val NOW: Long = JsTradeWalkthroughTest.Trade.NOW

        /** A second after every invoice of the trade expired. */
        const val AFTER_EXPIRY: Long =
            NOW - SettlementFixtures.INVOICE_AGE_SECONDS + SettlementFixtures.INVOICE_EXPIRY_SECONDS + 1

        /**
         * One trade paid in the app, as each side keeps it: its own messages from their `toSelf` copy, the
         * other side's as received. The buyer keeps the fee's request too, which the provider never sees.
         */
        fun kept(trade: JsTradeWalkthroughTest.Trade, seenAt: Long): Map<String, List<Kept>> {
            val receipt = trade.providerReceipt(JsTradeWalkthroughTest.Trade.PROVIDER_PREIMAGE)
            return mapOf(
                "the buyer" to listOfNotNull(
                    trade.proposal.toSelf,
                    trade.acceptance.toRecipient,
                    trade.commitment.toRecipient,
                    trade.providerRequest.toRecipient,
                    trade.feeRequest?.toRecipient,
                    receipt.toSelf,
                ),
                "the provider" to listOf(
                    trade.proposal.toRecipient,
                    trade.acceptance.toSelf,
                    trade.commitment.toSelf,
                    trade.providerRequest.toSelf,
                    receipt.toRecipient,
                ),
            ).mapValues { (_, rumors) -> rumors.map { Kept(it, seenAt) } }
        }

        /**
         * What a program does with the store that [rebuild] filled, after a restart. Both sides were
         * closed with the bill accepted and nothing paid: the buyer's true receipt then counts, and a
         * second bill is refused. An order rebuilt as paid still takes the fee's receipt, and the
         * provider can still build the release.
         */
        fun checkGoingOn(rebuild: (List<Kept>, String, JsFlowFixtures.CrossedStore) -> JsOrder) {
            val trade = JsTradeWalkthroughTest.Trade()
            val second = trade.send(
                buildPaymentRequest(
                    trade.providerEnvelope(),
                    trade.orderIdHex,
                    Payee.PROVIDER.token,
                    trade.invoice(JsTradeWalkthroughTest.Trade.OTHER_PREIMAGE, OrderFixtures.TERMS.split.price),
                ),
                trade.provider,
                trade.buyer,
            )
            for ((who, messages) in kept(trade, NOW)) {
                val isBuyer = who == "the buyer"
                val store = JsFlowFixtures.CrossedStore()
                assertEquals("PROPOSED", rebuild(messages.take(1), trade.provider.key, store).state, who)

                val order = rebuild(messages.dropLast(1), trade.provider.key, store)
                assertEquals(if (isBuyer) "AWAITING_PAYMENT" else "COMMITTED", order.state, who)

                val refused = acceptPaymentRequest(
                    if (isBuyer) second.toRecipient else second.toSelf,
                    messages[0].rumor,
                    messages[1].rumor,
                    trade.provider.key,
                    store.seam,
                    trade.environment,
                    order = order,
                )
                assertEquals(SettlementRejection.REQUEST_ALREADY_STORED.name, refused.reason, who)

                val receipt = verifySettlement(messages.last().rumor, store.seam, trade.buyerTerms, trade.buyer.key)
                val settlement = receipt.settlement ?: fail("$who: the true receipt must verify: ${receipt.reason}")
                val proven = JsOrderEvent(type = "receipts_verified", settlements = arrayOf(settlement))
                assertEquals("PAID", trade.step(order, proven).state, who)
            }

            val store = JsFlowFixtures.CrossedStore()
            val atProvider = kept(trade, NOW).getValue("the provider")
            assertEquals("PAID", rebuild(atProvider, trade.provider.key, store).state)
            val again = verifySettlement(atProvider.last().rumor, store.seam, trade.providerTerms, trade.buyer.key)
            val release = trade.releaseOn(again.settlement ?: fail("the receipt must verify again: ${again.reason}"))
            assertTrue(release.ok, "${release.reason} — ${release.detail}")

            val buyerStore = JsFlowFixtures.CrossedStore()
            val paid = rebuild(kept(trade, NOW).getValue("the buyer"), trade.provider.key, buyerStore)
            assertTrue(paid.feeOpen)
            val fee = verifyFeeReceipt(
                trade.feeReceipt().toSelf,
                buyerStore.seam,
                paid,
                arrayOf(trade.proposalSighting, trade.acceptanceSighting, trade.feeRequestSighting),
            )
            val settlement = fee.settlement ?: fail("the fee's receipt must verify: ${fee.reason}")
            assertEquals(false, recordFeeReceipt(paid, settlement).order?.feeOpen)
        }
    }

    private val refusals = mutableListOf<String?>()

    private fun rebuilt(
        kept: List<Kept>,
        providerPubkey: String,
        store: JsFlowFixtures.CrossedStore = JsFlowFixtures.CrossedStore(),
    ): JsOrder {
        var now = 0L
        val environment = JsEnvironment(nowSeconds = { now.toString() })
        val machine = JsOrderMachine(environment)

        val proposal = kept[0].rumor
        var order = openOrderFromProposal(machine, proposal).order ?: fail("the order must open")
        if (kept.size == 1) return order
        val acceptance = kept[1].rumor
        val read = decodeProposal(proposal).proposal ?: fail("the kept proposal must read")
        val points = arrayOf(
            assertNotNull(proposalFeeSighting(proposal).sighting),
            assertNotNull(acceptanceFeeSighting(acceptance).sighting),
        )

        for (message in kept.drop(1)) {
            now = message.seenAt
            val rumor = message.rumor
            val step = when {
                rumor.messageType == "STATUS_UPDATE" ->
                    stepOrderWithStatusUpdate(machine, order, proposal, rumor, providerPubkey)

                rumor.messageType == "DELIVERY_COMMITMENT" ->
                    stepOrderWithCommitment(machine, order, proposal, rumor, providerPubkey)

                rumor.messageType == "PAYMENT_REQUEST" -> {
                    val answer = acceptPaymentRequest(
                        rumor, proposal, acceptance, providerPubkey, store.seam, environment, points, order,
                    )
                    refusals += answer.reason
                    val requests = Payee.entries.mapNotNull { store.find(order.idHex, it.token) }
                    stepOrder(
                        machine,
                        order,
                        JsOrderEvent(type = "payment_requests_received", requests = requests.toTypedArray()),
                    )
                }

                else -> verifySettlement(rumor, store.seam, read.terms, read.buyer).settlement?.let {
                    stepOrder(machine, order, JsOrderEvent(type = "receipts_verified", settlements = arrayOf(it)))
                }
            }
            if (step?.ok == true) order = step.order ?: fail("an advanced outcome carries its order")
        }
        return order
    }

    /**
     * Both sides of one trade, with and without the fee's request. The control judges the same messages at
     * a time after the invoices expired, as a program does that keeps no times: the provider's request is
     * refused, and the order that was paid is back at `committed`, ready to ask for a second payment.
     */
    @Test
    @JsName("both_sides_rebuild_a_paid_order_at_the_kept_times_after_its_bill_expired")
    fun `both sides rebuild a paid order at the kept times after its bill expired`() {
        for (answers in listOf(true, false)) {
            val trade = JsTradeWalkthroughTest.Trade(answers = answers)
            for ((who, messages) in kept(trade, seenAt = NOW)) {
                refusals.clear()
                assertEquals("PAID", rebuilt(messages, trade.provider.key).state, "$who, fee request: $answers")
                assertEquals(emptyList(), refusals.filterNotNull())
            }
            for ((who, messages) in kept(trade, seenAt = AFTER_EXPIRY)) {
                refusals.clear()
                assertEquals("COMMITTED", rebuilt(messages, trade.provider.key).state, "$who at today's time")
                assertEquals(setOf<String?>(SettlementRejection.INVOICE_EXPIRED.name), refusals.toSet(), who)
            }
        }
    }

    @Test
    @JsName("the_store_of_a_rebuilt_order_takes_the_receipt_and_refuses_a_second_bill")
    fun `the store of a rebuilt order takes the receipt and refuses a second bill`() {
        checkGoingOn(::rebuilt)
    }
}
