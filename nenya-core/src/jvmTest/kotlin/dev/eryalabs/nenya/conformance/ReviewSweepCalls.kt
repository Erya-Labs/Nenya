package dev.eryalabs.nenya.conformance

import dev.eryalabs.nenya.channel.AttributedRumor
import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.channel.ProposalFixtures
import dev.eryalabs.nenya.channel.ReviewStatementMessage
import dev.eryalabs.nenya.channel.RumorBuild
import dev.eryalabs.nenya.channel.RumorEnvelope
import dev.eryalabs.nenya.channel.RumorWriter
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.payment.PaymentFixtures
import dev.eryalabs.nenya.review.ReviewChecks
import dev.eryalabs.nenya.review.ReviewFixtures
import dev.eryalabs.nenya.review.ReviewHex
import dev.eryalabs.nenya.review.ReviewRows
import dev.eryalabs.nenya.review.ReviewScoring
import dev.eryalabs.nenya.review.ReviewStatements
import dev.eryalabs.nenya.review.ReviewWriter
import dev.eryalabs.nenya.review.decodeReview
import dev.eryalabs.nenya.review.scoreReviews
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.settlement.SettlementFixtures
import dev.eryalabs.nenya.tag.PubkeyRef
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.WireLimits
import kotlin.test.fail

/**
 * The calls `HostileInputSweepTest`'s money-path sweep makes into §19's review package: each hostile
 * value in every `String` parameter of every published function there, with every other argument a
 * working fixture's, so a value refused before the parameter it sits in is reached sweeps nothing.
 *
 * The three readers that take a whole event, `decodeReview`, `scoreReviews` and
 * `ReviewStatements.check`, also get this library's own emission with the value spliced into
 * `content`, and `decodeReview` gets signed reviews carrying the value as the statement, the
 * preimage and the salt, so its later steps are reached rather than only the JSON reader.
 *
 * A file of its own so the sweep's file gains no import: an import there moves the lines
 * `ErasedReflectionSweepTest` pins in it.
 */
internal object ReviewSweepCalls {

    /** Each swept entry point's label, as the reflection filter writes it, and its calls for one input's values. */
    fun targets(): List<Pair<String, (List<String>) -> List<() -> Unit>>> {
        val f = ReviewFixtures
        val secp = f.secp()
        val limits = WireLimits.DEFAULT
        val named = f.namedOfSeller()
        val namedId = EventJson.read(named).claimedIdHex
        val bill = f.billJson()

        val trade = SettlementFixtures.accepted()
        val proposal = trade.proposal
        val buyer = proposal.buyer
        val provider = trade.acceptance.provider
        val backup = FakeCrypto.encrypt(FakeCrypto.conversationKey(buyer, buyer), "review key secret")

        val type7 = run {
            val build = RumorWriter.reviewStatement(
                RumorEnvelope(buyer, SettlementFixtures.CREATED_AT, listOf(PubkeyRef(provider))),
                proposal.order,
                f.buyerReviewKey,
                backup,
                f.buyerSalt,
                f.orderJson(f.sellerReviewKey, f.sellerSalt, provider, buyer),
            )
            val event = (build as? RumorBuild.Built)?.event ?: fail("the type=7 fixture was refused: $build")
            val rumor = AttributedRumor.attribute(buyer, CheckedEvent.checkEventId(EventId.of(event).toHex(), event))
            ReviewStatementMessage.decode(rumor as? AttributedRumor.Bound ?: fail("the type=7 fixture is not bound"))
        }
        val request = run {
            val invoice = SettlementFixtures.invoice(
                PaymentFixtures.preimageHex(1).single(),
                SettlementFixtures.amountFor(Payee.PROVIDER, SettlementFixtures.split()),
            )
            val tags = SettlementFixtures.requestTags(payment = SettlementFixtures.requestPaymentTag(invoice))
            tags += listOf(ChannelTags.REVIEW_STATEMENT, f.billJson(f.paymentHash, f.buyerReviewKey, f.buyerSalt, buyer, provider))
            SettlementFixtures.requestSealedBy(provider, tags)
        }
        val acceptance = ProposalFixtures.statusMessage(
            trade.update.encode().tags.map { it.toList() } + listOf(
                listOf(ChannelTags.REVIEW_KEY, f.sellerReviewKey, backup),
                listOf(ChannelTags.REVIEW_SALT, f.sellerSalt),
            ),
            PROVIDER_INDEX,
        )

        fun spliced(json: String, value: String): String = json.replace(CONTENT_OPENS, CONTENT_OPENS + value)

        return listOf(
            target("ReviewVerifierKt.decodeReview") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { decodeReview(v, secp) },
                        { decodeReview(spliced(named, v), secp) },
                        { decodeReview(f.rawReview(f.buyerReviewKey, f.sellerReviewTags(statement = v)), secp) },
                        { decodeReview(f.rawReview(f.buyerReviewKey, f.sellerReviewTags(preimageHex = v)), secp) },
                        { decodeReview(f.rawReview(f.buyer, f.sellerReviewTags(salt = v)), secp) },
                    )
                }
            },
            target("ReviewScoreKt.scoreReviews") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { scoreReviews(v, listOf(named), secp = secp) },
                        { scoreReviews(f.seller, listOf(v, spliced(named, v)), secp = secp) },
                        { scoreReviews(f.seller, listOf(named), muted = setOf(v), secp = secp) },
                    )
                }
            },
            target("ReviewScoring.candidate") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewScoring.candidate(v, f.seller, secp, limits) },
                        { ReviewScoring.candidate(spliced(named, v), f.seller, secp, limits) },
                        { ReviewScoring.candidate(named, v, secp, limits) },
                    )
                }
            },
            target("ReviewScoring.newer") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewScoring.newer(0L, v, 0L, namedId) },
                        { ReviewScoring.newer(0L, namedId, 0L, v) },
                    )
                }
            },
            target("ReviewStatements.check") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewStatements.check(v, secp) },
                        { ReviewStatements.check(spliced(bill, v), secp) },
                    )
                }
            },
            target("ReviewStatements.bill") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewStatements.bill(v, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer) },
                        { ReviewStatements.bill(f.seller, f.paymentHash, v, f.buyerSalt, f.buyer) },
                        { ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, v, f.buyer) },
                        { ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, v) },
                    )
                }
            },
            target("ReviewStatements.order") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewStatements.order(v, f.sellerReviewKey, f.sellerSalt, f.seller) },
                        { ReviewStatements.order(f.buyer, v, f.sellerSalt, f.seller) },
                        { ReviewStatements.order(f.buyer, f.sellerReviewKey, v, f.seller) },
                        { ReviewStatements.order(f.buyer, f.sellerReviewKey, f.sellerSalt, v) },
                    )
                }
            },
            target("ReviewStatements.counterpartyCommitment") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewStatements.counterpartyCommitment(v, f.buyer) },
                        { ReviewStatements.counterpartyCommitment(f.buyerSalt, v) },
                    )
                }
            },
            target("ReviewChecks.checkReviewStatement") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewChecks.checkReviewStatement(type7, proposal, v, f.sellerReviewKey, f.sellerSalt, secp) },
                        { ReviewChecks.checkReviewStatement(type7, proposal, provider, v, f.sellerSalt, secp) },
                        { ReviewChecks.checkReviewStatement(type7, proposal, provider, f.sellerReviewKey, v, secp) },
                    )
                }
            },
            target("ReviewChecks.checkBillStatement") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewChecks.checkBillStatement(request, v, buyer, f.buyerReviewKey, f.buyerSalt, secp) },
                        { ReviewChecks.checkBillStatement(request, provider, v, f.buyerReviewKey, f.buyerSalt, secp) },
                        { ReviewChecks.checkBillStatement(request, provider, buyer, v, f.buyerSalt, secp) },
                        { ReviewChecks.checkBillStatement(request, provider, buyer, f.buyerReviewKey, v, secp) },
                    )
                }
            },
            target("ReviewChecks.acceptanceKeys") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewChecks.acceptanceKeys(acceptance, v, buyer) },
                        { ReviewChecks.acceptanceKeys(acceptance, provider, v) },
                    )
                }
            },
            target("ReviewChecks.reviewStatementKeys") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewChecks.reviewStatementKeys(type7, v, buyer) },
                        { ReviewChecks.reviewStatementKeys(type7, provider, v) },
                    )
                }
            },
            target("ReviewWriter.anonymous") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewWriter.anonymous(f.bill, 5, v, f.NOW, null, f.preimage) },
                        { ReviewWriter.anonymous(f.bill, 5, "", f.NOW, null, f.preimage, listOf(v)) },
                    )
                }
            },
            target("ReviewWriter.named") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewWriter.named(f.bill, v, f.buyerSalt, 5, "", f.NOW, null, f.preimage) },
                        { ReviewWriter.named(f.bill, f.buyer, v, 5, "", f.NOW, null, f.preimage) },
                        { ReviewWriter.named(f.bill, f.buyer, f.buyerSalt, 5, v, f.NOW, null, f.preimage) },
                        { ReviewWriter.named(f.bill, f.buyer, f.buyerSalt, 5, "", f.NOW, null, f.preimage, listOf(v)) },
                    )
                }
            },
            target("ReviewWriter.withdrawal") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewWriter.withdrawal(v, f.buyer, f.NOW, null) },
                        { ReviewWriter.withdrawal(f.seller, v, f.NOW, null) },
                    )
                }
            },
            target("ReviewRows.acceptance") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewRows.acceptance(v, backup, f.sellerSalt, provider, buyer) },
                        { ReviewRows.acceptance(f.sellerReviewKey, v, f.sellerSalt, provider, buyer) },
                        { ReviewRows.acceptance(f.sellerReviewKey, backup, v, provider, buyer) },
                        { ReviewRows.acceptance(f.sellerReviewKey, backup, f.sellerSalt, v, buyer) },
                        { ReviewRows.acceptance(f.sellerReviewKey, backup, f.sellerSalt, provider, v) },
                    )
                }
            },
            target("ReviewHex.isLower") { values -> values.map { v -> { ReviewHex.isLower(v); Unit } } },
            target("ReviewHex.isUpper") { values -> values.map { v -> { ReviewHex.isUpper(v); Unit } } },
            target("ReviewHex.bytes") { values -> values.map { v -> { ReviewHex.bytes(v); Unit } } },
            target("ReviewHex.lower") { values -> values.map { v -> { ReviewHex.lower(v.encodeToByteArray()); Unit } } },
            target("ReviewHex.commitment") { values ->
                values.flatMap { v ->
                    listOf<() -> Unit>(
                        { ReviewHex.commitment(v, f.buyer) },
                        { ReviewHex.commitment(f.buyerSalt, v) },
                    )
                }
            },
        )
    }

    /** The published constructors in the review package the filter names, each with why it is not swept. */
    val EXEMPT: Map<String, String> = mapOf(
        "Review.<init>" to "internal: built only by decodeReview's steps once every one held; decodeReview and " +
            "scoreReviews are swept here",
        "ReviewStatement.<init>" to "internal: built only by ReviewStatements' strict reader once its checks held; " +
            "ReviewStatements.check and the two channel checks are swept here",
        "ReviewScoring\$Candidate.<init>" to "internal: built only by ReviewScoring.candidate, swept here",
        "ReviewDecode\$Withdrawn.<init>" to "internal: built only by decodeReview's steps, swept here",
        "ReviewStatementCheck\$Valid.<init>" to "internal: built only by ReviewChecks.checkReviewStatement once every " +
            "rule held, swept here",
        "AcceptanceKeys\$Carried.<init>" to "internal: built only by ReviewChecks.acceptanceKeys and " +
            "reviewStatementKeys once every rule held, both swept here",
        "ReviewDecode\$NotChecked.<init>" to "a result value: a detail this library wrote; it reads nothing",
        "ReviewStatementCheck\$NotChecked.<init>" to "a result value: a detail this library wrote; it reads nothing",
        "BillStatementCheck\$NotChecked.<init>" to "a result value: a detail this library wrote; it reads nothing",
        "StatementCheck\$NotChecked.<init>" to "a result value: a detail this library wrote; it reads nothing",
        "ReviewDecode\$Refused.<init>" to "a refusal value: a reason and a detail this library wrote",
        "ReviewStatementCheck\$Refused.<init>" to "a refusal value: a reason and a detail this library wrote",
        "BillStatementCheck\$Refused.<init>" to "a refusal value: a reason and a detail this library wrote",
        "AcceptanceKeys\$Refused.<init>" to "a refusal value: a reason and a detail this library wrote",
        "StatementCheck\$Refused.<init>" to "a refusal value: a reason and a detail this library wrote",
        "StatementBuild\$Refused.<init>" to "a writer's refusal value: a reason and a detail this library wrote",
        "ReviewBuild\$Refused.<init>" to "a writer's refusal value: a reason and a detail this library wrote",
        "ReviewRowsBuild\$Refused.<init>" to "a writer's refusal value: a reason and a detail this library wrote",
        "ReviewStatements\$Read\$Refused.<init>" to "internal refusal value: a reason and a detail this library wrote",
    )

    /** One target: its label and its calls, typed here so each lambda's parameter is. */
    private fun target(
        label: String,
        calls: (List<String>) -> List<() -> Unit>,
    ): Pair<String, (List<String>) -> List<() -> Unit>> = label to calls

    /** The opening of `content`'s value in §7.1's object form, as `EventJson` writes it. */
    private const val CONTENT_OPENS: String = "\"content\":\""

    /** The provider's index in `ProposalFixtures`, as `ReviewChecksTest` seals its acceptance. */
    private const val PROVIDER_INDEX: Int = 1
}
