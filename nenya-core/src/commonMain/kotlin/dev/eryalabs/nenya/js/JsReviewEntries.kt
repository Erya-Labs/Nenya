package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.channel.OrderMessageKind
import dev.eryalabs.nenya.channel.OrderProposal
import dev.eryalabs.nenya.channel.OrderStatusMessage
import dev.eryalabs.nenya.channel.ReviewStatementMessage
import dev.eryalabs.nenya.channel.RumorWriter
import dev.eryalabs.nenya.payment.Preimage
import dev.eryalabs.nenya.review.AcceptanceKeys
import dev.eryalabs.nenya.review.BillStatementCheck
import dev.eryalabs.nenya.review.Review
import dev.eryalabs.nenya.review.ReviewBuild
import dev.eryalabs.nenya.review.ReviewChecks
import dev.eryalabs.nenya.review.ReviewDecode
import dev.eryalabs.nenya.review.ReviewMode
import dev.eryalabs.nenya.review.ReviewRows
import dev.eryalabs.nenya.review.ReviewRowsBuild
import dev.eryalabs.nenya.review.ReviewScore
import dev.eryalabs.nenya.review.ReviewStatement
import dev.eryalabs.nenya.review.ReviewStatementCheck
import dev.eryalabs.nenya.review.ReviewStatements
import dev.eryalabs.nenya.review.ReviewWriter
import dev.eryalabs.nenya.review.ScoreSummary
import dev.eryalabs.nenya.review.ScoreTally
import dev.eryalabs.nenya.review.StatementBuild
import dev.eryalabs.nenya.review.StatementCheck
import dev.eryalabs.nenya.seam.OrderId
import dev.eryalabs.nenya.settlement.Bolt11Invoice
import dev.eryalabs.nenya.settlement.Bolt11Reference
import dev.eryalabs.nenya.settlement.PaymentRequest
import dev.eryalabs.nenya.wire.SignedEvent
import dev.eryalabs.nenya.wire.SignedEventCheck
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport

// =================================================================================================
// §19's reviews, crossed.
//
// Each entry point is one library call, or a decode followed by one, over the values the page holds.
// The facade performs no check of its own: every refusal is the library's, under its own vocabulary
// (`ReviewRejection` for the review package, `ChannelRejection` and `SettlementRejection` for the
// messages the review values ride on, `SignedEventRejection` for `verifySignedEvent`), or the
// crossing's own `JsCrossing` where what crossed is not a value at all.
//
// Nothing here signs. The statement and review builders answer unsigned events, as every builder in
// this package does: the app has a statement signed by the subject's own key, a named review by the
// reviewer's own key, and an anonymous review by the review key, whose secret only the app holds.
// =================================================================================================

/**
 * One signed event read and checked: §7.1's object form, §4.1's id, then the BIP-340 signature
 * through [JsEnvironment.verifySchnorr], over the id this library recomputed.
 *
 * One call to `SignedEvent.verify`. With no verifier supplied every answer is `not_checked` or
 * `refused`, never `verified`.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun verifySignedEvent(eventJson: String, environment: JsEnvironment = JsEnvironment()): JsSignedEventResult =
    jsGuarded({ JsSignedEventResult(null, it) }) {
        JsSignedEventResult(SignedEvent.verify(eventJson, environment.asSecp()), null)
    }

/**
 * The provider's unsigned bill statement (§19.3), through `ReviewStatements.bill`, with its
 * `payment_hash` read off [invoice] by `Bolt11Invoice.parse`, so it is the payment hash of the
 * invoice the provider's `type=2` will carry.
 *
 * Build it only from the review key and salt of a buyer's `type=7` that [checkReviewStatementMessage]
 * answered `valid` for (§19.3). The provider's own key signs the answer; [checkStatement] then reads
 * the signed JSON back, and [reviewStatementTag] turns it into the `type=2`'s row.
 *
 * @param invoice the BOLT-11 invoice of the provider's `payee=provider` `type=2`.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildBillStatement(
    providerPubkey: String,
    invoice: String,
    buyerReviewKey: String,
    buyerSalt: String,
    buyerPubkey: String,
): JsBuildResult = jsBuild {
    ReviewStatements.bill(
        providerPubkey = providerPubkey,
        paymentHash = Bolt11Invoice.parse(Bolt11Reference.recognise(invoice)).paymentHash,
        buyerReviewKey = buyerReviewKey,
        buyerSalt = buyerSalt,
        buyerPubkey = buyerPubkey,
    ).asStatementBuildResult()
}

/**
 * The buyer's unsigned order statement (§19.3), through `ReviewStatements.order`.
 *
 * Build it only from the review key and salt [readReviewKeyTags] answered `carried` for, off the
 * provider's acceptance (§19.2). The buyer's own key signs the answer, and the signed JSON goes into
 * [buildReviewStatementMessage].
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildOrderStatement(
    buyerPubkey: String,
    providerReviewKey: String,
    providerSalt: String,
    providerPubkey: String,
): JsBuildResult = jsBuild {
    ReviewStatements.order(
        buyerPubkey = buyerPubkey,
        providerReviewKey = providerReviewKey,
        providerSalt = providerSalt,
        providerPubkey = providerPubkey,
    ).asStatementBuildResult()
}

/**
 * A signed statement read strictly and checked (§19.3), through `ReviewStatements.check`.
 *
 * The door to a [JsReviewStatement] from stored JSON: a statement kept from an earlier session, or the
 * `review_statement` of the app's own earlier review, which an edit keeps (§19.7). Only a `verified`
 * answer carries one.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun checkStatement(statementJson: String, environment: JsEnvironment = JsEnvironment()): JsStatementCheckResult =
    jsGuarded({ JsStatementCheckResult(null, it) }) {
        JsStatementCheckResult(ReviewStatements.check(statementJson, environment.asSecp()), null)
    }

/**
 * The buyer's `kind:16` `type=7` review statement (§19.2), through `RumorWriter.reviewStatement`.
 *
 * It advances no state. The buyer sends it only once its order is `accepted` on an acceptance whose
 * review values [readReviewKeyTags] answered `carried`, at most once per order, and never for an order
 * it cancelled (§19.2); those are the app's rules, and this builds the message.
 *
 * @param reviewKeyBackup the NIP-44 ciphertext of R's secret, from the buyer's own key to itself (§19.1).
 * @param statementJson the buyer-signed order statement, as [buildOrderStatement] built it.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildReviewStatementMessage(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    reviewKey: String,
    reviewKeyBackup: String,
    reviewSalt: String,
    statementJson: String,
): JsBuildResult = jsBuild {
    RumorWriter.reviewStatement(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        reviewKey = reviewKey,
        reviewKeyBackup = reviewKeyBackup,
        reviewSalt = reviewSalt,
        statement = statementJson,
    ).asJsBuildResult()
}

/**
 * §19.2's `type=7`, decoded, through `ReviewStatementMessage.decode`: the form of its three tags and
 * nothing more. Who sent it and what its statement says are [checkReviewStatementMessage]'s.
 *
 * @param rumor the `kind:16` `type=7` as [open] handed it back.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun decodeReviewStatementMessage(rumor: JsRumor): JsReviewStatementMessageResult =
    jsGuarded({ JsReviewStatementMessageResult(null, it) }) {
        JsReviewStatementMessageResult(
            ReviewStatementMessage.decode(rumor.asBoundRumor("kind:16 type=7 review statement")),
            null,
        )
    }

/**
 * The provider's check of a buyer's `type=7` (§19.2), through `ReviewChecks.checkReviewStatement`,
 * after `ReviewStatementMessage.decode` and `OrderProposal.decode`.
 *
 * A `valid` answer carries the buyer's review key and salt, which [buildBillStatement] takes, and the
 * buyer's order statement, which a review of the buyer embeds. Use the first `valid` one and ignore
 * the rest (§19.2).
 *
 * @param rumor the `kind:16` `type=7` as [open] handed it back.
 * @param proposalRumor the order's `type=1`, whose seal names the buyer.
 * @param ownPubkey the provider's own key.
 * @param ownReviewKey the provider's review key Q, which its acceptance carried.
 * @param ownSalt the provider's salt, which its acceptance carried.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun checkReviewStatementMessage(
    rumor: JsRumor,
    proposalRumor: JsRumor,
    ownPubkey: String,
    ownReviewKey: String,
    ownSalt: String,
    environment: JsEnvironment = JsEnvironment(),
): JsReviewStatementCheck = jsGuarded({ JsReviewStatementCheck(null, it) }) {
    JsReviewStatementCheck(
        ReviewChecks.checkReviewStatement(
            message = ReviewStatementMessage.decode(rumor.asBoundRumor("kind:16 type=7 review statement")),
            proposal = OrderProposal.decode(proposalRumor.asBoundRumor("kind:16 type=1 order proposal")),
            ownPubkey = ownPubkey,
            ownReviewKey = ownReviewKey,
            ownSalt = ownSalt,
            secp = environment.asSecp(),
        ),
        null,
    )
}

/**
 * The buyer's check of the provider's bill (§19.2), made before the pay form is shown, through
 * `ReviewChecks.checkBillStatement`.
 *
 * `PaymentRequest.decode` needs §8.3's split, which comes off the checked acceptance rebuilt from the
 * two rumors and [providerPubkey], as [acceptPaymentRequest] rebuilds it. The buyer's own key is the
 * proposal's author.
 *
 * When the buyer sent a `type=7` and the answer is not `valid`, the app tells the user before payment
 * that this order cannot be reviewed (§19.2).
 *
 * @param request the provider's `kind:16` `type=2` as [open] handed it back.
 * @param ownReviewKey the buyer's review key R, which its `type=7` carried.
 * @param ownSalt the buyer's salt, which its `type=7` carried.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun checkBillStatement(
    request: JsRumor,
    proposalRumor: JsRumor,
    acceptanceRumor: JsRumor,
    providerPubkey: String,
    ownReviewKey: String,
    ownSalt: String,
    environment: JsEnvironment = JsEnvironment(),
): JsBillStatementCheck = jsGuarded({ JsBillStatementCheck(null, it) }) {
    val acceptance = crossedAcceptance(
        proposalRumor = proposalRumor,
        acceptanceRumor = acceptanceRumor,
        providerPubkey = providerPubkey,
        field = "checkBillStatement.acceptanceRumor",
    )
    val proposal = OrderProposal.decode(proposalRumor.asBoundRumor("kind:16 type=1 order proposal"))
    JsBillStatementCheck(
        ReviewChecks.checkBillStatement(
            request = PaymentRequest.decode(
                rumor = request.asBoundRumor("kind:16 type=2 payment request"),
                split = acceptance.terms.split,
            ),
            provider = providerPubkey,
            ownPubkey = proposal.buyer,
            ownReviewKey = ownReviewKey,
            ownSalt = ownSalt,
            secp = environment.asSecp(),
        ),
        null,
    )
}

/**
 * A party's review key, its backup and its salt, read off a `type=3` acceptance or a `type=7`
 * (§19.1, §19.2).
 *
 * A `type=7` is read by `ReviewStatementMessage.decode` and then `ReviewChecks.reviewStatementKeys`,
 * which refuses one not sealed by [buyerPubkey]. Any other bound rumor is read by
 * `OrderStatusMessage.decode` and then `ReviewChecks.acceptanceKeys`, which reads only an `accepted`
 * update and refuses one not sealed by [providerPubkey]. Both refuse a key equal to [providerPubkey]
 * or [buyerPubkey].
 *
 * The buyer reads Q and the provider's salt off the acceptance this way; the backup in the answer is
 * the provider's, and the buyer ignores it. Either party reads its own key, backup and salt back off
 * its own copy, which is how a new device recovers the key's secret.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun readReviewKeyTags(rumor: JsRumor, providerPubkey: String, buyerPubkey: String): JsReviewKeyTags =
    jsGuarded({ refusedKeyTags(it) }) {
        val bound = rumor.asBoundRumor("kind:16 type=3 acceptance or type=7 review statement")
        val keys = if (bound.type == OrderMessageKind.REVIEW_STATEMENT) {
            ReviewChecks.reviewStatementKeys(ReviewStatementMessage.decode(bound), providerPubkey, buyerPubkey)
        } else {
            ReviewChecks.acceptanceKeys(OrderStatusMessage.decode(bound), providerPubkey, buyerPubkey)
        }
        when (keys) {
            is AcceptanceKeys.Carried -> JsReviewKeyTags("carried", keys.reviewKey, keys.backup, keys.salt, null)
            is AcceptanceKeys.Absent -> JsReviewKeyTags("absent", null, null, null, null)
            is AcceptanceKeys.Refused ->
                refusedKeyTags(JsRefusal(keys.reason.name, REVIEW_VOCABULARY, null, null, keys.detail))
        }
    }

/**
 * The provider's `review_key` and `review_salt` rows for its `type=3` acceptance (§19.2), through
 * `ReviewRows.acceptance`. Pass them in [JsRumorEnvelope.extraTags].
 *
 * @param backup the NIP-44 ciphertext of Q's secret, from the provider's own key to itself (§19.1).
 * @param buyerPubkey the proposal's author.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun reviewKeyTags(
    reviewKey: String,
    backup: String,
    salt: String,
    providerPubkey: String,
    buyerPubkey: String,
): JsReviewRows = jsGuarded({ JsReviewRows(null, it) }) {
    JsReviewRows(ReviewRows.acceptance(reviewKey, backup, salt, providerPubkey, buyerPubkey), null)
}

/**
 * The provider's `review_statement` row for its `payee=provider` `type=2` (§19.2), through
 * `ReviewRows.bill`: the signed bill statement, re-serialised. Pass it in [JsRumorEnvelope.extraTags].
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun reviewStatementTag(statement: JsReviewStatement): JsReviewRows =
    jsGuarded({ JsReviewRows(null, it) }) { JsReviewRows(ReviewRows.bill(statement.statement), null) }

/**
 * An unsigned review (§19.4), through `ReviewWriter.anonymous` or `ReviewWriter.named`.
 *
 * An `ANONYMOUS` review's `pubkey` is the statement's review key, and the app signs it with that key's
 * secret. A `NAMED` review's is [authorPubkey], and the reviewer's own key signs it; [authorPubkey] and
 * [salt] are read for a named review only, and a named review without them is not a value this
 * boundary can build.
 *
 * @param statement the subject's statement, from a `valid` channel check or [checkStatement].
 * @param modeToken `ReviewMode.name`: `NAMED` or `ANONYMOUS`.
 * @param stars 1 to 5.
 * @param nowSeconds the app's clock, unix seconds as a decimal string; see [reviewCreatedAt].
 * @param previousSeconds the `created_at` of the version this one replaces, or `null`.
 * @param preimageHex the bill's preimage, on a review of a provider only.
 * @param salt the reviewer's own salt, on a named review only.
 * @param forbidden values the `content` must not contain: the order id, the listing coordinate and the
 *   listing title of the order reviewed (§19.4).
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildReview(
    statement: JsReviewStatement,
    modeToken: String,
    stars: Int,
    content: String,
    nowSeconds: String,
    previousSeconds: String? = null,
    preimageHex: String? = null,
    authorPubkey: String? = null,
    salt: String? = null,
    forbidden: Array<String> = emptyArray(),
): JsBuildResult = jsBuild {
    val now = crossedSeconds("now", nowSeconds)
    val previous = crossedSecondsOrNull("previous", previousSeconds)
    val preimage = preimageHex?.let { Preimage.ofHex(it) }
    when (crossedConstant("review mode", modeToken, ReviewMode.entries) { it.name }) {
        ReviewMode.ANONYMOUS -> ReviewWriter.anonymous(
            statement = statement.statement,
            stars = stars,
            content = content,
            now = now,
            previous = previous,
            preimage = preimage,
            forbidden = forbidden.toList(),
        )
        ReviewMode.NAMED -> ReviewWriter.named(
            statement = statement.statement,
            author = authorPubkey
                ?: throw JsCrossing(JsCrossing.UNCONSTRUCTIBLE_VALUE, "authorPubkey", namedWithout("authorPubkey")),
            salt = salt ?: throw JsCrossing(JsCrossing.UNCONSTRUCTIBLE_VALUE, "salt", namedWithout("salt")),
            stars = stars,
            content = content,
            now = now,
            previous = previous,
            preimage = preimage,
            forbidden = forbidden.toList(),
        )
    }.asReviewBuildResult()
}

/**
 * An unsigned withdrawal (§19.7), through `ReviewWriter.withdrawal`, signed by the key that signed the
 * review it withdraws.
 *
 * @param previousSeconds the `created_at` of the review being withdrawn.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildReviewWithdrawal(
    subjectPubkey: String,
    authorPubkey: String,
    nowSeconds: String,
    previousSeconds: String?,
): JsBuildResult = jsBuild {
    ReviewWriter.withdrawal(
        subject = subjectPubkey,
        author = authorPubkey,
        now = crossedSeconds("now", nowSeconds),
        previous = crossedSecondsOrNull("previous", previousSeconds),
    ).asReviewBuildResult()
}

/**
 * A review's `created_at` (§19.8), through the review package's `reviewCreatedAt`: the start of the
 * UTC day of [nowSeconds], or [previousSeconds] plus 1 when that is later.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun reviewCreatedAt(nowSeconds: String, previousSeconds: String? = null): JsReviewCreatedAt =
    jsGuarded({ JsReviewCreatedAt(null, it) }) {
        JsReviewCreatedAt(
            dev.eryalabs.nenya.review.reviewCreatedAt(
                crossedSeconds("now", nowSeconds),
                crossedSecondsOrNull("previous", previousSeconds),
            ),
            null,
        )
    }

/**
 * One `kind:31555` review verified (§19.5), through the review package's `decodeReview`.
 *
 * Only a `review` answer may be shown. A `not_checked` answer is a review whose own signature or
 * statement signature got no verdict, which §19.5 makes invalid.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun decodeReview(eventJson: String, environment: JsEnvironment = JsEnvironment()): JsReviewDecodeResult =
    jsGuarded({ JsReviewDecodeResult(null, it) }) {
        JsReviewDecodeResult(dev.eryalabs.nenya.review.decodeReview(eventJson, environment.asSecp()), null)
    }

/**
 * A subject's reviews selected and counted (§19.6), through the review package's `scoreReviews`.
 *
 * The score is [JsReviewScore.named]'s total points, shown with its count; the anonymous tallies are
 * shown apart from it and never added to it.
 *
 * @param eventsJson every `kind:31555` the app fetched for [subjectPubkey], each in §7.1's object form.
 * @param muted the authors the user muted.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun scoreReviews(
    subjectPubkey: String,
    eventsJson: Array<String>,
    muted: Array<String> = emptyArray(),
    environment: JsEnvironment = JsEnvironment(),
): JsReviewScore = JsReviewScore(
    dev.eryalabs.nenya.review.scoreReviews(subjectPubkey, eventsJson.toList(), muted.toSet(), environment.asSecp()),
)

// =================================================================================================
// The boundary types. Each publishes what its Kotlin answer publishes, as strings, ints, booleans and
// arrays, and none names a key, a salt or a preimage in its string representation.
// =================================================================================================

/** What [verifySignedEvent] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsSignedEventResult internal constructor(
    private val check: SignedEventCheck?,
    private val refusal: JsRefusal?,
) {

    /** `"verified"`, `"not_checked"` or `"refused"`. */
    public val kind: String
        get() = when (check) {
            is SignedEventCheck.Verified -> "verified"
            is SignedEventCheck.NotChecked -> "not_checked"
            is SignedEventCheck.Refused, null -> "refused"
        }

    /** True unless [kind] is `"refused"`. Not the verdict: read [verified]. */
    public val ok: Boolean get() = kind != "refused"

    /** True exactly when the injected verifier answered `VALID` over the recomputed id. */
    public val verified: Boolean get() = check is SignedEventCheck.Verified

    /** §4.1's five fields as read, when the id recomputed. */
    public val event: JsWireEvent?
        get() = when (check) {
            is SignedEventCheck.Verified -> JsWireEvent(check.event)
            is SignedEventCheck.NotChecked -> JsWireEvent(check.event)
            else -> null
        }

    /** The id this library recomputed, when it equalled the claimed one. */
    public val idHex: String?
        get() = when (check) {
            is SignedEventCheck.Verified -> check.id.toHex()
            is SignedEventCheck.NotChecked -> check.id.toHex()
            else -> null
        }

    /** The rejection constant's `name`, when refused. */
    public val reason: String?
        get() = (check as? SignedEventCheck.Refused)?.reason?.name ?: refusal?.reason

    /** `SignedEventRejection`, or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String?
        get() = if (check is SignedEventCheck.Refused) SIGNED_EVENT_VOCABULARY else refusal?.vocabulary

    /** Why, in words, when refused. Never echoes an input. */
    public val detail: String?
        get() = (check as? SignedEventCheck.Refused)?.detail ?: refusal?.detail

    override fun toString(): String = "JsSignedEventResult($kind)"
}

/**
 * A §19.3 statement whose closed shape and signature this library checked: a handle a page passes
 * back to [buildReview] and [reviewStatementTag], with its values published for display.
 *
 * Only a `verified` or `valid` answer carries one, so holding one means the signature verified.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewStatement internal constructor(internal val statement: ReviewStatement) {

    /** `StatementType.name`: `BILL` or `ORDER`. */
    public val type: String get() = statement.type.name

    /** `ReviewRole.name` the subject is reviewed in: `SELLER` for a bill, `BUYER` for an order statement. */
    public val role: String get() = statement.role.name

    /** The subject, the key that signed it, 64 lowercase hex characters. */
    public val signer: String get() = statement.signer

    /** The review key it names, 64 lowercase hex characters. */
    public val reviewKey: String get() = statement.reviewKey

    /** The reviewer's counterparty commitment it carries (§19.1). */
    public val counterparty: String get() = statement.counterparty

    /** The payment hash on a bill statement, `null` on an order statement. */
    public val paymentHashHex: String? get() = statement.paymentHash?.toHex()

    /** The id this library recomputed (§4.1). */
    public val idHex: String get() = statement.id.toHex()

    /** The statement re-serialised as §19.3 requires a review to embed it. */
    public val json: String get() = statement.toJson()

    /** Names the type only. */
    override fun toString(): String = "JsReviewStatement(type=$type)"
}

/** What [checkStatement] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsStatementCheckResult internal constructor(
    private val check: StatementCheck?,
    private val refusal: JsRefusal?,
) {

    /** `"verified"`, `"not_checked"` or `"refused"`. */
    public val kind: String
        get() = when (check) {
            is StatementCheck.Verified -> "verified"
            is StatementCheck.NotChecked -> "not_checked"
            is StatementCheck.Refused, null -> "refused"
        }

    /** True unless [kind] is `"refused"`. Not the verdict: read [verified]. */
    public val ok: Boolean get() = kind != "refused"

    /** True exactly when the shape held and the signature verified. */
    public val verified: Boolean get() = check is StatementCheck.Verified

    /** The statement, when [verified]. */
    public val statement: JsReviewStatement?
        get() = (check as? StatementCheck.Verified)?.let { JsReviewStatement(it.statement) }

    /** The rejection constant's `name`, when refused. */
    public val reason: String?
        get() = (check as? StatementCheck.Refused)?.reason?.name ?: refusal?.reason

    /** `ReviewRejection`, or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String?
        get() = if (check is StatementCheck.Refused) REVIEW_VOCABULARY else refusal?.vocabulary

    /** Why, in words, when not [verified]. Never echoes an input. */
    public val detail: String?
        get() = when (check) {
            is StatementCheck.Refused -> check.detail
            is StatementCheck.NotChecked -> check.detail
            else -> refusal?.detail
        }

    override fun toString(): String = "JsStatementCheckResult($kind)"
}

/** §19.2's `type=7` as the provider reads it, before its check. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewStatementMessage internal constructor(private val message: ReviewStatementMessage) {

    /** §7.2's attribution: the key the seal was signed by, lowercase. */
    public val sender: String get() = message.sender

    /** §4.1's `id`, recomputed. */
    public val idHex: String get() = message.id.toHex()

    /** §4.1's `created_at`, unix seconds as a decimal string. A claim (§4.6). */
    public val createdAtSeconds: String get() = JsDecimal.of(message.createdAt)

    /** §7.4's `order` id. */
    public val orderIdHex: String get() = message.order.toHex()

    /** The buyer's review key R. */
    public val reviewKey: String get() = message.reviewKey

    /** The buyer's backup of R's secret, or `null`. The provider ignores it. */
    public val reviewKeyBackup: String? get() = message.reviewKeyBackup

    /** The buyer's salt. */
    public val salt: String get() = message.salt

    /** The order statement, verbatim as it arrived. */
    public val statementJson: String get() = message.statement

    /** The rumor this was decoded from (§4.3). */
    public val event: JsWireEvent get() = JsWireEvent(message.encode())

    /** Names nothing: the order id, the keys and the salt are §12 item 11 values. */
    override fun toString(): String = "JsReviewStatementMessage(redacted)"
}

/** What [decodeReviewStatementMessage] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewStatementMessageResult internal constructor(
    private val decoded: ReviewStatementMessage?,
    private val refusal: JsRefusal?,
) {

    /** `"review_statement"` or `"refused"`. */
    public val kind: String get() = if (decoded != null) "review_statement" else "refused"

    /** True exactly when [kind] is `"review_statement"`. Says it decoded, not that it is valid. */
    public val ok: Boolean get() = decoded != null

    /** The message, when [ok]. */
    public val reviewStatement: JsReviewStatementMessage? get() = decoded?.let { JsReviewStatementMessage(it) }

    /** The rejection constant's `name`, when not [ok]. */
    public val reason: String? get() = refusal?.reason

    /** `ChannelRejection` for §19.2's own refusals. */
    public val reasonVocabulary: String? get() = refusal?.vocabulary

    /** The tag the refusal is about, where the rule names one. */
    public val tag: String? get() = refusal?.tag

    /** Why, in words. Never echoes an input. */
    public val detail: String? get() = refusal?.detail

    override fun toString(): String =
        if (ok) "JsReviewStatementMessageResult(review_statement)" else "JsReviewStatementMessageResult(refused: $reason)"
}

/** What [checkReviewStatementMessage] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewStatementCheck internal constructor(
    private val check: ReviewStatementCheck?,
    private val refusal: JsRefusal?,
) {

    /** `"valid"`, `"not_checked"` or `"refused"`. */
    public val kind: String
        get() = when (check) {
            is ReviewStatementCheck.Valid -> "valid"
            is ReviewStatementCheck.NotChecked -> "not_checked"
            is ReviewStatementCheck.Refused, null -> "refused"
        }

    /** True unless [kind] is `"refused"`. Not the verdict: read [valid]. */
    public val ok: Boolean get() = kind != "refused"

    /** True exactly when every rule held and the statement's signature verified. */
    public val valid: Boolean get() = check is ReviewStatementCheck.Valid

    /** The buyer's review key R, when [valid]. */
    public val buyerReviewKey: String? get() = (check as? ReviewStatementCheck.Valid)?.buyerReviewKey

    /** The buyer's salt, when [valid]. */
    public val buyerSalt: String? get() = (check as? ReviewStatementCheck.Valid)?.buyerSalt

    /** The buyer's order statement, when [valid]. */
    public val statement: JsReviewStatement?
        get() = (check as? ReviewStatementCheck.Valid)?.let { JsReviewStatement(it.statement) }

    /** The rejection constant's `name`, when refused. */
    public val reason: String?
        get() = (check as? ReviewStatementCheck.Refused)?.reason?.name ?: refusal?.reason

    /** `ReviewRejection`, or the decoders' or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String?
        get() = if (check is ReviewStatementCheck.Refused) REVIEW_VOCABULARY else refusal?.vocabulary

    /** The tag a decoder's refusal is about, where the rule names one. */
    public val tag: String? get() = refusal?.tag

    /** Why, in words, when not [valid]. Never echoes an input. */
    public val detail: String?
        get() = when (check) {
            is ReviewStatementCheck.Refused -> check.detail
            is ReviewStatementCheck.NotChecked -> check.detail
            else -> refusal?.detail
        }

    override fun toString(): String = "JsReviewStatementCheck($kind)"
}

/** What [checkBillStatement] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsBillStatementCheck internal constructor(
    private val check: BillStatementCheck?,
    private val refusal: JsRefusal?,
) {

    /** `"valid"`, `"absent"`, `"not_checked"` or `"refused"`. */
    public val kind: String
        get() = when (check) {
            is BillStatementCheck.Valid -> "valid"
            is BillStatementCheck.Absent -> "absent"
            is BillStatementCheck.NotChecked -> "not_checked"
            is BillStatementCheck.Refused, null -> "refused"
        }

    /** True unless [kind] is `"refused"`. Not the verdict: read [valid]. */
    public val ok: Boolean get() = kind != "refused"

    /** True exactly when the bill carries a statement that passed every rule, signature included. */
    public val valid: Boolean get() = check is BillStatementCheck.Valid

    /** The provider's bill statement, when [valid]. */
    public val statement: JsReviewStatement?
        get() = (check as? BillStatementCheck.Valid)?.let { JsReviewStatement(it.statement) }

    /** The rejection constant's `name`, when refused. */
    public val reason: String?
        get() = (check as? BillStatementCheck.Refused)?.reason?.name ?: refusal?.reason

    /** `ReviewRejection`, or the decoders' or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String?
        get() = if (check is BillStatementCheck.Refused) REVIEW_VOCABULARY else refusal?.vocabulary

    /** The tag a decoder's refusal is about, where the rule names one. */
    public val tag: String? get() = refusal?.tag

    /** Why, in words, when refused or not checked. Never echoes an input. */
    public val detail: String?
        get() = when (check) {
            is BillStatementCheck.Refused -> check.detail
            is BillStatementCheck.NotChecked -> check.detail
            else -> refusal?.detail
        }

    override fun toString(): String = "JsBillStatementCheck($kind)"
}

/** What [readReviewKeyTags] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewKeyTags internal constructor(

    /** `"carried"`, `"absent"` or `"refused"`. */
    public val kind: String,

    /** The review key, when carried. */
    public val reviewKey: String?,

    /** The sender's backup of the key's secret, when carried and present. */
    public val backup: String?,

    /** The salt, when carried. */
    public val salt: String?,

    private val refusal: JsRefusal?,
) {

    /** True unless [kind] is `"refused"`. */
    public val ok: Boolean get() = kind != "refused"

    /** The rejection constant's `name`, when refused. */
    public val reason: String? get() = refusal?.reason

    /** `ReviewRejection`, `ChannelRejection` or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String? get() = refusal?.vocabulary

    /** The tag a decoder's refusal is about, where the rule names one. */
    public val tag: String? get() = refusal?.tag

    /** Why, in words, when refused. Never echoes an input. */
    public val detail: String? get() = refusal?.detail

    /** Names the case only: the key, its backup and the salt are private values. */
    override fun toString(): String = "JsReviewKeyTags($kind)"
}

/** What [reviewKeyTags] and [reviewStatementTag] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewRows internal constructor(
    private val build: ReviewRowsBuild?,
    private val refusal: JsRefusal?,
) {

    /** `"built"` or `"refused"`. */
    public val kind: String get() = if (build is ReviewRowsBuild.Built) "built" else "refused"

    /** True exactly when [kind] is `"built"`. */
    public val ok: Boolean get() = build is ReviewRowsBuild.Built

    /** The rows, when [ok]. A fresh array on every read. */
    public val rows: Array<Array<String>>?
        get() = (build as? ReviewRowsBuild.Built)?.rows?.asTagArray()

    /** The rejection constant's `name`, when refused. */
    public val reason: String?
        get() = (build as? ReviewRowsBuild.Refused)?.reason?.name ?: refusal?.reason

    /** `ReviewRejection`, or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String?
        get() = if (build is ReviewRowsBuild.Refused) REVIEW_VOCABULARY else refusal?.vocabulary

    /** Why, in words, when refused. Never echoes an input. */
    public val detail: String?
        get() = (build as? ReviewRowsBuild.Refused)?.detail ?: refusal?.detail

    /** Names the case only. */
    override fun toString(): String = "JsReviewRows($kind)"
}

/** What [reviewCreatedAt] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewCreatedAt internal constructor(
    private val createdAt: Long?,
    private val refusal: JsRefusal?,
) {

    /**
     * `"created_at"`; `"no_time"` when the library gives none, for a negative reading or a previous
     * value whose next second does not fit; or `"refused"` when a value did not cross as a decimal.
     */
    public val kind: String
        get() = when {
            refusal != null -> "refused"
            createdAt == null -> "no_time"
            else -> "created_at"
        }

    /** True unless [kind] is `"refused"`. */
    public val ok: Boolean get() = refusal == null

    /** The `created_at`, unix seconds as a decimal string, when [kind] is `"created_at"`. */
    public val createdAtSeconds: String? get() = if (refusal == null) JsDecimal.ofOrNull(createdAt) else null

    /** The rejection constant's `name`, when refused. */
    public val reason: String? get() = refusal?.reason

    /** The crossing's vocabulary, when refused. */
    public val reasonVocabulary: String? get() = refusal?.vocabulary

    /** The field the refusal is about. */
    public val tag: String? get() = refusal?.tag

    /** Why, in words, when refused. */
    public val detail: String? get() = refusal?.detail

    override fun toString(): String = "JsReviewCreatedAt($kind)"
}

/** A §19.5 review that passed every step, both signatures included. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReview internal constructor(private val review: Review) {

    /** The review's id, recomputed (§4.1). */
    public val idHex: String get() = review.id.toHex()

    /** The reviewed key. */
    public val subject: String get() = review.subject

    /** The key that signed it: the reviewer's own key, or the review key for an anonymous review. */
    public val author: String get() = review.author

    /** `ReviewMode.name`: `NAMED` or `ANONYMOUS`. */
    public val mode: String get() = review.mode.name

    /** `ReviewRole.name` the subject was reviewed in: `SELLER` or `BUYER`. */
    public val role: String get() = review.role.name

    /** 1 to 5. */
    public val stars: Int get() = review.stars

    /** The statement's review key: one per order and party. */
    public val reviewKey: String get() = review.reviewKey

    /** Its `created_at`, unix seconds as a decimal string. */
    public val createdAtSeconds: String get() = JsDecimal.of(review.createdAt)

    /** Its text, verbatim. */
    public val content: String get() = review.content

    /** Names the mode, the role and the stars. */
    override fun toString(): String = "JsReview(mode=$mode, role=$role, stars=$stars)"
}

/** A verified withdrawal (§19.7): its author has no review of its subject. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewWithdrawal internal constructor(private val withdrawn: ReviewDecode.Withdrawn) {

    /** The withdrawal's id, recomputed (§4.1). */
    public val idHex: String get() = withdrawn.id.toHex()

    /** The subject. */
    public val subject: String get() = withdrawn.subject

    /** The author whose review is withdrawn. */
    public val author: String get() = withdrawn.author

    /** Its `created_at`, unix seconds as a decimal string. */
    public val createdAtSeconds: String get() = JsDecimal.of(withdrawn.createdAt)

    override fun toString(): String = "JsReviewWithdrawal"
}

/** What [decodeReview] answered, with [kind] as the discriminator. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewDecodeResult internal constructor(
    private val decoded: ReviewDecode?,
    private val refusal: JsRefusal?,
) {

    /** `"review"`, `"withdrawn"`, `"not_checked"` or `"refused"`. */
    public val kind: String
        get() = when (decoded) {
            is ReviewDecode.Valid -> "review"
            is ReviewDecode.Withdrawn -> "withdrawn"
            is ReviewDecode.NotChecked -> "not_checked"
            is ReviewDecode.Refused, null -> "refused"
        }

    /** True unless [kind] is `"refused"`. Not the verdict: read [verified]. */
    public val ok: Boolean get() = kind != "refused"

    /** True for a `review` or a `withdrawn` answer: every signature verified. */
    public val verified: Boolean get() = decoded is ReviewDecode.Valid || decoded is ReviewDecode.Withdrawn

    /** The review, when [kind] is `"review"`. The only answer that may be shown. */
    public val review: JsReview? get() = (decoded as? ReviewDecode.Valid)?.let { JsReview(it.review) }

    /** The withdrawal, when [kind] is `"withdrawn"`. */
    public val withdrawal: JsReviewWithdrawal?
        get() = (decoded as? ReviewDecode.Withdrawn)?.let { JsReviewWithdrawal(it) }

    /** The rejection constant's `name`, when refused. */
    public val reason: String?
        get() = (decoded as? ReviewDecode.Refused)?.reason?.name ?: refusal?.reason

    /** `ReviewRejection`, or the crossing's vocabulary, when refused. */
    public val reasonVocabulary: String?
        get() = if (decoded is ReviewDecode.Refused) REVIEW_VOCABULARY else refusal?.vocabulary

    /** Why, in words, when refused or not checked. Never echoes a value. */
    public val detail: String?
        get() = when (decoded) {
            is ReviewDecode.Refused -> decoded.detail
            is ReviewDecode.NotChecked -> decoded.detail
            else -> refusal?.detail
        }

    override fun toString(): String = "JsReviewDecodeResult($kind)"
}

/** One count of reviews (§19.6): how many, the points, and how many were good, okay and bad. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsScoreTally internal constructor(private val tally: ScoreTally) {

    /** Reviews counted. */
    public val count: Int get() = tally.count

    /** Good minus bad. */
    public val points: Int get() = tally.points

    /** Reviews of 4 or 5 stars. */
    public val good: Int get() = tally.good

    /** Reviews of 3 stars. */
    public val okay: Int get() = tally.okay

    /** Reviews of 1 or 2 stars. */
    public val bad: Int get() = tally.bad

    override fun toString(): String = "JsScoreTally(count=$count, points=$points)"
}

/** One mode's tallies (§19.6): in total, as a provider and as a buyer. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsScoreSummary internal constructor(private val summary: ScoreSummary) {

    /** Every review of this mode. */
    public val total: JsScoreTally get() = JsScoreTally(summary.total)

    /** Reviews of the subject as a provider. */
    public val asSeller: JsScoreTally get() = JsScoreTally(summary.asSeller)

    /** Reviews of the subject as a buyer. */
    public val asBuyer: JsScoreTally get() = JsScoreTally(summary.asBuyer)

    override fun toString(): String = "JsScoreSummary(total=$total)"
}

/** What [scoreReviews] answered. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsReviewScore internal constructor(private val score: ReviewScore) {

    /** Named reviews: the score is `named.total.points`, shown with `named.total.count`. */
    public val named: JsScoreSummary get() = JsScoreSummary(score.named)

    /** Anonymous reviews, shown apart from the score and never added to it. */
    public val anonymous: JsScoreSummary get() = JsScoreSummary(score.anonymous)

    /** The reviews that counted, one per statement, newest first. A fresh array on every read. */
    public val counted: Array<JsReview> get() = score.counted.map { JsReview(it) }.toTypedArray()

    /** Kept events whose signatures got no verdict. Not counted. */
    public val notChecked: Int get() = score.notChecked

    override fun toString(): String = "JsReviewScore(named=$named, anonymous=$anonymous)"
}

// =================================================================================================
// Translation. Private, so none is a helper `JsSurfaceTest` counts.
// =================================================================================================

/** The vocabulary name the review package's refusals cross under. */
private const val REVIEW_VOCABULARY: String = "ReviewRejection"

/** The vocabulary name `SignedEvent.verify`'s refusals cross under. */
private const val SIGNED_EVENT_VOCABULARY: String = "SignedEventRejection"

/** `StatementBuild`'s two cases, flattened to [JsBuildResult]'s fields. */
private fun StatementBuild.asStatementBuildResult(): JsBuildResult = when (this) {
    is StatementBuild.Built -> jsBuilt(event)
    is StatementBuild.Refused -> jsRefused(reason.name, REVIEW_VOCABULARY, null, null, detail)
}

/** `ReviewBuild`'s two cases, flattened to [JsBuildResult]'s fields. */
private fun ReviewBuild.asReviewBuildResult(): JsBuildResult = when (this) {
    is ReviewBuild.Built -> jsBuilt(event)
    is ReviewBuild.Refused -> jsRefused(reason.name, REVIEW_VOCABULARY, null, null, detail)
}

/** A refused [JsReviewKeyTags]. */
private fun refusedKeyTags(refusal: JsRefusal): JsReviewKeyTags = JsReviewKeyTags("refused", null, null, null, refusal)

/** Why a named review missing [field] is not a value: `ReviewWriter.named` has no default for it. */
private fun namedWithout(field: String): String =
    "a NAMED review is signed by the reviewer's own key and publishes the reviewer's own salt, so " +
        "`ReviewWriter.named` takes both and has no default for either; `$field` crossed as null"
