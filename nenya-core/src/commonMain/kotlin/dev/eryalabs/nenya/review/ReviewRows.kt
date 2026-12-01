package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.collections.readOnlyListOf

/** What [ReviewRows] answers: the extra-tag rows for a channel message, or a refusal. */
public sealed interface ReviewRowsBuild {

    /**
     * The rows, in the order §19.2 prints them. The app passes them as extra tags to the writer of
     * the message that carries them.
     */
    public class Built internal constructor(rows: List<List<String>>) : ReviewRowsBuild {

        /** Each row as a tag: its name, then its values. */
        public val rows: List<List<String>> = readOnlyListOf(rows.map { readOnlyListOf(it) })

        /** Names the row count only. The rows carry a review key, a salt or a statement. */
        override fun toString(): String = "ReviewRowsBuild.Built(rows=${rows.size})"
    }

    /** The rows were refused. [detail] never echoes an input. */
    public class Refused internal constructor(
        public val reason: ReviewRejection,
        public val detail: String,
    ) : ReviewRowsBuild {
        override fun toString(): String = "ReviewRowsBuild.Refused(reason=$reason)"
    }
}

/**
 * The §19.2 rows a provider adds to two messages another writer builds: its review key and salt on
 * its `type=3` acceptance, and its bill statement on its `payee=provider` `type=2`.
 *
 * Each writer refuses what the matching reader refuses, so a row built here is one the counterparty's
 * check can accept. Nothing is signed here.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public object ReviewRows {

    /**
     * The provider's `["review_key", Q, backup]` and `["review_salt", salt]`, in that order, for its
     * `type=3` acceptance.
     *
     * Refused as [ReviewRejection.MALFORMED_INPUT] when [reviewKey], [salt], [provider] or [buyer] is
     * not 64 lowercase hex characters, or [backup] is empty; and as
     * [ReviewRejection.REVIEW_KEY_COLLIDES] when [reviewKey] is [provider] or [buyer], which the
     * buyer's reading of the acceptance refuses (§19.2).
     *
     * @param reviewKey the provider's review key Q.
     * @param backup the NIP-44 ciphertext of Q's secret, addressed to the provider's own key (§19.1).
     *   Its contents are not read here.
     * @param salt the provider's salt for this order.
     * @param provider the provider's main key.
     * @param buyer the buyer's main key, the proposal's author.
     */
    public fun acceptance(
        reviewKey: String,
        backup: String,
        salt: String,
        provider: String,
        buyer: String,
    ): ReviewRowsBuild {
        if (!ReviewHex.isLower(reviewKey) || !ReviewHex.isLower(salt) ||
            !ReviewHex.isLower(provider) || !ReviewHex.isLower(buyer) || backup.isEmpty()
        ) {
            return ReviewRowsBuild.Refused(
                ReviewRejection.MALFORMED_INPUT,
                "§19 fixes the review key, the salt and both parties' keys as 64 lowercase hex, and " +
                    "the key's backup as a non-empty ciphertext",
            )
        }
        if (reviewKey == provider || reviewKey == buyer) {
            return ReviewRowsBuild.Refused(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                "§19.1: a review key must differ from both parties' main keys",
            )
        }
        return ReviewRowsBuild.Built(
            listOf(
                listOf(ChannelTags.REVIEW_KEY, reviewKey, backup),
                listOf(ChannelTags.REVIEW_SALT, salt),
            ),
        )
    }

    /**
     * The provider's `["review_statement", JSON]` for its `payee=provider` `type=2`, with [statement]
     * re-serialised by [ReviewStatement.toJson].
     *
     * Refused as [ReviewRejection.STATEMENT_WRONG_TYPE] for an order statement: a `type=2` carries
     * a bill statement (§19.2).
     */
    public fun bill(statement: ReviewStatement): ReviewRowsBuild {
        if (statement.type != StatementType.BILL) {
            return ReviewRowsBuild.Refused(
                ReviewRejection.STATEMENT_WRONG_TYPE,
                "§19.2: a payment request carries the provider's bill statement",
            )
        }
        return ReviewRowsBuild.Built(listOf(listOf(ChannelTags.REVIEW_STATEMENT, statement.toJson())))
    }
}
