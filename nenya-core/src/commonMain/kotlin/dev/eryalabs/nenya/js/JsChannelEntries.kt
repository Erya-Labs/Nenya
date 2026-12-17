package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.bid.DeadlineSide
import dev.eryalabs.nenya.channel.ChannelVocabulary
import dev.eryalabs.nenya.channel.DeliveryCommitmentMessage
import dev.eryalabs.nenya.channel.ListingOrderBuild
import dev.eryalabs.nenya.channel.ListingOrderWriter
import dev.eryalabs.nenya.channel.OrderProposal
import dev.eryalabs.nenya.channel.ProposalDeadlineRefusal
import dev.eryalabs.nenya.channel.RumorBuild
import dev.eryalabs.nenya.channel.RumorEnvelope
import dev.eryalabs.nenya.channel.RumorWriter
import dev.eryalabs.nenya.delivery.DeliverableCommitment
import dev.eryalabs.nenya.delivery.DeliverableHash
import dev.eryalabs.nenya.delivery.DeliverableRelease
import dev.eryalabs.nenya.delivery.DeliveryException
import dev.eryalabs.nenya.money.FeeTerm
import dev.eryalabs.nenya.money.Msat
import dev.eryalabs.nenya.order.OrderStatusCodec
import dev.eryalabs.nenya.order.OrderTerms
import dev.eryalabs.nenya.payment.Payee
import dev.eryalabs.nenya.seam.OrderId
import dev.eryalabs.nenya.seam.SeamException
import dev.eryalabs.nenya.settlement.Bolt11Reference
import dev.eryalabs.nenya.settlement.PaymentBuild
import dev.eryalabs.nenya.settlement.PaymentMedium
import dev.eryalabs.nenya.settlement.PaymentWriter
import dev.eryalabs.nenya.tag.Coordinate
import dev.eryalabs.nenya.tag.ItemRef
import dev.eryalabs.nenya.tag.PubkeyRef
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport

/**
 * §7.4's envelope, as strings and arrays: the five fields every private-channel rumor carries
 * whatever its kind.
 *
 * One field per `RumorEnvelope` field, with the same defaults. `counterparties` crosses as §5.3's
 * `p` rows rather than as `PubkeyRef`s, on the same terms as [JsAuthoredListing.pubkeyRefs].
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsRumorEnvelope public constructor(

    /** §4.1's `pubkey`: the sender's x-only key, 64 hex characters. */
    public val authorPubkey: String,

    /** §4.1's `created_at`, unix seconds as a decimal string (§4.6: the caller's clock). */
    public val createdAtSeconds: String,

    /** §7.4's `p` rows, each `[pubkey]` or `[pubkey, relay]`. */
    public val counterparties: Array<Array<String>> = emptyArray(),

    /** §4.1's `content`. */
    public val content: String = "",

    /** §4.5's `nenya` major version. */
    public val nenyaVersion: Int = dev.eryalabs.nenya.NenyaProtocol.VERSION,

    /** Rows §7.4 gives no vocabulary for, passed through as extensions. */
    public val extraTags: Array<Array<String>> = emptyArray(),
) {

    /** Names nothing: §12 item 2 keeps a counterparty pubkey out of a diagnostic. */
    override fun toString(): String = "JsRumorEnvelope(redacted)"
}

/**
 * §8.3's split and §7.5's two deadlines, as strings.
 *
 * `OrderTerms` holds a `FeeSplit`, whose constructor is `internal` so §8.3's arithmetic is the only
 * way to one. This object therefore carries the *inputs* to that arithmetic — a price and a fee term
 * — and `OrderTerms.of` computes the split, which is the same call the JVM side makes. A caller
 * cannot hand in a price, a fee and a total that disagree, because it never hands in a total.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsOrderTerms public constructor(

    /** §8.2's `price_msat`, in millisatoshis, as an exact decimal string. */
    public val priceMsat: String,

    /** §8.1's fee in basis points, or `null` for `FeeTerm.Absent`. See [JsListing.feeBasisPoints]. */
    public val feeBasisPoints: Int? = null,

    /** §5.3's `expiration`, unix seconds as a decimal string. */
    public val expirationSeconds: String? = null,

    /** §7.5's `deliver_by`, unix seconds as a decimal string. */
    public val deliverBySeconds: String? = null,
) {

    /** Names nothing: a price is a §12 item 11 value. */
    override fun toString(): String = "JsOrderTerms(redacted)"
}

/** §10.1's commitment to a deliverable, as strings. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsCommitment public constructor(

    /** §10.1's `x`: the SHA-256 of the encrypted bytes, 64 hex characters. */
    public val xHex: String,

    /** §10.1's `ox`: the SHA-256 of the plaintext bytes, 64 hex characters. */
    public val oxHex: String,

    /** §10.1's `m`: the deliverable's media type. */
    public val mimeType: String,

    /** §10.1's `size`, in bytes, as an exact decimal string — a file exceeds 2^53 bytes in principle. */
    public val sizeBytes: String,
) {

    override fun toString(): String = "JsCommitment(redacted)"
}

/**
 * §10.3's release of a deliverable, as strings.
 *
 * One field per `DeliverableRelease` field, in that order, and — like that class — **no field has a
 * default**. That is deliberate rather than an omission. `DeliverableRelease.sizeBytes` is a required
 * `Long`, so a JVM caller cannot omit a size; a default here would let a page omit one and put
 * `["size", "0"]` on the wire as a positive claim about a file the caller never measured. It is the
 * same objection [crossedPayee] records against defaulting an unknown `payee` token to `provider`:
 * this boundary does not choose a wire value on the caller's behalf. §10.3's identity check would
 * catch the mismatch at the far end, but a release that lies about its own size should not be
 * reachable by forgetting an argument.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsRelease public constructor(

    /** §10.3's `x`, 64 hex characters. */
    public val xHex: String,

    /** §10.3's `ox`, 64 hex characters. */
    public val oxHex: String,

    /**
     * §10.3's `file-type`, or `null`.
     *
     * Stays nullable, because §10.3 requires the identity check **not** be skipped when the tag is
     * absent: an absent `file-type` is a divergence from the commitment's `m` rather than a
     * malformed release, and refusing it here would make that case reachable only from a hostile
     * peer. `DeliverableRelease` says the same thing and this field is that field. Nullable but
     * **not** defaulted: absence is a thing a caller states, not a thing it falls into.
     */
    public val fileType: String?,

    /** §10.3's `size`, in bytes, as an exact decimal string. */
    public val sizeBytes: String,
) {

    override fun toString(): String = "JsRelease(redacted)"
}

// =================================================================================================
// The six §7.4 messages T41 added. Each one call to `RumorWriter`, over translated arguments.
// =================================================================================================

/** §7.4's `kind:14` chat message, through `RumorWriter.chat`. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildChat(envelope: JsRumorEnvelope, orderIdHex: String? = null): JsBuildResult = jsBuild {
    RumorWriter.chat(envelope.asRumorEnvelope(), orderIdHex?.let { OrderId.ofHex(it) }).asJsBuildResult()
}

/** §7.5's `kind:16` `type=1` order proposal, through `RumorWriter.proposal`. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildProposal(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    itemCoordinate: String,
    terms: JsOrderTerms,
    feeRecipient: String? = null,
    amountSat: String? = null,
): JsBuildResult = jsBuild {
    RumorWriter.proposal(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        item = ItemRef(Coordinate.parse(itemCoordinate)),
        terms = terms.asOrderTerms(),
        feeRecipient = feeRecipient,
        amountSat = crossedNumberOrNull("amount", amountSat),
    ).asJsBuildResult()
}

/**
 * §7.5's proposal against [listing], through `ListingOrderWriter.proposal`: refused with
 * `reasonVocabulary` `"DeadlineRefusal"` — `LISTING_EXPIRED` or `LISTING_CANNOT_SAY` — when §5.6's
 * deadline refuses against [environment]'s clock, then with `"ProposalDeadlineRefusal"` —
 * `DELIVERY_PASSED` or `PROPOSAL_CANNOT_SAY` — when the `deliver_by` in [terms] does, and otherwise
 * exactly what [buildProposal] answers with `itemCoordinate` set to the listing's own. A page that
 * supplied no clock builds only against a listing carrying no `expiration`, without a `deliver_by`.
 *
 * It does not compare [envelope]'s author with a request's: only the request's author orders on it (§7.5),
 * and [buildAgreementAgainst] refuses anybody else's order.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildProposalAgainst(
    listing: JsListing,
    environment: JsEnvironment,
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    terms: JsOrderTerms,
    feeRecipient: String? = null,
    amountSat: String? = null,
): JsBuildResult = jsBuild {
    ListingOrderWriter.proposal(
        listing = listing.listing,
        clock = environment.asClock(),
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        terms = terms.asOrderTerms(),
        feeRecipient = feeRecipient,
        amountSat = crossedNumberOrNull("amount", amountSat),
    ).asListingOrderResult()
}

/**
 * §7.5's proposal made from [bid], the public bid on [listing] the buyer chose, through
 * `ListingOrderWriter.proposalForBid`: the price, `fee`, fee recipient and `deliver_by` are the bid's
 * own, so the page passes no terms.
 *
 * Refused with `reasonVocabulary` `"DeadlineRefusal"` and `BID_FOR_ANOTHER_LISTING` when the bid is
 * on a different listing; with `"ListingOrderBuild"` and `WRONG_PARTIES` when [envelope]'s author is
 * not the buyer or its counterparties are not exactly the provider (decision **H**: on a request the
 * listing's author buys from the bidder, on an offer the bidder buys from the offer's author); with
 * `"DeadlineRefusal"` when the listing's or the bid's deadline refuses against [environment]'s clock;
 * under `ChannelRejection` — `MALFORMED_TAG` or `DEADLINES_INVERTED`, tag `expiration` — when
 * [acceptBy] is negative or not strictly before the bid's `deliver_by`; and with
 * `"ProposalDeadlineRefusal"` when that same clock has reached the bid's `deliver_by`
 * (`DELIVERY_PASSED`, §6) or [acceptBy] (`PROPOSAL_EXPIRED`), or was silent or negative while either
 * is set (`PROPOSAL_CANNOT_SAY`).
 *
 * @param acceptBy §7.5's `expiration`, the deadline for acceptance, unix seconds as a decimal string,
 *   or `null` for none.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildProposalForBid(
    listing: JsListing,
    bid: JsBid,
    environment: JsEnvironment,
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    acceptBy: String? = null,
): JsBuildResult = jsBuild {
    ListingOrderWriter.proposalForBid(
        listing = listing.listing,
        bid = bid.bid,
        clock = environment.asClock(),
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        acceptBy = crossedSecondsOrNull("expiration", acceptBy),
    ).asListingOrderResult()
}

/**
 * §7.6's acceptance of [proposalRumor] against [listing], through `ListingOrderWriter.agreement`.
 *
 * Refused with `reasonVocabulary` `"ListingOrderBuild"` and `reason` `FOR_ANOTHER_LISTING` when the
 * proposal's `item` names a different listing, `NOT_FROM_REQUEST_AUTHOR` when the listing is a
 * request and somebody other than its author ordered on it (§7.5), or `NOT_BY_OFFER_AUTHOR` when it is an
 * offer and [envelope]'s author is not the offer's (§7.6), then with `"DeadlineRefusal"` exactly
 * as [buildProposalAgainst] is, then with `"ProposalDeadlineRefusal"` — `DELIVERY_PASSED`,
 * `PROPOSAL_EXPIRED` or `PROPOSAL_CANNOT_SAY` — when the proposal's own `deliver_by` or its `expiration`,
 * §7.5's deadline for acceptance, refuses against [environment]'s clock; otherwise exactly what
 * [buildStatusUpdate] answers for `accepted` with the proposal's own order id, `item`, terms and fee
 * recipient. The proposal is decoded by `OrderProposal.decode`, so one it refuses comes back under
 * `ChannelRejection`.
 *
 * The price is the buyer's, and no price is refused: [JsBuildResult.checksNotPerformedHere] names `PRICE`
 * unless it is the offer's own.
 *
 * @param proposalRumor the buyer's `kind:16` `type=1`, as [open] handed it back.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildAgreementAgainst(
    listing: JsListing,
    environment: JsEnvironment,
    envelope: JsRumorEnvelope,
    proposalRumor: JsRumor,
): JsBuildResult = jsBuild {
    ListingOrderWriter.agreement(
        listing = listing.listing,
        clock = environment.asClock(),
        envelope = envelope.asRumorEnvelope(),
        proposal = OrderProposal.decode(proposalRumor.asBoundRumor("kind:16 type=1 order proposal")),
    ).asListingOrderResult()
}

/** §11.1's `kind:16` `type=3` status update, through `RumorWriter.statusUpdate`. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildStatusUpdate(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    statusToken: String,
    itemCoordinate: String? = null,
    terms: JsOrderTerms? = null,
    feeRecipient: String? = null,
): JsBuildResult = jsBuild {
    RumorWriter.statusUpdate(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        // `OrderStatusCodec.read` answers UNKNOWN for a token §11.1 has no rule for, and the
        // writer's own refusal is what reports it. No vocabulary is restated here.
        status = OrderStatusCodec.read(statusToken),
        item = itemCoordinate?.let { ItemRef(Coordinate.parse(it)) },
        terms = terms?.asOrderTerms(),
        feeRecipient = feeRecipient,
    ).asJsBuildResult()
}

/** §10.1's `kind:16` `type=5` delivery commitment, through `RumorWriter.commitment`. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildCommitment(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    commitment: JsCommitment,
    url: String,
): JsBuildResult = jsBuild {
    RumorWriter.commitment(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        commitment = commitment.asDeliverableCommitment(),
        url = url,
    ).asJsBuildResult()
}

/**
 * §10.3's `kind:15` file-message release, through `RumorWriter.release`: the four values typed in, and
 * no payment evidence asked for. [buildReleaseAfterPayment] is the door that asks for it; this one is
 * for a free order, which owes no payment and so has none.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildRelease(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    release: JsRelease,
    decryptionKeyHex: String,
    decryptionNonceHex: String,
): JsBuildResult = jsBuild {
    RumorWriter.release(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        release = release.asDeliverableRelease(),
        decryptionKey = decryptionKeyHex,
        decryptionNonce = decryptionNonceHex,
    ).asJsBuildResult()
}

/**
 * §10.3's release, written from the provider's own commitment once its own payment has verified,
 * through `PaymentWriter.release`. T65.
 *
 * The `order` and the four values come off [commitmentRumor], so the page types none of them. Refused
 * under `SettlementRejection`, with no event, when [settlement] is not evidenced
 * (`RELEASE_WITHOUT_EVIDENCE` — §9.4's `bitcoin` or `ecash`), is the fee recipient's payment
 * (`RELEASE_NOT_PROVIDER_PAYMENT`), names another order (`RELEASE_FOR_ANOTHER_ORDER`), or when the
 * commitment was not sealed by [envelope]'s author (`RELEASE_OF_ANOTHER_COMMITMENT`), or the payment
 * request behind [settlement] was not (`RELEASE_REQUEST_NOT_OWN`), or the receipt
 * behind [settlement] was not sealed by a key [envelope] names as a counterparty, which for a release
 * is the buyer (`RECEIPT_NOT_FROM_BUYER`); the commitment is
 * decoded by `DeliveryCommitmentMessage.decode`, so one it refuses comes back under `ChannelRejection`.
 *
 * This gate is what a provider's release rests on. The buyer checks the fee receipt; the provider is not
 * sent it, and a release does not wait for it (§9.2). A free order has no payment to verify and is refused here; it is released through [buildRelease].
 *
 * @param commitmentRumor the provider's own `kind:16` `type=5`, as [open] handed back its copy.
 * @param settlement the provider's payment, as [verifySettlement] answered it.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildReleaseAfterPayment(
    envelope: JsRumorEnvelope,
    commitmentRumor: JsRumor,
    settlement: JsSettlement,
    decryptionKeyHex: String,
    decryptionNonceHex: String,
): JsBuildResult = jsBuild {
    PaymentWriter.release(
        envelope = envelope.asRumorEnvelope(),
        commitment = DeliveryCommitmentMessage.decode(
            commitmentRumor.asBoundRumor("kind:16 type=5 delivery commitment"),
        ),
        payment = settlement.settlement,
        decryptionKey = decryptionKeyHex,
        decryptionNonce = decryptionNonceHex,
    ).asJsBuildResult()
}

/**
 * §6.1's `kind:16` `type=6` private bid, through `RumorWriter.privateBid`.
 *
 * Takes no order id, and that is §6.1's rule rather than an omission: no order exists until the
 * buyer proposes, and an `["order", …]` crossed as an extra tag is refused as
 * `ChannelRejection.FORBIDDEN_ORDER_TAG` by the writer.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildPrivateBid(
    envelope: JsRumorEnvelope,
    itemCoordinate: String,
    terms: JsOrderTerms,
    feeRecipient: String? = null,
): JsBuildResult = jsBuild {
    RumorWriter.privateBid(
        envelope = envelope.asRumorEnvelope(),
        item = ItemRef(Coordinate.parse(itemCoordinate)),
        terms = terms.asOrderTerms(),
        feeRecipient = feeRecipient,
    ).asJsBuildResult()
}

// =================================================================================================
// The two settlement messages T41 added.
// =================================================================================================

/** §8.6's `kind:16` `type=2` payment request, through `PaymentWriter.paymentRequest`. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildPaymentRequest(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    payeeToken: String,
    invoice: String,
    feeRecipient: String? = null,
    mediumToken: String = PaymentMedium.LIGHTNING.token!!,
    terms: JsOrderTerms? = null,
): JsBuildResult = jsBuild {
    PaymentWriter.paymentRequest(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        payee = crossedPayee(payeeToken),
        invoice = Bolt11Reference.recognise(invoice),
        feeRecipient = feeRecipient,
        medium = PaymentMedium.of(mediumToken),
        terms = terms?.asOrderTerms(),
    ).asJsBuildResult()
}

/**
 * The fee recipient's `payee=fee` `type=2`, written from §8.7's copy of the order's `type=1`, through
 * `PaymentWriter.feeRequestFromProposal` (decision T). T87.
 *
 * [buildPaymentRequest] has the page type the order id, the fee recipient and the terms. Here they come
 * off [proposalRumor], and the answer names the buyer — the proposal's author — as the key to [seal] the
 * request to, so the page types none of them. The facade performs **no check of its own**: one call to
 * `OrderProposal.decode`, one to `Bolt11Reference.recognise`, then one to
 * `PaymentWriter.feeRequestFromProposal`, whose refusals come back as values with nothing built:
 * no fee to request (`PAYEE_NOT_REQUIRED`), an envelope author other than the fee term's recipient
 * (`NOT_THE_FEE_RECIPIENT`), an envelope whose `p` list is not exactly the buyer (`NOT_ADDRESSED_TO_BUYER`),
 * and an invoice not for exactly `fee_msat` (`INVOICE_AMOUNT_MISSING`,
 * `INVOICE_AMOUNT_MISMATCH`).
 *
 * The copy is not evidence of an acceptance, a commitment or a payment (§8.7). The buyer checks the
 * request against its own order when it arrives, through [acceptPaymentRequest].
 *
 * @param envelope the fee recipient's own envelope.
 * @param proposalRumor the `kind:16` `type=1` the buyer sent under §8.7, as [open] handed it back.
 * @param invoice the fee recipient's BOLT-11 invoice for `fee_msat`.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildFeeRequestFromProposal(
    envelope: JsRumorEnvelope,
    proposalRumor: JsRumor,
    invoice: String,
): JsFeeRequest = jsGuarded({ JsFeeRequest(jsRefused(it.reason, it.vocabulary, it.tag, it.tagReason, it.detail), null) }) {
    val proposal = OrderProposal.decode(proposalRumor.asBoundRumor("kind:16 type=1 order proposal"))
    val build = PaymentWriter.feeRequestFromProposal(
        envelope = envelope.asRumorEnvelope(),
        proposal = proposal,
        invoice = Bolt11Reference.recognise(invoice),
    ).asJsBuildResult()
    JsFeeRequest(build, if (build.ok) proposal.buyer else null)
}

/**
 * What [buildFeeRequestFromProposal] answered: the request and the key to seal it to, or the refusal.
 *
 * [event] goes to [seal] or [sealAsync] with [buyerPubkey] as the recipient, sealed with the fee
 * recipient's own signer.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsFeeRequest internal constructor(
    private val build: JsBuildResult,
    private val buyer: String?,
) {

    /** `"built"` or `"refused"`. */
    public val kind: String get() = build.kind

    /** True exactly when [kind] is `"built"`. */
    public val ok: Boolean get() = build.ok

    /** The unsigned `type=2`, when [ok]. */
    public val event: JsWireEvent? get() = build.event

    /** The proposal's author — the buyer, whom the request is sealed to — when [ok]. */
    public val buyerPubkey: String? get() = buyer

    /** The rejection constant's `name`, when not [ok]. */
    public val reason: String? get() = build.reason

    /** Which rejection enum [reason] came from — `SettlementRejection`, `ChannelRejection`, … */
    public val reasonVocabulary: String? get() = build.reasonVocabulary

    /** The tag the refusal is about, or `null` where the rule names no single tag. */
    public val tag: String? get() = build.tag

    /** The tag layer's own `TagRejection.name`, where a tag codec refused the value. */
    public val tagReason: String? get() = build.tagReason

    /** Why, in words. Never echoes an input (§12 item 11). */
    public val detail: String? get() = build.detail

    /** Names the kind or the refusal reason — never a key. */
    override fun toString(): String =
        if (ok) "JsFeeRequest(built)" else "JsFeeRequest(refused: $reason)"
}

/** §9.2's `kind:17` payment receipt, through `PaymentWriter.receipt`. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public fun buildReceipt(
    envelope: JsRumorEnvelope,
    orderIdHex: String,
    payeeToken: String,
    reference: String,
    proof: String,
    feeRecipient: String? = null,
    mediumToken: String = PaymentMedium.LIGHTNING.token!!,
    terms: JsOrderTerms? = null,
): JsBuildResult = jsBuild {
    PaymentWriter.receipt(
        envelope = envelope.asRumorEnvelope(),
        order = OrderId.ofHex(orderIdHex),
        payee = crossedPayee(payeeToken),
        reference = reference,
        proof = proof,
        feeRecipient = feeRecipient,
        medium = PaymentMedium.of(mediumToken),
        terms = terms?.asOrderTerms(),
    ).asJsBuildResult()
}

// =================================================================================================
// Translation. Every nested value is built by this library's own constructor, so each refusal is
// the one a JVM caller gets for the same input.
// =================================================================================================

/** `RumorBuild`'s two cases, flattened to [JsBuildResult]'s fields. */
internal fun RumorBuild.asJsBuildResult(): JsBuildResult = when (this) {
    is RumorBuild.Built -> jsBuilt(event)
    is RumorBuild.Refused -> jsRefused(reason.name, "ChannelRejection", tag, null, detail)
}

/**
 * `ListingOrderBuild`'s eight cases. `private`, so it is no helper `JsSurfaceTest` has to count: it is
 * the two `…Against` entry points' and [buildProposalForBid]'s shared tail and nothing else's.
 */
private fun ListingOrderBuild.asListingOrderResult(): JsBuildResult = when (this) {
    is ListingOrderBuild.Built ->
        jsBuilt(event, checksNotPerformedHere?.map { it.name }?.toTypedArray())
    ListingOrderBuild.ForAnotherListing -> jsRefused(
        "FOR_ANOTHER_LISTING",
        "ListingOrderBuild",
        ChannelVocabulary.ITEM,
        null,
        "§7.5's `item` names the listing a proposal derives from, and this proposal's names a different " +
            "listing from the one handed in, so that listing's §5.6 deadline says nothing about it",
    )
    ListingOrderBuild.NotFromRequestAuthor -> jsRefused(
        "NOT_FROM_REQUEST_AUTHOR",
        "ListingOrderBuild",
        ChannelVocabulary.ITEM,
        null,
        "§7.5: only the author of a request orders on it, and this proposal was sealed by a different key",
    )
    ListingOrderBuild.NotByOfferAuthor -> jsRefused(
        "NOT_BY_OFFER_AUTHOR",
        "ListingOrderBuild",
        ChannelVocabulary.ITEM,
        null,
        "§7.6: only the author of an offer accepts an order on it, and the envelope's author is a different key",
    )
    ListingOrderBuild.WrongParties -> jsRefused(
        "WRONG_PARTIES",
        "ListingOrderBuild",
        null,
        null,
        "§7.4's proposal is the buyer's, sent to the provider: the envelope's author must be the buyer and " +
            "its counterparties exactly the provider the listing and the bid name, and they were not",
    )
    is ListingOrderBuild.DeadlineRefused -> jsRefused(
        reason.name,
        "DeadlineRefusal",
        null,
        null,
        when (reason.side) {
            DeadlineSide.LISTING ->
                "§5.6: no order may be proposed or advanced against an expired listing, and the listing's " +
                    "`expiration` either has passed or could not be judged against the injected clock"
            DeadlineSide.BID ->
                "§4.6: the bid's `expiration` either has passed or could not be judged against the injected " +
                    "clock, or the bid is on a different listing from the one handed in"
        },
    )
    is ListingOrderBuild.ProposalDeadlineRefused -> jsRefused(
        reason.name,
        "ProposalDeadlineRefusal",
        null,
        null,
        when (reason) {
            ProposalDeadlineRefusal.PROPOSAL_EXPIRED ->
                "§7.5: the proposal's `expiration` is the deadline for acceptance, and the injected clock " +
                    "has reached it"
            ProposalDeadlineRefusal.PROPOSAL_CANNOT_SAY ->
                "§4.6: the proposal carries a deadline, and the injected clock was silent or negative, so " +
                    "it could not be judged"
            ProposalDeadlineRefusal.DELIVERY_PASSED ->
                "§7.5: the order's `deliver_by` is the deadline for the delivery, and the injected clock " +
                    "has reached it, so no order is proposed or accepted with it"
        },
    )
    is ListingOrderBuild.Refused -> refusal.asJsBuildResult()
}

/**
 * `PaymentBuild`'s two cases.
 *
 * `Refused` publishes exactly one of a `SettlementRejection` and a `ChannelRejection`, and which
 * one says which layer refused — §8.6's and §9.2's own rules, or §7.4's envelope coming back from
 * `RumorWriter`. [JsBuildResult.reasonVocabulary] is how that survives the crossing instead of
 * being flattened into one string a caller cannot branch on.
 */
internal fun PaymentBuild.asJsBuildResult(): JsBuildResult = when (this) {
    is PaymentBuild.Built -> jsBuilt(event)
    is PaymentBuild.Refused -> when {
        reason != null -> jsRefused(reason!!.name, "SettlementRejection", tag, null, detail)
        else -> jsRefused(channelReason?.name, "ChannelRejection", tag, null, detail)
    }
}

/** This envelope as the `RumorEnvelope` the writers take. */
internal fun JsRumorEnvelope.asRumorEnvelope(): RumorEnvelope = RumorEnvelope(
    authorPubkey = authorPubkey,
    createdAt = crossedSeconds("created_at", createdAtSeconds),
    counterparties = counterparties.map { it.asCrossedPubkeyRef() },
    content = content,
    nenyaVersion = nenyaVersion,
    extraTags = extraTags.asTagRows(),
)

/** These terms as the `OrderTerms` the writers take, through §8.3's own arithmetic. */
internal fun JsOrderTerms.asOrderTerms(): OrderTerms = OrderTerms.of(
    price = Msat.ofMsat(crossedAmount("price", priceMsat)),
    fee = feeBasisPoints?.let { FeeTerm.of(it) } ?: FeeTerm.Absent,
    expiration = crossedSecondsOrNull("expiration", expirationSeconds),
    deliverBy = crossedSecondsOrNull("deliver_by", deliverBySeconds),
)

/** This commitment as §10.1's `DeliverableCommitment`, through `DeliverableHash.ofHex`. */
internal fun JsCommitment.asDeliverableCommitment(): DeliverableCommitment = DeliverableCommitment(
    x = DeliverableHash.ofHex(xHex),
    ox = DeliverableHash.ofHex(oxHex),
    mimeType = mimeType,
    sizeBytes = crossedNumber("size", sizeBytes),
)

/** This release as §10.3's `DeliverableRelease`. */
internal fun JsRelease.asDeliverableRelease(): DeliverableRelease = DeliverableRelease(
    x = DeliverableHash.ofHex(xHex),
    ox = DeliverableHash.ofHex(oxHex),
    fileType = fileType,
    sizeBytes = crossedNumber("size", sizeBytes),
)

/** §5.3's `p` row through `PubkeyRef`'s own constructor. */
internal fun Array<String>.asCrossedPubkeyRef(): PubkeyRef = when (size) {
    1 -> PubkeyRef(this[0])
    2 -> PubkeyRef(this[0], this[1])
    else -> throw JsCrossing(
        JsCrossing.WRONG_ROW_ARITY,
        "p",
        "§5.3 encodes a `p` row as [pubkey] or [pubkey, relay]; this one crossed with $size element(s)",
    )
}

/**
 * §8.6's `payee` token as the `Payee` it names.
 *
 * `Payee` is an enum of exactly two constants and §8.6 prints both tokens, so an unrecognised token
 * has no `Payee` to be. It is a [JsCrossing] rather than a §8.6 refusal for the reason that class
 * records: there is no value to hand `PaymentWriter`, and inventing one — defaulting to `provider`,
 * say — would put a payee on the wire the caller never named.
 */
internal fun crossedPayee(token: String): Payee =
    Payee.entries.firstOrNull { it.token == token } ?: throw JsCrossing(
        JsCrossing.UNKNOWN_PAYEE_TOKEN,
        "payee",
        "§8.6 prints exactly two `payee` tokens, `${Payee.PROVIDER.token}` and `${Payee.FEE.token}`; " +
            "the token crossed is neither, and this boundary does not choose one on the caller's behalf",
    )
