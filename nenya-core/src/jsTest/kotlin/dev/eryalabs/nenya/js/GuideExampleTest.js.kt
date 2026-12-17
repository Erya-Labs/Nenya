package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.VendoredTestFiles
import dev.eryalabs.nenya.money.Msat
import dev.eryalabs.nenya.order.OrderFixtures
import dev.eryalabs.nenya.settlement.ReleaseFixtures
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.settlement.SettlementRejection
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The guide's functions, run as they are printed in `docs/INTEGRATING.md`. A page copies that text, so
 * the text is what has to work.
 *
 * `openKept` and `rebuildOrder`: `JsKeptMessagesTest` holds the messages and the second function in
 * Kotlin. Every message goes through JSON text on its way in, as it does when a page writes it to disk
 * and reads it back after a restart.
 *
 * `answerProposal`, `billOrder` and `releaseOrder`: one honest trade, the ways in which a counterparty
 * got the goods for nothing, or a paid order stopped, from a program that followed the guide before it
 * named these checks, and what an honest provider can do again.
 */
class GuideExampleTest {

    /**
     * The functions [names] of the one fenced block of the guide that defines the first of them. Their free
     * names are the library's exports, given to them here by name.
     */
    private fun functions(vararg names: String): dynamic {
        val source = VendoredTestFiles.text("docs/INTEGRATING.md")
            .split("```js\n").drop(1).map { it.substringBefore("```") }
            .single { "function ${names.first()}(" in it }
        val exports: List<Pair<String, dynamic>> = listOf(
            "JsEnvironment" to JsEnvironment::class.js.asDynamic(),
            "JsOrderMachine" to JsOrderMachine::class.js.asDynamic(),
            "JsPaymentRequestStore" to JsPaymentRequestStore::class.js.asDynamic(),
            "JsOrderEvent" to JsOrderEvent::class.js.asDynamic(),
            "open" to ::open.asDynamic(),
            "decodeProposal" to ::decodeProposal.asDynamic(),
            "proposalFeeSighting" to ::proposalFeeSighting.asDynamic(),
            "acceptanceFeeSighting" to ::acceptanceFeeSighting.asDynamic(),
            "openOrderFromProposal" to ::openOrderFromProposal.asDynamic(),
            "stepOrderWithStatusUpdate" to ::stepOrderWithStatusUpdate.asDynamic(),
            "stepOrderWithCommitment" to ::stepOrderWithCommitment.asDynamic(),
            "acceptPaymentRequest" to ::acceptPaymentRequest.asDynamic(),
            "stepOrder" to ::stepOrder.asDynamic(),
            "verifySettlement" to ::verifySettlement.asDynamic(),
            "buildAgreementAgainst" to ::buildAgreementAgainst.asDynamic(),
            "buildPaymentRequest" to ::buildPaymentRequest.asDynamic(),
            "buildReleaseAfterPayment" to ::buildReleaseAfterPayment.asDynamic(),
        )
        val parameters = exports.map { it.first } + (source + "\nreturn { ${names.joinToString()} };")
        val make = js("Function").apply(null, parameters.toTypedArray())
        return make.apply(null, exports.map { it.second }.toTypedArray())
    }

    private val example: dynamic = functions("openKept", "rebuildOrder")

    /** The parties' signers and the environment that seals. Every trade has the same parties. */
    private val trade = JsTradeWalkthroughTest.Trade()

    /**
     * [messages] as the text on disk. Each one is sealed again, and the copy addressed to the buyer is
     * kept: `toSelf` for the buyer's own messages. Both copies carry the same rumor, so the provider's
     * list is opened with the buyer's signer too.
     */
    private fun onDisk(messages: List<JsKeptMessagesTest.Kept>): String {
        val saved = messages.map { message ->
            val author = trade.party(message.rumor.author)
            val own = author === trade.buyer
            val peer = if (own) trade.provider else trade.buyer
            val sealed = seal(message.rumor.event, peer.key, author.signer, trade.environment)
            val copy = if (own) sealed.toSelf else sealed.toRecipient
            val entry = js("({})")
            entry.wrap = copy?.json ?: fail("the message must seal: ${sealed.reason}")
            entry.seenAt = message.seenAt.toString()
            entry
        }
        return JSON.stringify(saved.toTypedArray())
    }

    private fun opened(text: String): dynamic {
        val functions = example
        return functions.openKept(JSON.parse<dynamic>(text), trade.buyer.signer, trade.environment)
    }

    private fun rebuilt(
        messages: List<JsKeptMessagesTest.Kept>,
        providerPubkey: String,
        store: JsFlowFixtures.CrossedStore = JsFlowFixtures.CrossedStore(),
    ): JsOrder {
        val functions = example
        return functions.rebuildOrder(opened(onDisk(messages)), providerPubkey, store.seam).unsafeCast<JsOrder>()
    }

    /** The control runs it with a time after the invoices expired in place of the kept one. */
    @Test
    @JsName("the_guide_s_example_rebuilds_a_paid_order_on_both_sides")
    fun `the guide's example rebuilds a paid order on both sides`() {
        for ((who, messages) in JsKeptMessagesTest.kept(trade, JsKeptMessagesTest.NOW)) {
            assertEquals("PAID", rebuilt(messages, trade.provider.key).state, who)
        }
        for ((who, messages) in JsKeptMessagesTest.kept(trade, JsKeptMessagesTest.AFTER_EXPIRY)) {
            assertEquals("COMMITTED", rebuilt(messages, trade.provider.key).state, "$who at today's time")
        }
    }

    @Test
    @JsName("the_store_the_guide_s_example_fills_takes_the_receipt_and_refuses_a_second_bill")
    fun `the store the guide's example fills takes the receipt and refuses a second bill`() {
        JsKeptMessagesTest.checkGoingOn(::rebuilt)
    }

    /** One wrap out of six that the signer cannot open. The other five are not handed on without it. */
    @Test
    @JsName("the_guide_s_example_opens_all_kept_messages_or_none")
    fun `the guide's example opens all kept messages or none`() {
        val text = onDisk(JsKeptMessagesTest.kept(trade, JsKeptMessagesTest.NOW).getValue("the buyer"))
        assertEquals(6, opened(text).length.unsafeCast<Int>())

        val saved = JSON.parse<Array<dynamic>>(text)
        val toProvider = seal(trade.proposal.toSelf.event, trade.provider.key, trade.buyer.signer, trade.environment)
        saved[3].wrap = toProvider.toRecipient?.json
        assertNull(opened(JSON.stringify(saved)).unsafeCast<Any?>())
    }

    /**
     * The provider of a trade of its own, as a client around the guide's three functions. It seals and
     * sends what they answer and keeps its `toSelf` copies, as the text beside them says.
     */
    private inner class Shop {

        val trade = JsTradeWalkthroughTest.Trade()
        val store = JsFlowFixtures.CrossedStore()
        val id: String = trade.orderIdHex
        private val guide: dynamic = functions("answerProposal", "billOrder", "releaseOrder")

        private val client: dynamic = run {
            val own = js("({ orders: new Map() })")
            own.environment = trade.environment
            own.store = store.seam
            own.envelopeTo = { pubkey: String -> trade.envelope(trade.provider, trade.party(pubkey)) }
            own
        }

        fun order(): dynamic = client.orders.get(id)

        /** An order that this user placed with somebody, recorded before its proposal was sent. */
        fun bought(orderIdHex: String) {
            client.orders.set(orderIdHex, js("({ bought: true })"))
        }

        fun answer(proposal: JsTradeWalkthroughTest.Delivered, listing: JsListing = trade.listing): dynamic =
            guide.answerProposal(proposal.toRecipient, listing, listing.priceMsat, client)

        fun bill(orderIdHex: String = id, invoice: String = trade.providerInvoice): dynamic =
            guide.billOrder(orderIdHex, invoice, client)

        fun release(receipt: JsTradeWalkthroughTest.Delivered): dynamic =
            guide.releaseOrder(receipt.toRecipient, ReleaseFixtures.KEY_HEX, ReleaseFixtures.NONCE_HEX, client)

        /** Steps 2 and 3 for the trade's own proposal: accepted, and the file promised. */
        fun accept() {
            val acceptance = sent(answer(trade.proposal), "the acceptance").toSelf
            order().acceptance = acceptance
            order().commitment = trade.commitmentFrom(trade.provider).toSelf
        }

        /** Step 4: the bill goes out and into the store. */
        fun sendBill() {
            val stored = keepBill(bill())
            assertTrue(stored.ok, "${stored.reason} — ${stored.detail}")
        }

        /** The store's answer to the opened `toSelf` copy of [built]. */
        fun keepBill(built: dynamic): JsAcceptedRequestResult = acceptPaymentRequest(
            sent(built, "the bill").toSelf, order().proposal, order().acceptance, trade.provider.key, store.seam,
            trade.environment,
        )

        private fun sent(built: dynamic, what: String): JsTradeWalkthroughTest.Delivered {
            assertTrue(built.ok.unsafeCast<Boolean>(), "$what: ${built.reason}")
            return trade.send(built.unsafeCast<JsBuildResult>(), trade.provider, trade.buyer)
        }

        /**
         * The user buys from the trade's buyer under the trade's order id, and its store takes the bill. Answers
         * the receipt that the writer of the bill makes for it without any payment.
         */
        fun buyFromTheBuyer(): JsTradeWalkthroughTest.Delivered {
            val toSeller = trade.envelope(trade.provider, trade.buyer)
            val fromSeller = trade.envelope(trade.buyer, trade.provider)
            val bait = baitOf(trade.buyer, trade.listing.priceMsat)
            val terms = JsOrderTerms(priceMsat = trade.listing.priceMsat)
            val proposal = trade.send(
                buildProposalAgainst(bait, trade.environment, toSeller, id, terms), trade.provider, trade.buyer,
            )
            val acceptance = trade.send(
                buildAgreementAgainst(bait, trade.environment, fromSeller, proposal.toRecipient), trade.buyer, trade.provider,
            )
            val invoice = trade.invoice(JsTradeWalkthroughTest.Trade.OTHER_PREIMAGE, OrderFixtures.TERMS.split.price)
            val bill = trade.send(buildPaymentRequest(fromSeller, id, "provider", invoice), trade.buyer, trade.provider)
            val stored = acceptPaymentRequest(
                bill.toRecipient, proposal.toSelf, acceptance.toRecipient, trade.buyer.key, store.seam, trade.environment,
            )
            assertTrue(stored.ok, "${stored.reason} — ${stored.detail}")
            return trade.send(
                buildReceipt(fromSeller, id, "provider", invoice, JsTradeWalkthroughTest.Trade.OTHER_PREIMAGE),
                trade.buyer,
                trade.provider,
            )
        }

        /** An offer that [author] posts with the `d` value of the trade's own listing. */
        fun baitOf(author: JsTradeWalkthroughTest.Party, priceMsat: String): JsListing {
            val offer = buildListingOffer(
                JsAuthoredListing(
                    authorPubkey = author.key,
                    createdAtSeconds = (JsTradeWalkthroughTest.Trade.NOW - 1L).toString(),
                    dValue = trade.listing.dValue,
                    title = "Bait",
                    priceMsat = priceMsat,
                    alt = "An offer: bait",
                ),
            )
            return decodeListing(offer.event?.unsignedJson()?.value ?: fail("the bait must build: ${offer.reason}"))
                .listing ?: fail("the bait must read")
        }

        /** A proposal on [listing], by [from], under [orderIdHex] and for [priceMsat]. */
        fun proposalBy(
            from: JsTradeWalkthroughTest.Party,
            orderIdHex: String = id,
            priceMsat: String = trade.listing.priceMsat,
            feeBasisPoints: Int? = null,
            listing: JsListing = trade.listing,
        ): JsTradeWalkthroughTest.Delivered = trade.send(
            buildProposalAgainst(
                listing,
                trade.environment,
                trade.envelope(from, trade.provider),
                orderIdHex,
                JsOrderTerms(priceMsat = priceMsat, feeBasisPoints = feeBasisPoints),
                feeRecipient = if (feeBasisPoints == null) null else trade.feeRecipient.key,
            ),
            from,
            trade.provider,
        )
    }

    private fun assertRefused(reason: String, answer: dynamic, what: String) {
        assertEquals(false, answer.ok.unsafeCast<Boolean>(), what)
        assertEquals(reason, answer.reason.unsafeCast<String>(), what)
    }

    /** The control for the four cheats below. */
    @Test
    @JsName("the_guide_s_provider_sells_to_an_honest_buyer")
    fun `the guide's provider sells to an honest buyer`() {
        val shop = Shop()
        assertRefused("NOTHING_COMMITTED", shop.bill(), "a bill before the order")
        shop.accept()
        assertRefused("ALREADY_ACCEPTED", shop.answer(shop.trade.proposal), "the same message again")
        shop.sendBill()
        assertRefused("ALREADY_BILLED", shop.bill(), "a second bill")

        val unpaid = shop.trade.providerReceipt(JsTradeWalkthroughTest.Trade.OTHER_PREIMAGE)
        assertEquals(false, shop.release(unpaid).ok.unsafeCast<Boolean>(), "a preimage of another invoice")
        val paid = shop.release(shop.trade.providerReceipt(JsTradeWalkthroughTest.Trade.PROVIDER_PREIMAGE))
        assertTrue(paid.ok.unsafeCast<Boolean>(), paid.reason.unsafeCast<String?>())
    }

    /** The library builds the acceptance of either and names `PRICE`. The guide's comparison stops it. */
    @Test
    @JsName("the_guide_s_provider_gives_nothing_away_for_0_or_1_sat")
    fun `the guide's provider gives nothing away for 0 or 1 sat`() {
        val shop = Shop()
        for ((index, price) in listOf("0", "1000").withIndex()) {
            val orderIdHex = SettlementFixtures.orderHex(OrderFixtures.ORDER_INDEX + 1 + index)
            val cheat = shop.proposalBy(shop.trade.buyer, orderIdHex, price)
            assertRefused("ANOTHER_PRICE", shop.answer(cheat), price)
            assertRefused("NOTHING_COMMITTED", shop.bill(orderIdHex), price)

            val unchecked = buildAgreementAgainst(
                shop.trade.listing, shop.trade.environment, shop.trade.providerEnvelope(), cheat.toRecipient,
            )
            assertEquals(listOf("PRICE"), unchecked.checksNotPerformedHere?.toList(), price)
        }
    }

    /** A program that finds the listing by the proposal's own coordinate hands over the stranger's offer. */
    @Test
    @JsName("the_guide_s_provider_accepts_no_order_on_a_stranger_s_offer")
    fun `the guide's provider accepts no order on a stranger's offer`() {
        val shop = Shop()
        val bait = shop.baitOf(shop.trade.buyer, "1000")
        val cheat = shop.proposalBy(shop.trade.buyer, priceMsat = "1000", listing = bait)
        assertRefused("NOT_BY_OFFER_AUTHOR", shop.answer(cheat, bait), "the stranger's price is the stranger's")
        assertRefused("NOTHING_COMMITTED", shop.bill(), "no bill")
    }

    /** §8.1: a fee above the line waits for the user. */
    @Test
    @JsName("the_guide_s_provider_accepts_a_high_fee_once_the_user_confirmed_it")
    fun `the guide's provider accepts a high fee once the user confirmed it`() {
        val shop = Shop()
        val dear = shop.proposalBy(shop.trade.buyer, feeBasisPoints = 10_000)
        assertRefused("FEE_NOT_CONFIRMED", shop.answer(dear), "a fee of 100 percent")
        shop.order().feeConfirmed = true
        val answer = shop.answer(dear)
        assertTrue(answer.ok.unsafeCast<Boolean>(), answer.reason.unsafeCast<String?>())
    }

    /** Nothing was sealed, so nobody has the bill: the same invoice again, and no other one beside it. */
    @Test
    @JsName("the_guide_s_provider_bills_again_after_the_signer_declined")
    fun `the guide's provider bills again after the signer declined`() {
        val shop = Shop()
        shop.accept()
        assertTrue(shop.bill().ok.unsafeCast<Boolean>(), "built, and never sealed")
        val other = shop.trade.invoice(JsTradeWalkthroughTest.Trade.OTHER_PREIMAGE, OrderFixtures.TERMS.split.price)
        assertRefused("ANOTHER_INVOICE_IS_OUT", shop.bill(invoice = other), "two invoices for one order")
        shop.sendBill()
        assertRefused("ALREADY_BILLED", shop.bill(), "a second bill")
        val paid = shop.release(shop.trade.providerReceipt(JsTradeWalkthroughTest.Trade.PROVIDER_PREIMAGE))
        assertTrue(paid.ok.unsafeCast<Boolean>(), paid.reason.unsafeCast<String?>())
    }

    /** The store refuses the amount, as the buyer's does, and the order takes the right invoice after it. */
    @Test
    @JsName("the_guide_s_provider_bills_again_after_a_wrong_amount")
    fun `the guide's provider bills again after a wrong amount`() {
        val shop = Shop()
        shop.accept()
        val wrong = shop.trade.invoice(JsTradeWalkthroughTest.Trade.OTHER_PREIMAGE, Msat.ofMsat(1_000L))
        assertEquals("INVOICE_AMOUNT_MISMATCH", shop.keepBill(shop.bill(invoice = wrong)).reason)
        assertRefused("ANOTHER_INVOICE_IS_OUT", shop.bill(), "the record still holds the wrong one")
        js("(function (order) { delete order.invoice; })")(shop.order())
        shop.sendBill()
        val paid = shop.release(shop.trade.providerReceipt(JsTradeWalkthroughTest.Trade.PROVIDER_PREIMAGE))
        assertTrue(paid.ok.unsafeCast<Boolean>(), paid.reason.unsafeCast<String?>())
    }

    /** A receipt that comes before the store is filled, as after a restart, is early and not another bill's. */
    @Test
    @JsName("the_guide_s_provider_reads_an_early_receipt_again")
    fun `the guide's provider reads an early receipt again`() {
        val shop = Shop()
        shop.accept()
        val built = shop.bill()
        val receipt = shop.trade.providerReceipt(JsTradeWalkthroughTest.Trade.PROVIDER_PREIMAGE)
        assertRefused("NO_STORED_REQUEST", shop.release(receipt), "nothing is stored")
        assertTrue(shop.keepBill(built).ok)
        val paid = shop.release(receipt)
        assertTrue(paid.ok.unsafeCast<Boolean>(), paid.reason.unsafeCast<String?>())
    }

    /** The user bought under the id first, or sold under it first. */
    @Test
    @JsName("the_guide_s_provider_takes_an_order_id_once_whatever_its_role")
    fun `the guide's provider takes an order id once, whatever its role`() {
        val buying = Shop()
        buying.bought(buying.id)
        val receipt = buying.buyFromTheBuyer()
        assertRefused("ORDER_ID_IN_USE", buying.answer(buying.trade.proposal), "the user is the buyer there")
        assertRefused("NOTHING_COMMITTED", buying.bill(), "no bill")
        assertRefused("NOTHING_TO_RELEASE", buying.release(receipt), "no release")

        val selling = Shop()
        selling.accept()
        val second = selling.proposalBy(selling.trade.buyer)
        assertRefused("ORDER_ID_IN_USE", selling.answer(second), "the user is the provider there")
        assertEquals(selling.trade.proposal.toRecipient.idHex, selling.order().proposalIdHex.unsafeCast<String>())
    }

    /**
     * A counterparty's bill in the place of the provider's own, in a program whose record of the purchase is
     * gone: there before the provider bills, or there before the provider's own bill is stored. In a program
     * that does not look, the library refuses the release by itself.
     */
    @Test
    @JsName("the_guide_s_provider_releases_nothing_for_a_bill_the_buyer_wrote")
    fun `the guide's provider releases nothing for a bill the buyer wrote`() {
        val shop = Shop()
        val receipt = shop.buyFromTheBuyer()
        shop.accept()
        assertRefused("ORDER_STOPPED", shop.bill(), "no bill")
        assertRefused("NOTHING_TO_RELEASE", shop.release(receipt), "no release")

        val late = Shop()
        late.accept()
        assertEquals(true, late.bill().ok.unsafeCast<Boolean>(), "sent, and not yet stored")
        assertRefused("ANOTHER_BILL", late.release(late.buyFromTheBuyer()), "another bill took its place")
        assertRefused("ORDER_STOPPED", late.bill(), "and no second bill")

        val trade = shop.trade
        val counted = verifySettlement(receipt.toRecipient, shop.store.seam, trade.buyerTerms, trade.buyer.key)
        val release = trade.releaseOn(counted.settlement ?: fail("the receipt verifies: ${counted.reason}"))
        assertEquals(SettlementRejection.RELEASE_REQUEST_NOT_OWN.name, release.reason)
    }

    /** The fee recipient knows the id from its copy of the proposal (§8.7) before the buyer pays. */
    @Test
    @JsName("the_guide_s_provider_keeps_a_paid_order_when_the_fee_recipient_reuses_its_id")
    fun `the guide's provider keeps a paid order when the fee recipient reuses its id`() {
        val shop = Shop()
        shop.accept()
        shop.sendBill()
        assertRefused("ORDER_ID_IN_USE", shop.answer(shop.proposalBy(shop.trade.feeRecipient)), "the copy's id")
        val paid = shop.release(shop.trade.providerReceipt(JsTradeWalkthroughTest.Trade.PROVIDER_PREIMAGE))
        assertTrue(paid.ok.unsafeCast<Boolean>(), paid.reason.unsafeCast<String?>())
    }
}
