package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.collections.readOnlyListOf
import dev.eryalabs.nenya.payment.PaymentHash
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.text.strictUtf8OrNull
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.JsonException
import dev.eryalabs.nenya.wire.SignedEvent
import dev.eryalabs.nenya.wire.SignedEventCheck
import dev.eryalabs.nenya.wire.SignedEventRejection
import dev.eryalabs.nenya.wire.WireEvent
import dev.eryalabs.nenya.wire.WireException
import dev.eryalabs.nenya.wire.WireLimits

/**
 * A §19 statement whose closed shape this library checked and whose BIP-340 signature the injected
 * verifier accepted, over the id this library recomputed.
 *
 * Only [ReviewStatements.check] and the two channel checks make one, and only on a valid verdict,
 * so holding one means the signature verified.
 */
public class ReviewStatement internal constructor(

    /** Bill or order. */
    public val type: StatementType,

    /** The subject: the key that signed the statement, 64 lowercase hex characters. */
    public val signer: String,

    /** The reviewer's per-order review key K, 64 lowercase hex characters. */
    public val reviewKey: String,

    /** SHA-256(reviewer salt ‖ reviewer pubkey), 64 lowercase hex characters. */
    public val counterparty: String,

    /** The bill's payment hash on a bill statement, `null` on an order statement. */
    public val paymentHash: PaymentHash?,

    /** The id this library recomputed (§4.1). */
    public val id: EventId,

    private val event: WireEvent,
    private val signatureHex: String,
) {

    /** The role the subject is reviewed in when this statement is embedded. */
    public val role: ReviewRole get() = type.role

    /**
     * The statement re-serialised with `EventJson.writeSigned`: the form a review embeds, never
     * the text that arrived.
     */
    public fun toJson(): String = EventJson.writeSigned(event, id, signatureHex)

    /** The five id-bearing fields. */
    public fun encode(): WireEvent = event

    /** Names the type only. The keys and the commitment are trade-linking values. */
    override fun toString(): String = "ReviewStatement(type=${type.name})"
}

/**
 * What a statement template answers: the unsigned `kind:20404` for the app to sign, or a refusal.
 */
public sealed interface StatementBuild {

    /**
     * The unsigned statement. The app computes its id with `EventId.of`, has it signed by the
     * subject's main key, and writes it with `EventJson.writeSigned`.
     */
    public class Built internal constructor(public val event: WireEvent) : StatementBuild {
        override fun toString(): String = "StatementBuild.Built(tags=${event.tags.size})"
    }

    /** The template was refused. [detail] never echoes an input. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : StatementBuild {
        override fun toString(): String = "StatementBuild.Refused(reason=$reason)"
    }
}

/** What reading a signed statement answers. */
public sealed interface StatementCheck {

    /** The closed shape holds and the signature verified. */
    public class Verified internal constructor(public val statement: ReviewStatement) : StatementCheck {
        override fun toString(): String = "StatementCheck.Verified(type=${statement.type.name})"
    }

    /**
     * The closed shape holds and the id recomputes, and the injected verifier gave no verdict.
     * Nothing may be built on, shown or counted from such a statement.
     */
    public class NotChecked internal constructor(public val detail: String) : StatementCheck {
        override fun toString(): String = "StatementCheck.NotChecked"
    }

    /** The statement was refused. [detail] never echoes an input. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : StatementCheck {
        override fun toString(): String = "StatementCheck.Refused(reason=$reason)"
    }
}

/**
 * §19's statements: the two templates, the strict reader, and the counterparty commitment.
 *
 * ### The closed shape
 *
 * A statement is a `kind:20404` with `created_at` `0`, `content` `""`, and exactly these tags in
 * this order, each with exactly two elements:
 *
 * - bill: `nenya`, `statement` (`bill`), `payment_hash`, `review_key`, `counterparty`, `alt`;
 * - order: `nenya`, `statement` (`order`), `review_key`, `counterparty`, `alt`.
 *
 * The `alt` texts are fixed ([ReviewTags.BILL_ALT], [ReviewTags.ORDER_ALT]). Every hex value in
 * a tag is lowercase and compared exactly (§4.3). Anything else is refused, so a counterparty
 * cannot plant trade data in a statement the reviewer will publish. The event's own id, pubkey and
 * signature follow §4.3's general read rule: either case is read, and the pubkey is compared in
 * lowercase.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public object ReviewStatements {

    /** A bill statement's tag names, in order. */
    public val BILL_TAG_ORDER: List<String> = readOnlyListOf(listOf(
        ReviewTags.VERSION,
        ReviewTags.STATEMENT,
        ReviewTags.PAYMENT_HASH,
        ReviewTags.REVIEW_KEY,
        ReviewTags.COUNTERPARTY,
        ReviewTags.ALT,
    ))

    /** An order statement's tag names, in order. */
    public val ORDER_TAG_ORDER: List<String> = readOnlyListOf(listOf(
        ReviewTags.VERSION,
        ReviewTags.STATEMENT,
        ReviewTags.REVIEW_KEY,
        ReviewTags.COUNTERPARTY,
        ReviewTags.ALT,
    ))

    /**
     * The provider's bill statement, unsigned: it lets the buyer of this one trade review the
     * provider as a seller.
     *
     * @param providerPubkey the provider's main key, which signs it.
     * @param paymentHash the payment hash of the provider's `payee=provider` invoice.
     * @param buyerReviewKey the buyer's review key R, from the buyer's valid `type=7`.
     * @param buyerSalt the buyer's salt, from the same `type=7`.
     * @param buyerPubkey the buyer's main key.
     */
    public fun bill(
        providerPubkey: String,
        paymentHash: PaymentHash,
        buyerReviewKey: String,
        buyerSalt: String,
        buyerPubkey: String,
    ): StatementBuild {
        inputProblem(providerPubkey, buyerReviewKey, buyerSalt, buyerPubkey)?.let { return it }
        if (buyerReviewKey == providerPubkey || buyerReviewKey == buyerPubkey) return collides()
        return StatementBuild.Built(
            WireEvent(
                providerPubkey,
                0L,
                NenyaKind.STATEMENT,
                listOf(
                    listOf(ReviewTags.VERSION, ReviewTags.VERSION_VALUE),
                    listOf(ReviewTags.STATEMENT, StatementType.BILL.token),
                    listOf(ReviewTags.PAYMENT_HASH, paymentHash.toHex()),
                    listOf(ReviewTags.REVIEW_KEY, buyerReviewKey),
                    listOf(ReviewTags.COUNTERPARTY, ReviewHex.commitment(buyerSalt, buyerPubkey)),
                    listOf(ReviewTags.ALT, ReviewTags.BILL_ALT),
                ),
                "",
            ),
        )
    }

    /**
     * The buyer's order statement, unsigned: it lets the provider of this one trade review the
     * buyer as a buyer.
     *
     * @param buyerPubkey the buyer's main key, which signs it.
     * @param providerReviewKey the provider's review key Q, from its `type=3` acceptance.
     * @param providerSalt the provider's salt, from the same `type=3`.
     * @param providerPubkey the provider's main key.
     */
    public fun order(
        buyerPubkey: String,
        providerReviewKey: String,
        providerSalt: String,
        providerPubkey: String,
    ): StatementBuild {
        inputProblem(buyerPubkey, providerReviewKey, providerSalt, providerPubkey)?.let { return it }
        if (providerReviewKey == providerPubkey || providerReviewKey == buyerPubkey) return collides()
        return StatementBuild.Built(
            WireEvent(
                buyerPubkey,
                0L,
                NenyaKind.STATEMENT,
                listOf(
                    listOf(ReviewTags.VERSION, ReviewTags.VERSION_VALUE),
                    listOf(ReviewTags.STATEMENT, StatementType.ORDER.token),
                    listOf(ReviewTags.REVIEW_KEY, providerReviewKey),
                    listOf(ReviewTags.COUNTERPARTY, ReviewHex.commitment(providerSalt, providerPubkey)),
                    listOf(ReviewTags.ALT, ReviewTags.ORDER_ALT),
                ),
                "",
            ),
        )
    }

    /**
     * [text] read strictly as a §19 statement, and its signature checked.
     *
     * In order: the size bound, the JSON form, the id (§4.1), the signature, then the closed
     * shape. A signature the verifier refused is [ReviewRejection.STATEMENT_SIGNATURE_INVALID];
     * a missing verdict is [StatementCheck.NotChecked], and only once every other rule held.
     */
    public fun check(text: String, secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED): StatementCheck =
        when (val read = read(text, secp)) {
            is Read.Refused -> StatementCheck.Refused(read.reason, read.detail)
            is Read.Shaped ->
                if (read.verified) StatementCheck.Verified(read.statement)
                else StatementCheck.NotChecked(NOT_CHECKED_DETAIL)
        }

    /**
     * §19's counterparty commitment, `hex(SHA-256(salt ‖ pubkey))`, or `null` when either input is
     * not 64 lowercase hex characters.
     */
    public fun counterpartyCommitment(salt: String, pubkey: String): String? =
        if (ReviewHex.isLower(salt) && ReviewHex.isLower(pubkey)) ReviewHex.commitment(salt, pubkey)
        else null

    // ---------------------------------------------------------------------------------------------
    // The reader every caller in this package shares.
    // ---------------------------------------------------------------------------------------------

    /** The reader's answer: a statement in the closed shape with its verdict, or a refusal. */
    internal sealed interface Read {
        class Shaped(val statement: ReviewStatement, val verified: Boolean) : Read
        class Refused(val reason: ReviewRejection, val detail: String) : Read
    }

    internal const val NOT_CHECKED_DETAIL: String =
        "the injected BIP-340 verifier gave no verdict for the statement, so nothing may be built on it"

    internal fun read(text: String, secp: Secp256k1Ops): Read {
        val bytes = strictUtf8OrNull(text) ?: return refuse(
            ReviewRejection.STATEMENT_MALFORMED,
            "the statement text has no UTF-8 encoding",
        )
        if (bytes.size > WireLimits.DEFAULT_MAX_TAG_VALUE_BYTES) {
            return refuse(
                ReviewRejection.STATEMENT_TOO_LARGE,
                "the statement is ${bytes.size} bytes and §4.3's per-tag-value bound is " +
                    "${WireLimits.DEFAULT_MAX_TAG_VALUE_BYTES}",
            )
        }
        val read = try {
            EventJson.read(text)
        } catch (refused: JsonException) {
            return refuse(ReviewRejection.STATEMENT_MALFORMED, "the JSON reader refused it as ${refused.reason}")
        } catch (refused: WireException) {
            return refuse(ReviewRejection.STATEMENT_MALFORMED, "the event rules refused it as ${refused.reason}")
        }
        val (id, signature, verified) = when (val signed = SignedEvent.verify(read, secp)) {
            is SignedEventCheck.Verified -> Triple(signed.id, signed.signatureHex, true)
            is SignedEventCheck.NotChecked -> Triple(signed.id, read.signatureHex ?: "", false)
            is SignedEventCheck.Refused -> return refuse(
                when (signed.reason) {
                    SignedEventRejection.ID_MISMATCH -> ReviewRejection.STATEMENT_ID_MISMATCH
                    SignedEventRejection.SIGNATURE_INVALID -> ReviewRejection.STATEMENT_SIGNATURE_INVALID
                    SignedEventRejection.MALFORMED_JSON,
                    SignedEventRejection.MALFORMED_EVENT,
                    SignedEventRejection.MISSING_SIGNATURE,
                    -> ReviewRejection.STATEMENT_MALFORMED
                },
                "the statement was refused as ${signed.reason}",
            )
        }
        return shape(read.event, id, signature, verified)
    }

    private fun shape(event: WireEvent, id: EventId, signature: String, verified: Boolean): Read {
        if (event.kind != NenyaKind.STATEMENT || event.createdAt != 0L || event.content.isNotEmpty()) {
            return wrongShape(
                "a statement is a kind:${NenyaKind.STATEMENT} with created_at 0 and empty content",
            )
        }
        val tags = event.tags
        val type = when (tags.getOrNull(1)) {
            listOf(ReviewTags.STATEMENT, StatementType.BILL.token) -> StatementType.BILL
            listOf(ReviewTags.STATEMENT, StatementType.ORDER.token) -> StatementType.ORDER
            else -> return wrongShape("the second tag must be `statement` naming `bill` or `order`")
        }
        val order = if (type == StatementType.BILL) BILL_TAG_ORDER else ORDER_TAG_ORDER
        if (tags.size != order.size || tags.any { it.size != VALUE_ELEMENTS } ||
            tags.map { it[0] } != order
        ) {
            return wrongShape("the tags must be exactly ${order.joinToString()}, in that order, two elements each")
        }
        val values = tags.associate { it[0] to it[1] }
        if (values[ReviewTags.VERSION] != ReviewTags.VERSION_VALUE) {
            return wrongShape("the `nenya` tag must be `1`")
        }
        val alt = if (type == StatementType.BILL) ReviewTags.BILL_ALT else ReviewTags.ORDER_ALT
        if (values[ReviewTags.ALT] != alt) return wrongShape("the `alt` text must be the fixed one for this type")
        val hexNames = order.filter {
            it == ReviewTags.PAYMENT_HASH || it == ReviewTags.REVIEW_KEY || it == ReviewTags.COUNTERPARTY
        }
        for (name in hexNames) {
            val value = values.getValue(name)
            if (ReviewHex.isUpper(value)) {
                return refuse(
                    ReviewRejection.STATEMENT_NOT_LOWERCASE_HEX,
                    "§19 fixes `$name` as lowercase hex and compares it exactly",
                )
            }
            if (!ReviewHex.isLower(value)) return wrongShape("`$name` must be 64 lowercase hex characters")
        }
        val reviewKey = values.getValue(ReviewTags.REVIEW_KEY)
        val paymentHash = values[ReviewTags.PAYMENT_HASH]?.let { PaymentHash.ofHex(it) }
        val statement = ReviewStatement(
            type,
            event.pubkey.lowercase(),
            reviewKey,
            values.getValue(ReviewTags.COUNTERPARTY),
            paymentHash,
            id,
            event,
            signature,
        )
        return Read.Shaped(statement, verified)
    }

    private fun inputProblem(vararg values: String): StatementBuild.Refused? =
        if (values.all { ReviewHex.isLower(it) }) null
        else StatementBuild.Refused(
            ReviewRejection.MALFORMED_INPUT,
            "§19 fixes every key, salt and pubkey in a statement as 64 lowercase hex characters",
        )

    private fun collides(): StatementBuild.Refused = StatementBuild.Refused(
        ReviewRejection.REVIEW_KEY_COLLIDES,
        "a review key must differ from both parties' main keys, or named and anonymous reviews " +
            "could not be told apart",
    )

    private fun refuse(reason: ReviewRejection, detail: String): Read.Refused = Read.Refused(reason, detail)

    private fun wrongShape(detail: String): Read.Refused =
        Read.Refused(ReviewRejection.STATEMENT_WRONG_SHAPE, "§19's closed shape: $detail")

    private const val VALUE_ELEMENTS: Int = 2
}
