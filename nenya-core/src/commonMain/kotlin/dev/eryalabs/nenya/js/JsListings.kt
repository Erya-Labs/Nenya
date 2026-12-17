package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.bid.Bid
import dev.eryalabs.nenya.bid.DeadlineGate
import dev.eryalabs.nenya.listing.Listing
import dev.eryalabs.nenya.listing.ListingWriter
import dev.eryalabs.nenya.money.FeeTerm
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport

/**
 * A §5.1 offer, §5.1 draft or §5.2 request this library decoded, as a plain object.
 *
 * Every field below is the same value `Listing` publishes, translated and nothing more: a `Msat`
 * becomes its exact decimal string, a unix-second `Long` becomes one too, an enum becomes its
 * `name`, a `List` becomes an `Array`, and `ImageRef`/`PubkeyRef`/`Coordinate` become the wire rows
 * §5.3 prints for them. No field is computed here and none is omitted because it was awkward.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsListing internal constructor(

    /** The decoded listing. Not exported — see [JsWireEvent]'s note on holding rather than crossing. */
    internal val listing: Listing,
) {

    /** §4.1's id, 64 lowercase hex characters. */
    public val idHex: String get() = listing.id.toHex()

    /** §4.1's `pubkey`: the listing's author. */
    public val authorPubkey: String get() = listing.authorPubkey

    /** §4.1's `created_at`, unix seconds as a decimal string. */
    public val createdAtSeconds: String get() = JsDecimal.of(listing.createdAt)

    /** §4.1's `content`. */
    public val content: String get() = listing.content

    /** §5.1's or §5.2's kind: 30402, 30403 or 30404. */
    public val kind: Int get() = listing.kind

    /** §5.3's `d` value. */
    public val dValue: String get() = listing.dValue

    /** §4.2's coordinate, `<kind>:<pubkey>:<d>`. */
    public val coordinate: String get() = listing.coordinate.toTagValue()

    /** §5.3's `title`. */
    public val title: String get() = listing.title

    /** §8.2's `price_msat`, in millisatoshis, as an exact decimal string. */
    public val priceMsat: String get() = JsDecimal.of(listing.price.millisatoshis)

    /**
     * §8.3's `total_msat` — the price plus the fee the listing names, what a buyer pays — as an exact
     * decimal string. The price itself under an absent fee term.
     */
    public val totalMsat: String get() = JsDecimal.of(listing.fee.splitOn(listing.price).total.millisatoshis)

    /** `ListingStatus.name` — the treatment, which is `UNKNOWN` for a token this version has no rule for. */
    public val status: String get() = listing.status.name

    /** `ListingSide.name`. */
    public val side: String get() = listing.side.name

    /** The `status` token exactly as it appeared, or `null` when the tag is absent. */
    public val statusToken: String? get() = listing.statusToken

    /** §5.3's `summary`. */
    public val summary: String? get() = listing.summary

    /** §5.3's `published_at`, unix seconds as a decimal string, or `null`. */
    public val publishedAtSeconds: String? get() = JsDecimal.ofOrNull(listing.publishedAt)

    /** §5.3's `t` topics. */
    public val topics: Array<String> get() = listing.topics.toTypedArray()

    /** §5.3's `m`. */
    public val mimeType: String? get() = listing.mimeType

    /** §5.3's `image` rows, each `[url]` or `[url, "<width>x<height>"]`. */
    public val images: Array<Array<String>>
        get() = Array(listing.images.size) { i ->
            val image = listing.images[i]
            if (image.dimensions == null) arrayOf(image.url) else arrayOf(image.url, image.dimensions!!)
        }

    /** §5.3's `expiration`, unix seconds as a decimal string, or `null`. */
    public val expirationSeconds: String? get() = JsDecimal.ofOrNull(listing.expiration)

    /** §5.3's `alt`. */
    public val alt: String? get() = listing.alt

    /** §4.5's `nenya` major version, or `null` when the tag is absent. */
    public val nenyaVersion: Int? get() = listing.nenyaVersion

    /** §5.3's `p` rows, each `[pubkey]` or `[pubkey, relay]`. */
    public val pubkeyRefs: Array<Array<String>>
        get() = Array(listing.pubkeyRefs.size) { i ->
            val ref = listing.pubkeyRefs[i]
            if (ref.relay == null) arrayOf(ref.pubkey) else arrayOf(ref.pubkey, ref.relay!!)
        }

    /**
     * §8.1's fee in basis points, or `null` for [FeeTerm.Absent].
     *
     * `FeeTerm` is a sealed hierarchy and no sealed type crosses, so the two cases are told apart
     * by this field being absent rather than by a type. `Absent` and `Stated(0)` are **not** the
     * same value — §8.1 gives them different meanings for whether a fee payee may exist at all —
     * and `null` versus `0` keeps them apart.
     *
     * **Which is why the discriminator is the type and not [FeeTerm.namesRecipient].** That property
     * answers whether §8.1 requires a *recipient*, and it is `false` for both `Absent` and
     * `Stated(0)`; branching on it collapsed §8.1's signed zero into "no term at all", and a listing
     * carrying `["fee", "0"]` rebuilt from these fields lost the tag and changed its own event id.
     * `JsFacadeEqualityTest` draws the stated zero deliberately for that reason.
     */
    public val feeBasisPoints: Int? get() = when (val fee = listing.fee) {
        is FeeTerm.Stated -> fee.basisPoints
        FeeTerm.Absent -> null
    }

    /**
     * True exactly when §8.1 requires the user's explicit confirmation of this fee — above `500`
     * basis points — before proposing or accepting, so a page reads the line here rather than
     * hardcoding it. `false` for an absent fee term and for a stated zero.
     *
     * An answer, not a refusal: the page shows the basis points, the fee and the total and asks.
     * Nothing in this library checks that it did. It shows them for every fee, and asks above the line.
     */
    public val feeConfirmationRequired: Boolean get() = listing.fee.confirmationRequired

    /** §8.4's `fee` recipient. */
    public val feeRecipient: String? get() = listing.feeRecipient

    /** §5.3's `license`. */
    public val license: String? get() = listing.license

    /** §7.5's `deliver_by`, unix seconds as a decimal string, or `null`. */
    public val deliverBySeconds: String? get() = JsDecimal.ofOrNull(listing.deliverBy)

    /** The tags §5.3 gives no row for, as they appeared. */
    public val unknownTags: Array<Array<String>> get() = listing.unknownTags.asTagArray()

    /** Names the kind only: a `d` value, a title and a price are §12 item 11 values. */
    override fun toString(): String = "JsListing(kind=$kind)"
}

/** A §6 public bid this library decoded, on the same terms as [JsListing]. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsBid internal constructor(

    /** The decoded bid. Not exported. */
    internal val bid: Bid,
) {

    /** §4.1's id, 64 lowercase hex characters. */
    public val idHex: String get() = bid.id.toHex()

    /** §4.1's `pubkey`: the bidder. */
    public val bidderPubkey: String get() = bid.bidderPubkey

    /** §4.1's `created_at`, unix seconds as a decimal string. */
    public val createdAtSeconds: String get() = JsDecimal.of(bid.createdAt)

    /** §4.1's `content`. */
    public val content: String get() = bid.content

    /** §6's kind: 1111. */
    public val kind: Int get() = bid.kind

    /** §4.2's coordinate of the listing bid on. */
    public val listingCoordinate: String get() = bid.listing.toTagValue()

    /** The bid-on listing's kind. */
    public val listingKind: Int get() = bid.listingKind

    /** The bid-on listing's author. */
    public val listingAuthorPubkey: String get() = bid.listingAuthorPubkey

    /** §8.2's `price_msat` the bid offers, as an exact decimal string. */
    public val priceMsat: String get() = JsDecimal.of(bid.price.millisatoshis)

    /** §8.3's `total_msat`, what the buyer pays for this bid. See [JsListing.totalMsat]. */
    public val totalMsat: String get() = JsDecimal.of(bid.fee.splitOn(bid.price).total.millisatoshis)

    /** §6's root relay hint, or `null`. */
    public val rootRelayHint: String? get() = bid.rootRelayHint

    /** §6's parent relay hint, or `null`. */
    public val parentRelayHint: String? get() = bid.parentRelayHint

    /** §5.3's `expiration`, unix seconds as a decimal string, or `null`. */
    public val expirationSeconds: String? get() = JsDecimal.ofOrNull(bid.expiration)

    /** True exactly when the bid carries no `expiration` (§6). */
    public val openEnded: Boolean get() = bid.openEnded

    /** §7.5's `deliver_by`, unix seconds as a decimal string, or `null`. */
    public val deliverBySeconds: String? get() = JsDecimal.ofOrNull(bid.deliverBy)

    /** §8.1's fee in basis points, or `null` for an absent fee term. See [JsListing.feeBasisPoints]. */
    public val feeBasisPoints: Int? get() = when (val fee = bid.fee) {
        is FeeTerm.Stated -> fee.basisPoints
        FeeTerm.Absent -> null
    }

    /** §8.1's confirmation line for this fee. See [JsListing.feeConfirmationRequired]. */
    public val feeConfirmationRequired: Boolean get() = bid.fee.confirmationRequired

    /** §8.4's `fee` recipient. */
    public val feeRecipient: String? get() = bid.feeRecipient

    /** §5.3's `alt`. */
    public val alt: String? get() = bid.alt

    /** §4.5's `nenya` major version, or `null`. */
    public val nenyaVersion: Int? get() = bid.nenyaVersion

    /** §5.3's `t` topics. */
    public val topics: Array<String> get() = bid.topics.toTypedArray()

    /** The tags §5.3 gives no row for, as they appeared. */
    public val unknownTags: Array<Array<String>> get() = bid.unknownTags.asTagArray()

    /** Names the kind only (§12 item 11). */
    override fun toString(): String = "JsBid(kind=$kind)"
}

/**
 * What [checkDeadlines] answered, with [kind] as the discriminator.
 *
 * `permitted` means **neither deadline refuses** and nothing more: not that the listing's `status`
 * is open (§5.1), not that the bid is acceptable, and it advances no order (§6). A refusal names its
 * [side] and its [reason]; `"…_CANNOT_SAY"` is a deadline the clock could not evaluate, never one
 * found unexpired (§17).
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsDeadlineCheck internal constructor(private val answer: DeadlineGate) {

    /** `"permitted"` or `"refused"`. */
    public val kind: String get() = if (answer is DeadlineGate.Permitted) "permitted" else "refused"

    /** True exactly when [kind] is `"permitted"`. */
    public val permitted: Boolean get() = answer is DeadlineGate.Permitted

    /** `DeadlineSide.name` — `"LISTING"` or `"BID"` — when refused. */
    public val side: String? get() = (answer as? DeadlineGate.Refused)?.side?.name

    /** `DeadlineRefusal.name`, when refused. */
    public val reason: String? get() = (answer as? DeadlineGate.Refused)?.reason?.name

    override fun toString(): String = "JsDeadlineCheck($kind${reason?.let { ": $it" } ?: ""})"
}

/**
 * The values a page re-filters a board by (§5.5), as `BoardQuery` takes them: [kinds] as numbers and
 * the rest as strings. Nothing is defaulted differently from `BoardQuery` and nothing is added; see
 * [matchesBoard] for what a match claims.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsBoardQuery public constructor(

    /** The listing kinds asked for — 30402, 30403, 30404. Empty matches nothing. */
    public val kinds: Array<Int>,

    /** The `t` tokens a listing must **all** carry, compared case-insensitively. Empty adds no condition. */
    public val topics: Array<String> = emptyArray(),

    /** §5.3's `m`, compared byte for byte, or `null` for no condition. */
    public val mimeType: String? = null,

    /** A pubkey that must be among the listing's `p` tags, or `null` for no condition. */
    public val directedTo: String? = null,
) {

    /** Names the counts only, as `BoardQuery` does. */
    override fun toString(): String = "JsBoardQuery(kinds=${kinds.size}, topics=${topics.size})"
}

/**
 * What [decodeListing] answered: the listing, or the refusal, with [kind] as the discriminator.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsListingResult internal constructor(

    /** `"listing"` or `"refused"`. */
    public val kind: String,

    /** True exactly when [kind] is `"listing"`. */
    public val ok: Boolean,

    /** The listing, when [ok]. */
    public val listing: JsListing?,

    /** The rejection constant's `name`, when not [ok]. */
    public val reason: String?,

    /** Which rejection enum [reason] came from. */
    public val reasonVocabulary: String?,

    /** The tag the refusal is about, or `null`. */
    public val tag: String?,

    /** The tag layer's own `TagRejection.name`, where one refused the value. */
    public val tagReason: String?,

    /** Why, in words. Never echoes an input (§12 item 11). */
    public val detail: String?,
) {

    /**
     * What this answer did not check, as `SeamCapability` names: `BIP340_VERIFICATION`, the event's
     * signature. [verifySignedEvent] checks it. Empty when refused.
     */
    public val notPerformedHere: Array<String>
        get() = listing?.listing?.notPerformedHere?.map { it.name }?.toTypedArray() ?: emptyArray()

    override fun toString(): String =
        if (ok) "JsListingResult(listing)" else "JsListingResult(refused: $reason)"
}

/** What [decodeBid] answered, on the same terms as [JsListingResult]. */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsBidResult internal constructor(

    /** `"bid"` or `"refused"`. */
    public val kind: String,

    /** True exactly when [kind] is `"bid"`. */
    public val ok: Boolean,

    /** The bid, when [ok]. */
    public val bid: JsBid?,

    /** The rejection constant's `name`, when not [ok]. */
    public val reason: String?,

    /** Which rejection enum [reason] came from. */
    public val reasonVocabulary: String?,

    /** The tag the refusal is about, or `null`. */
    public val tag: String?,

    /** The tag layer's own `TagRejection.name`, where one refused the value. */
    public val tagReason: String?,

    /** Why, in words. Never echoes an input (§12 item 11). */
    public val detail: String?,
) {

    /** What this answer did not check. See [JsListingResult.notPerformedHere]. */
    public val notPerformedHere: Array<String>
        get() = bid?.bid?.notPerformedHere?.map { it.name }?.toTypedArray() ?: emptyArray()

    override fun toString(): String = if (ok) "JsBidResult(bid)" else "JsBidResult(refused: $reason)"
}

/**
 * The values a client authors a listing from, as strings and arrays.
 *
 * One field per `AuthoredListing` field, in that order, with the four translations decision **P**
 * fixes applied: money and timestamps are decimal strings, `FeeTerm` is a nullable basis-point
 * count, `ListingStatus` is its token, and `ImageRef`/`PubkeyRef` are the wire rows §5.3 prints.
 * Nothing is defaulted differently from `AuthoredListing` and nothing is added.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsAuthoredListing public constructor(

    /** §4.1's `pubkey`: the author's x-only key, 64 hex characters. */
    public val authorPubkey: String,

    /** §4.1's `created_at`, unix seconds as a decimal string (§4.6: the caller's clock). */
    public val createdAtSeconds: String,

    /** §5.3's `d` value. */
    public val dValue: String,

    /** §5.3's `title`. */
    public val title: String,

    /** §8.2's price in millisatoshis, as an exact decimal string. */
    public val priceMsat: String,

    /** §4.1's `content`. */
    public val content: String = "",

    /** §5.3's `summary`. */
    public val summary: String? = null,

    /** §5.3's `published_at`, unix seconds as a decimal string. */
    public val publishedAtSeconds: String? = null,

    /**
     * §5.1's or §5.2's `status` token — `active`, `sold`, `awarded`, `fulfilled`, `cancelled` — or
     * `null` for no `status` tag.
     *
     * Read through `ListingStatusCodec.read` for the kind being written, which is where §5.1's and
     * §5.2's two vocabularies differ. A token that kind has no rule for becomes `UNKNOWN`, and the
     * writer's own §5.2 refusal — `UNKNOWN_IS_NOT_EMITTABLE` — is what reports it.
     */
    public val statusToken: String? = null,

    /** §5.3's `m`. */
    public val mimeType: String? = null,

    /** §5.3's `t` topics. */
    public val topics: Array<String> = emptyArray(),

    /** §5.3's `image` rows, each `[url]` or `[url, "<width>x<height>"]`. */
    public val images: Array<Array<String>> = emptyArray(),

    /** §5.3's `expiration`, unix seconds as a decimal string. */
    public val expirationSeconds: String? = null,

    /** §5.3's `alt`. */
    public val alt: String? = null,

    /** §4.5's `nenya` major version. */
    public val nenyaVersion: Int = ListingWriter.NENYA_MAJOR_VERSION,

    /** §5.3's `p` rows, each `[pubkey]` or `[pubkey, relay]`. */
    public val pubkeyRefs: Array<Array<String>> = emptyArray(),

    /** §8.1's fee in basis points, or `null` for `FeeTerm.Absent`. See [JsListing.feeBasisPoints]. */
    public val feeBasisPoints: Int? = null,

    /** §8.4's `fee` recipient. */
    public val feeRecipient: String? = null,

    /** §5.3's `license`. */
    public val license: String? = null,

    /** §7.5's `deliver_by`, unix seconds as a decimal string. */
    public val deliverBySeconds: String? = null,

    /** Rows §5.3 gives no vocabulary for, passed through as extensions. */
    public val extraTags: Array<Array<String>> = emptyArray(),
) {

    /** Names nothing: a `d` value, a title and a price are §12 item 11 values. */
    override fun toString(): String = "JsAuthoredListing(redacted)"
}

/**
 * The values a client authors a §6 public bid from, as strings and arrays.
 *
 * One field per `AuthoredBid` field, in that order, with [JsAuthoredListing]'s translations: money
 * and timestamps are decimal strings, `FeeTerm` is a nullable basis-point count, `ImageRef` is the
 * wire row §5.3 prints — and the §4.2 coordinate is its wire form, read by `Coordinate.parse`, so a
 * malformed one is refused by this library's own reader. Nothing is defaulted differently from
 * `AuthoredBid` and nothing is added.
 */
@OptIn(ExperimentalJsExport::class)
@JsExport
public class JsAuthoredBid public constructor(

    /** §4.1's `pubkey`: the bidder's x-only key, 64 hex characters. */
    public val bidderPubkey: String,

    /** §4.1's `created_at`, unix seconds as a decimal string (§4.6: the caller's clock). */
    public val createdAtSeconds: String,

    /** §4.2's coordinate of the listing bid on, `<kind>:<pubkey-hex>:<d-value>`. */
    public val listingCoordinate: String,

    /** §8.2's price in millisatoshis, as an exact decimal string. */
    public val priceMsat: String,

    /** §4.1's `content`. */
    public val content: String = "",

    /** NIP-22's relay hint on `A` and `P`. */
    public val rootRelayHint: String? = null,

    /** NIP-22's relay hint on `a` and `p`. */
    public val parentRelayHint: String? = null,

    /** §8.1's fee in basis points, or `null` for `FeeTerm.Absent`. */
    public val feeBasisPoints: Int? = null,

    /** §8.1's `fee` recipient. */
    public val feeRecipient: String? = null,

    /** §5.3's `deliver_by`, unix seconds as a decimal string. */
    public val deliverBySeconds: String? = null,

    /** §5.3's `expiration`, unix seconds as a decimal string. */
    public val expirationSeconds: String? = null,

    /** §5.3's `t` topics beyond `nenya`. */
    public val topics: Array<String> = emptyArray(),

    /** §4.5's `nenya` major version. */
    public val nenyaVersion: Int = ListingWriter.NENYA_MAJOR_VERSION,

    /** §5.3's `alt`. */
    public val alt: String? = null,

    /** §5.3's `d`. */
    public val dValue: String? = null,

    /** §5.3's `title`. */
    public val title: String? = null,

    /** §5.3's `summary`. */
    public val summary: String? = null,

    /** §5.3's `published_at`, unix seconds as a decimal string. */
    public val publishedAtSeconds: String? = null,

    /** §5.3's `status` text, carried and not interpreted on a bid. */
    public val status: String? = null,

    /** §5.3's `m`. */
    public val mimeType: String? = null,

    /** §5.3's `image` rows, each `[url]` or `[url, "<width>x<height>"]`. */
    public val images: Array<Array<String>> = emptyArray(),

    /** §5.3's `license`. */
    public val license: String? = null,

    /** Rows §5.3 and §6 give no vocabulary for, passed through as extensions. */
    public val extraTags: Array<Array<String>> = emptyArray(),
) {

    /** Names nothing: a coordinate is a listing id and a counterparty pubkey in one string. */
    override fun toString(): String = "JsAuthoredBid(redacted)"
}
