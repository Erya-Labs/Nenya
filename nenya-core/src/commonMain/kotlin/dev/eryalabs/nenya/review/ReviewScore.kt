package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.collections.readOnlyListOf
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.JsonException
import dev.eryalabs.nenya.wire.ReadEvent
import dev.eryalabs.nenya.wire.SignedEvent
import dev.eryalabs.nenya.wire.SignedEventCheck
import dev.eryalabs.nenya.wire.WireException
import dev.eryalabs.nenya.wire.WireLimits

/** One count of reviews: how many, the points, and how many were good, okay and bad. */
public class ScoreTally internal constructor(

    /** Reviews counted. */
    public val count: Int,

    /** Good minus bad. */
    public val points: Int,

    /** Reviews of 4 or 5 stars, each +1. */
    public val good: Int,

    /** Reviews of 3 stars, each 0. */
    public val okay: Int,

    /** Reviews of 1 or 2 stars, each −1. */
    public val bad: Int,
) {
    override fun toString(): String = "ScoreTally(count=$count, points=$points, good=$good, okay=$okay, bad=$bad)"
}

/** One mode's tallies: in total, as a seller and as a buyer. */
public class ScoreSummary internal constructor(
    public val total: ScoreTally,
    public val asSeller: ScoreTally,
    public val asBuyer: ScoreTally,
) {
    override fun toString(): String = "ScoreSummary(total=$total, asSeller=$asSeller, asBuyer=$asBuyer)"
}

/**
 * What [scoreReviews] answers: named and anonymous reviews counted separately, the reviews that
 * counted, and how many kept reviews could not be checked.
 */
public class ReviewScore internal constructor(

    /** Named reviews: the score. */
    public val named: ScoreSummary,

    /** Anonymous reviews, counted apart from the score. */
    public val anonymous: ScoreSummary,

    /** The reviews that counted, one per statement, newest first. */
    public val counted: List<Review>,

    /** Kept events whose signatures got no verdict from the injected verifier. Not counted. */
    public val notChecked: Int,
) {
    override fun toString(): String =
        "ReviewScore(named=$named, anonymous=$anonymous, notChecked=$notChecked)"
}

/**
 * §19's score for [subject] over [events], each a `kind:31555` in §7.1's object form.
 *
 * 1. Keep only events whose `d` and `p` name [subject]. Events that do not read, or whose id does
 *    not recompute, are dropped.
 * 2. Keep the newest event per (pubkey, `d`), comparing `created_at`, the lowest id winning a tie.
 *    This runs before step 3, so a withdrawal hides an older valid review of the same author. An
 *    event whose own signature the verifier refused takes no part, so a forged event cannot hide
 *    an author's real one.
 * 3. Verify each kept event with [decodeReview]'s steps. Drop refused and withdrawn ones; count
 *    the [ReviewDecode.NotChecked] ones in [ReviewScore.notChecked] and drop them.
 * 4. Group by statement: its review key K and its `counterparty`. In each group keep the newest
 *    named review if there is one, otherwise the newest anonymous one, so one trade counts at most
 *    once across both modes. Only the holder of K, or the author the commitment names with its
 *    salt, can add a review to a group, so a second statement the subject signs for the same K
 *    starts a group of its own and displaces nothing.
 * 5. Drop groups whose kept review is named by a key in [muted]. Muting comes after grouping, so a
 *    muted review's anonymous twin does not come back.
 * 6. 4 or 5 stars count +1 (good), 3 counts 0 (okay), 1 or 2 count −1 (bad).
 *
 * Each signature is put to [secp] once: the review's own answer from step 1 is reused in step 3.
 *
 * [subject] and [muted] are read in either case and compared in lowercase.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public fun scoreReviews(
    subject: String,
    events: List<String>,
    muted: Set<String> = emptySet(),
    secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED,
    limits: WireLimits = WireLimits.DEFAULT,
): ReviewScore {
    val target = subject.lowercase()
    val silenced = muted.map { it.lowercase() }.toSet()
    if (!ReviewHex.isLower(target)) return ReviewScoring.tally(emptyList(), 0)

    // Steps 1 and 2.
    val newest = mutableMapOf<String, ReviewScoring.Candidate>()
    for (text in events) {
        val candidate = ReviewScoring.candidate(text, target, secp, limits) ?: continue
        val current = newest[candidate.author]
        if (current == null || ReviewScoring.newer(candidate.createdAt, candidate.idHex, current.createdAt, current.idHex)) {
            newest[candidate.author] = candidate
        }
    }

    // Step 3.
    val valid = mutableListOf<Review>()
    var notChecked = 0
    for (candidate in newest.values) {
        when (val decoded = ReviewVerification.decode(candidate.read, candidate.signed, secp, limits)) {
            is ReviewDecode.Valid -> valid += decoded.review
            is ReviewDecode.NotChecked -> notChecked++
            is ReviewDecode.Withdrawn, is ReviewDecode.Refused -> Unit
        }
    }

    // Steps 4 and 5.
    val kept = valid.groupBy { it.reviewKey to it.counterparty }.values.mapNotNull { group ->
        val named = group.filter { it.mode == ReviewMode.NAMED }
        val pick = (named.ifEmpty { group }).reduce { best, next ->
            if (ReviewScoring.newer(next.createdAt, next.id.toHex(), best.createdAt, best.id.toHex())) next else best
        }
        if (pick.mode == ReviewMode.NAMED && pick.author in silenced) null else pick
    }
    return ReviewScoring.tally(kept, notChecked)
}

/** The score's helpers. */
internal object ReviewScoring {

    /**
     * A kept event: [signed] is the verifier's answer on its own signature, [SignedEventCheck.Verified]
     * or [SignedEventCheck.NotChecked], handed to step 3 so it is not asked again.
     */
    class Candidate(
        val read: ReadEvent,
        val signed: SignedEventCheck,
        val author: String,
        val createdAt: Long,
        val idHex: String,
    )

    /**
     * [text] as a candidate for [subject]'s score, or `null` when it does not read, is not a
     * review, does not name [subject] in its `d` and `p`, does not recompute its id, or carries a
     * signature the verifier refused.
     */
    fun candidate(text: String, subject: String, secp: Secp256k1Ops, limits: WireLimits): Candidate? {
        val read = try {
            EventJson.read(text, limits)
        } catch (refused: JsonException) {
            return null
        } catch (refused: WireException) {
            return null
        }
        val event = read.event
        if (event.kind != NenyaKind.REVIEW) return null
        val dValue = ReviewTags.D_PREFIX + subject
        if (event.tags.none { it[0] == ReviewTags.D && it.getOrNull(1) == dValue }) return null
        if (event.tags.none { it[0] == ReviewTags.P && it.getOrNull(1) == subject }) return null
        val signed = SignedEvent.verify(read, secp, limits)
        val id = when (signed) {
            is SignedEventCheck.Verified -> signed.id
            is SignedEventCheck.NotChecked -> signed.id
            is SignedEventCheck.Refused -> return null
        }
        return Candidate(read, signed, event.pubkey.lowercase(), event.createdAt, id.toHex())
    }

    /** Whether (createdAt, idHex) is newer than (otherCreatedAt, otherIdHex): later, or the lower id on a tie. */
    fun newer(createdAt: Long, idHex: String, otherCreatedAt: Long, otherIdHex: String): Boolean =
        createdAt > otherCreatedAt || (createdAt == otherCreatedAt && idHex < otherIdHex)

    fun tally(kept: List<Review>, notChecked: Int): ReviewScore {
        val ordered = kept.sortedWith(
            compareByDescending<Review> { it.createdAt }.thenBy { it.id.toHex() },
        )
        return ReviewScore(
            summary(ordered.filter { it.mode == ReviewMode.NAMED }),
            summary(ordered.filter { it.mode == ReviewMode.ANONYMOUS }),
            readOnlyListOf(ordered),
            notChecked,
        )
    }

    private fun summary(reviews: List<Review>): ScoreSummary = ScoreSummary(
        count(reviews),
        count(reviews.filter { it.role == ReviewRole.SELLER }),
        count(reviews.filter { it.role == ReviewRole.BUYER }),
    )

    private fun count(reviews: List<Review>): ScoreTally {
        val good = reviews.count { it.stars >= GOOD_FROM }
        val bad = reviews.count { it.stars <= BAD_TO }
        val okay = reviews.size - good - bad
        return ScoreTally(reviews.size, good - bad, good, okay, bad)
    }

    private const val GOOD_FROM: Int = 4
    private const val BAD_TO: Int = 2
}
