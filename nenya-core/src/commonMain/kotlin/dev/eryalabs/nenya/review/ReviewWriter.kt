package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.collections.readOnlyListOf
import dev.eryalabs.nenya.crypto.sha256
import dev.eryalabs.nenya.listing.PublicEventInvoiceScan
import dev.eryalabs.nenya.payment.Preimage
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.WireEvent
import dev.eryalabs.nenya.wire.WireException

/**
 * A review's `created_at` (§19): the start of [now]'s UTC day, or `previous + 1` when the review
 * replaces an earlier version whose `created_at` was [previous] and that is later.
 *
 * Rounding to the day keeps the time of the trade out of the review. `null` for a negative
 * reading or a negative [previous] (a broken clock, or a broken record), and for a [previous] whose
 * next second does not fit in a `Long`.
 */
public fun reviewCreatedAt(now: Long, previous: Long? = null): Long? {
    if (now < 0L) return null
    val day = now - now % SECONDS_PER_DAY
    if (previous == null) return day
    if (previous < 0L || previous == Long.MAX_VALUE) return null
    return maxOf(day, previous + 1L)
}

private const val SECONDS_PER_DAY: Long = 86_400L

/** What [ReviewWriter] answers: the unsigned review for the app to sign, or a refusal. */
public sealed interface ReviewBuild {

    /**
     * The unsigned `kind:31555`. An anonymous review's `pubkey` is the review key K and the app
     * signs it locally with K's secret; a named review's is the reviewer's main key.
     */
    public class Built internal constructor(public val event: WireEvent) : ReviewBuild {

        /** Names the tag count only. A review of a seller carries a preimage. */
        override fun toString(): String = "ReviewBuild.Built(tags=${event.tags.size})"
    }

    /** The review was refused. [detail] never echoes an input. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : ReviewBuild {
        override fun toString(): String = "ReviewBuild.Refused(reason=$reason)"
    }
}

/**
 * The write half of §19's reviews: anonymous and named templates, and a withdrawal.
 *
 * Nothing is signed or published here. The tags are exactly [REVIEW_TAG_ORDER], with `preimage`
 * only on a review of a seller and `salt` only on a named review.
 *
 * ### What it refuses, in order
 *
 * 1. [ReviewRejection.CLOCK_BEFORE_EPOCH]: [reviewCreatedAt] gave no time.
 * 2. [ReviewRejection.STARS_OUT_OF_RANGE]: stars outside 1 to 5.
 * 3. For a named review, [ReviewRejection.MALFORMED_INPUT] for an author or salt that is not 64
 *    lowercase hex, and [ReviewRejection.SALT_MISMATCH] when SHA-256(salt ‖ author) is not the
 *    statement's `counterparty`, because such a review would not verify.
 * 4. [ReviewRejection.AUTHOR_IS_SUBJECT].
 * 5. The preimage rules: [ReviewRejection.PREIMAGE_MISSING] on a bill statement without one,
 *    [ReviewRejection.PREIMAGE_FORBIDDEN] on an order statement with one, and
 *    [ReviewRejection.PREIMAGE_MISMATCH] when its SHA-256 is not the statement's payment hash.
 * 6. [ReviewRejection.CONTENT_CARRIES_FORBIDDEN_VALUE]: the content contains, in any letter case,
 *    one of the caller's forbidden values (the order id, the listing coordinate, the invoice, the
 *    title). Empty forbidden values are skipped.
 * 7. [ReviewRejection.CONTENT_CARRIES_INVOICE]: the existing §12 invoice scan found a BOLT-11
 *    invoice in the content or a tag.
 * 8. [ReviewRejection.MALFORMED_REVIEW]: the event breaks a §4.3 bound, such as content length.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public object ReviewWriter {

    /** The order of a review's tags. `preimage` and `salt` are emitted only where the rules say. */
    public val REVIEW_TAG_ORDER: List<String> = readOnlyListOf(
        listOf(
            ReviewTags.D,
            ReviewTags.P,
            ReviewTags.RATING,
            ReviewTags.REVIEW_STATEMENT,
            ReviewTags.PREIMAGE,
            ReviewTags.SALT,
            ReviewTags.TOPIC,
            ReviewTags.VERSION,
            ReviewTags.ALT,
        ),
    )

    /** The order of a withdrawal's tags. */
    public val WITHDRAWAL_TAG_ORDER: List<String> = readOnlyListOf(
        listOf(ReviewTags.D, ReviewTags.P, ReviewTags.TOPIC, ReviewTags.VERSION, ReviewTags.ALT),
    )

    /**
     * An anonymous review, to be signed by the statement's review key K.
     *
     * @param statement the subject's verified statement, re-serialised into the review.
     * @param stars 1 to 5.
     * @param content optional plain text.
     * @param now the app's clock reading, in unix seconds.
     * @param previous the `created_at` of the version this one replaces, or `null`.
     * @param preimage the bill's preimage: required on a bill statement, refused on an order one.
     * @param forbidden values the content must not contain.
     */
    public fun anonymous(
        statement: ReviewStatement,
        stars: Int,
        content: String,
        now: Long,
        previous: Long? = null,
        preimage: Preimage? = null,
        forbidden: List<String> = emptyList(),
    ): ReviewBuild = review(statement, statement.reviewKey, null, stars, content, now, previous, preimage, forbidden)

    /**
     * A named review, to be signed by the reviewer's main key [author], publishing the reviewer's
     * own [salt] so anyone can check SHA-256(salt ‖ author) against the statement's `counterparty`.
     *
     * Other parameters as [anonymous].
     */
    public fun named(
        statement: ReviewStatement,
        author: String,
        salt: String,
        stars: Int,
        content: String,
        now: Long,
        previous: Long? = null,
        preimage: Preimage? = null,
        forbidden: List<String> = emptyList(),
    ): ReviewBuild = review(statement, author, salt, stars, content, now, previous, preimage, forbidden)

    /**
     * A withdrawal: a replacement with the same `d`, `p`, `t` and `nenya`, the `alt` text
     * "Review withdrawn", and no rating, statement, preimage or salt.
     *
     * @param subject the reviewed pubkey.
     * @param author the key that signed the review being withdrawn: K for an anonymous one.
     * @param previous the `created_at` of the review being withdrawn.
     */
    public fun withdrawal(subject: String, author: String, now: Long, previous: Long?): ReviewBuild {
        val createdAt = reviewCreatedAt(now, previous) ?: return clockRefusal()
        if (!ReviewHex.isLower(subject) || !ReviewHex.isLower(author)) {
            return refuse(ReviewRejection.MALFORMED_INPUT, "§19 fixes the subject and the author as 64 lowercase hex")
        }
        if (author == subject) return authorIsSubject()
        val tags = listOf(
            listOf(ReviewTags.D, ReviewTags.D_PREFIX + subject),
            listOf(ReviewTags.P, subject),
            listOf(ReviewTags.TOPIC, ReviewTags.TOPIC_VALUE),
            listOf(ReviewTags.VERSION, ReviewTags.VERSION_VALUE),
            listOf(ReviewTags.ALT, ReviewTags.WITHDRAWN_ALT),
        )
        return event(author, createdAt, tags, "")
    }

    private fun review(
        statement: ReviewStatement,
        author: String,
        salt: String?,
        stars: Int,
        content: String,
        now: Long,
        previous: Long?,
        preimage: Preimage?,
        forbidden: List<String>,
    ): ReviewBuild {
        val createdAt = reviewCreatedAt(now, previous) ?: return clockRefusal()
        val rating = RATINGS.getOrNull(stars - 1) ?: return refuse(
            ReviewRejection.STARS_OUT_OF_RANGE,
            "§19 reviews give 1 to 5 stars",
        )
        if (salt != null) {
            if (!ReviewHex.isLower(author) || !ReviewHex.isLower(salt)) {
                return refuse(ReviewRejection.MALFORMED_INPUT, "§19 fixes the author and the salt as 64 lowercase hex")
            }
            if (author == statement.reviewKey) {
                return refuse(
                    ReviewRejection.REVIEW_KEY_COLLIDES,
                    "a review signed by the review key is anonymous, and an anonymous review carries no salt",
                )
            }
            if (ReviewHex.commitment(salt, author) != statement.counterparty) {
                return refuse(
                    ReviewRejection.SALT_MISMATCH,
                    "SHA-256(salt ‖ author) is not this statement's counterparty, so the review would not verify",
                )
            }
        }
        val subject = statement.signer
        if (author == subject) return authorIsSubject()
        val preimageHex = when (statement.type) {
            StatementType.BILL -> {
                val given = preimage ?: return refuse(
                    ReviewRejection.PREIMAGE_MISSING,
                    "§19: a review of a seller carries the bill's preimage",
                )
                val bytes = given.bytes()
                val hash = statement.paymentHash
                if (hash == null || !sha256(bytes).contentEquals(hash.bytes())) {
                    return refuse(
                        ReviewRejection.PREIMAGE_MISMATCH,
                        "SHA-256 of the preimage is not the bill statement's payment hash",
                    )
                }
                ReviewHex.lower(bytes)
            }
            StatementType.ORDER -> {
                if (preimage != null) {
                    return refuse(ReviewRejection.PREIMAGE_FORBIDDEN, "§19: a review of a buyer carries no preimage")
                }
                null
            }
        }
        val lowered = content.lowercase()
        if (forbidden.any { it.isNotEmpty() && lowered.contains(it.lowercase()) }) {
            return refuse(
                ReviewRejection.CONTENT_CARRIES_FORBIDDEN_VALUE,
                "the content contains one of the values the caller named as forbidden",
            )
        }
        val tags = buildList {
            add(listOf(ReviewTags.D, ReviewTags.D_PREFIX + subject))
            add(listOf(ReviewTags.P, subject))
            add(listOf(ReviewTags.RATING, rating, ReviewTags.THUMB))
            add(listOf(ReviewTags.REVIEW_STATEMENT, statement.toJson()))
            if (preimageHex != null) add(listOf(ReviewTags.PREIMAGE, preimageHex))
            if (salt != null) add(listOf(ReviewTags.SALT, salt))
            add(listOf(ReviewTags.TOPIC, ReviewTags.TOPIC_VALUE))
            add(listOf(ReviewTags.VERSION, ReviewTags.VERSION_VALUE))
            add(listOf(ReviewTags.ALT, ReviewTags.reviewAlt(stars)))
        }
        if (PublicEventInvoiceScan.find(content, tags) != null) {
            return refuse(
                ReviewRejection.CONTENT_CARRIES_INVOICE,
                "§12 item 2: no invoice string may appear in a public event",
            )
        }
        return event(author, createdAt, tags, content)
    }

    private fun event(pubkey: String, createdAt: Long, tags: List<List<String>>, content: String): ReviewBuild {
        val event = try {
            WireEvent(pubkey, createdAt, NenyaKind.REVIEW, tags, content).also { EventId.of(it) }
        } catch (refused: WireException) {
            return refuse(ReviewRejection.MALFORMED_REVIEW, "§4.1 and §4.3 refused the review as ${refused.reason}")
        }
        return ReviewBuild.Built(event)
    }

    private fun clockRefusal(): ReviewBuild.Refused = refuse(
        ReviewRejection.CLOCK_BEFORE_EPOCH,
        "the clock reading or the previous created_at is negative, or the next second does not fit",
    )

    private fun authorIsSubject(): ReviewBuild.Refused =
        refuse(ReviewRejection.AUTHOR_IS_SUBJECT, "§19: nobody reviews themselves")

    private fun refuse(reason: ReviewRejection, detail: String): ReviewBuild.Refused =
        ReviewBuild.Refused(reason, detail)

    /** Stars 1 to 5 as GammaMarkets' thumb rating, (stars − 1) / 4, spelled exactly. */
    internal val RATINGS: List<String> = listOf("0", "0.25", "0.5", "0.75", "1")
}
