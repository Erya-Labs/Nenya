package dev.eryalabs.nenya.channel

import dev.eryalabs.nenya.order.OrderState
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.payment.PaymentFixtures
import dev.eryalabs.nenya.review.AcceptanceKeys
import dev.eryalabs.nenya.review.BillStatementCheck
import dev.eryalabs.nenya.review.ReviewChecks
import dev.eryalabs.nenya.review.ReviewFixtures
import dev.eryalabs.nenya.review.ReviewStatements
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.settlement.Bolt11Reference
import dev.eryalabs.nenya.settlement.PaymentBuild
import dev.eryalabs.nenya.settlement.PaymentRequest
import dev.eryalabs.nenya.settlement.PaymentWriter
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.tag.PubkeyRef
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.WireEvent
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.fail

/**
 * §19's `type=7` review statement, written and read; and the §19 tags riding a `type=3` and a
 * provider `type=2` through §4.3's extra-tag path.
 */
class ReviewStatementMessageTest {

    private val f = ReviewFixtures
    private val trade = SettlementFixtures.accepted()
    private val proposal = trade.proposal
    private val buyer = proposal.buyer
    private val provider = trade.acceptance.provider
    private val backup = FakeCrypto.encrypt(FakeCrypto.conversationKey(buyer, buyer), "review key secret")
    private val statement = f.orderJson(f.sellerReviewKey, f.sellerSalt, provider, buyer)
    private val type = NenyaKind.OrderMessageType.REVIEW_STATEMENT.toString()

    private fun envelope(author: String = buyer, extraTags: List<List<String>> = emptyList(), version: Int = 1) =
        RumorEnvelope(author, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider)), "", version, extraTags)

    private fun build(
        envelope: RumorEnvelope = envelope(),
        reviewKey: String = f.buyerReviewKey,
        reviewKeyBackup: String = backup,
        salt: String = f.buyerSalt,
        statement: String = this.statement,
    ): RumorBuild = RumorWriter.reviewStatement(envelope, proposal.order, reviewKey, reviewKeyBackup, salt, statement)

    private fun built(build: RumorBuild): WireEvent = when (build) {
        is RumorBuild.Built -> build.event
        is RumorBuild.Refused -> fail("refused as ${build.reason} on ${build.tag}: ${build.detail}")
    }

    private fun bound(author: String, tags: List<List<String>>): AttributedRumor.Bound =
        assertIs<AttributedRumor.Bound>(
            AttributedRumor.attribute(author, ChannelFixtures.checked(author, NenyaKind.ORDER_MESSAGE, tags)),
        )

    private fun attributed(event: WireEvent): AttributedRumor.Bound = assertIs<AttributedRumor.Bound>(
        AttributedRumor.attribute(event.pubkey, CheckedEvent.checkEventId(EventId.of(event).toHex(), event)),
    )

    private fun tags(): MutableList<List<String>> = built(build()).tags.map { it.toList() }.toMutableList()

    // ---------------------------------------------------------------- writing

    @JsName("the_type_7_carries_exactly_its_tags_in_order")
    @Test
    fun `the type=7 carries exactly its tags, in order`() {
        val event = built(build())

        assertEquals(NenyaKind.ORDER_MESSAGE, event.kind)
        assertEquals(buyer, event.pubkey)
        assertEquals(
            listOf(
                listOf("order", proposal.order.toHex()),
                listOf("type", type),
                listOf("p", provider),
                listOf("nenya", "1"),
                listOf("review_key", f.buyerReviewKey, backup),
                listOf("review_salt", f.buyerSalt),
                listOf("review_statement", statement),
            ),
            event.tags,
        )
        assertEquals(RumorWriter.REVIEW_STATEMENT_TAG_ORDER, event.tags.map { it[0] })
    }

    @JsName("a_built_type_7_decodes_to_the_values_it_was_built_from")
    @Test
    fun `a built type=7 decodes to the values it was built from`() {
        val message = ReviewStatementMessage.decode(attributed(built(build())))

        assertEquals(proposal.order, message.order)
        assertEquals(buyer, message.sender)
        assertEquals(f.buyerReviewKey, message.reviewKey)
        assertEquals(f.buyerSalt, message.salt)
        assertEquals(statement, message.statement)
        assertEquals(OrderMessageKind.REVIEW_STATEMENT, attributed(built(build())).type)
        for (value in listOf(f.buyerSalt, f.buyerReviewKey, buyer, proposal.order.toHex())) {
            assertFalse(message.toString().contains(value))
        }
    }

    @JsName("the_writer_refuses_review_values_in_the_wrong_form_naming_the_tag")
    @Test
    fun `the writer refuses review values in the wrong form, naming the tag`() {
        val unsigned = ReviewFixtures.built(ReviewStatements.order(buyer, f.sellerReviewKey, f.sellerSalt, provider))
        val cases = listOf(
            ChannelTags.REVIEW_KEY to build(reviewKey = f.buyerReviewKey.uppercase()),
            ChannelTags.REVIEW_KEY to build(reviewKey = f.buyerReviewKey.drop(2)),
            ChannelTags.REVIEW_KEY to build(reviewKeyBackup = ""),
            ChannelTags.REVIEW_SALT to build(salt = f.buyerSalt.uppercase()),
            ChannelTags.REVIEW_SALT to build(salt = ""),
            ChannelTags.REVIEW_STATEMENT to build(statement = ""),
            ChannelTags.REVIEW_STATEMENT to build(statement = "not json"),
            ChannelTags.REVIEW_STATEMENT to build(statement = EventJson.writeUnsigned(unsigned, EventId.of(unsigned))),
            ChannelTags.REVIEW_STATEMENT to build(statement = f.rawStatement(kind = NenyaKind.REVIEW)),
            ChannelTags.REVIEW_STATEMENT to build(statement = statement + " ".repeat(1_024)),
        )
        for ((tag, answer) in cases) {
            val refused = assertIs<RumorBuild.Refused>(answer)
            assertEquals(ChannelRejection.MALFORMED_REVIEW_TAG, refused.reason)
            assertEquals(tag, refused.tag)
        }
    }

    @JsName("the_writer_refuses_a_review_tag_handed_in_again_as_an_extension_and_a_foreign_version")
    @Test
    fun `the writer refuses a review tag handed in again as an extension, and a foreign version`() {
        val again = build(envelope(extraTags = listOf(listOf("review_salt", f.buyerSalt))))
        assertEquals(ChannelRejection.DUPLICATE_TAG, assertIs<RumorBuild.Refused>(again).reason)
        val foreign = build(envelope(version = 2))
        assertEquals(ChannelRejection.UNSUPPORTED_VERSION, assertIs<RumorBuild.Refused>(foreign).reason)
    }

    // ---------------------------------------------------------------- reading

    @JsName("only_a_type_7_decodes_as_a_review_statement")
    @Test
    fun `only a type=7 decodes as a review statement`() {
        val refused = assertFailsWith<ChannelException> { ReviewStatementMessage.decode(trade.update.let { attributed(it.encode()) }) }
        assertEquals(ChannelRejection.NOT_A_REVIEW_STATEMENT, refused.reason)
    }

    @JsName("each_review_tag_is_required_once")
    @Test
    fun `each review tag is required once`() {
        for (name in listOf(ChannelTags.REVIEW_KEY, ChannelTags.REVIEW_SALT, ChannelTags.REVIEW_STATEMENT)) {
            val missing = assertFailsWith<ChannelException> {
                ReviewStatementMessage.decode(bound(buyer, tags().filter { it[0] != name }))
            }
            assertEquals(ChannelRejection.MISSING_REQUIRED_TAG, missing.reason)
            assertEquals(name, missing.tag)

            val twice = assertFailsWith<ChannelException> {
                ReviewStatementMessage.decode(bound(buyer, tags().also { list -> list += list.first { it[0] == name } }))
            }
            assertEquals(ChannelRejection.DUPLICATE_TAG, twice.reason)
            assertEquals(name, twice.tag)
        }
        assertEquals(
            ReviewStatementMessage.requiredTags().toSet(),
            setOf("nenya", "p", "order", "type", "review_key", "review_salt", "review_statement"),
        )
    }

    @JsName("a_review_tag_of_the_wrong_arity_or_form_is_refused_on_read")
    @Test
    fun `a review tag of the wrong arity or form is refused on read`() {
        val cases = listOf(
            ChannelTags.REVIEW_KEY to listOf("review_key"),
            ChannelTags.REVIEW_KEY to listOf("review_key", f.buyerReviewKey.uppercase(), backup),
            ChannelTags.REVIEW_KEY to listOf("review_key", f.buyerReviewKey.drop(1), backup),
            ChannelTags.REVIEW_SALT to listOf("review_salt", f.buyerSalt.uppercase()),
            ChannelTags.REVIEW_SALT to listOf("review_salt", f.buyerSalt + "00"),
            ChannelTags.REVIEW_SALT to listOf("review_salt"),
            ChannelTags.REVIEW_STATEMENT to listOf("review_statement"),
            ChannelTags.REVIEW_STATEMENT to listOf("review_statement", "{}"),
            ChannelTags.REVIEW_STATEMENT to listOf("review_statement", statement.replace("\"sig\":", "\"x\":")),
        )
        for ((name, tag) in cases) {
            val tags = tags().map { if (it[0] == name) tag else it }
            val refused = assertFailsWith<ChannelException> { ReviewStatementMessage.decode(bound(buyer, tags)) }
            assertEquals(ChannelRejection.MALFORMED_REVIEW_TAG, refused.reason, "$tag")
            assertEquals(name, refused.tag)
        }
    }

    @JsName("elements_after_a_review_tags_value_are_not_read")
    @Test
    fun `elements after a review tag's value are not read`() {
        // §19.2 checks the key's second element and each other tag's value; the backup is the
        // sender's own, and §4.3 ignores what nothing defines.
        val cases = listOf(
            listOf("review_key", f.buyerReviewKey),
            listOf("review_key", f.buyerReviewKey, ""),
            listOf("review_key", f.buyerReviewKey, backup, "x"),
            listOf("review_salt", f.buyerSalt, "x"),
            listOf("review_statement", statement, "x"),
        )
        for (tag in cases) {
            val tags = tags().map { if (it[0] == tag[0]) tag else it }
            val message = ReviewStatementMessage.decode(bound(buyer, tags))
            assertEquals(f.buyerReviewKey, message.reviewKey)
            assertEquals(f.buyerSalt, message.salt)
            assertEquals(statement, message.statement)
        }
    }

    @JsName("a_type_7_without_nenya_1_is_not_read_as_a_review_statement")
    @Test
    fun `a type=7 without nenya 1 is not read as a review statement`() {
        val foreign = tags().map { if (it[0] == "nenya") listOf("nenya", "2") else it }
        val refused = assertFailsWith<ChannelException> { bound(buyer, foreign) }
        assertEquals(ChannelRejection.UNSUPPORTED_VERSION, refused.reason)
        val none = assertFailsWith<ChannelException> { bound(buyer, tags().filter { it[0] != "nenya" }) }
        assertEquals(ChannelRejection.MISSING_REQUIRED_TAG, none.reason)
    }

    // ---------------------------------------------------------------- the extra-tag path

    @JsName("a_proposal_carrying_a_review_key_or_salt_is_refused_by_the_writer")
    @Test
    fun `a proposal carrying a review key or salt is refused by the writer`() {
        fun propose(extra: List<List<String>>): RumorBuild = RumorWriter.proposal(
            RumorEnvelope(buyer, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider)), extraTags = extra),
            proposal.order,
            proposal.item,
            proposal.terms,
            proposal.feeRecipient,
        )
        built(propose(emptyList()))
        for (tag in listOf(listOf("review_key", f.buyerReviewKey, backup), listOf("review_salt", f.buyerSalt))) {
            val refused = assertIs<RumorBuild.Refused>(propose(listOf(tag)))
            assertEquals(ChannelRejection.REVIEW_TAG_ON_PROPOSAL, refused.reason)
            assertEquals(tag[0], refused.tag)
            assertFalse(refused.detail.contains(tag[1]))
        }
    }

    @JsName("an_acceptance_built_with_q_and_the_salt_as_extra_tags_is_still_an_acceptance")
    @Test
    fun `an acceptance built with Q and the salt as extra tags is still an acceptance`() {
        val extra = listOf(
            listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey, backup),
            listOf(ChannelTags.REVIEW_SALT, f.sellerSalt),
        )
        val event = built(
            RumorWriter.statusUpdate(
                RumorEnvelope(provider, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(buyer)), extraTags = extra),
                proposal.order,
                OrderState.ACCEPTED,
                proposal.item,
                proposal.terms,
                proposal.feeRecipient,
            ),
        )
        assertEquals(extra, event.tags.takeLast(2))

        val update = OrderStatusMessage.decode(attributed(event))
        assertIs<Acceptance.Accepted>(proposal.accepts(update, provider))
        val keys = assertIs<AcceptanceKeys.Carried>(ReviewChecks.acceptanceKeys(update, provider, buyer))
        assertEquals(f.sellerReviewKey, keys.reviewKey)
        assertEquals(f.sellerSalt, keys.salt)
    }

    @JsName("a_provider_bill_built_with_a_bill_statement_as_an_extra_tag_reads_back")
    @Test
    fun `a provider bill built with a bill statement as an extra tag reads back`() {
        val preimageHex = PaymentFixtures.preimageHex(1).single()
        val invoice = SettlementFixtures.invoice(preimageHex, SettlementFixtures.amountFor(Payee.PROVIDER, SettlementFixtures.split()))
        val bill = f.billJson(f.paymentHash, f.buyerReviewKey, f.buyerSalt, buyer, provider)
        val answer = PaymentWriter.paymentRequest(
            RumorEnvelope(
                provider,
                SettlementFixtures.CREATED_AT,
                listOf(PubkeyRef(buyer)),
                extraTags = listOf(listOf(ChannelTags.REVIEW_STATEMENT, bill)),
            ),
            proposal.order,
            Payee.PROVIDER,
            Bolt11Reference.recognise(invoice),
        )
        val event = when (answer) {
            is PaymentBuild.Built -> answer.event
            is PaymentBuild.Refused -> fail("the bill was refused as ${answer.reason ?: answer.channelReason}: ${answer.detail}")
        }
        assertEquals(listOf(ChannelTags.REVIEW_STATEMENT, bill), event.tags.last())

        val request = PaymentRequest.decode(attributed(event), SettlementFixtures.split())
        assertIs<BillStatementCheck.Valid>(
            ReviewChecks.checkBillStatement(request, provider, buyer, f.buyerReviewKey, f.buyerSalt, f.secp()),
        )
    }
}
