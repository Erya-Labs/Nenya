package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.channel.AttributedRumor
import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.channel.OrderStatusMessage
import dev.eryalabs.nenya.channel.ProposalFixtures
import dev.eryalabs.nenya.channel.ReviewStatementMessage
import dev.eryalabs.nenya.channel.RumorBuild
import dev.eryalabs.nenya.channel.RumorEnvelope
import dev.eryalabs.nenya.channel.RumorWriter
import dev.eryalabs.nenya.order.OrderState
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.payment.PaymentFixtures
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.seam.FakeKey
import dev.eryalabs.nenya.seam.OrderId
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.settlement.PaymentRequest
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.tag.PubkeyRef
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.fail

/**
 * §19's channel checks: the provider's check of a buyer's `type=7`, the buyer's check of the
 * provider's bill, and reading the provider's review key and salt off its acceptance.
 */
class ReviewChecksTest {

    private val f = ReviewFixtures
    private val trade = SettlementFixtures.accepted()
    private val proposal = trade.proposal
    private val buyer = proposal.buyer
    private val provider = trade.acceptance.provider

    /** The buyer's backup of R's secret: a ciphertext the fake signer computes, never typed. */
    private val backup = FakeCrypto.encrypt(FakeCrypto.conversationKey(buyer, buyer), "review key secret")

    // ---------------------------------------------------------------- the provider's check

    private fun orderStatement(
        signer: String = buyer,
        reviewKey: String = f.sellerReviewKey,
        salt: String = f.sellerSalt,
        reviewer: String = provider,
    ): String = f.orderJson(reviewKey, salt, reviewer, signer)

    private fun type7(
        statement: String = orderStatement(),
        reviewKey: String = f.buyerReviewKey,
        sealedBy: String = buyer,
        order: OrderId = proposal.order,
    ): ReviewStatementMessage {
        val build = RumorWriter.reviewStatement(
            RumorEnvelope(sealedBy, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider))),
            order,
            reviewKey,
            backup,
            f.buyerSalt,
            statement,
        )
        val event = when (build) {
            is RumorBuild.Built -> build.event
            is RumorBuild.Refused -> fail("the type=7 was refused as ${build.reason} on ${build.tag}")
        }
        val rumor = AttributedRumor.attribute(sealedBy, CheckedEvent.checkEventId(EventId.of(event).toHex(), event))
        return ReviewStatementMessage.decode(assertIs<AttributedRumor.Bound>(rumor))
    }

    private fun providerCheck(
        message: ReviewStatementMessage = type7(),
        ownPubkey: String = provider,
        ownReviewKey: String = f.sellerReviewKey,
        ownSalt: String = f.sellerSalt,
        secp: Secp256k1Ops = f.secp(),
    ): ReviewStatementCheck = ReviewChecks.checkReviewStatement(message, proposal, ownPubkey, ownReviewKey, ownSalt, secp)

    private fun providerRefusal(check: ReviewStatementCheck): ReviewRejection =
        assertIs<ReviewStatementCheck.Refused>(check).reason

    @JsName("the_provider_accepts_a_type_7_from_the_buyer_and_learns_r_and_the_buyers_salt")
    @Test
    fun `the provider accepts a type=7 from the buyer, and learns R and the buyer's salt`() {
        val valid = assertIs<ReviewStatementCheck.Valid>(providerCheck())

        assertEquals(f.buyerReviewKey, valid.buyerReviewKey)
        assertEquals(f.buyerSalt, valid.buyerSalt)
        assertEquals(StatementType.ORDER, valid.statement.type)
        assertEquals(buyer, valid.statement.signer)
        assertFalse(valid.toString().contains(f.buyerSalt))
        // And the bill statement the provider then builds is one the buyer's check accepts below.
        f.built(ReviewStatements.bill(provider, f.paymentHash, valid.buyerReviewKey, valid.buyerSalt, buyer))
    }

    @JsName("with_no_verdict_the_providers_check_is_not_checked")
    @Test
    fun `with no verdict the provider's check is not checked`() {
        assertIs<ReviewStatementCheck.NotChecked>(providerCheck(secp = Secp256k1Ops.FAIL_CLOSED))
    }

    @JsName("a_type_7_sealed_by_anyone_but_the_buyer_is_refused")
    @Test
    fun `a type=7 sealed by anyone but the buyer is refused`() {
        for (sender in listOf(provider, SettlementFixtures.stranger(), SettlementFixtures.feeRecipient())) {
            assertEquals(ReviewRejection.SENDER_NOT_BUYER, providerRefusal(providerCheck(type7(sealedBy = sender))), "sender")
        }
    }

    @JsName("a_type_7_for_another_order_is_refused")
    @Test
    fun `a type=7 for another order is refused`() {
        val other = SettlementFixtures.accepted(index = 1).proposal.order
        assertEquals(ReviewRejection.NOT_THIS_ORDER, providerRefusal(providerCheck(type7(order = other))))
    }

    @JsName("a_buyer_review_key_equal_to_either_party_or_to_q_is_refused")
    @Test
    fun `a buyer review key equal to either party, or to Q, is refused`() {
        for (key in listOf(buyer, provider, f.sellerReviewKey)) {
            assertEquals(ReviewRejection.REVIEW_KEY_COLLIDES, providerRefusal(providerCheck(type7(reviewKey = key))))
        }
    }

    @JsName("the_embedded_statement_must_be_the_buyers_order_statement_for_q_and_the_providers_salt")
    @Test
    fun `the embedded statement must be the buyer's order statement for Q and the provider's salt`() {
        val cases = listOf(
            ReviewRejection.STATEMENT_WRONG_TYPE to f.billJson(signer = buyer, reviewKey = f.sellerReviewKey, salt = f.sellerSalt, reviewer = provider),
            ReviewRejection.STATEMENT_WRONG_SIGNER to orderStatement(signer = SettlementFixtures.stranger()),
            ReviewRejection.STATEMENT_WRONG_REVIEW_KEY to orderStatement(reviewKey = FakeKey(OTHER_KEY).hex),
            ReviewRejection.STATEMENT_WRONG_COUNTERPARTY to orderStatement(salt = f.buyerSalt),
            ReviewRejection.STATEMENT_WRONG_COUNTERPARTY to orderStatement(reviewer = SettlementFixtures.stranger()),
        )
        for ((reason, statement) in cases) {
            assertEquals(reason, providerRefusal(providerCheck(type7(statement = statement))), "$reason")
        }
    }

    @JsName("a_forged_or_misshapen_order_statement_is_refused_by_the_provider")
    @Test
    fun `a forged or misshapen order statement is refused by the provider`() {
        val template = f.built(ReviewStatements.order(buyer, f.sellerReviewKey, f.sellerSalt, provider))
        val forged = f.signed(template, by = SettlementFixtures.stranger())
        assertEquals(ReviewRejection.STATEMENT_SIGNATURE_INVALID, providerRefusal(providerCheck(type7(statement = forged))))

        val tags = template.tags.map { it.toList() } + listOf(listOf("amount_msat", "90000000"))
        val planted = f.rawStatement(signer = buyer, tags = tags)
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, providerRefusal(providerCheck(type7(statement = planted))))
    }

    @JsName("the_providers_own_values_must_be_64_lowercase_hex")
    @Test
    fun `the provider's own values must be 64 lowercase hex`() {
        assertEquals(ReviewRejection.MALFORMED_INPUT, providerRefusal(providerCheck(ownPubkey = provider.uppercase())))
        assertEquals(ReviewRejection.MALFORMED_INPUT, providerRefusal(providerCheck(ownReviewKey = "")))
        assertEquals(ReviewRejection.MALFORMED_INPUT, providerRefusal(providerCheck(ownSalt = f.sellerSalt.drop(1))))
    }

    // ---------------------------------------------------------------- the buyer's check

    private val preimageHex: String = PaymentFixtures.preimageHex(1).single()
    private val invoice: String = SettlementFixtures.invoice(
        preimageHex,
        SettlementFixtures.amountFor(Payee.PROVIDER, SettlementFixtures.split()),
    )

    private fun billStatement(
        signer: String = provider,
        reviewKey: String = f.buyerReviewKey,
        salt: String = f.buyerSalt,
        reviewer: String = buyer,
        paymentHash: dev.eryalabs.nenya.payment.PaymentHash = f.paymentHash,
    ): String = f.billJson(paymentHash, reviewKey, salt, reviewer, signer)

    private fun type2(
        statements: List<String> = listOf(billStatement()),
        sealedBy: String = provider,
        reference: String = invoice,
    ): PaymentRequest {
        val tags = SettlementFixtures.requestTags(payment = SettlementFixtures.requestPaymentTag(reference))
        for (statement in statements) tags += listOf(ChannelTags.REVIEW_STATEMENT, statement)
        return SettlementFixtures.requestSealedBy(sealedBy, tags)
    }

    private fun buyerCheck(
        request: PaymentRequest = type2(),
        ownPubkey: String = buyer,
        ownReviewKey: String = f.buyerReviewKey,
        ownSalt: String = f.buyerSalt,
        secp: Secp256k1Ops = f.secp(),
    ): BillStatementCheck = ReviewChecks.checkBillStatement(request, provider, ownPubkey, ownReviewKey, ownSalt, secp)

    private fun buyerRefusal(check: BillStatementCheck): ReviewRejection = assertIs<BillStatementCheck.Refused>(check).reason

    @JsName("the_buyer_accepts_a_bill_statement_for_this_bills_own_invoice")
    @Test
    fun `the buyer accepts a bill statement for this bill's own invoice`() {
        val valid = assertIs<BillStatementCheck.Valid>(buyerCheck())
        assertEquals(StatementType.BILL, valid.statement.type)
        assertEquals(provider, valid.statement.signer)
        assertEquals(f.paymentHash, valid.statement.paymentHash)
        // The review the buyer then writes verifies.
        val review = f.signed(f.built(ReviewWriter.anonymous(valid.statement, 5, "", f.NOW, null, f.preimage)))
        assertEquals(provider, f.valid(decodeReview(review, f.secp())).subject)
    }

    @JsName("a_bill_without_a_statement_is_absent_and_with_no_verdict_it_is_not_checked")
    @Test
    fun `a bill without a statement is absent, and with no verdict it is not checked`() {
        assertIs<BillStatementCheck.Absent>(buyerCheck(type2(statements = emptyList())))
        assertIs<BillStatementCheck.NotChecked>(buyerCheck(secp = Secp256k1Ops.FAIL_CLOSED))
    }

    @JsName("a_bill_sealed_by_another_key_or_for_the_fee_recipient_is_refused")
    @Test
    fun `a bill sealed by another key, or for the fee recipient, is refused`() {
        assertEquals(
            ReviewRejection.REQUEST_NOT_FROM_PROVIDER,
            buyerRefusal(buyerCheck(type2(sealedBy = SettlementFixtures.stranger()))),
        )
        val feeTags = SettlementFixtures.requestTags(
            payment = SettlementFixtures.requestPaymentTag(invoice),
            payeeTag = SettlementFixtures.payeeTag(Payee.FEE),
            fee = SettlementFixtures.feeTag(),
        )
        feeTags += listOf(ChannelTags.REVIEW_STATEMENT, billStatement())
        val feeRequest = SettlementFixtures.requestFrom(Payee.FEE, feeTags)
        assertEquals(ReviewRejection.REQUEST_NOT_FROM_PROVIDER, buyerRefusal(buyerCheck(feeRequest)))
    }

    @JsName("the_bill_statement_must_be_the_providers_for_this_invoice_r_and_the_buyers_salt")
    @Test
    fun `the bill statement must be the provider's, for this invoice, R and the buyer's salt`() {
        val cases = listOf(
            ReviewRejection.STATEMENT_WRONG_TYPE to f.orderJson(f.buyerReviewKey, f.buyerSalt, buyer, provider),
            ReviewRejection.STATEMENT_WRONG_SIGNER to billStatement(signer = SettlementFixtures.stranger()),
            ReviewRejection.STATEMENT_WRONG_PAYMENT_HASH to billStatement(paymentHash = PaymentFixtures.paymentHashOf(f.otherPreimage)),
            ReviewRejection.STATEMENT_WRONG_REVIEW_KEY to billStatement(reviewKey = FakeKey(OTHER_KEY).hex),
            ReviewRejection.STATEMENT_WRONG_COUNTERPARTY to billStatement(salt = f.sellerSalt),
            ReviewRejection.STATEMENT_WRONG_COUNTERPARTY to billStatement(reviewer = SettlementFixtures.stranger()),
        )
        for ((reason, statement) in cases) {
            assertEquals(reason, buyerRefusal(buyerCheck(type2(statements = listOf(statement)))), "$reason")
        }
    }

    @JsName("a_forged_bill_statement_or_two_of_them_are_refused")
    @Test
    fun `a forged bill statement, or two of them, are refused`() {
        val template = f.built(ReviewStatements.bill(provider, f.paymentHash, f.buyerReviewKey, f.buyerSalt, buyer))
        val forged = f.signed(template, by = buyer)
        assertEquals(ReviewRejection.STATEMENT_SIGNATURE_INVALID, buyerRefusal(buyerCheck(type2(statements = listOf(forged)))))
        assertEquals(
            ReviewRejection.STATEMENT_TAG_MALFORMED,
            buyerRefusal(buyerCheck(type2(statements = listOf(billStatement(), billStatement())))),
        )
    }

    @JsName("a_bill_whose_invoice_does_not_parse_is_refused")
    @Test
    fun `a bill whose invoice does not parse is refused`() {
        // The invoice with its last checksum character changed: still BOLT-11-shaped, no longer valid.
        val last = invoice.last()
        val broken = invoice.dropLast(1) + (if (last == 'q') 'p' else 'q')
        val request = type2(reference = broken)
        assertEquals(ReviewRejection.INVOICE_UNREADABLE, buyerRefusal(buyerCheck(request)))
    }

    @JsName("the_buyers_own_values_must_be_64_lowercase_hex")
    @Test
    fun `the buyer's own values must be 64 lowercase hex`() {
        assertEquals(ReviewRejection.MALFORMED_INPUT, buyerRefusal(buyerCheck(ownPubkey = buyer.uppercase())))
        assertEquals(ReviewRejection.MALFORMED_INPUT, buyerRefusal(buyerCheck(ownSalt = "")))
    }

    // ---------------------------------------------------------------- the acceptance's keys

    private fun acceptance(extra: List<List<String>>, status: OrderState = OrderState.ACCEPTED): OrderStatusMessage {
        val tags = trade.update.encode().tags.map { tag ->
            if (tag[0] == "status") listOf("status", dev.eryalabs.nenya.order.OrderStatusCodec.write(status)) else tag
        } + extra
        return ProposalFixtures.statusMessage(tags, PROVIDER_INDEX)
    }

    private val keyTag = listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey, backup)
    private val saltTag = listOf(ChannelTags.REVIEW_SALT, f.sellerSalt)

    private fun keys(update: OrderStatusMessage): AcceptanceKeys = ReviewChecks.acceptanceKeys(update, provider, buyer)

    @JsName("an_acceptance_carries_q_and_the_providers_salt_and_is_still_an_acceptance")
    @Test
    fun `an acceptance carries Q and the provider's salt, and is still an acceptance`() {
        val update = acceptance(listOf(keyTag, saltTag))
        assertEquals(provider, update.sender)

        val carried = assertIs<AcceptanceKeys.Carried>(keys(update))
        assertEquals(f.sellerReviewKey, carried.reviewKey)
        assertEquals(f.sellerSalt, carried.salt)
        assertFalse(carried.toString().contains(f.sellerSalt))
        // §7.6 compares four terms; the two §19 tags are not terms.
        assertIs<dev.eryalabs.nenya.channel.Acceptance.Accepted>(proposal.accepts(update, provider))
    }

    @JsName("an_acceptance_without_the_tags_or_another_status_carries_nothing")
    @Test
    fun `an acceptance without the tags, or another status, carries nothing`() {
        assertIs<AcceptanceKeys.Absent>(keys(acceptance(emptyList())))
        assertIs<AcceptanceKeys.Absent>(keys(acceptance(listOf(keyTag, saltTag), OrderState.CANCELLED)))
    }

    @JsName("malformed_acceptance_keys_are_refused")
    @Test
    fun `malformed acceptance keys are refused`() {
        val cases = listOf(
            listOf(keyTag),
            listOf(saltTag),
            listOf(keyTag, keyTag, saltTag),
            listOf(keyTag, saltTag, saltTag),
            listOf(listOf(ChannelTags.REVIEW_KEY), saltTag),
            listOf(listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey.uppercase(), backup), saltTag),
            listOf(keyTag, listOf(ChannelTags.REVIEW_SALT, f.sellerSalt.uppercase())),
            listOf(keyTag, listOf(ChannelTags.REVIEW_SALT, f.sellerSalt.drop(2))),
        )
        for ((index, extra) in cases.withIndex()) {
            assertEquals(
                ReviewRejection.ACCEPTANCE_KEYS_MALFORMED,
                assertIs<AcceptanceKeys.Refused>(keys(acceptance(extra))).reason,
                "case $index",
            )
        }
        // The backup is the provider's own and further elements are not read.
        for (extra in listOf(
            listOf(listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey), saltTag),
            listOf(listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey, ""), saltTag),
            listOf(keyTag, listOf(ChannelTags.REVIEW_SALT, f.sellerSalt, "x")),
        )) {
            assertEquals(f.sellerReviewKey, assertIs<AcceptanceKeys.Carried>(keys(acceptance(extra))).reviewKey)
        }
        for (key in listOf(provider, buyer)) {
            val colliding = listOf(listOf(ChannelTags.REVIEW_KEY, key, backup), saltTag)
            assertEquals(ReviewRejection.REVIEW_KEY_COLLIDES, assertIs<AcceptanceKeys.Refused>(keys(acceptance(colliding))).reason)
        }
    }

    @JsName("an_acceptance_sealed_by_anyone_but_the_provider_carries_no_review_values")
    @Test
    fun `an acceptance sealed by anyone but the provider carries no review values`() {
        // The fee recipient learns the order id through §8.7 and could seal an `accepted` naming a Q
        // of its own; a buyer that signed an order statement for it could never be reviewed.
        val forged = ProposalFixtures.statusMessage(acceptance(listOf(keyTag, saltTag)).encode().tags, STRANGER_INDEX)
        assertFalse(forged.sender == provider, "the control must be sealed by another key")
        assertEquals(
            ReviewRejection.SENDER_NOT_PROVIDER,
            assertIs<AcceptanceKeys.Refused>(keys(forged)).reason,
        )
        // Without the review tags it is refused the same way: the sender is checked first.
        val bare = ProposalFixtures.statusMessage(acceptance(emptyList()).encode().tags, STRANGER_INDEX)
        assertEquals(ReviewRejection.SENDER_NOT_PROVIDER, assertIs<AcceptanceKeys.Refused>(keys(bare)).reason)
        // The provider key is compared in lowercase, as the other checks read it.
        assertIs<AcceptanceKeys.Carried>(
            ReviewChecks.acceptanceKeys(acceptance(listOf(keyTag, saltTag)), provider.uppercase(), buyer),
        )
    }

    @JsName("the_buyers_own_type_7_gives_back_r_its_backup_and_its_salt_only_when_the_buyer_sealed_it")
    @Test
    fun `the buyer's own type=7 gives back R, its backup and its salt, only when the buyer sealed it`() {
        val carried = assertIs<AcceptanceKeys.Carried>(ReviewChecks.reviewStatementKeys(type7(), provider, buyer))
        assertEquals(listOf(f.buyerReviewKey, f.buyerSalt, backup), listOf(carried.reviewKey, carried.salt, carried.backup))
        assertFalse(carried.toString().contains(f.buyerSalt))

        for (sender in listOf(provider, SettlementFixtures.stranger(), SettlementFixtures.feeRecipient())) {
            assertEquals(
                ReviewRejection.SENDER_NOT_BUYER,
                assertIs<AcceptanceKeys.Refused>(ReviewChecks.reviewStatementKeys(type7(sealedBy = sender), provider, buyer)).reason,
                "sender",
            )
        }
        for (key in listOf(buyer, provider)) {
            assertEquals(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                assertIs<AcceptanceKeys.Refused>(ReviewChecks.reviewStatementKeys(type7(reviewKey = key), provider, buyer)).reason,
            )
        }
    }

    private companion object {
        const val OTHER_KEY: Long = 311L
        const val PROVIDER_INDEX: Int = 1
        const val STRANGER_INDEX: Int = 2
    }
}
