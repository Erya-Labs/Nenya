package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.channel.ChannelFixtures
import dev.eryalabs.nenya.seam.SeamFixtures
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.tag.NenyaKind
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

/** §19's review writer: exact tags and order, the preimage and salt rules, content, created_at. */
class ReviewWriterTest {

    private val f = ReviewFixtures

    private fun refusal(build: ReviewBuild): ReviewRejection = assertIs<ReviewBuild.Refused>(build).reason

    private val preimageHex: String get() = SeamFixtures.lowerHex(f.preimage.bytes())

    @JsName("an_anonymous_review_of_a_seller_has_exactly_the_tags_in_order_and_is_keyed_to_k")
    @Test
    fun `an anonymous review of a seller has exactly the tags, in order, and is keyed to K`() {
        val event = f.built(ReviewWriter.anonymous(f.bill, 4, "fast and kind", f.NOW, null, f.preimage))

        assertEquals(NenyaKind.REVIEW, event.kind)
        assertEquals(f.buyerReviewKey, event.pubkey)
        assertEquals(f.DAY, event.createdAt)
        assertEquals("fast and kind", event.content)
        assertEquals(
            listOf(
                listOf("d", "p:${f.seller}"),
                listOf("p", f.seller),
                listOf("rating", "0.75", "thumb"),
                listOf("review_statement", f.bill.toJson()),
                listOf("preimage", preimageHex),
                listOf("t", "nenya"),
                listOf("nenya", "1"),
                listOf("alt", "Review: 4 of 5 stars"),
            ),
            event.tags,
        )
        assertEquals(ReviewWriter.REVIEW_TAG_ORDER.filter { it != "salt" }, event.tags.map { it[0] })
    }

    @JsName("a_named_review_of_a_buyer_carries_the_salt_and_no_preimage")
    @Test
    fun `a named review of a buyer carries the salt and no preimage`() {
        val event = f.built(ReviewWriter.named(f.order, f.seller, f.sellerSalt, 2, "", f.NOW))

        assertEquals(f.seller, event.pubkey)
        assertEquals(
            listOf(
                listOf("d", "p:${f.buyer}"),
                listOf("p", f.buyer),
                listOf("rating", "0.25", "thumb"),
                listOf("review_statement", f.order.toJson()),
                listOf("salt", f.sellerSalt),
                listOf("t", "nenya"),
                listOf("nenya", "1"),
                listOf("alt", "Review: 2 of 5 stars"),
            ),
            event.tags,
        )
    }

    @JsName("stars_map_to_the_five_exact_rating_values")
    @Test
    fun `stars map to the five exact rating values`() {
        val values = (1..5).map { stars ->
            f.built(ReviewWriter.anonymous(f.order, stars, "", f.NOW)).tags.single { it[0] == "rating" }[1]
        }
        assertEquals(listOf("0", "0.25", "0.5", "0.75", "1"), values)
    }

    @JsName("stars_outside_one_to_five_are_refused")
    @Test
    fun `stars outside one to five are refused`() {
        for (stars in listOf(0, 6, -1, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals(ReviewRejection.STARS_OUT_OF_RANGE, refusal(ReviewWriter.anonymous(f.order, stars, "", f.NOW)))
        }
    }

    @JsName("a_review_of_a_seller_needs_the_matching_preimage")
    @Test
    fun `a review of a seller needs the matching preimage`() {
        assertEquals(ReviewRejection.PREIMAGE_MISSING, refusal(ReviewWriter.anonymous(f.bill, 5, "", f.NOW)))
        assertEquals(
            ReviewRejection.PREIMAGE_MISMATCH,
            refusal(ReviewWriter.anonymous(f.bill, 5, "", f.NOW, null, f.otherPreimage)),
        )
    }

    @JsName("a_review_of_a_buyer_refuses_a_preimage")
    @Test
    fun `a review of a buyer refuses a preimage`() {
        assertEquals(
            ReviewRejection.PREIMAGE_FORBIDDEN,
            refusal(ReviewWriter.anonymous(f.order, 5, "", f.NOW, null, f.preimage)),
        )
        assertEquals(
            ReviewRejection.PREIMAGE_FORBIDDEN,
            refusal(ReviewWriter.named(f.order, f.seller, f.sellerSalt, 5, "", f.NOW, null, f.preimage)),
        )
    }

    @JsName("a_named_review_refuses_a_salt_that_does_not_open_the_commitment")
    @Test
    fun `a named review refuses a salt that does not open the commitment`() {
        // Another salt, or the right salt under another author: neither opens the commitment.
        assertEquals(ReviewRejection.SALT_MISMATCH, refusal(ReviewWriter.named(f.order, f.seller, f.buyerSalt, 5, "", f.NOW)))
        assertEquals(ReviewRejection.SALT_MISMATCH, refusal(ReviewWriter.named(f.order, f.stranger, f.sellerSalt, 5, "", f.NOW)))
        assertEquals(ReviewRejection.MALFORMED_INPUT, refusal(ReviewWriter.named(f.order, f.seller, f.sellerSalt.uppercase(), 5, "", f.NOW)))
        assertEquals(ReviewRejection.MALFORMED_INPUT, refusal(ReviewWriter.named(f.order, f.seller.uppercase(), f.sellerSalt, 5, "", f.NOW)))
        // A named review signed by K would read as anonymous, which carries no salt.
        assertEquals(
            ReviewRejection.REVIEW_KEY_COLLIDES,
            refusal(ReviewWriter.named(f.order, f.sellerReviewKey, f.sellerSalt, 5, "", f.NOW)),
        )
    }

    @JsName("an_anonymous_review_carries_no_salt")
    @Test
    fun `an anonymous review carries no salt`() {
        val event = f.built(ReviewWriter.anonymous(f.order, 5, "", f.NOW))
        assertEquals(emptyList(), event.tags.filter { it[0] == "salt" })
    }

    @JsName("nobody_reviews_themselves")
    @Test
    fun `nobody reviews themselves`() {
        // A statement whose commitment opens to the subject's own key and salt would let the
        // subject name itself as the reviewer; the writer refuses that by name.
        val selfStatement = f.verified(f.orderJson(reviewer = f.buyer, salt = f.buyerSalt))
        assertEquals(
            ReviewRejection.AUTHOR_IS_SUBJECT,
            refusal(ReviewWriter.named(selfStatement, f.buyer, f.buyerSalt, 5, "", f.NOW)),
        )
        assertEquals(
            ReviewRejection.AUTHOR_IS_SUBJECT,
            refusal(ReviewWriter.withdrawal(f.seller, f.seller, f.NOW, null)),
        )
    }

    @JsName("content_carrying_a_bolt11_invoice_is_refused_in_either_case")
    @Test
    fun `content carrying a BOLT-11 invoice is refused, in either case`() {
        val invoice = SettlementFixtures.defaultInvoice()
        for (content in listOf(invoice, "pay me at lightning:$invoice please", invoice.uppercase())) {
            assertEquals(
                ReviewRejection.CONTENT_CARRIES_INVOICE,
                refusal(ReviewWriter.anonymous(f.order, 5, content, f.NOW)),
            )
        }
    }

    @JsName("content_carrying_a_forbidden_value_is_refused_in_any_letter_case")
    @Test
    fun `content carrying a forbidden value is refused, in any letter case`() {
        val orderId = ChannelFixtures.orderHexFor(0)
        val coordinate = "${NenyaKind.OFFER}:${f.seller}:portrait"
        val forbidden = listOf(orderId, coordinate, "Portrait of a cat", "")
        for (content in listOf("order $orderId", "see ${coordinate.uppercase()}", "my portrait of a cat")) {
            assertEquals(
                ReviewRejection.CONTENT_CARRIES_FORBIDDEN_VALUE,
                refusal(ReviewWriter.anonymous(f.order, 5, content, f.NOW, forbidden = forbidden)),
            )
        }
        // An empty forbidden value forbids nothing, and other text passes.
        f.built(ReviewWriter.anonymous(f.order, 5, "quick and clear", f.NOW, forbidden = forbidden))
    }

    @JsName("content_past_s4_3_s_bound_is_refused_by_value")
    @Test
    fun `content past §4-3's bound is refused by value`() {
        assertEquals(
            ReviewRejection.MALFORMED_REVIEW,
            refusal(ReviewWriter.anonymous(f.order, 5, "x".repeat(20_000), f.NOW)),
        )
    }

    @JsName("created_at_is_the_start_of_the_utc_day_or_one_second_after_the_previous_version")
    @Test
    fun `created_at is the start of the UTC day, or one second after the previous version`() {
        assertEquals(f.DAY, reviewCreatedAt(f.NOW))
        assertEquals(f.DAY, reviewCreatedAt(f.DAY))
        assertEquals(f.DAY - 86_400L, reviewCreatedAt(f.DAY - 1))
        assertEquals(0L, reviewCreatedAt(0L))
        assertEquals(f.DAY, reviewCreatedAt(f.NOW, f.DAY - 86_400L))
        assertEquals(f.DAY + 1, reviewCreatedAt(f.NOW, f.DAY))
        assertEquals(f.DAY + 8, reviewCreatedAt(f.NOW, f.DAY + 7))
        assertNull(reviewCreatedAt(-1L))
        assertNull(reviewCreatedAt(f.NOW, -1L))
        assertNull(reviewCreatedAt(f.NOW, Long.MAX_VALUE))

        val edited = f.built(ReviewWriter.anonymous(f.order, 3, "", f.NOW, f.DAY))
        assertEquals(f.DAY + 1, edited.createdAt)
        assertEquals(ReviewRejection.CLOCK_BEFORE_EPOCH, refusal(ReviewWriter.anonymous(f.order, 3, "", -5L)))
    }

    @JsName("a_withdrawal_keeps_the_address_and_carries_nothing_else")
    @Test
    fun `a withdrawal keeps the address and carries nothing else`() {
        val event = f.built(ReviewWriter.withdrawal(f.seller, f.buyerReviewKey, f.NOW, f.DAY))

        assertEquals(f.buyerReviewKey, event.pubkey)
        assertEquals(f.DAY + 1, event.createdAt)
        assertEquals("", event.content)
        assertEquals(
            listOf(
                listOf("d", "p:${f.seller}"),
                listOf("p", f.seller),
                listOf("t", "nenya"),
                listOf("nenya", "1"),
                listOf("alt", "Review withdrawn"),
            ),
            event.tags,
        )
        assertEquals(ReviewWriter.WITHDRAWAL_TAG_ORDER, event.tags.map { it[0] })
        assertEquals(ReviewRejection.MALFORMED_INPUT, refusal(ReviewWriter.withdrawal(f.seller.uppercase(), f.buyer, f.NOW, null)))
    }

    @JsName("no_writer_answer_shows_the_preimage_or_the_salt")
    @Test
    fun `no writer answer shows the preimage or the salt`() {
        val builds = listOf(
            ReviewWriter.anonymous(f.bill, 5, "", f.NOW, null, f.preimage),
            ReviewWriter.named(f.bill, f.buyer, f.buyerSalt, 5, "", f.NOW, null, f.preimage),
            ReviewWriter.named(f.order, f.seller, f.buyerSalt, 5, "", f.NOW),
        )
        for (build in builds) {
            val shown = build.toString()
            assertFalse(shown.contains(preimageHex), shown)
            assertFalse(shown.contains(f.buyerSalt), shown)
            if (build is ReviewBuild.Refused) assertFalse(build.detail.contains(f.buyerSalt))
        }
        assertFalse(f.preimage.toString().contains(preimageHex))
    }
}
