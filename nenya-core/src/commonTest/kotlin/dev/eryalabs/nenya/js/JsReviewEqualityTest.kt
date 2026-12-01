package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.channel.AttributedRumor
import dev.eryalabs.nenya.channel.ChannelException
import dev.eryalabs.nenya.channel.ChannelFixtures
import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.channel.OrderStatusMessage
import dev.eryalabs.nenya.channel.ProposalFixtures
import dev.eryalabs.nenya.channel.ReviewStatementMessage
import dev.eryalabs.nenya.channel.RumorBuild
import dev.eryalabs.nenya.channel.RumorEnvelope
import dev.eryalabs.nenya.channel.RumorWriter
import dev.eryalabs.nenya.order.OrderFixtures
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.payment.PaymentException
import dev.eryalabs.nenya.payment.Preimage
import dev.eryalabs.nenya.review.AcceptanceKeys
import dev.eryalabs.nenya.review.BillStatementCheck
import dev.eryalabs.nenya.review.Review
import dev.eryalabs.nenya.review.ReviewBuild
import dev.eryalabs.nenya.review.ReviewChecks
import dev.eryalabs.nenya.review.ReviewDecode
import dev.eryalabs.nenya.review.ReviewFixtures
import dev.eryalabs.nenya.review.ReviewRejection
import dev.eryalabs.nenya.review.ReviewRows
import dev.eryalabs.nenya.review.ReviewRowsBuild
import dev.eryalabs.nenya.review.ReviewScore
import dev.eryalabs.nenya.review.ReviewStatement
import dev.eryalabs.nenya.review.ReviewStatementCheck
import dev.eryalabs.nenya.review.ReviewStatements
import dev.eryalabs.nenya.review.ReviewWriter
import dev.eryalabs.nenya.review.ScoreTally
import dev.eryalabs.nenya.review.StatementBuild
import dev.eryalabs.nenya.review.StatementCheck
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.seam.FakeSecp256k1Ops
import dev.eryalabs.nenya.seam.SeamFixtures
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.settlement.Bolt11Invoice
import dev.eryalabs.nenya.settlement.Bolt11Reference
import dev.eryalabs.nenya.settlement.PaymentRequest
import dev.eryalabs.nenya.settlement.SettlementException
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.tag.PubkeyRef
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.SignedEvent
import dev.eryalabs.nenya.wire.SignedEventCheck
import dev.eryalabs.nenya.wire.WireEvent
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * §19's sixteen entry points crossed, each answer compared field for field with the Kotlin call it
 * translates, over the same inputs.
 *
 * Every key is a `FakeKey`, every salt is SHA-256 over a label, every preimage is `PaymentFixtures`',
 * and every signature is `FakeCrypto`'s over the id `EventId.of` computed, so nothing here is typed
 * out. The verifier on both sides is `FakeSecp256k1Ops`, crossed through the functions a page supplies.
 */
class JsReviewEqualityTest {

    private val f = ReviewFixtures

    /** The order the channel cases run on: proposal, acceptance and the provider's bill. */
    private val m = OrderFixtures.messages(OrderFixtures.ORDER_INDEX, stream = 0)
    private val buyer: String = m.proposal.buyer
    private val provider: String = SettlementFixtures.provider(OrderFixtures.ORDER_INDEX)
    private val bill: PaymentRequest = m.requests.getValue(Payee.PROVIDER)
    private val invoice: String = bill.invoice.text
    private val paymentHash = Bolt11Invoice.parse(bill.invoice).paymentHash

    /** A backup ciphertext the fake signer computes, never typed. */
    private val backup: String = FakeCrypto.encrypt(FakeCrypto.conversationKey(buyer, buyer), "review key secret")

    /** The page's environment with a verifier that agrees with `FakeCrypto`, and one with none. */
    private fun verifying(): JsEnvironment = JsFlowFixtures.crossedEnvironment(secp = FakeSecp256k1Ops())
    private val silent: JsEnvironment = JsEnvironment()

    private fun unsigned(event: WireEvent): String = EventJson.writeUnsigned(event, EventId.of(event))

    // ------------------------------------------------------------------------------- the trade

    /** The buyer's order statement for this order, signed by [signer]. */
    private fun orderStatementJson(signer: String = buyer): String =
        f.orderJson(f.sellerReviewKey, f.sellerSalt, provider, signer)

    /** The provider's bill statement for this order's invoice, signed by [signer]. */
    private fun billStatementJson(signer: String = provider, hash: dev.eryalabs.nenya.payment.PaymentHash = paymentHash): String =
        f.billJson(hash, f.buyerReviewKey, f.buyerSalt, buyer, signer)

    /** The buyer's `type=7`, sealed by [sealedBy]. */
    private fun type7(sealedBy: String = buyer, statement: String = orderStatementJson()): AttributedRumor.Bound {
        val build = RumorWriter.reviewStatement(
            RumorEnvelope(sealedBy, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider))),
            m.proposal.order,
            f.buyerReviewKey,
            backup,
            f.buyerSalt,
            statement,
        )
        val event = (build as? RumorBuild.Built)?.event ?: fail("the type=7 must build: $build")
        return assertIs(AttributedRumor.attribute(sealedBy, CheckedEvent.checkEventId(EventId.of(event).toHex(), event)))
    }

    /** The provider's `type=2` carrying [statements] as `review_statement` rows. */
    private fun type2(statements: List<String>): AttributedRumor.Bound {
        val tags = SettlementFixtures.requestTags(
            index = OrderFixtures.ORDER_INDEX,
            payment = SettlementFixtures.requestPaymentTag(invoice),
            payeeTag = SettlementFixtures.payeeTag(Payee.PROVIDER, OrderFixtures.ORDER_INDEX),
        )
        for (statement in statements) tags += listOf(ChannelTags.REVIEW_STATEMENT, statement)
        return SettlementFixtures.boundSealedBy(provider, tags)
    }

    /** The provider's acceptance with [extra] rows after §7.6's own. */
    private fun acceptance(extra: List<List<String>>): AttributedRumor.Bound =
        ProposalFixtures.bound(ProposalFixtures.acceptanceTags(m.proposalTags, OrderFixtures.ORDER_INDEX) + extra, OrderFixtures.ORDER_INDEX + 1)

    // ------------------------------------------------------------------------------- comparisons

    private fun assertSameStatement(kotlin: ReviewStatement, crossed: JsReviewStatement?, what: String) {
        assertNotNull(crossed, "$what: a statement crosses")
        assertEquals(kotlin.type.name, crossed.type, what)
        assertEquals(kotlin.role.name, crossed.role, what)
        assertEquals(kotlin.signer, crossed.signer, what)
        assertEquals(kotlin.reviewKey, crossed.reviewKey, what)
        assertEquals(kotlin.counterparty, crossed.counterparty, what)
        assertEquals(kotlin.paymentHash?.toHex(), crossed.paymentHashHex, what)
        assertEquals(kotlin.id.toHex(), crossed.idHex, what)
        assertEquals(kotlin.toJson(), crossed.json, what)
    }

    private fun assertSameBuild(kotlin: StatementBuild, crossed: JsBuildResult, what: String) = when (kotlin) {
        is StatementBuild.Built -> {
            assertTrue(crossed.ok, "$what: ${crossed.reason} ${crossed.detail}")
            assertEquals("built", crossed.kind, what)
            assertEquals(unsigned(kotlin.event), crossed.event?.unsignedJson()?.value, what)
        }
        is StatementBuild.Refused -> assertRefused(crossed, kotlin.reason.name, "ReviewRejection", kotlin.detail, what)
    }

    private fun assertSameBuild(kotlin: ReviewBuild, crossed: JsBuildResult, what: String) = when (kotlin) {
        is ReviewBuild.Built -> {
            assertTrue(crossed.ok, "$what: ${crossed.reason} ${crossed.detail}")
            assertEquals(unsigned(kotlin.event), crossed.event?.unsignedJson()?.value, what)
        }
        is ReviewBuild.Refused -> assertRefused(crossed, kotlin.reason.name, "ReviewRejection", kotlin.detail, what)
    }

    private fun assertRefused(crossed: JsBuildResult, reason: String, vocabulary: String, detail: String?, what: String) {
        assertFalse(crossed.ok, "$what must be refused")
        assertEquals("refused", crossed.kind, what)
        assertNull(crossed.event, what)
        assertEquals(reason, crossed.reason, what)
        assertEquals(vocabulary, crossed.reasonVocabulary, what)
        if (detail != null) assertEquals(detail, crossed.detail, what)
    }

    private fun assertSameReview(kotlin: Review, crossed: JsReview?, what: String) {
        assertNotNull(crossed, "$what: a review crosses")
        assertEquals(kotlin.id.toHex(), crossed.idHex, what)
        assertEquals(kotlin.subject, crossed.subject, what)
        assertEquals(kotlin.author, crossed.author, what)
        assertEquals(kotlin.mode.name, crossed.mode, what)
        assertEquals(kotlin.role.name, crossed.role, what)
        assertEquals(kotlin.stars, crossed.stars, what)
        assertEquals(kotlin.reviewKey, crossed.reviewKey, what)
        assertEquals(kotlin.createdAt.toString(), crossed.createdAtSeconds, what)
        assertEquals(kotlin.content, crossed.content, what)
    }

    private fun assertSameTally(kotlin: ScoreTally, crossed: JsScoreTally, what: String) {
        assertEquals(
            listOf(kotlin.count, kotlin.points, kotlin.good, kotlin.okay, kotlin.bad),
            listOf(crossed.count, crossed.points, crossed.good, crossed.okay, crossed.bad),
            what,
        )
    }

    private fun assertSameScore(kotlin: ReviewScore, crossed: JsReviewScore, what: String) {
        for ((mode, pair) in listOf("named" to (kotlin.named to crossed.named), "anonymous" to (kotlin.anonymous to crossed.anonymous))) {
            assertSameTally(pair.first.total, pair.second.total, "$what: $mode total")
            assertSameTally(pair.first.asSeller, pair.second.asSeller, "$what: $mode as seller")
            assertSameTally(pair.first.asBuyer, pair.second.asBuyer, "$what: $mode as buyer")
        }
        assertEquals(kotlin.counted.size, crossed.counted.size, "$what: counted")
        for ((index, review) in kotlin.counted.withIndex()) assertSameReview(review, crossed.counted[index], "$what: counted $index")
        assertEquals(kotlin.notChecked, crossed.notChecked, "$what: not checked")
    }

    // ------------------------------------------------------------------------------- the tests

    @Test
    @JsName("verify_signed_event_crosses_each_of_signed_event_verifys_three_answers")
    fun `verifySignedEvent crosses each of SignedEvent's three answers`() {
        val good = orderStatementJson()
        val forged = f.signed(f.built(ReviewStatements.order(buyer, f.sellerReviewKey, f.sellerSalt, provider)), by = provider)
        val unsignedText = unsigned(f.built(ReviewStatements.order(buyer, f.sellerReviewKey, f.sellerSalt, provider)))
        val cases = listOf(
            "a signed statement, verified" to (good to true),
            "a signed statement, no verifier" to (good to false),
            "a forged signature" to (forged to true),
            "no signature at all" to (unsignedText to true),
            "not JSON" to ("{" to true),
            "an id that does not recompute" to (good.replaceFirst("\"created_at\":0", "\"created_at\":1") to true),
        )
        val kinds = mutableSetOf<String>()
        for ((what, case) in cases) {
            val (text, withVerifier) = case
            val kotlin = SignedEvent.verify(text, if (withVerifier) FakeSecp256k1Ops() else Secp256k1Ops.FAIL_CLOSED)
            val crossed = verifySignedEvent(text, if (withVerifier) verifying() else silent)
            kinds += crossed.kind
            when (kotlin) {
                is SignedEventCheck.Verified -> {
                    assertEquals("verified", crossed.kind, what)
                    assertTrue(crossed.verified && crossed.ok, what)
                    assertEquals(kotlin.id.toHex(), crossed.idHex, what)
                    assertEquals(unsigned(kotlin.event), crossed.event?.unsignedJson()?.value, what)
                }
                is SignedEventCheck.NotChecked -> {
                    assertEquals("not_checked", crossed.kind, what)
                    assertTrue(crossed.ok && !crossed.verified, what)
                    assertEquals(kotlin.id.toHex(), crossed.idHex, what)
                    assertNull(crossed.reason, what)
                }
                is SignedEventCheck.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertFalse(crossed.ok || crossed.verified, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("SignedEventRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                    assertNull(crossed.event, what)
                    assertNull(crossed.idHex, what)
                }
            }
        }
        assertEquals(setOf("verified", "not_checked", "refused"), kinds, "the cases reach all three answers")
    }

    @Test
    @JsName("the_statement_builders_and_check_statement_cross_review_statements")
    fun `the statement builders and checkStatement cross ReviewStatements`() {
        val bills = listOf(
            "the bill" to listOf(provider, f.buyerReviewKey, f.buyerSalt, buyer),
            "an uppercase key" to listOf(provider.uppercase(), f.buyerReviewKey, f.buyerSalt, buyer),
            "a review key equal to the buyer" to listOf(provider, buyer, f.buyerSalt, buyer),
            "a short salt" to listOf(provider, f.buyerReviewKey, f.buyerSalt.drop(2), buyer),
        )
        for ((what, values) in bills) {
            val (signer, key, salt, reviewer) = values
            assertSameBuild(
                ReviewStatements.bill(signer, paymentHash, key, salt, reviewer),
                buildBillStatement(signer, invoice, key, salt, reviewer),
                "bill: $what",
            )
            assertSameBuild(
                ReviewStatements.order(reviewer, key, salt, signer),
                buildOrderStatement(reviewer, key, salt, signer),
                "order: $what",
            )
        }
        // The payment hash comes off the invoice by the library's own reader; one it refuses is its refusal.
        val broken = invoice.dropLast(1) + (if (invoice.last() == 'q') 'p' else 'q')
        val expected = assertFailsWith<SettlementException> { Bolt11Invoice.parse(Bolt11Reference.recognise(broken)) }
        assertRefused(
            buildBillStatement(provider, broken, f.buyerReviewKey, f.buyerSalt, buyer),
            expected.reason.name,
            "SettlementRejection",
            expected.message,
            "a bill over an invoice that does not parse",
        )

        val statements = listOf(
            "a signed bill statement" to (billStatementJson() to true),
            "the same, no verifier" to (billStatementJson() to false),
            "a forged order statement" to (orderStatementJson(signer = provider).let { json ->
                f.signed(EventJson.read(json).event, by = buyer)
            } to true),
            "not JSON" to ("[]" to true),
        )
        for ((what, case) in statements) {
            val (json, withVerifier) = case
            val kotlin = ReviewStatements.check(json, if (withVerifier) FakeSecp256k1Ops() else Secp256k1Ops.FAIL_CLOSED)
            val crossed = checkStatement(json, if (withVerifier) verifying() else silent)
            when (kotlin) {
                is StatementCheck.Verified -> {
                    assertEquals("verified", crossed.kind, what)
                    assertTrue(crossed.ok && crossed.verified, what)
                    assertSameStatement(kotlin.statement, crossed.statement, what)
                }
                is StatementCheck.NotChecked -> {
                    assertEquals("not_checked", crossed.kind, what)
                    assertTrue(crossed.ok && !crossed.verified, what)
                    assertNull(crossed.statement, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
                is StatementCheck.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("ReviewRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                    assertNull(crossed.statement, what)
                }
            }
        }
    }

    @Test
    @JsName("the_type_7_crosses_its_writer_and_its_decoder")
    fun `the type=7 crosses its writer and its decoder`() {
        val envelope = RumorEnvelope(buyer, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider)))
        val crossedEnvelope = JsBoundaryFixtures.crossed(envelope)
        val cases = listOf(
            "the type=7" to listOf(f.buyerReviewKey, backup, f.buyerSalt, orderStatementJson()),
            "an empty backup" to listOf(f.buyerReviewKey, "", f.buyerSalt, orderStatementJson()),
            "an uppercase salt" to listOf(f.buyerReviewKey, backup, f.buyerSalt.uppercase(), orderStatementJson()),
            "a statement that is not one" to listOf(f.buyerReviewKey, backup, f.buyerSalt, "{}"),
        )
        for ((what, values) in cases) {
            val (key, keyBackup, salt, statement) = values
            val kotlin = RumorWriter.reviewStatement(envelope, m.proposal.order, key, keyBackup, salt, statement)
            val crossed = buildReviewStatementMessage(crossedEnvelope, m.proposal.order.toHex(), key, keyBackup, salt, statement)
            when (kotlin) {
                is RumorBuild.Built -> assertEquals(unsigned(kotlin.event), crossed.event?.unsignedJson()?.value, what)
                is RumorBuild.Refused -> {
                    assertRefused(crossed, kotlin.reason.name, "ChannelRejection", kotlin.detail, what)
                    assertEquals(kotlin.tag, crossed.tag, what)
                }
            }
        }

        val rumor = type7()
        val kotlin = ReviewStatementMessage.decode(rumor)
        val crossed = decodeReviewStatementMessage(JsRumor(rumor))
        assertEquals("review_statement", crossed.kind)
        val message = crossed.reviewStatement ?: fail("the type=7 must decode: ${crossed.reason}")
        assertEquals(kotlin.sender, message.sender)
        assertEquals(kotlin.id.toHex(), message.idHex)
        assertEquals(kotlin.createdAt.toString(), message.createdAtSeconds)
        assertEquals(kotlin.order.toHex(), message.orderIdHex)
        assertEquals(kotlin.reviewKey, message.reviewKey)
        assertEquals(kotlin.reviewKeyBackup, message.reviewKeyBackup)
        assertEquals(backup, message.reviewKeyBackup, "the backup is handed back as it arrived")
        assertEquals(kotlin.salt, message.salt)
        assertEquals(kotlin.statement, message.statementJson)
        assertEquals(unsigned(kotlin.encode()), message.event.unsignedJson().value)
        assertFalse(f.buyerSalt in message.toString() || backup in message.toString(), "redacted")

        // A rumor that is not a type=7 is the decoder's own refusal; a chat is the crossing's.
        val notOne = decodeReviewStatementMessage(JsRumor(m.proposalRumor))
        val expected = assertFailsWith<ChannelException> { ReviewStatementMessage.decode(m.proposalRumor) }
        assertEquals(expected.reason.name, notOne.reason)
        assertEquals("ChannelRejection", notOne.reasonVocabulary)
        assertEquals(expected.tag, notOne.tag)
        val chat = decodeReviewStatementMessage(JsRumor(ChannelFixtures.attribute(NenyaKind.CHAT, emptyList())))
        assertEquals(JsCrossing.NOT_A_BOUND_RUMOR, chat.reason)
        assertEquals(JsCrossing.VOCABULARY, chat.reasonVocabulary)
    }

    @Test
    @JsName("the_providers_check_of_a_type_7_crosses_review_checks")
    fun `the provider's check of a type=7 crosses ReviewChecks`() {
        val cases = listOf(
            "the buyer's type=7" to (type7() to true),
            "the same, no verifier" to (type7() to false),
            "sealed by a stranger" to (type7(sealedBy = SettlementFixtures.stranger()) to true),
            "a forged statement" to (type7(statement = f.signed(EventJson.read(orderStatementJson()).event, by = provider)) to true),
        )
        val kinds = mutableSetOf<String>()
        for ((what, case) in cases) {
            val (rumor, withVerifier) = case
            val kotlin = ReviewChecks.checkReviewStatement(
                ReviewStatementMessage.decode(rumor),
                m.proposal,
                provider,
                f.sellerReviewKey,
                f.sellerSalt,
                if (withVerifier) FakeSecp256k1Ops() else Secp256k1Ops.FAIL_CLOSED,
            )
            val crossed = checkReviewStatementMessage(
                JsRumor(rumor),
                JsRumor(m.proposalRumor),
                provider,
                f.sellerReviewKey,
                f.sellerSalt,
                if (withVerifier) verifying() else silent,
            )
            kinds += crossed.kind
            when (kotlin) {
                is ReviewStatementCheck.Valid -> {
                    assertEquals("valid", crossed.kind, what)
                    assertTrue(crossed.ok && crossed.valid, what)
                    assertEquals(kotlin.buyerReviewKey, crossed.buyerReviewKey, what)
                    assertEquals(kotlin.buyerSalt, crossed.buyerSalt, what)
                    assertSameStatement(kotlin.statement, crossed.statement, what)
                    assertFalse(f.buyerSalt in crossed.toString(), "$what: redacted")
                }
                is ReviewStatementCheck.NotChecked -> {
                    assertEquals("not_checked", crossed.kind, what)
                    assertTrue(crossed.ok && !crossed.valid, what)
                    assertNull(crossed.statement, what)
                    assertNull(crossed.buyerSalt, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
                is ReviewStatementCheck.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("ReviewRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                    assertNull(crossed.buyerReviewKey, what)
                    assertNull(crossed.tag, what)
                }
            }
        }
        assertEquals(setOf("valid", "not_checked", "refused"), kinds)

        // The proposal handed in where the type=7 belongs: the decoder's refusal, by value.
        val swapped = checkReviewStatementMessage(JsRumor(m.proposalRumor), JsRumor(m.proposalRumor), provider, f.sellerReviewKey, f.sellerSalt, verifying())
        val expected = assertFailsWith<ChannelException> { ReviewStatementMessage.decode(m.proposalRumor) }
        assertEquals("refused", swapped.kind)
        assertEquals(expected.reason.name, swapped.reason)
        assertEquals("ChannelRejection", swapped.reasonVocabulary)
        assertEquals(expected.tag, swapped.tag)
        assertEquals(expected.message, swapped.detail)
    }

    @Test
    @JsName("the_buyers_check_of_a_bill_crosses_review_checks")
    fun `the buyer's check of a bill crosses ReviewChecks`() {
        val otherHash = Bolt11Invoice.parse(m.requests.getValue(Payee.FEE).invoice).paymentHash
        val cases = listOf(
            "the provider's bill" to (type2(listOf(billStatementJson())) to true),
            "the same, no verifier" to (type2(listOf(billStatementJson())) to false),
            "a bill with no statement" to (type2(emptyList()) to true),
            "a statement naming another payment hash" to (type2(listOf(billStatementJson(hash = otherHash))) to true),
            "two statements" to (type2(listOf(billStatementJson(), billStatementJson())) to true),
        )
        val kinds = mutableSetOf<String>()
        for ((what, case) in cases) {
            val (rumor, withVerifier) = case
            val kotlin = ReviewChecks.checkBillStatement(
                PaymentRequest.decode(rumor, m.accepted.terms.split),
                provider,
                buyer,
                f.buyerReviewKey,
                f.buyerSalt,
                if (withVerifier) FakeSecp256k1Ops() else Secp256k1Ops.FAIL_CLOSED,
            )
            val crossed = checkBillStatement(
                JsRumor(rumor),
                JsRumor(m.proposalRumor),
                JsRumor(m.acceptanceRumor),
                provider,
                f.buyerReviewKey,
                f.buyerSalt,
                if (withVerifier) verifying() else silent,
            )
            kinds += crossed.kind
            when (kotlin) {
                is BillStatementCheck.Valid -> {
                    assertEquals("valid", crossed.kind, what)
                    assertTrue(crossed.ok && crossed.valid, what)
                    assertSameStatement(kotlin.statement, crossed.statement, what)
                }
                is BillStatementCheck.Absent -> {
                    assertEquals("absent", crossed.kind, what)
                    assertTrue(crossed.ok && !crossed.valid, what)
                    assertNull(crossed.detail, what)
                }
                is BillStatementCheck.NotChecked -> {
                    assertEquals("not_checked", crossed.kind, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
                is BillStatementCheck.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("ReviewRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                    assertNull(crossed.tag, what)
                    assertNull(crossed.statement, what)
                }
            }
        }
        assertEquals(setOf("valid", "absent", "not_checked", "refused"), kinds)

        // A provider key other than the one that sealed the acceptance: §7.6's own refusal, so there is
        // no checked acceptance and no split to decode the bill with.
        val stranger = checkBillStatement(
            JsRumor(type2(listOf(billStatementJson()))),
            JsRumor(m.proposalRumor),
            JsRumor(m.acceptanceRumor),
            SettlementFixtures.stranger(),
            f.buyerReviewKey,
            f.buyerSalt,
            verifying(),
        )
        val expected = assertFailsWith<ChannelException> { m.proposal.accepts(m.acceptance, SettlementFixtures.stranger()) }
        assertEquals("refused", stranger.kind)
        assertEquals(expected.reason.name, stranger.reason)
        assertEquals("ChannelRejection", stranger.reasonVocabulary)
        assertEquals(expected.tag, stranger.tag)
    }

    @Test
    @JsName("the_review_key_rows_cross_review_rows_and_read_back_through_the_library")
    fun `the review key rows cross ReviewRows and read back through the library`() {
        val rowCases = listOf(
            "Q, its backup and the salt" to listOf(f.sellerReviewKey, backup, f.sellerSalt, provider, buyer),
            "an empty backup" to listOf(f.sellerReviewKey, "", f.sellerSalt, provider, buyer),
            "an uppercase key" to listOf(f.sellerReviewKey.uppercase(), backup, f.sellerSalt, provider, buyer),
            "a key equal to the provider" to listOf(provider, backup, f.sellerSalt, provider, buyer),
        )
        for ((what, values) in rowCases) {
            val (key, keyBackup, salt, p, b) = values
            val kotlin = ReviewRows.acceptance(key, keyBackup, salt, p, b)
            val crossed = reviewKeyTags(key, keyBackup, salt, p, b)
            when (kotlin) {
                is ReviewRowsBuild.Built -> {
                    assertEquals("built", crossed.kind, what)
                    assertTrue(crossed.ok, what)
                    assertNull(crossed.reason, what)
                    assertEquals(kotlin.rows, crossed.rows?.map { it.toList() }, what)
                }
                is ReviewRowsBuild.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertNull(crossed.rows, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("ReviewRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
            }
        }

        // The rows on an acceptance, read back by both sides.
        val rows = reviewKeyTags(f.sellerReviewKey, backup, f.sellerSalt, provider, buyer).rows ?: fail("the rows must build")
        val readCases = listOf(
            "an acceptance carrying the rows" to acceptance(rows.map { it.toList() }),
            "an acceptance without them" to m.acceptanceRumor,
            "an acceptance carrying only the key" to acceptance(listOf(rows[0].toList())),
        )
        for ((what, rumor) in readCases) {
            val kotlin = ReviewChecks.acceptanceKeys(OrderStatusMessage.decode(rumor), provider, buyer)
            val crossed = readReviewKeyTags(JsRumor(rumor), provider, buyer)
            when (kotlin) {
                is AcceptanceKeys.Carried -> {
                    assertEquals("carried", crossed.kind, what)
                    assertEquals(listOf(kotlin.reviewKey, kotlin.backup, kotlin.salt), listOf(crossed.reviewKey, crossed.backup, crossed.salt), what)
                    assertEquals(listOf(f.sellerReviewKey, backup, f.sellerSalt), listOf(crossed.reviewKey, crossed.backup, crossed.salt), what)
                    assertFalse(f.sellerSalt in crossed.toString(), "$what: redacted")
                }
                is AcceptanceKeys.Absent -> {
                    assertEquals("absent", crossed.kind, what)
                    assertTrue(crossed.ok, what)
                    assertNull(crossed.reviewKey, what)
                }
                is AcceptanceKeys.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertFalse(crossed.ok, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("ReviewRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                    assertNull(crossed.tag, what)
                    assertNull(crossed.salt, what)
                }
            }
        }
        assertEquals("carried", readReviewKeyTags(JsRumor(acceptance(rows.map { it.toList() })), provider, buyer).kind)
        // An `accepted` carrying the rows but sealed by the fee recipient, who learns the order id
        // through §8.7, is refused by the library and crosses as that refusal.
        val forged = ProposalFixtures.bound(
            ProposalFixtures.acceptanceTags(m.proposalTags, OrderFixtures.ORDER_INDEX) + rows.map { it.toList() },
            OrderFixtures.ORDER_INDEX + 2,
        )
        assertEquals(SettlementFixtures.feeRecipient(OrderFixtures.ORDER_INDEX), forged.author, "sealed by the fee recipient")
        assertFalse(forged.author == provider || forged.author == buyer, "the control is sealed by neither party")
        val forgedRead = readReviewKeyTags(JsRumor(forged), provider, buyer)
        assertEquals("refused", forgedRead.kind)
        assertEquals(ReviewRejection.SENDER_NOT_PROVIDER.name, forgedRead.reason)
        assertEquals(
            assertIs<AcceptanceKeys.Refused>(ReviewChecks.acceptanceKeys(OrderStatusMessage.decode(forged), provider, buyer)).detail,
            forgedRead.detail,
        )

        // The buyer's own type=7 copy gives R, its backup and the salt back, as its decoder reads them,
        // and only when the buyer sealed it.
        val own = ReviewStatementMessage.decode(type7())
        val read = readReviewKeyTags(JsRumor(type7()), provider, buyer)
        assertEquals("carried", read.kind)
        assertEquals(listOf(own.reviewKey, own.reviewKeyBackup, own.salt), listOf(read.reviewKey, read.backup, read.salt))
        val strangers = readReviewKeyTags(JsRumor(type7(sealedBy = SettlementFixtures.stranger())), provider, buyer)
        assertEquals("refused", strangers.kind)
        assertEquals(ReviewRejection.SENDER_NOT_BUYER.name, strangers.reason)
        assertNull(strangers.reviewKey)

        // The bill row: the statement re-serialised, and an order statement refused.
        for ((what, statement) in listOf("a bill statement" to f.bill, "an order statement" to f.order)) {
            val kotlin = ReviewRows.bill(statement)
            val crossed = reviewStatementTag(JsReviewStatement(statement))
            when (kotlin) {
                is ReviewRowsBuild.Built -> assertEquals(kotlin.rows, crossed.rows?.map { it.toList() }, what)
                is ReviewRowsBuild.Refused -> {
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
            }
        }
    }

    @Test
    @JsName("the_review_writer_and_created_at_cross_review_writer")
    fun `the review writer and created_at cross ReviewWriter`() {
        val preimageHex = SeamFixtures.lowerHex(f.preimage.bytes())
        val bill = JsReviewStatement(f.bill)
        val order = JsReviewStatement(f.order)
        val now = f.NOW.toString()
        val cases: List<Pair<String, Pair<ReviewBuild, JsBuildResult>>> = listOf(
            "anonymous of a seller" to (
                ReviewWriter.anonymous(f.bill, 5, "fast", f.NOW, null, f.preimage) to
                    buildReview(bill, "ANONYMOUS", 5, "fast", now, null, preimageHex)
                ),
            "named of a seller, replacing" to (
                ReviewWriter.named(f.bill, f.buyer, f.buyerSalt, 3, "", f.NOW, f.DAY + 5, f.preimage) to
                    buildReview(bill, "NAMED", 3, "", now, (f.DAY + 5).toString(), preimageHex, f.buyer, f.buyerSalt)
                ),
            "named of a buyer" to (
                ReviewWriter.named(f.order, f.seller, f.sellerSalt, 4, "clear", f.NOW) to
                    buildReview(order, "NAMED", 4, "clear", now, authorPubkey = f.seller, salt = f.sellerSalt)
                ),
            "zero stars" to (
                ReviewWriter.anonymous(f.order, 0, "", f.NOW) to buildReview(order, "ANONYMOUS", 0, "", now)
                ),
            "no preimage on a review of a seller" to (
                ReviewWriter.anonymous(f.bill, 5, "", f.NOW) to buildReview(bill, "ANONYMOUS", 5, "", now)
                ),
            "a forbidden value in the content" to (
                ReviewWriter.anonymous(f.order, 2, "order abc", f.NOW, forbidden = listOf("ABC")) to
                    buildReview(order, "ANONYMOUS", 2, "order abc", now, forbidden = arrayOf("ABC"))
                ),
            "a named review with the wrong salt" to (
                ReviewWriter.named(f.order, f.seller, f.buyerSalt, 4, "", f.NOW) to
                    buildReview(order, "NAMED", 4, "", now, authorPubkey = f.seller, salt = f.buyerSalt)
                ),
            "a negative clock" to (
                ReviewWriter.anonymous(f.order, 4, "", -1L) to buildReview(order, "ANONYMOUS", 4, "", "-1")
                ),
        )
        for ((what, pair) in cases) assertSameBuild(pair.first, pair.second, what)

        // What is not a value at all is the crossing's.
        for ((what, crossed) in listOf(
            "an unknown mode" to buildReview(order, "SIGNED", 4, "", now),
            "a named review with no salt" to buildReview(order, "NAMED", 4, "", now, authorPubkey = f.seller),
            "a named review with no author" to buildReview(order, "NAMED", 4, "", now, salt = f.sellerSalt),
            "a clock that is not a decimal" to buildReview(order, "ANONYMOUS", 4, "", "1e9"),
        )) {
            assertEquals(JsCrossing.VOCABULARY, crossed.reasonVocabulary, what)
        }
        val uppercase = buildReview(bill, "ANONYMOUS", 5, "", now, null, preimageHex.uppercase())
        val expected = assertFailsWith<PaymentException> { Preimage.ofHex(preimageHex.uppercase()) }
        assertRefused(uppercase, expected.reason.name, "PaymentRejection", expected.message, "an uppercase preimage")

        // The withdrawal.
        for ((what, previous) in listOf("a withdrawal" to f.DAY, "with no previous" to null, "a negative previous" to -5L)) {
            assertSameBuild(
                ReviewWriter.withdrawal(f.seller, f.buyerReviewKey, f.NOW, previous),
                buildReviewWithdrawal(f.seller, f.buyerReviewKey, now, previous?.toString()),
                what,
            )
        }
        assertSameBuild(
            ReviewWriter.withdrawal(f.seller, f.seller, f.NOW, f.DAY),
            buildReviewWithdrawal(f.seller, f.seller, now, f.DAY.toString()),
            "a withdrawal by the subject",
        )

        // created_at.
        for ((nowSeconds, previous) in listOf(
            f.NOW to null, f.NOW to f.DAY, f.NOW to f.DAY + 86_400L, 0L to null, -1L to null, f.NOW to Long.MAX_VALUE,
        )) {
            val kotlin = dev.eryalabs.nenya.review.reviewCreatedAt(nowSeconds, previous)
            val crossed = reviewCreatedAt(nowSeconds.toString(), previous?.toString())
            assertTrue(crossed.ok, "$nowSeconds/$previous")
            assertEquals(if (kotlin == null) "no_time" else "created_at", crossed.kind, "$nowSeconds/$previous")
            assertEquals(kotlin?.toString(), crossed.createdAtSeconds, "$nowSeconds/$previous")
            assertNull(crossed.reason)
        }
        val malformed = reviewCreatedAt("007")
        assertEquals("refused", malformed.kind)
        assertFalse(malformed.ok)
        assertEquals(JsCrossing.MALFORMED_DECIMAL, malformed.reason)
        assertEquals(JsCrossing.VOCABULARY, malformed.reasonVocabulary)
        assertEquals("now", malformed.tag)
        assertNotNull(malformed.detail)
        assertNull(malformed.createdAtSeconds)
    }

    @Test
    @JsName("decode_review_crosses_each_answer_of_the_verification")
    fun `decodeReview crosses each answer of the verification`() {
        val withdrawal = f.signed(f.built(ReviewWriter.withdrawal(f.seller, f.buyer, f.NOW + 86_400L, f.DAY)))
        val forged = f.signed(f.built(ReviewWriter.anonymous(f.order, 5, "", f.NOW)), by = f.stranger)
        val cases = listOf(
            "anonymous of a seller" to (f.anonymousOfSeller(5, "early") to true),
            "named of a seller" to (f.namedOfSeller(1) to true),
            "anonymous of a buyer" to (f.anonymousOfBuyer(3) to true),
            "named of a buyer" to (f.namedOfBuyer(4, "clear brief") to true),
            "a withdrawal" to (withdrawal to true),
            "no verifier" to (f.namedOfBuyer(4) to false),
            "a forged review" to (forged to true),
            "not JSON" to ("nope" to true),
        )
        val kinds = mutableSetOf<String>()
        for ((what, case) in cases) {
            val (json, withVerifier) = case
            val kotlin = dev.eryalabs.nenya.review.decodeReview(json, if (withVerifier) FakeSecp256k1Ops() else Secp256k1Ops.FAIL_CLOSED)
            val crossed = decodeReview(json, if (withVerifier) verifying() else silent)
            kinds += crossed.kind
            when (kotlin) {
                is ReviewDecode.Valid -> {
                    assertEquals("review", crossed.kind, what)
                    assertTrue(crossed.ok && crossed.verified, what)
                    assertSameReview(kotlin.review, crossed.review, what)
                    assertNull(crossed.withdrawal, what)
                }
                is ReviewDecode.Withdrawn -> {
                    assertEquals("withdrawn", crossed.kind, what)
                    assertTrue(crossed.verified, what)
                    assertNull(crossed.review, what)
                    val withdrawn = crossed.withdrawal ?: fail("$what: the withdrawal crosses")
                    assertEquals(kotlin.id.toHex(), withdrawn.idHex, what)
                    assertEquals(kotlin.subject, withdrawn.subject, what)
                    assertEquals(kotlin.author, withdrawn.author, what)
                    assertEquals(kotlin.createdAt.toString(), withdrawn.createdAtSeconds, what)
                }
                is ReviewDecode.NotChecked -> {
                    assertEquals("not_checked", crossed.kind, what)
                    assertTrue(crossed.ok && !crossed.verified, what)
                    assertNull(crossed.review, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
                is ReviewDecode.Refused -> {
                    assertEquals("refused", crossed.kind, what)
                    assertEquals(kotlin.reason.name, crossed.reason, what)
                    assertEquals("ReviewRejection", crossed.reasonVocabulary, what)
                    assertEquals(kotlin.detail, crossed.detail, what)
                }
            }
        }
        assertEquals(setOf("review", "withdrawn", "not_checked", "refused"), kinds)
    }

    @Test
    @JsName("score_reviews_crosses_the_score")
    fun `scoreReviews crosses the score`() {
        val events = listOf(
            f.anonymousOfSeller(4),
            f.namedOfSeller(2, now = f.NOW + 86_400L),
            f.anonymousOfBuyer(5),
            f.namedOfBuyer(3),
            f.signed(f.built(ReviewWriter.anonymous(f.order, 1, "", f.NOW + 2 * 86_400L)), by = f.stranger),
            "not an event",
        )
        for (subject in listOf(f.seller, f.buyer, f.seller.uppercase(), f.stranger)) {
            for (muted in listOf(emptySet(), setOf(f.buyer), setOf(f.seller))) {
                for (withVerifier in listOf(true, false)) {
                    val what = "subject ${subject.take(4)}, muted ${muted.size}, verifier $withVerifier"
                    assertSameScore(
                        dev.eryalabs.nenya.review.scoreReviews(
                            subject, events, muted, if (withVerifier) FakeSecp256k1Ops() else Secp256k1Ops.FAIL_CLOSED,
                        ),
                        scoreReviews(subject, events.toTypedArray(), muted.toTypedArray(), if (withVerifier) verifying() else silent),
                        what,
                    )
                }
            }
        }
        // The default environment verifies nothing, so nothing counts.
        val unchecked = scoreReviews(f.seller, events.toTypedArray())
        assertEquals(0, unchecked.named.total.count + unchecked.anonymous.total.count)
        assertTrue(unchecked.notChecked > 0)
    }
}
