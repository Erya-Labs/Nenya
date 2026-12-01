package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.channel.OrderProposal
import dev.eryalabs.nenya.channel.OrderStatusMessage
import dev.eryalabs.nenya.channel.ReviewStatementMessage
import dev.eryalabs.nenya.order.OrderState
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.settlement.Bolt11Invoice
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.settlement.PaymentRequest
import dev.eryalabs.nenya.settlement.SettlementException

/** What the provider's check of a buyer's `type=7` answers. */
public sealed interface ReviewStatementCheck {

    /**
     * Every rule held and both the statement's shape and signature checked out. The provider now
     * holds what a bill statement needs: the buyer's review key and salt.
     */
    public class Valid internal constructor(

        /** The buyer's review key R, 64 lowercase hex characters. */
        public val buyerReviewKey: String,

        /** The buyer's salt, 64 lowercase hex characters. Never shown by [toString]. */
        public val buyerSalt: String,

        /** The buyer's order statement, which a review of the buyer embeds. */
        public val statement: ReviewStatement,
    ) : ReviewStatementCheck {
        override fun toString(): String = "ReviewStatementCheck.Valid"
    }

    /** Every rule held, and the injected verifier gave no verdict on the statement's signature. */
    public class NotChecked internal constructor(public val detail: String) : ReviewStatementCheck {
        override fun toString(): String = "ReviewStatementCheck.NotChecked"
    }

    /** A rule failed. The `type=7` must be ignored for reviews. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : ReviewStatementCheck {
        override fun toString(): String = "ReviewStatementCheck.Refused(reason=$reason)"
    }
}

/** What the buyer's check of the provider's `type=2` bill answers. */
public sealed interface BillStatementCheck {

    /** The bill carries a statement that passed every rule, signature included. */
    public class Valid internal constructor(

        /** The provider's bill statement, which a review of the provider embeds. */
        public val statement: ReviewStatement,
    ) : BillStatementCheck {
        override fun toString(): String = "BillStatementCheck.Valid"
    }

    /**
     * The bill carries no `review_statement`. If the buyer sent a review key, the app says before
     * payment that this trade cannot be reviewed.
     */
    public class Absent internal constructor() : BillStatementCheck {
        override fun toString(): String = "BillStatementCheck.Absent"
    }

    /** Every rule held, and the injected verifier gave no verdict on the statement's signature. */
    public class NotChecked internal constructor(public val detail: String) : BillStatementCheck {
        override fun toString(): String = "BillStatementCheck.NotChecked"
    }

    /** A rule failed. This trade cannot be reviewed through this bill. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : BillStatementCheck {
        override fun toString(): String = "BillStatementCheck.Refused(reason=$reason)"
    }
}

/**
 * What reading a party's review key and salt off a channel message answers: the provider's off its
 * `type=3` acceptance ([ReviewChecks.acceptanceKeys]), or the buyer's off its `type=7`
 * ([ReviewChecks.reviewStatementKeys]).
 */
public sealed interface AcceptanceKeys {

    /** The message carries both, each exactly once and in the required form. */
    public class Carried internal constructor(

        /** The sender's review key, Q or R, 64 lowercase hex characters. */
        public val reviewKey: String,

        /** The sender's salt, 64 lowercase hex characters. Never shown by [toString]. */
        public val salt: String,

        /**
         * The third element of `review_key` as it arrived, or `null` when it is absent or empty: the
         * sender's NIP-44 backup of its review key's secret, addressed to its own key (§19.1). Read
         * only so the sender can recover that secret from its own copy; its contents are not checked,
         * and the counterparty ignores it. Never shown by [toString].
         */
        public val backup: String?,
    ) : AcceptanceKeys {
        override fun toString(): String = "AcceptanceKeys.Carried"
    }

    /**
     * The update carries neither tag, or it is not an `accepted` update. A `type=3` with any
     * other status is ignored for reviews.
     */
    public class Absent internal constructor() : AcceptanceKeys {
        override fun toString(): String = "AcceptanceKeys.Absent"
    }

    /**
     * Sealed by a key other than the sender the message must come from, one tag without the other, a
     * repeated tag, or a value in the wrong form.
     */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : AcceptanceKeys {
        override fun toString(): String = "AcceptanceKeys.Refused(reason=$reason)"
    }
}

/**
 * The §19 checks an app runs when a channel message arrives. Each answers by value.
 *
 * Pure computation: no clock, no randomness, no I/O. Signature verdicts come from the injected
 * [Secp256k1Ops] and nowhere else.
 */
public object ReviewChecks {

    /**
     * The provider's check of a buyer's `type=7`.
     *
     * In order: the provider's own values are 64 lowercase hex; the message is for [proposal]'s
     * order; it was sealed by the order's buyer (the proposal's seal key); the buyer's review key
     * differs from both parties' main keys and from the provider's own; then the order statement
     * passes the strict check, is an order statement signed by the buyer, names the provider's own
     * review key, and commits to the provider's own salt and pubkey.
     *
     * @param ownPubkey the provider's main key.
     * @param ownReviewKey the provider's review key Q, which its acceptance carried.
     * @param ownSalt the provider's salt, which its acceptance carried.
     */
    public fun checkReviewStatement(
        message: ReviewStatementMessage,
        proposal: OrderProposal,
        ownPubkey: String,
        ownReviewKey: String,
        ownSalt: String,
        secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED,
    ): ReviewStatementCheck {
        fun refuse(reason: ReviewRejection, detail: String) = ReviewStatementCheck.Refused(reason, detail)

        if (!ReviewHex.isLower(ownPubkey) || !ReviewHex.isLower(ownReviewKey) || !ReviewHex.isLower(ownSalt)) {
            return refuse(ReviewRejection.MALFORMED_INPUT, "the provider's own key, review key and salt must be 64 lowercase hex")
        }
        if (message.order != proposal.order) {
            return refuse(ReviewRejection.NOT_THIS_ORDER, "the type=7 names another order than this proposal")
        }
        val buyer = proposal.buyer
        if (message.sender != buyer) {
            return refuse(ReviewRejection.SENDER_NOT_BUYER, "§19: a type=7 sealed by anyone but the order's buyer is ignored")
        }
        val buyerKey = message.reviewKey
        if (buyerKey == buyer || buyerKey == ownPubkey || buyerKey == ownReviewKey) {
            return refuse(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                "§19: the buyer's review key must differ from both parties' main keys and from the provider's own",
            )
        }
        val read = when (val read = ReviewStatements.read(message.statement, secp)) {
            is ReviewStatements.Read.Refused -> return refuse(read.reason, read.detail)
            is ReviewStatements.Read.Shaped -> read
        }
        val statement = read.statement
        if (statement.type != StatementType.ORDER) {
            return refuse(ReviewRejection.STATEMENT_WRONG_TYPE, "a type=7 carries an order statement")
        }
        if (statement.signer != buyer) {
            return refuse(ReviewRejection.STATEMENT_WRONG_SIGNER, "the order statement must be signed by the order's buyer")
        }
        if (statement.reviewKey != ownReviewKey) {
            return refuse(ReviewRejection.STATEMENT_WRONG_REVIEW_KEY, "the order statement must name the provider's own review key")
        }
        if (statement.counterparty != ReviewHex.commitment(ownSalt, ownPubkey)) {
            return refuse(
                ReviewRejection.STATEMENT_WRONG_COUNTERPARTY,
                "the order statement must commit to the provider's own salt and pubkey",
            )
        }
        if (!read.verified) return ReviewStatementCheck.NotChecked(ReviewStatements.NOT_CHECKED_DETAIL)
        return ReviewStatementCheck.Valid(buyerKey, message.salt, statement)
    }

    /**
     * The buyer's check of the provider's `payee=provider` bill, made before the pay form is shown.
     *
     * In order: the buyer's own values and [provider] are 64 lowercase hex; [request] is a
     * `payee=provider` request sealed by [provider]; it carries at most one `review_statement`
     * ([BillStatementCheck.Absent] for none); the statement passes the strict check, is a bill
     * statement signed by [provider], its `payment_hash` is the payment hash of [request]'s own
     * invoice, it names the buyer's own review key, and it commits to the buyer's own salt and
     * pubkey.
     *
     * @param provider the provider key §7.6 checked the acceptance against.
     * @param ownPubkey the buyer's main key.
     * @param ownReviewKey the buyer's review key R, which its `type=7` carried.
     * @param ownSalt the buyer's salt, which its `type=7` carried.
     */
    public fun checkBillStatement(
        request: PaymentRequest,
        provider: String,
        ownPubkey: String,
        ownReviewKey: String,
        ownSalt: String,
        secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED,
    ): BillStatementCheck {
        fun refuse(reason: ReviewRejection, detail: String) = BillStatementCheck.Refused(reason, detail)

        if (!ReviewHex.isLower(provider) || !ReviewHex.isLower(ownPubkey) ||
            !ReviewHex.isLower(ownReviewKey) || !ReviewHex.isLower(ownSalt)
        ) {
            return refuse(ReviewRejection.MALFORMED_INPUT, "the provider key and the buyer's own values must be 64 lowercase hex")
        }
        if (request.payee != Payee.PROVIDER || request.sender != provider) {
            return refuse(
                ReviewRejection.REQUEST_NOT_FROM_PROVIDER,
                "only the provider's own payee=provider bill, sealed by the provider, carries a bill statement",
            )
        }
        val tags = request.encode().tags.filter { it[0] == ChannelTags.REVIEW_STATEMENT }
        if (tags.isEmpty()) return BillStatementCheck.Absent()
        if (tags.size > 1 || tags[0].size < VALUE_ELEMENTS) {
            return refuse(ReviewRejection.STATEMENT_TAG_MALFORMED, "a bill carries at most one review_statement, with a value")
        }
        val read = when (val read = ReviewStatements.read(tags[0][1], secp)) {
            is ReviewStatements.Read.Refused -> return refuse(read.reason, read.detail)
            is ReviewStatements.Read.Shaped -> read
        }
        val statement = read.statement
        if (statement.type != StatementType.BILL) {
            return refuse(ReviewRejection.STATEMENT_WRONG_TYPE, "a bill carries a bill statement")
        }
        if (statement.signer != provider) {
            return refuse(ReviewRejection.STATEMENT_WRONG_SIGNER, "the bill statement must be signed by the provider key")
        }
        val invoiceHash = try {
            Bolt11Invoice.parse(request.invoice).paymentHash
        } catch (refused: SettlementException) {
            return refuse(ReviewRejection.INVOICE_UNREADABLE, "the bill's invoice does not parse as ${refused.reason}")
        }
        if (statement.paymentHash != invoiceHash) {
            return refuse(
                ReviewRejection.STATEMENT_WRONG_PAYMENT_HASH,
                "the bill statement's payment_hash must be the payment hash of this bill's own invoice",
            )
        }
        if (statement.reviewKey != ownReviewKey) {
            return refuse(ReviewRejection.STATEMENT_WRONG_REVIEW_KEY, "the bill statement must name the buyer's own review key")
        }
        if (statement.counterparty != ReviewHex.commitment(ownSalt, ownPubkey)) {
            return refuse(
                ReviewRejection.STATEMENT_WRONG_COUNTERPARTY,
                "the bill statement must commit to the buyer's own salt and pubkey",
            )
        }
        if (!read.verified) return BillStatementCheck.NotChecked(ReviewStatements.NOT_CHECKED_DETAIL)
        return BillStatementCheck.Valid(statement)
    }

    /**
     * The provider's review key and salt, read off its `type=3` acceptance through §4.3's
     * extra-tag path.
     *
     * Only an `accepted` update is read; any other status is [AcceptanceKeys.Absent]. It must be
     * sealed by [provider]: an `accepted` sealed by any other key, the fee recipient's included, is
     * [ReviewRejection.SENDER_NOT_PROVIDER]. Both tags or neither, each exactly once: the second
     * element of `review_key` and the value of `review_salt` are 64 lowercase hex characters. The
     * backup in `review_key`'s third element is the provider's own: it is handed back as it arrived,
     * for the provider's recovery, and is not checked.
     *
     * The key must also differ from both parties' main keys; [provider] and [buyer] are those, the
     * provider key §7.6 established and the proposal's author.
     */
    public fun acceptanceKeys(update: OrderStatusMessage, provider: String, buyer: String): AcceptanceKeys {
        fun refuse(detail: String) = AcceptanceKeys.Refused(ReviewRejection.ACCEPTANCE_KEYS_MALFORMED, detail)

        if (update.status != OrderState.ACCEPTED) return AcceptanceKeys.Absent()
        if (update.sender != provider.lowercase()) {
            return AcceptanceKeys.Refused(
                ReviewRejection.SENDER_NOT_PROVIDER,
                "§19: review values are read only off an acceptance sealed by the order's provider",
            )
        }
        val tags = update.encode().tags
        val keys = tags.filter { it[0] == ChannelTags.REVIEW_KEY }
        val salts = tags.filter { it[0] == ChannelTags.REVIEW_SALT }
        if (keys.isEmpty() && salts.isEmpty()) return AcceptanceKeys.Absent()
        if (keys.size != 1 || salts.size != 1) {
            return refuse("§19: an acceptance carries review_key and review_salt together, each once")
        }
        val key = keys[0]
        val salt = salts[0]
        if (key.size < VALUE_ELEMENTS || !ReviewHex.isLower(key[1])) {
            return refuse("§19 fixes review_key's second element as 64 lowercase hex")
        }
        if (salt.size < VALUE_ELEMENTS || !ReviewHex.isLower(salt[1])) {
            return refuse("§19 fixes review_salt as 64 lowercase hex")
        }
        if (key[1] == provider.lowercase() || key[1] == buyer.lowercase()) {
            return AcceptanceKeys.Refused(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                "§19: a review key must differ from both parties' main keys",
            )
        }
        return AcceptanceKeys.Carried(key[1], salt[1], key.getOrNull(BACKUP_INDEX)?.takeIf { it.isNotEmpty() })
    }

    /**
     * The buyer's review key, its backup and its salt, read off its `type=7`: how the buyer recovers
     * them from its own copy (§19.1).
     *
     * The message must be sealed by [buyer], the proposal's author; any other sender is
     * [ReviewRejection.SENDER_NOT_BUYER]. The key must differ from both parties' main keys, [provider]
     * and [buyer]. The form of the two values is `ReviewStatementMessage.decode`'s, which [message]
     * already passed. Never [AcceptanceKeys.Absent]: a `type=7` always carries both. The statement it
     * carries is not checked here; that is [checkReviewStatement]'s.
     */
    public fun reviewStatementKeys(message: ReviewStatementMessage, provider: String, buyer: String): AcceptanceKeys {
        if (message.sender != buyer.lowercase()) {
            return AcceptanceKeys.Refused(
                ReviewRejection.SENDER_NOT_BUYER,
                "§19: review values are read only off a type=7 sealed by the order's buyer",
            )
        }
        if (message.reviewKey == provider.lowercase() || message.reviewKey == buyer.lowercase()) {
            return AcceptanceKeys.Refused(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                "§19: a review key must differ from both parties' main keys",
            )
        }
        return AcceptanceKeys.Carried(message.reviewKey, message.salt, message.reviewKeyBackup)
    }

    private const val VALUE_ELEMENTS: Int = 2
    private const val BACKUP_INDEX: Int = 2
}
