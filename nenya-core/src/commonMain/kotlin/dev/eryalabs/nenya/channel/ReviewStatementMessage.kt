package dev.eryalabs.nenya.channel

import dev.eryalabs.nenya.seam.OrderId
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.text.strictUtf8OrNull
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.JsonException
import dev.eryalabs.nenya.wire.WireEvent
import dev.eryalabs.nenya.wire.WireException
import dev.eryalabs.nenya.wire.WireLimits

/**
 * §19's `kind:16` `type=7` review statement, decoded off a §7.2-attributed rumor: the buyer's
 * per-order review key R, the buyer's salt, and the buyer's signed order statement.
 *
 * ### What this decoder checks and what it leaves to the provider's check
 *
 * It checks the form of the three §19 tags: exactly one of each; the second element of
 * `review_key` and the value of `review_salt` are 64 lowercase hex characters; and the value of
 * `review_statement` reads as a signed `kind:20404` event in §7.1's object form within §4.3's
 * per-tag-value bound. The third element of `review_key` is the sender's own backup: it is handed
 * back as [reviewKeyBackup] for the sender's recovery and is not checked. Further elements are
 * ignored, as §4.3 ignores what it does not define.
 *
 * It does not check who sent it, the statement's closed shape or signature, or what the statement
 * commits to. Those need the order's proposal, the provider's own key, salt and review key, and a
 * BIP-340 verifier, and are `ReviewChecks.checkReviewStatement`'s.
 *
 * ### It advances nothing
 *
 * A `type=7` is not an acceptance, a cancellation or evidence of anything (§11.2). There is no
 * `asOrderEvent` here; `OrderEvent.ReviewStatement` is what a caller hands the order machine if it
 * wants the no-op recorded.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public class ReviewStatementMessage internal constructor(
    private val rumor: AttributedRumor.Bound,

    /** §7.4's `order` id this statement is for. Never `null` on a `type=7`. */
    public val order: OrderId,

    /** The buyer's review key R, 64 lowercase hex characters. */
    public val reviewKey: String,

    /**
     * The third element of `review_key` as it arrived, or `null` when it is absent or empty: the
     * buyer's NIP-44 backup of R's secret, addressed to its own key (§19.1). Read only so the buyer
     * can recover R's secret from its own copy; its contents are not checked, and the provider
     * ignores it. Never shown by [toString].
     */
    public val reviewKeyBackup: String?,

    /** The buyer's salt, 64 lowercase hex characters. Never shown by [toString]. */
    public val salt: String,

    /** The signed order statement, verbatim as it arrived, in §7.1's object form. */
    public val statement: String,
) {

    /** §7.2's attribution: the key the seal carrying this message was signed by, lowercase. */
    public val sender: String get() = rumor.author

    /** The id T8 recomputed for the rumor this was decoded from (§4.1). */
    public val id: EventId get() = rumor.id

    /** §4.1's `created_at`, verbatim. A claim (§4.6). */
    public val createdAt: Long get() = rumor.createdAt

    /** The rumor this was decoded from, byte for byte (§4.3). */
    public fun encode(): WireEvent = rumor.encode()

    /** Names nothing: the order id, the keys and the salt are §12 item 11 values. */
    override fun toString(): String = "ReviewStatementMessage(redacted)"

    public companion object {

        /**
         * A `type=7`, decoded.
         *
         * @throws ChannelException [ChannelRejection.NOT_A_REVIEW_STATEMENT] for any other
         *   message; [ChannelRejection.MISSING_REQUIRED_TAG] or [ChannelRejection.DUPLICATE_TAG]
         *   naming the §19 tag that is absent or repeated; [ChannelRejection.MALFORMED_REVIEW_TAG]
         *   naming the §19 tag whose form is wrong.
         */
        public fun decode(rumor: AttributedRumor.Bound): ReviewStatementMessage {
            ChannelTerms.requireType(
                rumor,
                OrderMessageKind.REVIEW_STATEMENT,
                ChannelRejection.NOT_A_REVIEW_STATEMENT,
            )
            val order = rumor.order ?: throw missing(ChannelVocabulary.ORDER)
            val key = one(rumor, ChannelTags.REVIEW_KEY)
            if (key.size < VALUE_ELEMENTS || !isLowerHex64(key[1])) {
                throw malformed(
                    ChannelTags.REVIEW_KEY,
                    "§19 fixes this tag's second element as the key in 64 lowercase hex characters",
                )
            }
            val salt = one(rumor, ChannelTags.REVIEW_SALT)
            if (salt.size < VALUE_ELEMENTS || !isLowerHex64(salt[1])) {
                throw malformed(
                    ChannelTags.REVIEW_SALT,
                    "§19 fixes this tag as one value of 64 lowercase hex characters",
                )
            }
            val statement = one(rumor, ChannelTags.REVIEW_STATEMENT)
            if (statement.size < VALUE_ELEMENTS || !isSignedStatementJson(statement[1])) {
                throw malformed(
                    ChannelTags.REVIEW_STATEMENT,
                    "§19 fixes this tag as one value: a signed kind:${NenyaKind.STATEMENT} event in " +
                        "§7.1's object form, within §4.3's per-tag-value bound",
                )
            }
            return ReviewStatementMessage(
                rumor,
                order,
                key[1],
                key.getOrNull(BACKUP_INDEX)?.takeIf { it.isNotEmpty() },
                salt[1],
                statement[1],
            )
        }

        /**
         * Whether [text] reads as a signed `kind:20404` event in §7.1's object form, within §4.3's
         * per-tag-value bound. The closed shape and the signature are checked later, by the review
         * package; this is the form a channel message must have to be carried at all.
         *
         * `internal` for [RumorWriter.reviewStatement], which refuses to emit what this refuses.
         */
        internal fun isSignedStatementJson(text: String): Boolean {
            val bytes = strictUtf8OrNull(text) ?: return false
            if (bytes.size > WireLimits.DEFAULT_MAX_TAG_VALUE_BYTES) return false
            val read = try {
                EventJson.read(text)
            } catch (refused: JsonException) {
                return false
            } catch (refused: WireException) {
                return false
            }
            return read.signatureHex != null && read.event.kind == NenyaKind.STATEMENT
        }

        /** Exactly 64 characters, each `0-9` or `a-f`. `internal` for [RumorWriter]. */
        internal fun isLowerHex64(text: String): Boolean =
            text.length == HEX_64 && text.all { it in '0'..'9' || it in 'a'..'f' }

        private fun one(rumor: AttributedRumor.Bound, name: String): List<String> {
            val found = rumor.tags.occurrences(name)
            if (found.size > 1) {
                throw ChannelException(
                    ChannelRejection.DUPLICATE_TAG,
                    name,
                    "§19 allows exactly one `$name` on a `${ChannelVocabulary.TYPE}=" +
                        "${OrderMessageKind.REVIEW_STATEMENT.type}` and this event carries ${found.size}",
                )
            }
            return found.firstOrNull() ?: throw missing(name)
        }

        private fun missing(tag: String): ChannelException = ChannelException(
            ChannelRejection.MISSING_REQUIRED_TAG,
            tag,
            "§19 requires `$tag` on a kind:${RumorKind.ORDER_MESSAGE.kind} `${ChannelVocabulary.TYPE}=" +
                "${OrderMessageKind.REVIEW_STATEMENT.type}` and this event carries no readable one",
        )

        private fun malformed(tag: String, rule: String): ChannelException = ChannelException(
            ChannelRejection.MALFORMED_REVIEW_TAG,
            tag,
            "the `$tag` tag on this `${ChannelVocabulary.TYPE}=${OrderMessageKind.REVIEW_STATEMENT.type}` " +
                "is not in its required form: $rule",
        )

        /**
         * The tags this decoder requires, besides §7.4's own set and `type`. Published so the
         * writer derives its audit from it, as every other decoder's list is used.
         */
        public fun requiredTags(): List<String> =
            AttributedRumor.requiredTags() + listOf(
                ChannelVocabulary.TYPE,
                ChannelTags.REVIEW_KEY,
                ChannelTags.REVIEW_SALT,
                ChannelTags.REVIEW_STATEMENT,
            )

        private const val VALUE_ELEMENTS: Int = 2
        private const val BACKUP_INDEX: Int = 2
        private const val HEX_64: Int = 64
    }
}
