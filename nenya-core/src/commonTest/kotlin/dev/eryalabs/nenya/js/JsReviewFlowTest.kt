package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.channel.AttributedRumor
import dev.eryalabs.nenya.order.OrderFixtures
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.review.ReviewFixtures
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.seam.FakeSecp256k1Ops
import dev.eryalabs.nenya.seam.SeamFixtures
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * `docs/INTEGRATING.md`'s `## Reviews` steps, walked through the crossed entry points alone, as a page
 * would: the rows ride the acceptance and the bill through the existing builders' `extraTags`, every
 * check answers `valid`, both reviews verify, and the score counts them in their own modes.
 *
 * Signing is `FakeCrypto`'s, standing in for the user's signer and for the review key's local secret;
 * the verifier is `FakeSecp256k1Ops`, crossed as a page supplies one.
 */
class JsReviewFlowTest {

    private val f = ReviewFixtures
    private val m = OrderFixtures.messages(OrderFixtures.ORDER_INDEX, stream = 0)
    private val buyer: String = m.proposal.buyer
    private val provider: String = SettlementFixtures.provider(OrderFixtures.ORDER_INDEX)
    private val proposal = JsRumor(m.proposalRumor)
    private val verifying: JsEnvironment = JsFlowFixtures.crossedEnvironment(secp = FakeSecp256k1Ops())
    private val createdAt: String = SettlementFixtures.CREATED_AT.toString()

    /** A built event, signed by its own `pubkey` unless told otherwise, as JSON. */
    private fun signed(build: JsBuildResult, by: String? = null): String {
        val event = build.event?.event ?: fail("the build was refused as ${build.reason}: ${build.detail}")
        return f.signed(event, by ?: event.pubkey.lowercase())
    }

    /** A built rumor as `open` would hand it back, sealed by [sealedBy]. */
    private fun opened(build: JsBuildResult, sealedBy: String): JsRumor {
        val event = build.event?.event ?: fail("the build was refused as ${build.reason}: ${build.detail}")
        return JsRumor(AttributedRumor.attribute(sealedBy, CheckedEvent.checkEventId(EventId.of(event).toHex(), event)))
    }

    @Test
    @JsName("the_guides_review_steps_run_end_to_end_through_the_crossed_entry_points")
    fun `the guide's review steps run end to end through the crossed entry points`() {
        val decoded = decodeProposal(proposal).proposal ?: fail("the proposal must decode")
        val orderId = decoded.orderIdHex

        // Step 1: the provider's acceptance carries Q, its backup and its salt.
        val backupQ = FakeCrypto.encrypt(FakeCrypto.conversationKey(provider, provider), "q secret")
        val rows = reviewKeyTags(f.sellerReviewKey, backupQ, f.sellerSalt, provider, buyer).rows
            ?: fail("the acceptance rows must build")
        val acceptance = opened(
            buildStatusUpdate(
                JsRumorEnvelope(provider, createdAt, arrayOf(arrayOf(buyer)), extraTags = rows),
                orderId,
                "accepted",
                decoded.itemCoordinate,
                decoded.terms,
                decoded.feeRecipient,
            ),
            provider,
        )
        assertTrue(checkAcceptance(proposal, acceptance, provider).accepted, "the rows are not terms (§7.6)")

        // Step 2: the buyer reads them and sends its type=7.
        val keys = readReviewKeyTags(acceptance, provider, buyer)
        assertEquals("carried", keys.kind)
        val q = keys.reviewKey ?: fail("Q is carried")
        val providerSalt = keys.salt ?: fail("the salt is carried")
        val orderStatement = signed(buildOrderStatement(buyer, q, providerSalt, provider))
        val backupR = FakeCrypto.encrypt(FakeCrypto.conversationKey(buyer, buyer), "r secret")
        val type7 = opened(
            buildReviewStatementMessage(
                JsRumorEnvelope(buyer, createdAt, arrayOf(arrayOf(provider))),
                orderId,
                f.buyerReviewKey,
                backupR,
                f.buyerSalt,
                orderStatement,
            ),
            buyer,
        )

        // Step 3: the provider checks it.
        val check = checkReviewStatementMessage(type7, proposal, provider, f.sellerReviewKey, f.sellerSalt, verifying)
        assertEquals("valid", check.kind, "${check.reason} ${check.detail}")
        val r = check.buyerReviewKey ?: fail("R is valid")
        val buyerSalt = check.buyerSalt ?: fail("the buyer's salt is valid")

        // Step 4: the bill statement rides the provider's type=2.
        val invoice = m.requests.getValue(Payee.PROVIDER).invoice.text
        val billJson = signed(buildBillStatement(provider, invoice, r, buyerSalt, buyer))
        val billStatement = checkStatement(billJson, verifying).statement ?: fail("the signed bill statement verifies")
        val billRow = reviewStatementTag(billStatement).rows ?: fail("the bill row must build")
        val request = opened(
            buildPaymentRequest(
                JsRumorEnvelope(provider, createdAt, arrayOf(arrayOf(buyer)), extraTags = billRow),
                orderId,
                "provider",
                invoice,
            ),
            provider,
        )

        // Step 5: the buyer checks the bill before paying.
        val bill = checkBillStatement(request, proposal, acceptance, provider, f.buyerReviewKey, f.buyerSalt, verifying)
        assertEquals("valid", bill.kind, "${bill.reason} ${bill.detail}")
        val sellerStatement = bill.statement ?: fail("the bill statement is valid")

        // Steps 6 and 7: an anonymous review of the provider and a named review of the buyer.
        val now = f.NOW.toString()
        val preimageHex = SeamFixtures.lowerHex(OrderFixtures.preimage(OrderFixtures.ORDER_INDEX, 0).bytes())
        val ofProvider = signed(
            buildReview(sellerStatement, "ANONYMOUS", 5, "early", now, preimageHex = preimageHex, forbidden = arrayOf(orderId)),
        )
        val buyerStatement = check.statement ?: fail("the order statement is valid")
        val ofBuyer = signed(buildReview(buyerStatement, "NAMED", 4, "", now, authorPubkey = provider, salt = f.sellerSalt))
        val anonymous = decodeReview(ofProvider, verifying).review ?: fail("the review of the provider verifies")
        assertEquals(listOf("ANONYMOUS", "SELLER", provider, f.buyerReviewKey), listOf(anonymous.mode, anonymous.role, anonymous.subject, anonymous.author))
        val named = decodeReview(ofBuyer, verifying).review ?: fail("the review of the buyer verifies")
        assertEquals(listOf("NAMED", "BUYER", buyer, provider), listOf(named.mode, named.role, named.subject, named.author))
        assertEquals(reviewCreatedAt(now).createdAtSeconds, anonymous.createdAtSeconds)

        // Step 9: each counts in its own mode.
        val providerScore = scoreReviews(provider, arrayOf(ofProvider, ofBuyer), environment = verifying)
        assertEquals(listOf(0, 1, 1), listOf(providerScore.named.total.count, providerScore.anonymous.total.count, providerScore.anonymous.asSeller.points))
        val buyerScore = scoreReviews(buyer, arrayOf(ofProvider, ofBuyer), environment = verifying)
        assertEquals(listOf(1, 1, 0), listOf(buyerScore.named.total.count, buyerScore.named.asBuyer.points, buyerScore.anonymous.total.count))

        // Step 8: a withdrawal by the same key hides the review.
        val withdrawal = signed(buildReviewWithdrawal(provider, f.buyerReviewKey, (f.NOW + 86_400L).toString(), anonymous.createdAtSeconds))
        assertEquals("withdrawn", decodeReview(withdrawal, verifying).kind)
        assertEquals(0, scoreReviews(provider, arrayOf(ofProvider, withdrawal), environment = verifying).anonymous.total.count)

        // Step 10: each party's own copy gives its key, backup and salt back.
        val providerOwn = readReviewKeyTags(acceptance, provider, buyer)
        assertEquals(listOf(f.sellerReviewKey, backupQ, f.sellerSalt), listOf(providerOwn.reviewKey, providerOwn.backup, providerOwn.salt))
        val buyerOwn = readReviewKeyTags(type7, provider, buyer)
        assertEquals(listOf(f.buyerReviewKey, backupR, f.buyerSalt), listOf(buyerOwn.reviewKey, buyerOwn.backup, buyerOwn.salt))
    }
}
