package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.channel.AttributedRumor
import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.channel.ProposalFixtures
import dev.eryalabs.nenya.channel.ReviewStatementMessage
import dev.eryalabs.nenya.channel.RumorBuild
import dev.eryalabs.nenya.channel.RumorEnvelope
import dev.eryalabs.nenya.channel.RumorWriter
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.tag.PubkeyRef
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.fail

/**
 * §19.2's rows a provider adds to its acceptance and its bill, and the backup of a review key read
 * back off a party's own copy (§19.1).
 */
class ReviewRowsTest {

    private val f = ReviewFixtures
    private val trade = SettlementFixtures.accepted()
    private val buyer = trade.proposal.buyer
    private val provider = trade.acceptance.provider

    /** The provider's backup of Q's secret: a ciphertext the fake signer computes, never typed. */
    private val backup = FakeCrypto.encrypt(FakeCrypto.conversationKey(provider, provider), "review key secret")

    private fun rows(build: ReviewRowsBuild): List<List<String>> = when (build) {
        is ReviewRowsBuild.Built -> build.rows
        is ReviewRowsBuild.Refused -> fail("the rows were refused as ${build.reason}: ${build.detail}")
    }

    private fun refusal(build: ReviewRowsBuild): ReviewRejection = assertIs<ReviewRowsBuild.Refused>(build).reason

    /** The trade's acceptance with [extra] rows after §7.6's own, sealed by the provider. */
    private fun acceptanceWith(extra: List<List<String>>) = ProposalFixtures.statusMessage(
        trade.update.encode().tags + extra,
        PROVIDER_INDEX,
    )

    @JsName("the_acceptance_rows_are_the_two_section_19_2_tags_and_read_back_with_their_backup")
    @Test
    fun `the acceptance rows are the two section 19_2 tags, and read back with their backup`() {
        val built = rows(ReviewRows.acceptance(f.sellerReviewKey, backup, f.sellerSalt, provider, buyer))
        assertEquals(
            listOf(
                listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey, backup),
                listOf(ChannelTags.REVIEW_SALT, f.sellerSalt),
            ),
            built,
        )

        val carried = assertIs<AcceptanceKeys.Carried>(ReviewChecks.acceptanceKeys(acceptanceWith(built), provider, buyer))
        assertEquals(f.sellerReviewKey, carried.reviewKey)
        assertEquals(f.sellerSalt, carried.salt)
        assertEquals(backup, carried.backup)
        assertFalse(backup in carried.toString() || f.sellerSalt in carried.toString())
    }

    @JsName("a_missing_or_empty_backup_reads_back_as_none")
    @Test
    fun `a missing or empty backup reads back as none`() {
        val salt = listOf(ChannelTags.REVIEW_SALT, f.sellerSalt)
        for (key in listOf(listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey), listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey, ""))) {
            val carried = assertIs<AcceptanceKeys.Carried>(ReviewChecks.acceptanceKeys(acceptanceWith(listOf(key, salt)), provider, buyer))
            assertNull(carried.backup, "${key.size} element(s)")
        }
    }

    @JsName("malformed_acceptance_rows_are_refused_and_so_is_a_key_equal_to_either_party")
    @Test
    fun `malformed acceptance rows are refused, and so is a key equal to either party`() {
        val malformed = listOf(
            ReviewRows.acceptance(f.sellerReviewKey.uppercase(), backup, f.sellerSalt, provider, buyer),
            ReviewRows.acceptance(f.sellerReviewKey, backup, f.sellerSalt.drop(2), provider, buyer),
            ReviewRows.acceptance(f.sellerReviewKey, "", f.sellerSalt, provider, buyer),
            ReviewRows.acceptance(f.sellerReviewKey, backup, f.sellerSalt, provider.uppercase(), buyer),
            ReviewRows.acceptance(f.sellerReviewKey, backup, f.sellerSalt, provider, ""),
        )
        for ((index, build) in malformed.withIndex()) {
            assertEquals(ReviewRejection.MALFORMED_INPUT, refusal(build), "case $index")
        }
        for (key in listOf(provider, buyer)) {
            assertEquals(ReviewRejection.REVIEW_KEY_COLLIDES, refusal(ReviewRows.acceptance(key, backup, f.sellerSalt, provider, buyer)))
        }
    }

    @JsName("the_bill_row_is_the_bill_statement_re_serialised_and_an_order_statement_is_refused")
    @Test
    fun `the bill row is the bill statement re-serialised, and an order statement is refused`() {
        assertEquals(listOf(listOf(ChannelTags.REVIEW_STATEMENT, f.bill.toJson())), rows(ReviewRows.bill(f.bill)))
        assertEquals(ReviewRejection.STATEMENT_WRONG_TYPE, refusal(ReviewRows.bill(f.order)))
        val built = ReviewRows.bill(f.bill)
        assertFalse(f.bill.toJson() in built.toString(), "the statement is not in the string form")
    }

    @JsName("the_buyers_backup_reads_back_off_its_own_type_7")
    @Test
    fun `the buyer's backup reads back off its own type=7`() {
        val buyerBackup = FakeCrypto.encrypt(FakeCrypto.conversationKey(buyer, buyer), "review key secret")
        val build = RumorWriter.reviewStatement(
            RumorEnvelope(buyer, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider))),
            trade.proposal.order,
            f.buyerReviewKey,
            buyerBackup,
            f.buyerSalt,
            f.orderJson(f.sellerReviewKey, f.sellerSalt, provider, buyer),
        )
        val event = (build as? RumorBuild.Built)?.event ?: fail("the type=7 must build: $build")
        val rumor = assertIs<AttributedRumor.Bound>(
            AttributedRumor.attribute(buyer, CheckedEvent.checkEventId(EventId.of(event).toHex(), event)),
        )
        val message = ReviewStatementMessage.decode(rumor)
        assertEquals(buyerBackup, message.reviewKeyBackup)
        assertFalse(buyerBackup in message.toString())
    }

    private companion object {
        const val PROVIDER_INDEX: Int = 1
    }
}
