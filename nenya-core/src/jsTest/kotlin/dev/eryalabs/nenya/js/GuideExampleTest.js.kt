package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.VendoredTestFiles
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The guide's `rebuildOrder`, run as it is printed in `docs/INTEGRATING.md`. A page copies that text, so
 * the text is what has to work. `JsKeptMessagesTest` holds the messages and the same function in Kotlin.
 */
class GuideExampleTest {

    /** The one fenced block of the guide that defines the function. */
    private val source: String = VendoredTestFiles.text("docs/INTEGRATING.md")
        .split("```js\n").drop(1).map { it.substringBefore("```") }
        .single { "function rebuildOrder(" in it }

    /** The example as a function. Its free names are the library's exports, given to it here by name. */
    private val rebuildOrder: dynamic = run {
        val exports: List<Pair<String, dynamic>> = listOf(
            "JsEnvironment" to JsEnvironment::class.js.asDynamic(),
            "JsOrderMachine" to JsOrderMachine::class.js.asDynamic(),
            "JsPaymentRequestStore" to JsPaymentRequestStore::class.js.asDynamic(),
            "JsOrderEvent" to JsOrderEvent::class.js.asDynamic(),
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
        val parameters = exports.map { it.first } + (source + "\nreturn rebuildOrder;")
        val make = js("Function").apply(null, parameters.toTypedArray())
        make.apply(null, exports.map { it.second }.toTypedArray())
    }

    private fun stateOf(messages: List<JsKeptMessagesTest.Kept>, providerPubkey: String): String {
        val kept = messages.map { message ->
            val entry = js("({})")
            entry.rumor = message.rumor
            entry.seenAt = message.seenAt.toString()
            entry
        }.toTypedArray()
        val rebuild = rebuildOrder
        return rebuild(kept, providerPubkey).unsafeCast<JsOrder>().state
    }

    /** The control runs it with a time after the invoices expired in place of the kept one. */
    @Test
    @JsName("the_guide_s_example_rebuilds_a_paid_order_on_both_sides")
    fun `the guide's example rebuilds a paid order on both sides`() {
        val trade = JsTradeWalkthroughTest.Trade()
        for ((who, messages) in JsKeptMessagesTest.kept(trade, JsKeptMessagesTest.NOW)) {
            assertEquals("PAID", stateOf(messages, trade.provider.key), who)
        }
        for ((who, messages) in JsKeptMessagesTest.kept(trade, JsKeptMessagesTest.AFTER_EXPIRY)) {
            assertEquals("COMMITTED", stateOf(messages, trade.provider.key), "$who at today's time")
        }
    }
}
