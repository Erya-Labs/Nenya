package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.crypto.sha256
import dev.eryalabs.nenya.payment.PaymentFixtures
import dev.eryalabs.nenya.payment.PaymentHash
import dev.eryalabs.nenya.payment.Preimage
import dev.eryalabs.nenya.seam.FakeCrypto
import dev.eryalabs.nenya.seam.FakeKey
import dev.eryalabs.nenya.seam.FakeSecp256k1Ops
import dev.eryalabs.nenya.seam.SeamFixtures
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.utf8Bytes
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.WireEvent
import dev.eryalabs.nenya.wire.WireLimits
import kotlin.test.fail

/**
 * The parties, keys, salts and signed events §19's tests share.
 *
 * Nothing here is typed out: every key is a [FakeKey], every salt is SHA-256 over a label, the
 * preimage is [PaymentFixtures]' first, and every signature is [FakeCrypto]'s over the id
 * `EventId.of` computed. [FakeSecp256k1Ops] agrees with exactly those signatures, so a signature
 * made under another key, or over another id, is refused by the same verifier.
 */
internal object ReviewFixtures {

    /** The seller (the provider), the buyer, their review keys, and two keys in no trade. */
    val seller: String = FakeKey(SELLER_STREAM).hex
    val buyer: String = FakeKey(BUYER_STREAM).hex
    val sellerReviewKey: String = FakeKey(SELLER_REVIEW_KEY_STREAM).hex
    val buyerReviewKey: String = FakeKey(BUYER_REVIEW_KEY_STREAM).hex
    val stranger: String = FakeKey(STRANGER_STREAM).hex
    val otherStranger: String = FakeKey(OTHER_STRANGER_STREAM).hex

    /** The seller's and the buyer's salts. */
    val sellerSalt: String = salt(1)
    val buyerSalt: String = salt(2)

    /** The bill's preimage and its payment hash. */
    val preimage: Preimage = Preimage.ofHex(PaymentFixtures.preimageHex(1).single())
    val paymentHash: PaymentHash = PaymentFixtures.paymentHashOf(preimage)

    /** A second preimage, whose hash is not [paymentHash]. */
    val otherPreimage: Preimage = Preimage.ofHex(PaymentFixtures.preimageHex(2).last())

    /** A day boundary and a moment in that day, in unix seconds. */
    const val DAY: Long = 1_767_225_600L
    const val NOW: Long = DAY + 49_371L

    /** A salt derived from [n]: 32 bytes of SHA-256 over a label. */
    fun salt(n: Int): String = SeamFixtures.lowerHex(sha256("nenya-review-salt:$n".utf8Bytes()))

    /** A fresh verifier that agrees with [FakeCrypto]. */
    fun secp(): FakeSecp256k1Ops = FakeSecp256k1Ops()

    /** [event]'s signature in lowercase hex, made by [by] over the id `EventId.of` computes. */
    fun signature(event: WireEvent, by: String = event.pubkey.lowercase(), limits: WireLimits = WireLimits.DEFAULT): String =
        SeamFixtures.lowerHex(FakeCrypto.signature(by, EventId.of(event, limits).bytes()))

    /** [event] signed by [by] and written in §7.1's object form. */
    fun signed(event: WireEvent, by: String = event.pubkey.lowercase(), limits: WireLimits = WireLimits.DEFAULT): String =
        EventJson.writeSigned(event, EventId.of(event, limits), signature(event, by, limits), limits)

    /** The bill statement for the default trade, as the template builds it, signed by the seller. */
    fun billJson(
        paymentHash: PaymentHash = ReviewFixtures.paymentHash,
        reviewKey: String = buyerReviewKey,
        salt: String = buyerSalt,
        reviewer: String = buyer,
        signer: String = seller,
    ): String = signed(built(ReviewStatements.bill(signer, paymentHash, reviewKey, salt, reviewer)))

    /** The order statement for the default trade, as the template builds it, signed by the buyer. */
    fun orderJson(
        reviewKey: String = sellerReviewKey,
        salt: String = sellerSalt,
        reviewer: String = seller,
        signer: String = buyer,
    ): String = signed(built(ReviewStatements.order(signer, reviewKey, salt, reviewer)))

    /** The event a template built, or a loud failure. */
    fun built(build: StatementBuild): WireEvent = when (build) {
        is StatementBuild.Built -> build.event
        is StatementBuild.Refused -> fail("the template was refused as ${build.reason}: ${build.detail}")
    }

    /** The event a review writer built, or a loud failure. */
    fun built(build: ReviewBuild): WireEvent = when (build) {
        is ReviewBuild.Built -> build.event
        is ReviewBuild.Refused -> fail("the review was refused as ${build.reason}: ${build.detail}")
    }

    /** [json] checked with a verifier that agrees, as the statement it must be. */
    fun verified(json: String): ReviewStatement = when (val check = ReviewStatements.check(json, secp())) {
        is StatementCheck.Verified -> check.statement
        else -> fail("the statement must verify; it answered $check")
    }

    val bill: ReviewStatement by lazy { verified(billJson()) }
    val order: ReviewStatement by lazy { verified(orderJson()) }

    /** The buyer's anonymous review of the seller, signed by R. */
    fun anonymousOfSeller(stars: Int = 5, content: String = "", now: Long = NOW, previous: Long? = null): String =
        signed(built(ReviewWriter.anonymous(bill, stars, content, now, previous, preimage)))

    /** The buyer's named review of the seller, signed by the buyer's main key. */
    fun namedOfSeller(stars: Int = 5, content: String = "", now: Long = NOW, previous: Long? = null): String =
        signed(built(ReviewWriter.named(bill, buyer, buyerSalt, stars, content, now, previous, preimage)))

    /** The seller's anonymous review of the buyer, signed by Q. */
    fun anonymousOfBuyer(stars: Int = 5, content: String = "", now: Long = NOW): String =
        signed(built(ReviewWriter.anonymous(order, stars, content, now)))

    /** The seller's named review of the buyer, signed by the seller's main key. */
    fun namedOfBuyer(stars: Int = 5, content: String = "", now: Long = NOW): String =
        signed(built(ReviewWriter.named(order, seller, sellerSalt, stars, content, now)))

    /**
     * A raw `kind:31555` over [tags], signed by [author]: for the shapes no writer will build.
     */
    fun rawReview(author: String, tags: List<List<String>>, createdAt: Long = DAY, content: String = ""): String =
        signed(WireEvent(author, createdAt, NenyaKind.REVIEW, tags, content), author.lowercase())

    /**
     * The tags the writer would emit for the buyer's review of the seller, as a mutable list a
     * control can break one thing in.
     */
    fun sellerReviewTags(
        stars: Int = 5,
        statement: String = bill.toJson(),
        preimageHex: String? = SeamFixtures.lowerHex(preimage.bytes()),
        salt: String? = null,
        subject: String = seller,
    ): MutableList<List<String>> {
        val tags = mutableListOf<List<String>>()
        tags += listOf(ReviewTags.D, ReviewTags.D_PREFIX + subject)
        tags += listOf(ReviewTags.P, subject)
        tags += listOf(ReviewTags.RATING, ReviewWriter.RATINGS[stars - 1], ReviewTags.THUMB)
        tags += listOf(ReviewTags.REVIEW_STATEMENT, statement)
        if (preimageHex != null) tags += listOf(ReviewTags.PREIMAGE, preimageHex)
        if (salt != null) tags += listOf(ReviewTags.SALT, salt)
        tags += listOf(ReviewTags.TOPIC, ReviewTags.TOPIC_VALUE)
        tags += listOf(ReviewTags.VERSION, ReviewTags.VERSION_VALUE)
        tags += listOf(ReviewTags.ALT, ReviewTags.reviewAlt(stars))
        return tags
    }

    /**
     * A raw `kind:20404` over [tags], signed by [signer]: for the statement shapes no template
     * will build.
     */
    fun rawStatement(
        signer: String = seller,
        tags: List<List<String>> = billTags(),
        createdAt: Long = 0L,
        content: String = "",
        kind: Int = NenyaKind.STATEMENT,
        limits: WireLimits = WireLimits.DEFAULT,
    ): String = signed(WireEvent(signer, createdAt, kind, tags, content), signer.lowercase(), limits)

    /** The bill statement's tags, as the template emits them, mutable so a control can break one. */
    fun billTags(): MutableList<List<String>> = built(
        ReviewStatements.bill(seller, paymentHash, buyerReviewKey, buyerSalt, buyer),
    ).tags.map { it.toList() }.toMutableList()

    /** The order statement's tags, as the template emits them. */
    fun orderTags(): MutableList<List<String>> = built(
        ReviewStatements.order(buyer, sellerReviewKey, sellerSalt, seller),
    ).tags.map { it.toList() }.toMutableList()

    /** The review a decode answered, or a loud failure. */
    fun valid(decode: ReviewDecode): Review = when (decode) {
        is ReviewDecode.Valid -> decode.review
        else -> fail("the review must verify; it answered $decode")
    }

    /** The reason a decode refused, or a loud failure. */
    fun refusal(decode: ReviewDecode): ReviewRejection = when (decode) {
        is ReviewDecode.Refused -> decode.reason
        else -> fail("the review must be refused; it answered $decode")
    }

    private const val SELLER_STREAM: Long = 191L
    private const val BUYER_STREAM: Long = 192L
    private const val SELLER_REVIEW_KEY_STREAM: Long = 193L
    private const val BUYER_REVIEW_KEY_STREAM: Long = 194L
    private const val STRANGER_STREAM: Long = 195L
    private const val OTHER_STRANGER_STREAM: Long = 196L
}
