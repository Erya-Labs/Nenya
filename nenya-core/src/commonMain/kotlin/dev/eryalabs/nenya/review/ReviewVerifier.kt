package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.crypto.sha256
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.JsonException
import dev.eryalabs.nenya.wire.ReadEvent
import dev.eryalabs.nenya.wire.SignedEvent
import dev.eryalabs.nenya.wire.SignedEventCheck
import dev.eryalabs.nenya.wire.SignedEventRejection
import dev.eryalabs.nenya.wire.WireException
import dev.eryalabs.nenya.wire.WireLimits

/**
 * A §19 review that passed every verification step, both signatures included.
 *
 * Holds no preimage and no salt: those were checked and are not kept.
 */
public class Review internal constructor(

    /** The review's id, recomputed (§4.1). */
    public val id: EventId,

    /** The reviewed pubkey, 64 lowercase hex characters. */
    public val subject: String,

    /** The key that signed the review: the reviewer's main key, or K for an anonymous review. */
    public val author: String,

    /** Named or anonymous. */
    public val mode: ReviewMode,

    /** The side the subject was on: SELLER for a bill statement, BUYER for an order statement. */
    public val role: ReviewRole,

    /** 1 to 5. */
    public val stars: Int,

    /** The statement's review key K: one per order and party. */
    public val reviewKey: String,

    /** The review's `created_at`, verbatim. */
    public val createdAt: Long,

    /** The review's text, verbatim. */
    public val content: String,

    /**
     * The statement's `counterparty`. With [reviewKey] it names the statement, which is what
     * [scoreReviews] groups by (§19.6 step 4).
     */
    internal val counterparty: String,
) {

    /** Names the mode, the role and the stars. */
    override fun toString(): String = "Review(mode=${mode.name}, role=${role.name}, stars=$stars)"
}

/** What [decodeReview] answers. */
public sealed interface ReviewDecode {

    /** Every step held and both signatures verified. */
    public class Valid internal constructor(public val review: Review) : ReviewDecode {
        override fun toString(): String = "ReviewDecode.Valid($review)"
    }

    /**
     * A withdrawal whose signature verified: the author has no review of this subject.
     */
    public class Withdrawn internal constructor(
        public val id: EventId,
        public val subject: String,
        public val author: String,
        public val createdAt: Long,
    ) : ReviewDecode {
        override fun toString(): String = "ReviewDecode.Withdrawn"
    }

    /**
     * Every structural step held, and the injected verifier gave no verdict on the review's or the
     * statement's signature. Such a review is never shown or counted.
     */
    public class NotChecked internal constructor(public val detail: String) : ReviewDecode {
        override fun toString(): String = "ReviewDecode.NotChecked"
    }

    /** A step failed. [detail] never echoes a value. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : ReviewDecode {
        override fun toString(): String = "ReviewDecode.Refused(reason=$reason)"
    }
}

/**
 * §19's verification of one `kind:31555` review, given as text in §7.1's object form.
 *
 * 1. The review's id recomputes and its BIP-340 signature verifies against its own pubkey; the
 *    embedded statement's likewise (step 5). A signature checked and refused is a refusal. A missing
 *    verdict makes the answer [ReviewDecode.NotChecked] once every structural step has held.
 * 2. The kind is `31555`. Exactly one `d` of the form `p:<64 lowercase hex>`, exactly one `p` equal
 *    to that hex (the subject), and `["nenya", "1"]` present.
 * 3. No `rating` and no `review_statement`: [ReviewDecode.Withdrawn].
 * 4. Exactly one `rating` whose third element is `thumb`, with exactly three elements and a value
 *    of exactly `0`, `0.25`, `0.5`, `0.75` or `1`. Other rating categories are ignored.
 * 5. Exactly one `review_statement`, which passes the strict statement check and is signed by the
 *    subject.
 * 6. A bill statement needs exactly one `preimage` of 64 lowercase hex whose SHA-256 is the
 *    statement's `payment_hash`. An order statement carries no `preimage`.
 * 7. A review signed by the statement's review key K is anonymous and carries no `salt`. Any other
 *    is named and needs exactly one `salt` of 64 lowercase hex with SHA-256(salt ‖ author) equal to
 *    the statement's `counterparty`.
 * 8. The author is not the subject.
 *
 * Every hex value §19 defines, the `d` value included, is lowercase and compared exactly (§4.3); the
 * review's own id, pubkey and signature follow §4.3's general read rule. A tag carrying a value may
 * carry further elements, which are ignored, except `rating`, which has exactly three. Unknown tags
 * are ignored.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public fun decodeReview(
    eventJson: String,
    secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED,
    limits: WireLimits = WireLimits.DEFAULT,
): ReviewDecode {
    val read = try {
        EventJson.read(eventJson, limits)
    } catch (refused: JsonException) {
        return ReviewDecode.Refused(ReviewRejection.MALFORMED_REVIEW, "the JSON reader refused it as ${refused.reason}")
    } catch (refused: WireException) {
        return ReviewDecode.Refused(ReviewRejection.MALFORMED_REVIEW, "the event rules refused it as ${refused.reason}")
    }
    return ReviewVerification.decode(read, secp, limits)
}

/** The verification steps, shared by [decodeReview] and [scoreReviews]. */
internal object ReviewVerification {

    fun decode(read: ReadEvent, secp: Secp256k1Ops, limits: WireLimits): ReviewDecode =
        decode(read, SignedEvent.verify(read, secp, limits), secp, limits)

    /**
     * The same, with [signed], the answer `SignedEvent.verify` already gave for [read], standing in
     * for step 1's review half, so a caller that has it asks the verifier once per signature.
     */
    fun decode(read: ReadEvent, signed: SignedEventCheck, secp: Secp256k1Ops, limits: WireLimits): ReviewDecode {
        fun refuse(reason: ReviewRejection, detail: String) = ReviewDecode.Refused(reason, detail)

        // Step 1, the review's own half.
        val (id, outerVerified) = when (signed) {
            is SignedEventCheck.Verified -> signed.id to true
            is SignedEventCheck.NotChecked -> signed.id to false
            is SignedEventCheck.Refused -> return refuse(
                when (signed.reason) {
                    SignedEventRejection.ID_MISMATCH -> ReviewRejection.REVIEW_ID_MISMATCH
                    SignedEventRejection.SIGNATURE_INVALID -> ReviewRejection.REVIEW_SIGNATURE_INVALID
                    SignedEventRejection.MALFORMED_JSON,
                    SignedEventRejection.MALFORMED_EVENT,
                    SignedEventRejection.MISSING_SIGNATURE,
                    -> ReviewRejection.MALFORMED_REVIEW
                },
                "the review was refused as ${signed.reason}",
            )
        }
        val event = read.event
        // §4.3's general read rule: the event's own pubkey is read in either case and compared in
        // lowercase. Only the hex values §19 defines are lowercase-only.
        val author = event.pubkey.lowercase()

        // Step 2.
        if (event.kind != NenyaKind.REVIEW) {
            return refuse(ReviewRejection.NOT_A_REVIEW, "a §19 review is a kind:${NenyaKind.REVIEW}")
        }
        val tags = event.tags
        val subject = subjectOf(tags) ?: return refuse(
            ReviewRejection.WRONG_ADDRESS,
            "§19 needs exactly one `d` of the form p:<64 lowercase hex> and exactly one `p` equal to that hex",
        )
        if (tags.none { it == VERSION_TAG }) {
            return refuse(ReviewRejection.MISSING_VERSION, "§19 needs [\"nenya\", \"1\"]")
        }

        // Step 3.
        val ratings = tags.filter { it[0] == ReviewTags.RATING }
        val statements = tags.filter { it[0] == ReviewTags.REVIEW_STATEMENT }
        if (ratings.isEmpty() && statements.isEmpty()) {
            if (!outerVerified) return ReviewDecode.NotChecked(NOT_CHECKED)
            return ReviewDecode.Withdrawn(id, subject, author, event.createdAt)
        }

        // Step 4.
        val thumbs = ratings.filter { it.size > THUMB_INDEX && it[THUMB_INDEX] == ReviewTags.THUMB }
        val stars = thumbs.singleOrNull()
            ?.takeIf { it.size == RATING_ELEMENTS }
            ?.let { ReviewWriter.RATINGS.indexOf(it[1]) + 1 }
            ?.takeIf { it > 0 }
            ?: return refuse(
                ReviewRejection.WRONG_RATING,
                "§19 needs exactly one [\"rating\", v, \"thumb\"] with v exactly 0, 0.25, 0.5, 0.75 or 1",
            )

        // Step 5.
        val statementTag = statements.singleOrNull()?.takeIf { it.size >= VALUE_ELEMENTS }
            ?: return refuse(ReviewRejection.WRONG_STATEMENT_COUNT, "§19 needs exactly one review_statement, with a value")
        val read5 = when (val statementRead = ReviewStatements.read(statementTag[1], secp)) {
            is ReviewStatements.Read.Refused -> return refuse(statementRead.reason, statementRead.detail)
            is ReviewStatements.Read.Shaped -> statementRead
        }
        val statement = read5.statement
        if (statement.signer != subject) {
            return refuse(ReviewRejection.STATEMENT_NOT_BY_SUBJECT, "§19: the statement must be signed by the review's subject")
        }

        // Step 6.
        val preimages = tags.filter { it[0] == ReviewTags.PREIMAGE }
        when (statement.type) {
            StatementType.BILL -> {
                if (preimages.isEmpty()) {
                    return refuse(ReviewRejection.PREIMAGE_MISSING, "§19: a review of a seller carries the bill's preimage")
                }
                val preimage = preimages.singleOrNull()?.takeIf { it.size >= VALUE_ELEMENTS && ReviewHex.isLower(it[1]) }
                    ?: return refuse(ReviewRejection.PREIMAGE_MALFORMED, "§19 needs exactly one preimage of 64 lowercase hex")
                val hash = statement.paymentHash?.bytes()
                if (hash == null || !sha256(ReviewHex.bytes(preimage[1])).contentEquals(hash)) {
                    return refuse(ReviewRejection.PREIMAGE_MISMATCH, "SHA-256 of the preimage is not the statement's payment_hash")
                }
            }
            StatementType.ORDER -> if (preimages.isNotEmpty()) {
                return refuse(ReviewRejection.PREIMAGE_FORBIDDEN, "§19: a review of a buyer carries no preimage")
            }
        }

        // Step 7.
        val salts = tags.filter { it[0] == ReviewTags.SALT }
        val mode = if (author == statement.reviewKey) {
            if (salts.isNotEmpty()) {
                return refuse(ReviewRejection.SALT_ON_ANONYMOUS, "§19: an anonymous review carries no salt")
            }
            ReviewMode.ANONYMOUS
        } else {
            if (salts.isEmpty()) return refuse(ReviewRejection.SALT_MISSING, "§19: a named review carries its author's salt")
            val salt = salts.singleOrNull()?.takeIf { it.size >= VALUE_ELEMENTS && ReviewHex.isLower(it[1]) }
                ?: return refuse(ReviewRejection.SALT_MALFORMED, "§19 needs exactly one salt of 64 lowercase hex")
            if (ReviewHex.commitment(salt[1], author) != statement.counterparty) {
                return refuse(ReviewRejection.SALT_MISMATCH, "SHA-256(salt ‖ author) is not the statement's counterparty")
            }
            ReviewMode.NAMED
        }

        // Step 8.
        if (author == subject) return refuse(ReviewRejection.AUTHOR_IS_SUBJECT, "§19: nobody reviews themselves")

        if (!outerVerified || !read5.verified) return ReviewDecode.NotChecked(NOT_CHECKED)
        return ReviewDecode.Valid(
            Review(
                id, subject, author, mode, statement.role, stars, statement.reviewKey, event.createdAt, event.content,
                statement.counterparty,
            ),
        )
    }

    /**
     * The subject named by exactly one `d` of the form `p:<64 lowercase hex>` and exactly one `p`
     * equal to that hex, or `null`.
     */
    fun subjectOf(tags: List<List<String>>): String? {
        val d = tags.filter { it[0] == ReviewTags.D }.singleOrNull() ?: return null
        val value = d.getOrNull(1) ?: return null
        if (!value.startsWith(ReviewTags.D_PREFIX)) return null
        val subject = value.substring(ReviewTags.D_PREFIX.length)
        if (!ReviewHex.isLower(subject)) return null
        val p = tags.filter { it[0] == ReviewTags.P }.singleOrNull() ?: return null
        return if (p.getOrNull(1) == subject) subject else null
    }

    private val VERSION_TAG: List<String> = listOf(ReviewTags.VERSION, ReviewTags.VERSION_VALUE)

    private const val NOT_CHECKED: String =
        "the injected BIP-340 verifier gave no verdict for the review or its statement, so it is not shown or counted"

    private const val VALUE_ELEMENTS: Int = 2
    private const val RATING_ELEMENTS: Int = 3
    private const val THUMB_INDEX: Int = 2
}
