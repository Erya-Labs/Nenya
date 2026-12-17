package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.VendoredTestFiles
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

/**
 * The guide's `openKept` and `rebuildOrder`, run as they are printed in `docs/INTEGRATING.md`. A page
 * copies that text, so the text is what has to work. `JsKeptMessagesTest` holds the messages and the
 * second function in Kotlin. Every message goes through JSON text on its way in, as it does when a page
 * writes it to disk and reads it back after a restart.
 */
class GuideExampleTest {

    /** The one fenced block of the guide that defines the functions. */
    private val source: String = VendoredTestFiles.text("docs/INTEGRATING.md")
        .split("```js\n").drop(1).map { it.substringBefore("```") }
        .single { "function rebuildOrder(" in it }

    /** The example's two functions. Its free names are the library's exports, given to it here by name. */
    private val example: dynamic = run {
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
        )
        val parameters = exports.map { it.first } + (source + "\nreturn { openKept, rebuildOrder };")
        val make = js("Function").apply(null, parameters.toTypedArray())
        make.apply(null, exports.map { it.second }.toTypedArray())
    }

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
}
