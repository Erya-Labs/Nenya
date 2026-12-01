package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.channel.ChannelTags

/**
 * The tag names and fixed values §19 uses on a `kind:20404` statement and a `kind:31555` review.
 *
 * Every value here is compared exactly. §19 makes hex lowercase-only on both kinds, so nothing in
 * this package normalises case.
 *
 * Pure values: no clock, no randomness, no I/O.
 */
public object ReviewTags {

    /** `["nenya", "1"]`, on statements and reviews alike (§4.5). */
    public const val VERSION: String = "nenya"

    /** `["statement", "bill" | "order"]`: which statement this is. */
    public const val STATEMENT: String = "statement"

    /** `["payment_hash", "<64 hex>"]`: the payment hash of the provider's bill. Bill statements only. */
    public const val PAYMENT_HASH: String = "payment_hash"

    /** `["review_key", "<64 hex>"]`: the reviewer's per-order review key K. */
    public const val REVIEW_KEY: String = ChannelTags.REVIEW_KEY

    /** `["counterparty", "<64 hex>"]`: SHA-256(salt ‖ reviewer pubkey), the hidden reviewer. */
    public const val COUNTERPARTY: String = "counterparty"

    /** NIP-31's `["alt", "<text>"]`, with a fixed text on statements and reviews. */
    public const val ALT: String = "alt"

    /** `["d", "p:<subject>"]`: the review's address, one per author and subject. */
    public const val D: String = "d"

    /** `["p", "<subject>"]`: the reviewed pubkey. */
    public const val P: String = "p"

    /** GammaMarkets' `["rating", "<0..1>", "thumb"]`. */
    public const val RATING: String = "rating"

    /** `["review_statement", "<JSON>"]`: the subject's signed statement. */
    public const val REVIEW_STATEMENT: String = ChannelTags.REVIEW_STATEMENT

    /** `["preimage", "<64 hex>"]`: the bill's preimage. Reviews of a seller only. */
    public const val PREIMAGE: String = "preimage"

    /** `["salt", "<64 hex>"]`: the reviewer's own salt. Named reviews only. */
    public const val SALT: String = "salt"

    /** NIP-12's `["t", "nenya"]`, so reviews can be fetched by topic. */
    public const val TOPIC: String = "t"

    /** The value of [TOPIC] and of nothing else. */
    public const val TOPIC_VALUE: String = "nenya"

    /** The version value this build implements, as it appears in a tag. */
    public const val VERSION_VALUE: String = "1"

    /** The third element of the one rating §19 reads. Other rating categories are ignored. */
    public const val THUMB: String = "thumb"

    /** The prefix of a review's `d` value. */
    public const val D_PREFIX: String = "p:"

    /** The `alt` text of a bill statement, fixed so a signer shows the user what is being signed. */
    public const val BILL_ALT: String =
        "Nenya review permission: lets your buyer in one trade review you as a seller"

    /** The `alt` text of an order statement. */
    public const val ORDER_ALT: String =
        "Nenya review permission: lets your seller in one trade review you as a buyer"

    /** The `alt` text of a withdrawal. */
    public const val WITHDRAWN_ALT: String = "Review withdrawn"

    /** The `alt` text of a review of [stars] stars. */
    public fun reviewAlt(stars: Int): String = "Review: $stars of 5 stars"
}

/** Which statement a subject signed. */
public enum class StatementType(

    /** The value of the statement's `statement` tag. */
    public val token: String,
) {

    /** Signed by the provider over its bill. Lets the buyer review the provider as a seller. */
    BILL("bill"),

    /** Signed by the buyer. Lets the provider review the buyer as a buyer. */
    ORDER("order"),
    ;

    /** The role the subject of a review on this statement was reviewed in. */
    public val role: ReviewRole get() = if (this == BILL) ReviewRole.SELLER else ReviewRole.BUYER
}

/** The side of the trade the reviewed person was on. */
public enum class ReviewRole {

    /** The subject sold: the review carries a bill statement. */
    SELLER,

    /** The subject bought: the review carries an order statement. */
    BUYER,
}

/** Who signed a review. */
public enum class ReviewMode {

    /** Signed by the reviewer's main key, with the reviewer's salt published beside it. */
    NAMED,

    /** Signed by the per-order review key K. The public learns only who was reviewed. */
    ANONYMOUS,
}

/**
 * Why §19 refused a statement, a channel message's review values, a review or a review template.
 *
 * One enum for the whole package. Tests assert on these constants, not on wording. A refusal's
 * detail text never echoes a key, a salt, a preimage or any other value it was handed.
 */
public enum class ReviewRejection {

    /** An input that must be 64 lowercase hex characters is not, or a count is out of range. */
    MALFORMED_INPUT,

    /** A review key equals one of the two parties' main keys, or the reader's own review key. */
    REVIEW_KEY_COLLIDES,

    /** The statement is larger than §4.3's per-tag-value bound of 1024 bytes. */
    STATEMENT_TOO_LARGE,

    /** The statement is not one signed event in §7.1's object form. */
    STATEMENT_MALFORMED,

    /** The statement's claimed id is not its recomputed id (§4.1). */
    STATEMENT_ID_MISMATCH,

    /** The statement's signature was checked and refused. */
    STATEMENT_SIGNATURE_INVALID,

    /** A hex value in the statement's tags has uppercase letters (§4.3, §19.3). */
    STATEMENT_NOT_LOWERCASE_HEX,

    /**
     * The statement is not in the closed shape: a kind other than `20404`, a `created_at` other
     * than `0`, non-empty content, or tags other than exactly the ones listed, in order.
     */
    STATEMENT_WRONG_SHAPE,

    /** The statement is a bill where an order statement was needed, or the reverse. */
    STATEMENT_WRONG_TYPE,

    /** The statement is not signed by the party it must be signed by. */
    STATEMENT_WRONG_SIGNER,

    /** The statement's `review_key` is not the reader's own review key. */
    STATEMENT_WRONG_REVIEW_KEY,

    /** The statement's `counterparty` is not SHA-256 of the reader's own salt and pubkey. */
    STATEMENT_WRONG_COUNTERPARTY,

    /** The bill statement's `payment_hash` is not the payment hash of the bill's invoice. */
    STATEMENT_WRONG_PAYMENT_HASH,

    /** A message carries more than one `review_statement` tag, or one of the wrong arity. */
    STATEMENT_TAG_MALFORMED,

    /** The `type=7` is for another order than the proposal handed in. */
    NOT_THIS_ORDER,

    /** The `type=7` was sealed by someone other than the order's buyer. */
    SENDER_NOT_BUYER,

    /** The `type=3` was sealed by someone other than the order's provider. */
    SENDER_NOT_PROVIDER,

    /** The `type=2` is not the provider's own bill: another payee, or sealed by another key. */
    REQUEST_NOT_FROM_PROVIDER,

    /** The bill's invoice does not parse, so its payment hash cannot be read. */
    INVOICE_UNREADABLE,

    /** A `type=3` carries `review_key` or `review_salt` in the wrong form or more than once. */
    ACCEPTANCE_KEYS_MALFORMED,

    /** A star count outside 1 to 5. */
    STARS_OUT_OF_RANGE,

    /** A review of a seller needs the bill's preimage and none was given or found. */
    PREIMAGE_MISSING,

    /** A review of a buyer must not carry a preimage, and one was given or found. */
    PREIMAGE_FORBIDDEN,

    /** The preimage is not 64 lowercase hex characters, or there is more than one. */
    PREIMAGE_MALFORMED,

    /** SHA-256 of the preimage is not the statement's `payment_hash`. */
    PREIMAGE_MISMATCH,

    /** A named review needs exactly one `salt` and has none. */
    SALT_MISSING,

    /** An anonymous review must not carry a `salt`, and it does. */
    SALT_ON_ANONYMOUS,

    /** The salt is not 64 lowercase hex characters, or there is more than one. */
    SALT_MALFORMED,

    /** SHA-256(salt ‖ author pubkey) is not the statement's `counterparty`. */
    SALT_MISMATCH,

    /** The review's author is the reviewed person. */
    AUTHOR_IS_SUBJECT,

    /** The content carries a BOLT-11 invoice (§12 item 2). */
    CONTENT_CARRIES_INVOICE,

    /** The content carries one of the values the caller named as forbidden. */
    CONTENT_CARRIES_FORBIDDEN_VALUE,

    /** The clock reading or the previous `created_at` is negative, or the next second overflows. */
    CLOCK_BEFORE_EPOCH,

    /** The review is not one signed event in §7.1's object form, or breaks a §4.3 bound. */
    MALFORMED_REVIEW,

    /** The review's claimed id is not its recomputed id (§4.1). */
    REVIEW_ID_MISMATCH,

    /** The review's own signature was checked and refused. */
    REVIEW_SIGNATURE_INVALID,

    /** The event is not a `kind:31555`. */
    NOT_A_REVIEW,

    /**
     * The address is wrong: not exactly one `d` of the form `p:<64 lowercase hex>`, or not exactly
     * one `p`, or a `p` that differs from the `d` value's hex.
     */
    WRONG_ADDRESS,

    /** The review carries no `["nenya", "1"]`. */
    MISSING_VERSION,

    /** Not exactly one `thumb` rating, or one with the wrong arity or a value outside the set. */
    WRONG_RATING,

    /** The review carries a `rating` and no `review_statement`, or more than one statement. */
    WRONG_STATEMENT_COUNT,

    /** The statement inside the review is not signed by the review's subject. */
    STATEMENT_NOT_BY_SUBJECT,
}
