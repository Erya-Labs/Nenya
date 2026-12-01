package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.seam.KeySelectiveSecp256k1Ops
import dev.eryalabs.nenya.seam.SeamFixtures
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.WireEvent
import dev.eryalabs.nenya.wire.WireLimits
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** §19's verification, `decodeReview`, step by step, with the adversarial shapes. */
class ReviewVerifyTest {

    private val f = ReviewFixtures

    private fun decode(json: String, secp: Secp256k1Ops = f.secp()): ReviewDecode = decodeReview(json, secp)

    private fun refused(json: String): ReviewRejection = f.refusal(decode(json))

    private val preimageHex: String get() = SeamFixtures.lowerHex(f.preimage.bytes())

    // ---------------------------------------------------------------- valid

    @JsName("each_writer_output_signed_by_the_right_key_verifies_with_every_field")
    @Test
    fun `each writer output, signed by the right key, verifies with every field`() {
        val anonymous = f.valid(decode(f.anonymousOfSeller(stars = 4, content = "good")))
        assertEquals(ReviewMode.ANONYMOUS, anonymous.mode)
        assertEquals(ReviewRole.SELLER, anonymous.role)
        assertEquals(f.seller, anonymous.subject)
        assertEquals(f.buyerReviewKey, anonymous.author)
        assertEquals(f.buyerReviewKey, anonymous.reviewKey)
        assertEquals(4, anonymous.stars)
        assertEquals(f.DAY, anonymous.createdAt)
        assertEquals("good", anonymous.content)

        val named = f.valid(decode(f.namedOfSeller(stars = 1)))
        assertEquals(ReviewMode.NAMED, named.mode)
        assertEquals(f.buyer, named.author)
        assertEquals(1, named.stars)

        val ofBuyer = f.valid(decode(f.namedOfBuyer(stars = 3)))
        assertEquals(ReviewRole.BUYER, ofBuyer.role)
        assertEquals(f.buyer, ofBuyer.subject)
        assertEquals(f.sellerReviewKey, ofBuyer.reviewKey)
        assertEquals(ReviewMode.ANONYMOUS, f.valid(decode(f.anonymousOfBuyer())).mode)
    }

    @JsName("other_rating_categories_and_unknown_tags_are_ignored")
    @Test
    fun `other rating categories and unknown tags are ignored`() {
        val tags = f.sellerReviewTags(stars = 2).also {
            it += listOf("rating", "1", "quality")
            it += listOf("rating", "0.9")
            it += listOf("client", "anything")
        }
        assertEquals(2, f.valid(decode(f.rawReview(f.buyerReviewKey, tags))).stars)
    }

    @JsName("the_review_type_never_shows_a_preimage_or_salt")
    @Test
    fun `the review type never shows a preimage or salt`() {
        val named = decode(f.namedOfSeller())
        for (text in listOf(named.toString(), f.valid(named).toString())) {
            assertFalse(text.contains(preimageHex), text)
            assertFalse(text.contains(f.buyerSalt), text)
            assertFalse(text.contains(f.seller), text)
        }
    }

    // ---------------------------------------------------------------- step 1

    @JsName("a_forged_review_signature_is_refused")
    @Test
    fun `a forged review signature is refused`() {
        // The attack the outer check exists for: copy a real anonymous review's statement and
        // preimage, set the pubkey to K and the rating to 0, and sign with any other key.
        val tags = f.sellerReviewTags(stars = 1)
        val event = WireEvent(f.buyerReviewKey, f.DAY + 5, NenyaKind.REVIEW, tags, "")
        assertEquals(ReviewRejection.REVIEW_SIGNATURE_INVALID, refused(f.signed(event, by = f.stranger)))
    }

    @JsName("a_forged_statement_signature_inside_a_review_is_refused")
    @Test
    fun `a forged statement signature inside a review is refused`() {
        val statement = f.built(ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer))
        val forged = f.signed(statement, by = f.buyerReviewKey)
        val tags = f.sellerReviewTags(statement = forged)
        assertEquals(ReviewRejection.STATEMENT_SIGNATURE_INVALID, refused(f.rawReview(f.buyerReviewKey, tags)))
    }

    @JsName("a_review_whose_id_is_not_its_own_is_refused")
    @Test
    fun `a review whose id is not its own is refused`() {
        val json = f.anonymousOfSeller()
        val read = EventJson.read(json)
        val other = WireEvent(read.event.pubkey, read.event.createdAt + 1, read.event.kind, read.event.tags, read.event.content)
        assertEquals(
            ReviewRejection.REVIEW_ID_MISMATCH,
            refused(json.replace(read.claimedIdHex, EventId.of(other).toHex())),
        )
    }

    @JsName("with_no_verdict_a_review_is_not_checked_never_valid")
    @Test
    fun `with no verdict a review is not checked, never valid`() {
        for (json in listOf(f.anonymousOfSeller(), f.namedOfBuyer())) {
            assertIs<ReviewDecode.NotChecked>(decode(json, Secp256k1Ops.FAIL_CLOSED))
            assertIs<ReviewDecode.NotChecked>(decodeReview(json))
        }
        // A structural refusal is still reported without a verdict.
        val twoThumbs = f.sellerReviewTags().also { it += listOf("rating", "1", "thumb") }
        assertEquals(
            ReviewRejection.WRONG_RATING,
            f.refusal(decode(f.rawReview(f.buyerReviewKey, twoThumbs), Secp256k1Ops.FAIL_CLOSED)),
        )
    }

    @JsName("a_verdict_on_only_one_of_the_two_signatures_is_not_checked_never_valid")
    @Test
    fun `a verdict on only one of the two signatures is not checked, never valid`() {
        // A verifier that answers for one key only: the review's author, so the subject's statement
        // gets no verdict, and then the subject, so the review's own signature gets none. Either gap
        // alone keeps the review out of what is shown and counted.
        val cases = listOf(
            Triple("named, statement unanswered", f.namedOfSeller(), f.buyer),
            Triple("named, review unanswered", f.namedOfSeller(), f.seller),
            Triple("anonymous, statement unanswered", f.anonymousOfSeller(), f.buyerReviewKey),
            Triple("anonymous, review unanswered", f.anonymousOfSeller(), f.seller),
        )
        for ((what, json, answersFor) in cases) {
            val secp = KeySelectiveSecp256k1Ops(answersFor)
            assertIs<ReviewDecode.NotChecked>(decode(json, secp), what)
            assertEquals(1, secp.verdicts, "$what: exactly one of the two signatures got a verdict")

            val score = scoreReviews(f.seller, listOf(json), secp = KeySelectiveSecp256k1Ops(answersFor))
            assertEquals(1, score.notChecked, what)
            assertTrue(score.counted.isEmpty(), what)
            assertEquals(0, score.named.total.count + score.anonymous.total.count, what)
        }
        // The control: with both keys answered the same reviews are valid.
        for (json in listOf(f.namedOfSeller(), f.anonymousOfSeller())) f.valid(decode(json))
    }

    @JsName("the_reviews_own_pubkey_id_and_signature_are_read_in_either_case")
    @Test
    fun `the review's own pubkey, id and signature are read in either case`() {
        // §4.3's general read rule covers the event's own fields, and the pubkey is compared with
        // K in lowercase, so an uppercase spelling of K is still the anonymous author.
        val upper = f.valid(decode(f.rawReview(f.buyerReviewKey.uppercase(), f.sellerReviewTags())))
        assertEquals(ReviewMode.ANONYMOUS, upper.mode)
        assertEquals(f.buyerReviewKey, upper.author)
        val json = f.anonymousOfSeller()
        val read = EventJson.read(json)
        f.valid(decode(json.replace(read.claimedIdHex, read.claimedIdHex.uppercase())))
        val sig = read.signatureHex!!
        f.valid(decode(json.replace(sig, sig.uppercase())))
    }

    // ---------------------------------------------------------------- step 2

    @JsName("an_event_of_another_kind_is_not_a_review")
    @Test
    fun `an event of another kind is not a review`() {
        val event = WireEvent(f.buyerReviewKey, f.DAY, NenyaKind.REVIEW - 1, f.sellerReviewTags(), "")
        assertEquals(ReviewRejection.NOT_A_REVIEW, refused(f.signed(event)))
    }

    @JsName("a_d_or_p_that_does_not_name_one_subject_is_refused")
    @Test
    fun `a d or p that does not name one subject is refused`() {
        val cases = listOf(
            // d and p disagree.
            f.sellerReviewTags().also { it[1] = listOf("p", f.buyer) },
            f.sellerReviewTags().also { it[0] = listOf("d", "p:${f.buyer}") },
            // Uppercase d, uppercase p, no prefix, another prefix, a short value.
            f.sellerReviewTags().also { it[0] = listOf("d", "p:${f.seller.uppercase()}"); it[1] = listOf("p", f.seller.uppercase()) },
            f.sellerReviewTags().also { it[1] = listOf("p", f.seller.uppercase()) },
            f.sellerReviewTags().also { it[0] = listOf("d", f.seller) },
            f.sellerReviewTags().also { it[0] = listOf("d", "a:${f.seller}") },
            f.sellerReviewTags().also { it[0] = listOf("d", "p:${f.seller.drop(2)}") },
            // Two d, two p, none of either.
            f.sellerReviewTags().also { it += listOf("d", "p:${f.seller}") },
            f.sellerReviewTags().also { it += listOf("p", f.seller) },
            f.sellerReviewTags().also { it.removeAt(0) },
            f.sellerReviewTags().also { it.removeAt(1) },
        )
        for ((index, tags) in cases.withIndex()) {
            assertEquals(ReviewRejection.WRONG_ADDRESS, refused(f.rawReview(f.buyerReviewKey, tags)), "case $index")
        }
    }

    @JsName("a_review_without_nenya_1_is_refused")
    @Test
    fun `a review without nenya 1 is refused`() {
        val without = f.sellerReviewTags().filter { it[0] != "nenya" }
        assertEquals(ReviewRejection.MISSING_VERSION, refused(f.rawReview(f.buyerReviewKey, without)))
        val two = f.sellerReviewTags().map { if (it[0] == "nenya") listOf("nenya", "2") else it }
        assertEquals(ReviewRejection.MISSING_VERSION, refused(f.rawReview(f.buyerReviewKey, two)))
    }

    // ---------------------------------------------------------------- step 3

    @JsName("a_signed_withdrawal_is_withdrawn")
    @Test
    fun `a signed withdrawal is withdrawn`() {
        val json = f.signed(f.built(ReviewWriter.withdrawal(f.seller, f.buyerReviewKey, f.NOW, f.DAY)))
        val withdrawn = assertIs<ReviewDecode.Withdrawn>(decode(json))
        assertEquals(f.seller, withdrawn.subject)
        assertEquals(f.buyerReviewKey, withdrawn.author)
        assertEquals(f.DAY + 1, withdrawn.createdAt)
        assertIs<ReviewDecode.NotChecked>(decode(json, Secp256k1Ops.FAIL_CLOSED))
        val forged = f.signed(f.built(ReviewWriter.withdrawal(f.seller, f.buyerReviewKey, f.NOW, f.DAY)), by = f.stranger)
        assertEquals(ReviewRejection.REVIEW_SIGNATURE_INVALID, refused(forged))
    }

    // ---------------------------------------------------------------- step 4

    @JsName("two_thumb_ratings_are_refused")
    @Test
    fun `two thumb ratings are refused`() {
        val same = f.sellerReviewTags().also { it += listOf("rating", "1", "thumb") }
        val other = f.sellerReviewTags().also { it += listOf("rating", "0", "thumb") }
        assertEquals(ReviewRejection.WRONG_RATING, refused(f.rawReview(f.buyerReviewKey, same)))
        assertEquals(ReviewRejection.WRONG_RATING, refused(f.rawReview(f.buyerReviewKey, other)))
    }

    @JsName("a_rating_value_outside_the_exact_set_is_refused")
    @Test
    fun `a rating value outside the exact set is refused`() {
        for (value in listOf("1.0", "0.3", "0.50", ".5", "1e0", "-0", "0.0", "2", "", " 1")) {
            val tags = f.sellerReviewTags().also { it[2] = listOf("rating", value, "thumb") }
            assertEquals(ReviewRejection.WRONG_RATING, refused(f.rawReview(f.buyerReviewKey, tags)), "value '$value'")
        }
    }

    @JsName("a_thumb_rating_with_extra_elements_or_none_at_all_is_refused")
    @Test
    fun `a thumb rating with extra elements, or none at all, is refused`() {
        val extra = f.sellerReviewTags().also { it[2] = listOf("rating", "1", "thumb", "x") }
        assertEquals(ReviewRejection.WRONG_RATING, refused(f.rawReview(f.buyerReviewKey, extra)))
        val none = f.sellerReviewTags().also { it.removeAt(2) }
        assertEquals(ReviewRejection.WRONG_RATING, refused(f.rawReview(f.buyerReviewKey, none)))
        val unlabelled = f.sellerReviewTags().also { it[2] = listOf("rating", "1") }
        assertEquals(ReviewRejection.WRONG_RATING, refused(f.rawReview(f.buyerReviewKey, unlabelled)))
    }

    // ---------------------------------------------------------------- step 5

    @JsName("a_rating_without_a_statement_or_with_two_is_refused")
    @Test
    fun `a rating without a statement, or with two, is refused`() {
        val none = f.sellerReviewTags().filter { it[0] != "review_statement" }
        assertEquals(ReviewRejection.WRONG_STATEMENT_COUNT, refused(f.rawReview(f.buyerReviewKey, none)))
        val two = f.sellerReviewTags().also { it += listOf("review_statement", f.bill.toJson()) }
        assertEquals(ReviewRejection.WRONG_STATEMENT_COUNT, refused(f.rawReview(f.buyerReviewKey, two)))
    }

    @JsName("a_statement_that_breaks_the_closed_shape_is_refused_inside_a_review")
    @Test
    fun `a statement that breaks the closed shape is refused inside a review`() {
        val cases = mapOf(
            "extra tag" to f.rawStatement(tags = f.billTags().also { it += listOf("amount_msat", "90000000") }),
            "created_at" to f.rawStatement(createdAt = f.NOW),
            "content" to f.rawStatement(content = "portrait"),
            "order" to f.rawStatement(tags = f.billTags().also { val t = it[2]; it[2] = it[3]; it[3] = t }),
        )
        for ((name, statement) in cases) {
            val tags = f.sellerReviewTags(statement = statement)
            assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refused(f.rawReview(f.buyerReviewKey, tags)), name)
        }
        val upper = f.rawStatement(tags = f.billTags().also { it[3] = listOf("review_key", it[3][1].uppercase()) })
        assertEquals(
            ReviewRejection.STATEMENT_NOT_LOWERCASE_HEX,
            refused(f.rawReview(f.buyerReviewKey, f.sellerReviewTags(statement = upper))),
        )
    }

    @JsName("an_oversized_statement_is_refused")
    @Test
    fun `an oversized statement is refused`() {
        val raised = WireLimits(maxTagValueBytes = 4_096)
        val statement = f.rawStatement(tags = f.billTags().also { it[5] = listOf("alt", "x".repeat(1_100)) }, limits = raised)
        val event = WireEvent(f.buyerReviewKey, f.DAY, NenyaKind.REVIEW, f.sellerReviewTags(statement = statement), "")
        val json = f.signed(event, limits = raised)

        // §4.3's bound refuses the review itself; under raised bounds, the statement's own bound does.
        assertEquals(ReviewRejection.MALFORMED_REVIEW, refused(json))
        assertEquals(ReviewRejection.STATEMENT_TOO_LARGE, f.refusal(decodeReview(json, f.secp(), raised)))
    }

    @JsName("a_statement_not_signed_by_the_subject_is_refused")
    @Test
    fun `a statement not signed by the subject is refused`() {
        // The buyer's order statement embedded in a review whose d and p name the seller.
        val tags = f.sellerReviewTags(statement = f.order.toJson(), preimageHex = null)
        assertEquals(ReviewRejection.STATEMENT_NOT_BY_SUBJECT, refused(f.rawReview(f.sellerReviewKey, tags)))
    }

    // ---------------------------------------------------------------- step 6

    @JsName("a_preimage_that_does_not_hash_to_the_payment_hash_is_refused")
    @Test
    fun `a preimage that does not hash to the payment hash is refused`() {
        val wrong = f.sellerReviewTags(preimageHex = SeamFixtures.lowerHex(f.otherPreimage.bytes()))
        assertEquals(ReviewRejection.PREIMAGE_MISMATCH, refused(f.rawReview(f.buyerReviewKey, wrong)))
        // The payment hash itself is not its own preimage.
        val hash = f.sellerReviewTags(preimageHex = f.paymentHash.toHex())
        assertEquals(ReviewRejection.PREIMAGE_MISMATCH, refused(f.rawReview(f.buyerReviewKey, hash)))
    }

    @JsName("a_review_of_a_seller_without_a_preimage_or_with_a_malformed_one_is_refused")
    @Test
    fun `a review of a seller without a preimage, or with a malformed one, is refused`() {
        assertEquals(ReviewRejection.PREIMAGE_MISSING, refused(f.rawReview(f.buyerReviewKey, f.sellerReviewTags(preimageHex = null))))
        val upper = f.sellerReviewTags(preimageHex = preimageHex.uppercase())
        assertEquals(ReviewRejection.PREIMAGE_MALFORMED, refused(f.rawReview(f.buyerReviewKey, upper)))
        val two = f.sellerReviewTags().also { it += listOf("preimage", preimageHex) }
        assertEquals(ReviewRejection.PREIMAGE_MALFORMED, refused(f.rawReview(f.buyerReviewKey, two)))
    }

    @JsName("a_preimage_on_an_order_statement_is_refused")
    @Test
    fun `a preimage on an order statement is refused`() {
        // The seller knows its own preimage; publishing it in a review of the buyer is refused.
        val tags = f.sellerReviewTags(statement = f.order.toJson(), preimageHex = preimageHex, subject = f.buyer)
        assertEquals(ReviewRejection.PREIMAGE_FORBIDDEN, refused(f.rawReview(f.sellerReviewKey, tags)))
    }

    // ---------------------------------------------------------------- step 7

    @JsName("a_salt_on_an_anonymous_review_is_refused")
    @Test
    fun `a salt on an anonymous review is refused`() {
        val tags = f.sellerReviewTags(salt = f.buyerSalt)
        assertEquals(ReviewRejection.SALT_ON_ANONYMOUS, refused(f.rawReview(f.buyerReviewKey, tags)))
    }

    @JsName("a_named_review_without_a_salt_or_with_a_wrong_one_is_refused")
    @Test
    fun `a named review without a salt, or with a wrong one, is refused`() {
        assertEquals(ReviewRejection.SALT_MISSING, refused(f.rawReview(f.buyer, f.sellerReviewTags())))
        assertEquals(ReviewRejection.SALT_MISMATCH, refused(f.rawReview(f.buyer, f.sellerReviewTags(salt = f.sellerSalt))))
        // The right salt under another author does not open the commitment.
        assertEquals(ReviewRejection.SALT_MISMATCH, refused(f.rawReview(f.stranger, f.sellerReviewTags(salt = f.buyerSalt))))
        val upper = f.sellerReviewTags(salt = f.buyerSalt.uppercase())
        assertEquals(ReviewRejection.SALT_MALFORMED, refused(f.rawReview(f.buyer, upper)))
        val two = f.sellerReviewTags(salt = f.buyerSalt).also { it += listOf("salt", f.buyerSalt) }
        assertEquals(ReviewRejection.SALT_MALFORMED, refused(f.rawReview(f.buyer, two)))
    }

    // ---------------------------------------------------------------- step 8

    @JsName("a_review_by_its_subject_is_refused")
    @Test
    fun `a review by its subject is refused`() {
        // The seller signs a bill statement whose commitment opens to its own key, then names itself.
        val selfBill = f.verified(f.billJson(salt = f.sellerSalt, reviewer = f.seller))
        val tags = f.sellerReviewTags(statement = selfBill.toJson(), salt = f.sellerSalt)
        assertEquals(ReviewRejection.AUTHOR_IS_SUBJECT, refused(f.rawReview(f.seller, tags)))
    }

    @JsName("a_review_key_equal_to_the_subject_is_refused")
    @Test
    fun `a review key equal to the subject is refused`() {
        // No template builds this statement, so it is written raw: the seller names its own key as
        // K, then signs an "anonymous" review of itself with it.
        val statement = f.rawStatement(tags = f.billTags().also { it[3] = listOf("review_key", f.seller) })
        val tags = f.sellerReviewTags(statement = statement)
        assertEquals(ReviewRejection.AUTHOR_IS_SUBJECT, refused(f.rawReview(f.seller, tags)))
    }
}
