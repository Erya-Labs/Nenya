package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.seam.FakeKey
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.WireEvent
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** §19's score: newest per author before verifying, one review per statement, mute after grouping. */
class ReviewScoreTest {

    private val f = ReviewFixtures

    private fun score(events: List<String>, muted: Set<String> = emptySet(), subject: String = f.seller): ReviewScore =
        scoreReviews(subject, events, muted, f.secp())

    private fun assertTally(tally: ScoreTally, count: Int, points: Int, good: Int, okay: Int, bad: Int) {
        assertEquals(listOf(count, points, good, okay, bad), listOf(tally.count, tally.points, tally.good, tally.okay, tally.bad), "$tally")
    }

    @JsName("points_and_counts_follow_the_star_bands_named_and_anonymous_apart")
    @Test
    fun `points and counts follow the star bands, named and anonymous apart`() {
        // Three trades of the seller's, with three buyers. A buyer has one review of a subject at
        // a time, because the address is (author, p:<subject>).
        val second = f.verified(f.billJson(reviewKey = FakeKey(SECOND_R).hex, reviewer = f.stranger, salt = f.salt(SECOND_SALT)))
        val third = f.verified(
            f.billJson(reviewKey = FakeKey(THIRD_R).hex, reviewer = f.otherStranger, salt = f.salt(THIRD_SALT)),
        )
        val events = listOf(
            f.namedOfSeller(stars = 5),
            f.signed(f.built(ReviewWriter.named(second, f.stranger, f.salt(SECOND_SALT), 3, "", f.NOW, null, f.preimage))),
            f.signed(f.built(ReviewWriter.anonymous(third, 1, "", f.NOW, null, f.preimage))),
        )
        val result = score(events)

        assertTally(result.named.total, count = 2, points = 1, good = 1, okay = 1, bad = 0)
        assertTally(result.named.asSeller, count = 2, points = 1, good = 1, okay = 1, bad = 0)
        assertTally(result.named.asBuyer, count = 0, points = 0, good = 0, okay = 0, bad = 0)
        assertTally(result.anonymous.total, count = 1, points = -1, good = 0, okay = 0, bad = 1)
        assertEquals(3, result.counted.size)
        assertEquals(0, result.notChecked)
    }

    @JsName("each_star_count_falls_in_its_band")
    @Test
    fun `each star count falls in its band`() {
        for ((stars, points) in listOf(1 to -1, 2 to -1, 3 to 0, 4 to 1, 5 to 1)) {
            val result = score(listOf(f.namedOfSeller(stars = stars)))
            assertEquals(points, result.named.total.points, "$stars stars")
            assertEquals(1, result.named.total.count)
        }
    }

    @JsName("reviews_of_a_subject_as_buyer_and_as_seller_are_tallied_by_role")
    @Test
    fun `reviews of a subject as buyer and as seller are tallied by role`() {
        // The buyer reviewed as a buyer by the seller, and as a seller in a trade where it sold.
        val sold = f.verified(
            f.billJson(signer = f.buyer, reviewKey = FakeKey(THIRD_R).hex, reviewer = f.stranger, salt = f.salt(THIRD_SALT)),
        )
        val events = listOf(
            f.namedOfBuyer(stars = 2),
            f.signed(f.built(ReviewWriter.named(sold, f.stranger, f.salt(THIRD_SALT), 4, "", f.NOW, null, f.preimage))),
        )
        val result = score(events, subject = f.buyer)

        assertTally(result.named.asBuyer, count = 1, points = -1, good = 0, okay = 0, bad = 1)
        assertTally(result.named.asSeller, count = 1, points = 1, good = 1, okay = 0, bad = 0)
        assertTally(result.named.total, count = 2, points = 0, good = 1, okay = 0, bad = 1)
    }

    @JsName("only_events_whose_d_and_p_name_the_subject_are_scored")
    @Test
    fun `only events whose d and p name the subject are scored`() {
        val events = listOf(f.namedOfSeller(), f.namedOfBuyer(), "not json", "{}")
        assertEquals(1, score(events).named.total.count)
        assertEquals(1, score(events, subject = f.buyer).named.total.count)
        assertEquals(0, score(events, subject = f.stranger).named.total.count)
        // The subject is read in either case.
        assertEquals(1, score(events, subject = f.seller.uppercase()).named.total.count)
        assertEquals(0, score(events, subject = "not a key").named.total.count)
    }

    @JsName("a_withdrawal_hides_an_older_valid_review_by_the_same_author")
    @Test
    fun `a withdrawal hides an older valid review by the same author`() {
        val review = f.namedOfSeller(stars = 1, now = f.NOW)
        val withdrawal = f.signed(f.built(ReviewWriter.withdrawal(f.seller, f.buyer, f.NOW, f.DAY)))

        assertEquals(1, score(listOf(review)).named.total.count)
        assertEquals(0, score(listOf(review, withdrawal)).named.total.count)
        assertEquals(0, score(listOf(withdrawal, review)).named.total.count)
        // An edit, newer than the withdrawal, brings it back.
        val edit = f.namedOfSeller(stars = 4, now = f.NOW, previous = f.DAY + 1)
        assertEquals(4, score(listOf(review, withdrawal, edit)).counted.single().stars)
    }

    @JsName("a_newer_event_with_a_forged_signature_hides_nothing")
    @Test
    fun `a newer event with a forged signature hides nothing`() {
        val review = f.namedOfSeller(stars = 5)
        val forgedWithdrawal = f.signed(
            f.built(ReviewWriter.withdrawal(f.seller, f.buyer, f.NOW, f.DAY)),
            by = f.stranger,
        )
        assertEquals(5, score(listOf(review, forgedWithdrawal)).counted.single().stars)
    }

    @JsName("the_newest_version_by_an_author_counts_and_the_lowest_id_wins_a_tie")
    @Test
    fun `the newest version by an author counts, and the lowest id wins a tie`() {
        val older = f.namedOfSeller(stars = 1, now = f.NOW - 86_400L)
        val newer = f.namedOfSeller(stars = 5, now = f.NOW)
        assertEquals(5, score(listOf(older, newer)).counted.single().stars)
        assertEquals(5, score(listOf(newer, older)).counted.single().stars)

        val a = f.namedOfSeller(stars = 2, content = "a")
        val b = f.namedOfSeller(stars = 4, content = "b")
        val lowest = listOf(a, b).minBy { idOf(it) }
        val expected = if (lowest == a) 2 else 4
        assertEquals(expected, score(listOf(a, b)).counted.single().stars)
        assertEquals(expected, score(listOf(b, a)).counted.single().stars)
    }

    @JsName("one_k_counts_once_named_first_across_both_modes")
    @Test
    fun `one K counts once, named first, across both modes`() {
        val anonymous = f.anonymousOfSeller(stars = 1)
        val named = f.namedOfSeller(stars = 5)

        val both = score(listOf(anonymous, named))
        assertTally(both.named.total, count = 1, points = 1, good = 1, okay = 0, bad = 0)
        assertEquals(0, both.anonymous.total.count)

        val alone = score(listOf(anonymous))
        assertEquals(1, alone.anonymous.total.count)
        assertEquals(0, alone.named.total.count)
    }

    @JsName("a_second_statement_the_subject_signs_for_a_reviewers_k_displaces_nothing")
    @Test
    fun `a second statement the subject signs for a reviewer's K displaces nothing`() {
        // The subject reads K off the buyer's review and signs a second bill statement naming it,
        // committing to an account of its own. That account's newer named 5-star review verifies.
        // Grouped by K alone it would replace the buyer's 1-star review, named or anonymous; grouped
        // by statement it is a review of its own, a self-review §13 already names.
        val puppetSalt = f.salt(PUPPET_SALT)
        val puppetStatement = f.verified(f.billJson(reviewKey = f.buyerReviewKey, salt = puppetSalt, reviewer = f.stranger))
        assertEquals(f.buyerReviewKey, puppetStatement.reviewKey)
        val puppet = f.signed(
            f.built(ReviewWriter.named(puppetStatement, f.stranger, puppetSalt, 5, "", f.NOW, f.DAY + 10, f.preimage)),
        )

        val named = score(listOf(f.namedOfSeller(stars = 1), puppet))
        assertEquals(setOf(f.buyer to 1, f.stranger to 5), named.counted.map { it.author to it.stars }.toSet())
        assertTally(named.named.total, count = 2, points = 0, good = 1, okay = 0, bad = 1)

        val anonymous = score(listOf(f.anonymousOfSeller(stars = 1), puppet))
        assertTally(anonymous.anonymous.total, count = 1, points = -1, good = 0, okay = 0, bad = 1)
        assertTally(anonymous.named.total, count = 1, points = 1, good = 1, okay = 0, bad = 0)

        // Muting the puppet takes only its own review with it.
        val muted = score(listOf(f.anonymousOfSeller(stars = 1), puppet), muted = setOf(f.stranger))
        assertEquals(1, muted.anonymous.total.count)
        assertEquals(0, muted.named.total.count)
    }

    @JsName("each_signature_is_put_to_the_verifier_once")
    @Test
    fun `each signature is put to the verifier once`() {
        // A kept review has two signatures, its own and its statement's; the review's own answer from
        // step 1 is reused in step 3, so a verifier that answers differently when asked again is
        // never read twice.
        val secp = f.secp()
        val result = scoreReviews(f.seller, listOf(f.namedOfSeller(), f.anonymousOfBuyer()), secp = secp)
        assertEquals(1, result.named.total.count)
        // The review of the buyer names another subject and is dropped before any signature check.
        assertEquals(2, secp.calls)

        val two = f.secp()
        scoreReviews(f.seller, listOf(f.namedOfSeller(stars = 1, now = f.NOW - 86_400L), f.namedOfSeller()), secp = two)
        // Both copies have their own signature checked in step 1; only the newest reaches step 3.
        assertEquals(3, two.calls)
    }

    @JsName("five_hundred_named_links_from_one_k_count_once")
    @Test
    fun `five hundred named links from one K count once`() {
        // The holder of K cannot vouch for other keys: a named review verifies only for the author
        // whose salt and pubkey the subject committed to. So every one of these is refused, with
        // the real buyer's salt or with a salt of its own, and the real one counts once.
        val events = mutableListOf(f.namedOfSeller(stars = 5))
        for (index in 0 until SOCK_PUPPETS) {
            val puppet = FakeKey(PUPPET_STREAM + index).hex
            val salt = if (index % 2 == 0) f.buyerSalt else f.salt(PUPPET_STREAM.toInt() + index)
            val tags = f.sellerReviewTags(salt = salt)
            events += f.rawReview(puppet, tags)
        }
        assertEquals(SOCK_PUPPETS + 1, events.size)

        val result = score(events)
        assertEquals(1, result.named.total.count)
        assertEquals(1, result.counted.size)
        assertEquals(f.buyer, result.counted.single().author)
        assertEquals(0, result.anonymous.total.count)
    }

    @JsName("muting_comes_after_grouping_so_an_anonymous_twin_does_not_come_back")
    @Test
    fun `muting comes after grouping, so an anonymous twin does not come back`() {
        val events = listOf(f.anonymousOfSeller(stars = 1), f.namedOfSeller(stars = 1))

        val muted = score(events, muted = setOf(f.buyer))
        assertEquals(0, muted.named.total.count)
        assertEquals(0, muted.anonymous.total.count)
        assertEquals(emptyList(), muted.counted)

        // Muting is read in either case, and muting a key that wrote nothing changes nothing.
        assertEquals(0, score(events, muted = setOf(f.buyer.uppercase())).named.total.count)
        assertEquals(1, score(events, muted = setOf(f.stranger)).named.total.count)
        // Muting applies to named reviews: an anonymous review has no main key to mute.
        assertEquals(1, score(listOf(f.anonymousOfSeller()), muted = setOf(f.buyerReviewKey)).anonymous.total.count)
    }

    @JsName("unverifiable_reviews_are_counted_apart_and_never_scored")
    @Test
    fun `unverifiable reviews are counted apart and never scored`() {
        val result = scoreReviews(f.seller, listOf(f.namedOfSeller(), f.anonymousOfBuyer()), secp = Secp256k1Ops.FAIL_CLOSED)
        assertEquals(0, result.named.total.count)
        assertEquals(0, result.anonymous.total.count)
        assertEquals(1, result.notChecked)
        assertTrue(result.counted.isEmpty())
    }

    @JsName("refused_reviews_are_dropped_and_the_rest_still_count")
    @Test
    fun `refused reviews are dropped and the rest still count`() {
        val twoThumbs = f.rawReview(f.stranger, f.sellerReviewTags(salt = f.buyerSalt).also { it += listOf("rating", "1", "thumb") })
        val forged = f.signed(WireEvent(f.otherStranger, f.DAY, NenyaKind.REVIEW, f.sellerReviewTags(), ""), by = f.stranger)
        val result = score(listOf(twoThumbs, forged, f.anonymousOfSeller(stars = 4)))
        assertEquals(1, result.anonymous.total.count)
        assertEquals(0, result.named.total.count)
    }

    private fun idOf(json: String): String = EventId.of(dev.eryalabs.nenya.wire.EventJson.read(json).event).toHex()

    private companion object {
        const val SOCK_PUPPETS: Int = 500
        const val PUPPET_STREAM: Long = 5_000L
        const val SECOND_R: Long = 301L
        const val THIRD_R: Long = 302L
        const val SECOND_SALT: Int = 21
        const val THIRD_SALT: Int = 22
        const val PUPPET_SALT: Int = 99
    }
}
