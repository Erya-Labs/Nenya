package dev.eryalabs.nenya.js

import dev.eryalabs.nenya.channel.DeliverableReleaseMessage
import dev.eryalabs.nenya.channel.DeliveryCommitmentMessage
import dev.eryalabs.nenya.channel.DeliveryMessageFixtures
import dev.eryalabs.nenya.channel.OrderProposal
import dev.eryalabs.nenya.channel.OrderStatusMessage
import dev.eryalabs.nenya.channel.PrivateBid
import dev.eryalabs.nenya.channel.ProposalFixtures
import dev.eryalabs.nenya.channel.RumorWriterFixtures
import dev.eryalabs.nenya.conformance.MainClasses
import dev.eryalabs.nenya.listing.Listing
import dev.eryalabs.nenya.listing.ListingWriterFixtures
import dev.eryalabs.nenya.money.Msat
import dev.eryalabs.nenya.bid.Bid
import dev.eryalabs.nenya.bid.BidFixtures
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.tag.TagFixtures
import dev.eryalabs.nenya.wire.CheckedEvent
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.WireEvent
import java.lang.reflect.Executable
import java.lang.reflect.Method
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The rule the compiler does not enforce: **no Kotlin type crosses this boundary.**
 *
 * ### Why this test has to exist
 *
 * `NON_EXPORTABLE_TYPE` is a **warning**, never an error. A `@JsExport` function taking a `Long`, an
 * `Msat` or a sealed type compiles green and exports it to JavaScript as `any` — so decision **P**'s
 * translation rules are held by this sweep and by nothing else. The warning is read once, by whoever
 * wrote the line; this runs on every commit.
 *
 * A value class over a `Long` reflects as the primitive `long` on the JVM, which is why banning `long`
 * catches `Msat` as well as a bare timestamp, and why the ban is written against the **generic** type
 * name rather than against an erased `Class`: a published `List<Long>` erases to `List` and would walk
 * straight past a comparison with `Long::class.java`. [FORBIDDEN] is matched over `typeName`, and
 * [ForbiddenTypeProbe] below is what proves the matcher is not erasure-blind.
 *
 * ### In `jvmTest`, and why that is not a contradiction
 *
 * STOP RULE 15 puts new tests in `src/commonTest` so they run on JavaScript too, and the three other
 * files T42 adds are there. This one cannot be: it is `java.lang.reflect` over `build/classes/kotlin/
 * jvm/main`, which is exactly the exception that rule names. It is a sweep over the *compiled shape* of
 * the facade, and the thing it is about — a signature nobody noticed — is visible from either target.
 * `JsFacadeEqualityTest`, `JsCrossingTest` and `JsSeamsTest` carry the behaviour, on both.
 *
 * `kotlin-reflect` is not on any classpath and STOP RULE 11 forbids adding one, so `internal` cannot be
 * told from `public` by reflection: both are `public` in the class file. That is why the classification
 * below is by name. The union assertion is what keeps it honest — a class added to this package turns
 * this red until somebody says which side of the boundary it is on.
 */
class JsSurfaceTest {

    /** `internal` rather than `private` so `IntegrationGuideTest` can hold the guide to [ENTRY_POINTS]. */
    internal companion object {

        const val PACKAGE: String = "dev.eryalabs.nenya.js"

        /**
         * The types a page constructs: every one declares a `public constructor`, so both their
         * constructors and their methods cross and both are swept.
         */
        val CROSSED_IN: Set<String> = setOf(
            "JsAuthoredListing",
            "JsRumorEnvelope",
            "JsOrderTerms",
            "JsCommitment",
            "JsRelease",
            "JsSigner",
            "JsEnvironment",
            "JsDecryption",
            // T43's four: §11.2's machine configuration and its event union, §9.2's store seam,
            // and §8.4's sighting.
            "JsOrderMachine",
            "JsOrderEvent",
            "JsPaymentRequestStore",
            "JsFeeTermSighting",
            // T47's one: the values `buildBid` crosses into `AuthoredBid`.
            "JsAuthoredBid",
            // T53's one: the values `matchesBoard` crosses into `BoardQuery`.
            "JsBoardQuery",
            // T55's one: NIP-07's signer, as four functions that answer through a completion.
            "JsAsyncSigner",
        )

        /**
         * The types a page only ever *reads*: every one declares an `internal constructor`, so only
         * their methods cross.
         *
         * Their constructors are excluded rather than swept, and the exclusion is the one place this
         * file takes something on trust. Kotlin cannot mangle a constructor's name the way it mangles an
         * `internal` function's, so `JsWireEvent(event: WireEvent)` is a `public` constructor in the
         * class file and would fail the sweep — while being unreachable from JavaScript, because
         * Kotlin/JS exports no `internal` declaration. The `internal` keyword on each is checkable by
         * reading eight lines of source; what is *not* checkable by reading is a getter, which is why
         * every method of these types is swept and why the field sweeps further down exist.
         */
        val CROSSED_OUT: Set<String> = setOf(
            "JsSeamAnswer",
            "JsWireEvent",
            "JsText",
            "JsBuildResult",
            "JsListing",
            "JsBid",
            "JsListingResult",
            "JsBidResult",
            // T43's ten. Six are the answers §7.1, §9.2 and §11.2 produce; four are **handles** —
            // `JsRumor`, `JsSettlement`, `JsAcceptedRequest` and `JsOrder` each hold a Kotlin value
            // whose constructor is `internal` precisely so the library's own door is the only way
            // to one, and a page passes them back as arguments without reading them apart. Their
            // `internal val` accessors are mangled with the module name and so are dropped by
            // `MainClasses.methods`, which is why only their published getters reach the sweep.
            "JsOutgoingWrap",
            "JsSealResult",
            "JsRumor",
            "JsOpenResult",
            "JsSettlement",
            "JsSettlementResult",
            "JsAcceptedRequest",
            "JsOrder",
            "JsOrderResult",
            "JsOrderOutcome",
            // T44's eight. Six are the three message decoders' answers and the values they carry;
            // `JsAcceptedRequestResult` is §8.6's acceptance door's, and `JsServedBytesResult` is
            // §10.4 step 1's. The three decoded messages are read rather than passed back — their
            // nested `JsCommitment` and `JsRelease` are the types `stepOrder` already takes, which
            // is why no new handle is needed for them.
            "JsOrderProposal",
            "JsProposalResult",
            "JsCommitmentMessage",
            "JsCommitmentResult",
            "JsReleaseMessage",
            "JsReleaseResult",
            "JsAcceptedRequestResult",
            "JsServedBytesResult",
            // T48's three: §7.4's decoded `type=3` and its result, and §7.6's three-way verdict.
            "JsStatusUpdate",
            "JsStatusUpdateResult",
            "JsAcceptanceCheck",
            // T49's one: `DeadlineGate`'s answer, read by a page and never passed back.
            "JsDeadlineCheck",
            // T50's two: §17's capability surface and one of its items, read by a page and never
            // passed back.
            "JsCapabilities",
            "JsConformanceItem",
            // T114's one: one of §16.2's open items, read off `JsCapabilities` and never passed back.
            "JsOpenItem",
            // T59's two: §6.1's decoded private bid and its result, read by a page and never passed back.
            "JsPrivateBid",
            "JsPrivateBidResult",
            // T60's one: §8.4's bid sighting read off a private bid, whose decode can refuse.
            "JsFeeTermSightingResult",
            // T75's one: §7.2's sender mapped to its §11.2 party, read by a page and never passed back.
            "JsPartyResult",
            // T86's one: §8.7's copy of the `type=1` and its addressee, read by a page and sealed by it.
            "JsFeeRecipientCopy",
            // T87's one: the fee recipient's `type=2` built from §8.7's copy, with the buyer's key to seal it to.
            "JsFeeRequest",
            // Decision W's sixteen, §19's answers. `JsReviewStatement` is a handle: it holds a checked
            // statement whose constructor is `internal`, so a page passes it back to `buildReview` and
            // `reviewStatementTag` without reading it apart. The rest are read and never passed back.
            "JsSignedEventResult",
            "JsReviewStatement",
            "JsStatementCheckResult",
            "JsReviewStatementMessage",
            "JsReviewStatementMessageResult",
            "JsReviewStatementCheck",
            "JsBillStatementCheck",
            "JsReviewKeyTags",
            "JsReviewRows",
            "JsReviewCreatedAt",
            "JsReview",
            "JsReviewWithdrawal",
            "JsReviewDecodeResult",
            "JsScoreTally",
            "JsScoreSummary",
            "JsReviewScore",
        )

        /**
         * **Every** file class the package compiles to. All four are swept, and that is a fix.
         *
         * The first version of this test swept only the two files holding entry points and listed
         * `JsBoundaryKt` and `JsSeamsKt` as "does not cross", on the strength of a comment saying every
         * top-level declaration in them was `internal` or `private`. The reviewer disproved it in one
         * move: appending an `@JsExport public fun jsLeakedEntryPoint(amount: Long): Long` to
         * `JsSeams.kt` left all 50 tests green — a new entry point taking and returning a bare `Long`,
         * with no equality proof, no refusal-by-value proof and no forbidden-type sweep, in the one
         * guard T42 names as the enforcer of its central rule. A file class that is not enumerated is a
         * file anybody can add an export to.
         */
        val FILE_CLASSES: Set<String> = setOf(
            "JsBoundaryKt",
            "JsListingEntriesKt",
            "JsChannelEntriesKt",
            "JsSeamsKt",
            "JsEnvelopeEntriesKt",
            "JsSettlementEntriesKt",
            "JsOrderEntriesKt",
            // T44's: the three §7 message decoders a page could not reach.
            "JsMessageEntriesKt",
            // T50's: §17's capability surface, which no export reached.
            "JsCapabilitiesKt",
            // T55's: §7.1's two procedures for a signer that answers later. Its helpers are private.
            "JsAsyncEnvelopeEntriesKt",
            // Decision W's: §19's reviews. Its helpers are private.
            "JsReviewEntriesKt",
        )

        /**
         * Every top-level function in [FILE_CLASSES] that is **not** an entry point, with the number of
         * overloads each has.
         *
         * ### Why a list, and why the counts
         *
         * Kotlin mangles an `internal` **member** function's name with the module name, which
         * `MainClasses.methods` already drops — but it does **not** mangle an `internal` *top-level*
         * one, so these sit in the file classes beside the thirteen exported functions and are
         * indistinguishable from them by reflection. `@JsExport` cannot settle it either: it is
         * `@OptionalExpectation`, so no JVM declaration of it exists and no annotation reaches the class
         * file. The split therefore has to be by name, and the equality in
         * `every top-level function is an entry point or a named helper` is what keeps it honest.
         *
         * The **counts** close the hole a bare name set leaves. A name set cannot see a second method
         * with a name it already holds, so `@JsExport fun crossedPayee(amount: Long): Long` added
         * beside the real `crossedPayee` would have hidden behind it. Pinning the overload count means
         * any new declaration — exported or not, new name or not — turns this red. Each number is
         * checkable by reading the function it names.
         *
         * `asJsBuildResult` has two: `RumorBuild`'s and `PaymentBuild`'s. Everything else has one.
         */
        val NON_EXPORTED_HELPERS: Map<String, Int> = mapOf(
            // JsBoundary.kt — the codecs and the refusal-translating wrappers.
            "jsSeamAnswer" to 1,
            "jsTextOk" to 1,
            "jsText" to 1,
            "jsBuilt" to 1,
            "jsRefused" to 1,
            "jsBuild" to 1,
            "crossedNumber" to 1,
            "crossedNumberOrNull" to 1,
            "crossedAmount" to 1,
            "crossedSeconds" to 1,
            "crossedSecondsOrNull" to 1,
            "asTagRows" to 1,
            "asTagArray" to 1,
            // T43 moved the package's whole catch list into `jsGuarded` and left `jsBuild` as one
            // line over it: two lists that must stay in step is the shape that goes stale the
            // first time a module starts raising a type only one of them names.
            "jsGuarded" to 1,
            // JsEnvelopeEntries.kt — §7.4's bound/chat split, which every decoder below it needs.
            "asBoundRumor" to 1,
            // JsSettlementEntries.kt — §9.2's store seam, §8.4's sighting, and the one reader of a
            // closed enum by name.
            "asPaymentRequestStore" to 1,
            "asFeeTermSighting" to 1,
            "crossedConstant" to 1,
            // JsOrderEntries.kt — §11.2's machine configuration and its fourteen-way event union.
            "asOrderMachine" to 1,
            "asOrderEvent" to 1,
            // T44 made §7.6's checked acceptance `internal`, because `acceptPaymentRequest` needs
            // the same value `stepOrder`'s `acceptance_received` does and decision J's objection
            // is to *either* caller assembling one by hand. One overload: the `JsOrderEvent`
            // extension beside it stays `private` and so is dropped from this sweep.
            "crossedAcceptance" to 1,
            // T48 split §7.6's three calls out of `crossedAcceptance`, so `checkAcceptance` publishes
            // the whole answer through the same function `acceptance_received` keeps one case of.
            "acceptanceAnswer" to 1,
            // T73: a `DeliveryRejection` refusal's §10.4 step, through `DeliveryFailure.of`, read by
            // `verifyServedBytes`' and `stepOrder`'s results alike.
            "deliveryFailure" to 1,
            // JsChannelEntries.kt — the §7.4, §8.3, §10.1 and §10.3 translations.
            "asJsBuildResult" to 2,
            "asRumorEnvelope" to 1,
            "asOrderTerms" to 1,
            "asDeliverableCommitment" to 1,
            "asDeliverableRelease" to 1,
            "asCrossedPubkeyRef" to 1,
            "crossedPayee" to 1,
            // JsSeams.kt — the five seam adapters.
            "asSigner" to 1,
            "asClock" to 1,
            "asRandomness" to 1,
            "asSecp" to 1,
            "asEphemeralSigners" to 1,
        )

        /**
         * Everything in the package that does **not** cross: the `internal` codecs, the file classes
         * holding only `internal` helpers, and the seam adapters.
         *
         * Listed rather than derived for the reason this class's note gives. `JsDecimal`, `JsHex` and
         * `JsCrossing` are `internal` classes and `CrossedSigner` is `private`, so Kotlin/JS exports
         * none of them. The file classes are **not** here: they are in [FILE_CLASSES] and every one of
         * them is swept, for the reason that list records.
         *
         * There is deliberately no `JsListingsKt`: `JsListings.kt` declares only classes, and Kotlin
         * emits a file class only for a file with top-level members. Naming one would make the
         * classification equality assert over something that is not there, which is the half of that
         * equality a reader is least likely to check.
         */
        val DOES_NOT_CROSS: Set<String> = setOf(
            "JsDecimal",
            "JsHex",
            "JsCrossing",
            "CrossedSigner",
            // T43's two. `JsRefusal` is the `internal` shape `jsGuarded` reduces a thrown refusal
            // to, so the catch list is written once for every entry point that can refuse rather than once
            // per result class; `CrossedPaymentRequestStore` is `private`, the §9.2 store seam's
            // adapter, and the sibling of `CrossedSigner`.
            "JsRefusal",
            "CrossedPaymentRequestStore",
            // T55's two, both `private`: the driver that re-runs `seal`/`open` until no question is
            // unanswered, and the memo that replays every seam's answers to each run in call order.
            "ReplayDriver",
            "ReplayMemo",
        )

        /**
         * The sixty-eight entry points this package exports: T42's thirteen, T43's six, T44's five,
         * T47's one, T48's two, T49's three, T50's one, T51's one, T52's one, T53's one, T55's two,
         * T59's one, T60's two, T61's one, T65's one, T71's three, T72's one, T75's one, T76's one,
         * T77's two, T86's one, T87's one, decision W's sixteen and revision `1.18`'s one.
         *
         * Pinned so the sweep cannot pass over a package whose entry points were renamed or removed,
         * and so the counts in T42's, T43's and T44's text are facts about the compiled library
         * rather than about their prose.
         */
        val ENTRY_POINTS: Set<String> = setOf(
            // T42 — the decode-and-build half.
            "decodeListing",
            "decodeBid",
            "buildListingRequest",
            "buildListingOffer",
            "buildListingDraft",
            "buildChat",
            "buildProposal",
            "buildStatusUpdate",
            "buildCommitment",
            "buildRelease",
            "buildPrivateBid",
            "buildPaymentRequest",
            "buildReceipt",
            // T43 — the half that turns the page from a board into a trade.
            "seal",
            "open",
            "verifySettlement",
            "verifyFeeReceipt",
            "openOrder",
            "stepOrder",
            // T44 — the three gaps the stage-1 page found.
            "acceptPaymentRequest",
            "decodeProposal",
            "decodeCommitment",
            "decodeRelease",
            "verifyServedBytes",
            // T47 — §6's public bid, the one event the library read and could not write.
            "buildBid",
            // T48 — §7.6's verdict, which `stepOrder` computed and discarded.
            "decodeStatusUpdate",
            "checkAcceptance",
            // T49 — §4.6's and §5.6's deadlines, against the page's clock.
            "listingActivity",
            "bidActivity",
            "checkDeadlines",
            // T50 — §17's capability surface, which a page could not read.
            "capabilities",
            // T51 — §5.6's refusal to propose an order against an expired listing.
            "buildProposalAgainst",
            // T52 — §5.6's same refusal on the provider's side: no acceptance against an expired listing.
            "buildAgreementAgainst",
            // T53 — §5.5's client-side re-filter, because a relay ORs a multi-value tag filter.
            "matchesBoard",
            // T55 — §7.1's two procedures driven by NIP-07's promise-returning signer.
            "sealAsync",
            "openAsync",
            // T59 — §6.1's private bid, which the library wrote and could not read.
            "decodePrivateBid",
            // T60 — §8.4's `BID` point, read by the library rather than hand-copied by the page.
            "bidFeeSighting",
            "privateBidFeeSighting",
            // T61 — §7.5's proposal built from the public bid the buyer chose, terms carried across.
            "buildProposalForBid",
            // T65 — §10.3's release from the provider's own commitment, after its own payment verifies.
            "buildReleaseAfterPayment",
            // T71 — §8.4's three signed points, read by the library rather than copied off raw tags by the page.
            "proposalFeeSighting",
            "acceptanceFeeSighting",
            "paymentRequestFeeSighting",
            // T72 — §11.2's first row from the decoded `type=1`, its terms carried rather than retyped.
            "openOrderFromProposal",
            // T75 — §7.2's attributed sender mapped to its §11.2 party by the library, not by the page.
            "partyOf",
            // T76 — §11.2's status rows stepped from the sealed `type=3`, its sender and order read off the messages.
            "stepOrderWithStatusUpdate",
            // T77 — §10.1's commitment and §10.3's release stepped from their decoded rumors.
            "stepOrderWithCommitment",
            "stepOrderWithRelease",
            // T86 — §8.7's copy of the `type=1` for the fee recipient, its addressee read off the fee term (decision T).
            "proposalForFeeRecipient",
            // T87 — the fee recipient's `type=2` written from §8.7's copy, its order, terms and addressee read off it (decision T).
            "buildFeeRequestFromProposal",
            // Decision W — §19's reviews: the signed-event check, the statements, the `type=7`, the
            // two channel checks, the review values' rows, the review writer, its verification and the score.
            "verifySignedEvent",
            "buildBillStatement",
            "buildOrderStatement",
            "checkStatement",
            "buildReviewStatementMessage",
            "decodeReviewStatementMessage",
            "checkReviewStatementMessage",
            "checkBillStatement",
            "readReviewKeyTags",
            "reviewKeyTags",
            "reviewStatementTag",
            "buildReview",
            "buildReviewWithdrawal",
            "reviewCreatedAt",
            "decodeReview",
            "scoreReviews",
            // Revision `1.18` — the fee receipt recorded on the buyer's order, which no longer waits for it.
            "recordFeeReceipt",
        )

        /**
         * The entry points `JsRefusalByValueTest` does not sweep, each with the reason it has nothing
         * hostile to be handed. `capabilities` takes no parameter at all.
         */
        val REFUSAL_BY_VALUE_EXEMPT: Set<String> = setOf("capabilities")

        /**
         * What [pinned] plus [REFUSAL_BY_VALUE_EXEMPT] fails to cover of [ENTRY_POINTS], and what it
         * names that [ENTRY_POINTS] does not — both empty exactly when the two are equal.
         */
        fun refusalSweepGap(pinned: Set<String>): Pair<Set<String>, Set<String>> {
            val covered = pinned + REFUSAL_BY_VALUE_EXEMPT
            return (ENTRY_POINTS - covered) to (covered - ENTRY_POINTS)
        }

        /** Revision `1.18`'s one, for the same reason [T42_ENTRY_POINTS] exists. */
        val FEE_RECEIPT_ENTRY_POINTS: Set<String> = setOf("recordFeeReceipt")

        /** Decision W's sixteen, for the same reason [T42_ENTRY_POINTS] exists. */
        val REVIEW_ENTRY_POINTS: Set<String> = setOf(
            "verifySignedEvent",
            "buildBillStatement",
            "buildOrderStatement",
            "checkStatement",
            "buildReviewStatementMessage",
            "decodeReviewStatementMessage",
            "checkReviewStatementMessage",
            "checkBillStatement",
            "readReviewKeyTags",
            "reviewKeyTags",
            "reviewStatementTag",
            "buildReview",
            "buildReviewWithdrawal",
            "reviewCreatedAt",
            "decodeReview",
            "scoreReviews",
        )

        /** T87's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T87_ENTRY_POINTS: Set<String> = setOf("buildFeeRequestFromProposal")

        /** T86's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T86_ENTRY_POINTS: Set<String> = setOf("proposalForFeeRecipient")

        /** T77's two, for the same reason [T42_ENTRY_POINTS] exists. */
        val T77_ENTRY_POINTS: Set<String> = setOf("stepOrderWithCommitment", "stepOrderWithRelease")

        /** T76's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T76_ENTRY_POINTS: Set<String> = setOf("stepOrderWithStatusUpdate")

        /** T75's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T75_ENTRY_POINTS: Set<String> = setOf("partyOf")

        /** T72's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T72_ENTRY_POINTS: Set<String> = setOf("openOrderFromProposal")

        /** T71's three, for the same reason [T42_ENTRY_POINTS] exists. */
        val T71_ENTRY_POINTS: Set<String> =
            setOf("proposalFeeSighting", "acceptanceFeeSighting", "paymentRequestFeeSighting")

        /** T65's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T65_ENTRY_POINTS: Set<String> = setOf("buildReleaseAfterPayment")

        /** T61's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T61_ENTRY_POINTS: Set<String> = setOf("buildProposalForBid")

        /** T60's two, for the same reason [T42_ENTRY_POINTS] exists. */
        val T60_ENTRY_POINTS: Set<String> = setOf("bidFeeSighting", "privateBidFeeSighting")

        /** T59's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T59_ENTRY_POINTS: Set<String> = setOf("decodePrivateBid")

        /** T55's two, for the same reason [T42_ENTRY_POINTS] exists. */
        val T55_ENTRY_POINTS: Set<String> = setOf("sealAsync", "openAsync")

        /** T53's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T53_ENTRY_POINTS: Set<String> = setOf("matchesBoard")

        /** T52's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T52_ENTRY_POINTS: Set<String> = setOf("buildAgreementAgainst")

        /** T51's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T51_ENTRY_POINTS: Set<String> = setOf("buildProposalAgainst")

        /** T50's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T50_ENTRY_POINTS: Set<String> = setOf("capabilities")

        /** T49's three, for the same reason [T42_ENTRY_POINTS] exists. */
        val T49_ENTRY_POINTS: Set<String> = setOf("listingActivity", "bidActivity", "checkDeadlines")

        /** T48's two, for the same reason [T42_ENTRY_POINTS] exists. */
        val T48_ENTRY_POINTS: Set<String> = setOf("decodeStatusUpdate", "checkAcceptance")

        /** T47's one, for the same reason [T42_ENTRY_POINTS] exists. */
        val T47_ENTRY_POINTS: Set<String> = setOf("buildBid")

        /** T44's five, for the same reason [T42_ENTRY_POINTS] exists. */
        val T44_ENTRY_POINTS: Set<String> = setOf(
            "acceptPaymentRequest",
            "decodeProposal",
            "decodeCommitment",
            "decodeRelease",
            "verifyServedBytes",
        )

        /** T42's half of [ENTRY_POINTS], so each task's own count stays a fact and not a comment. */
        val T42_ENTRY_POINTS: Set<String> = setOf(
            "decodeListing",
            "decodeBid",
            "buildListingRequest",
            "buildListingOffer",
            "buildListingDraft",
            "buildChat",
            "buildProposal",
            "buildStatusUpdate",
            "buildCommitment",
            "buildRelease",
            "buildPrivateBid",
            "buildPaymentRequest",
            "buildReceipt",
        )

        /**
         * Every type decision **P** forbids at this boundary, as it appears in a `typeName`.
         *
         * - `long` / `java.lang.Long` — a 64-bit integer, and a value class over one (`Msat` erases to
         *   `long`). Money, timestamps and byte counts cross as decimal strings instead.
         * - `double` / `float` and their boxes — §14 item 12, and the reason the decimal rule exists.
         * - `java.util.*` containers — every Kotlin collection erases to one, and decision **P** says
         *   none crosses. An `Array` does, and is not a `java.util` type.
         * - `dev.eryalabs.nenya.` — the strongest form of the rule: no type of this library's own,
         *   sealed or otherwise. A `SeamAnswer`, a `FeeTerm`, a `ListingBuild` or a `WireEvent` in an
         *   exported signature is the divergence decision **P** forbids.
         */
        val FORBIDDEN: List<Pair<String, Regex>> = listOf(
            "a 64-bit integer" to Regex("""\b(long|java\.lang\.Long)\b"""),
            "floating-point" to Regex("""\b(double|float|java\.lang\.Double|java\.lang\.Float)\b"""),
            "a Kotlin collection" to Regex("""\bjava\.util\.(List|Map|Set|Collection|Iterator|Iterable)\b"""),
            "a type of this library's own" to Regex("""\bdev\.eryalabs\.nenya\.(?!js\.)"""),
        )

        /**
         * The functions a read type publishes beside its getters, by type, each with the test proving
         * it equal to its Kotlin answer. The field sweep reads only getters, so a function is pinned
         * here by name, exactly, rather than allowed in general. T108:
         * `JsOrderProposal.feeRecipientIsProvider` takes the caller-resolved provider key, so it cannot
         * be a getter; `channel/FeeRecipientIsProviderTest` holds it equal to Kotlin's for every key.
         */
        val PUBLISHED_FUNCTIONS: Map<String, Set<String>> = mapOf(
            "JsOrderProposal" to setOf("feeRecipientIsProvider"),
        )

        /** `toString`, which every type here overrides and no page calls as part of the crossing. */
        val NOT_PART_OF_THE_CROSSING: Set<String> = setOf("toString")

        /**
         * The first forbidden type [executable]'s **generic** signature mentions, or `null`.
         *
         * `typeName` prints the parameterised form — `java.util.List<java.lang.String>` — so a match
         * over it sees what a comparison against an erased `Class` cannot.
         */
        fun forbiddenIn(executable: Executable): String? {
            val mentioned = executable.genericParameterTypes.map { it.typeName } +
                listOfNotNull((executable as? Method)?.genericReturnType?.typeName)
            for (type in mentioned) {
                for ((what, pattern) in FORBIDDEN) {
                    if (pattern.containsMatchIn(type)) return "$what, as `$type`"
                }
            }
            return null
        }

        /** The methods of [type] that are part of the crossing. */
        fun crossingMethods(type: Class<*>): List<Method> =
            MainClasses.methods(type).filter { it.name !in NOT_PART_OF_THE_CROSSING }

        /** A getter's property name — `getIdHex` becomes `idHex`, `isOpen` becomes `isOpen`. */
        fun propertyName(method: Method): String? = when {
            method.parameterCount != 0 -> null
            method.name.length > 3 && method.name.startsWith("get") ->
                method.name[3].lowercaseChar() + method.name.substring(4)
            else -> null
        }
    }

    // -----------------------------------------------------------------------------------------
    // The package is classified, and the sweep is looking at it.
    // -----------------------------------------------------------------------------------------

    /**
     * Every class this package compiles to is on one side of the boundary or the other.
     *
     * The anchor the rest of this file rests on. Without it, a type added to the package would be swept
     * by nobody and every assertion below would stay green while the new type exported a `Long`.
     */
    @Test
    fun `every class in the package is classified as crossing or not crossing`() {
        val found = reflectedNames()
        val classified = CROSSED_IN + CROSSED_OUT + FILE_CLASSES + DOES_NOT_CROSS

        assertEquals(
            classified,
            found,
            "every class under $PACKAGE must be named in exactly one of CROSSED_IN, CROSSED_OUT, " +
                "FILE_CLASSES or DOES_NOT_CROSS. A class in neither is a type nothing here sweeps; a " +
                "name in the lists and not on disk is a sweep over something that is no longer there.",
        )
        assertEquals(
            classified.size,
            CROSSED_IN.size + CROSSED_OUT.size + FILE_CLASSES.size + DOES_NOT_CROSS.size,
            "a class name appears in two of the four lists, so one of the two sweeps it belongs to " +
                "is deciding what the other sweeps",
        )
        assertTrue(found.size > 20, "${found.size} class(es) is not this package")
    }

    /**
     * Every top-level function in the package is either one of the pinned entry points or a named
     * helper, and each has exactly the number of overloads pinned for it.
     *
     * This is the anchor that was missing. It covers **all four** file classes, not only the two holding
     * entry points, and it compares `(name, overload count)` rather than names alone — so an export
     * cannot hide in an unswept file, and cannot hide as a second method behind a helper's name either.
     * See [FILE_CLASSES] and [NON_EXPORTED_HELPERS] for the two holes this closes and how each was
     * demonstrated.
     */
    @Test
    fun `every top-level function is an entry point or a named helper`() {
        val counts = mutableMapOf<String, Int>()
        for (name in FILE_CLASSES) {
            for (method in crossingMethods(typeNamed(name))) {
                counts[method.name] = (counts[method.name] ?: 0) + 1
            }
        }

        assertEquals(
            ENTRY_POINTS + NON_EXPORTED_HELPERS.keys,
            counts.keys,
            "every top-level function in $FILE_CLASSES must be either one of the ${ENTRY_POINTS.size} " +
                "entry points or a named helper. A name in neither list is a function nothing here sweeps — " +
                "and if it carries @JsExport it is an entry point reaching JavaScript with no equality " +
                "proof behind it. See NON_EXPORTED_HELPERS on why the split is by name.",
        )
        assertEquals(
            ENTRY_POINTS.associateWith { 1 } + NON_EXPORTED_HELPERS,
            counts,
            "the overload count of every top-level function is pinned. A second method sharing a name " +
                "this list already holds is invisible to a comparison of names alone, which is how an " +
                "export would hide behind a helper.",
        )
        assertEquals(13, T42_ENTRY_POINTS.size, "T42's text says thirteen")
        assertEquals(5, T44_ENTRY_POINTS.size, "T44's text names three gaps and five entry points")
        assertEquals(
            68,
            ENTRY_POINTS.size,
            "revision 1.18's one on top of decision W's sixteen on top of T87's one on top of T86's one on top of T77's two on top of T76's one on top of T75's one on top of T72's one on top of T71's three on top of T65's one on top of T61's one on top of T60's two on top of T59's one on top of T55's two on top of T53's one on top of T52's one on top of T51's one on top of T50's one on top of T49's three on top of T48's two on top of T47's one on top of T44's five " +
                "on top of T43's six on top of T42's thirteen",
        )
        assertTrue(FEE_RECEIPT_ENTRY_POINTS.all { it in ENTRY_POINTS }, "revision 1.18's `recordFeeReceipt` is exported")
        assertEquals(16, REVIEW_ENTRY_POINTS.size, "decision W's reviews cross sixteen")
        assertTrue(REVIEW_ENTRY_POINTS.all { it in ENTRY_POINTS }, "decision W's sixteen are exported")
        assertEquals(1, T87_ENTRY_POINTS.size, "T87's text crosses one")
        assertTrue(T87_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T87's `buildFeeRequestFromProposal` is exported")
        assertEquals(1, T86_ENTRY_POINTS.size, "T86's text crosses one")
        assertTrue(T86_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T86's `proposalForFeeRecipient` is exported")
        assertEquals(2, T77_ENTRY_POINTS.size, "T77's text crosses two")
        assertTrue(
            T77_ENTRY_POINTS.all { it in ENTRY_POINTS },
            "T77's `stepOrderWithCommitment` and `stepOrderWithRelease` are exported",
        )
        assertEquals(1, T76_ENTRY_POINTS.size, "T76's text crosses one")
        assertTrue(T76_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T76's `stepOrderWithStatusUpdate` is exported")
        assertEquals(1, T75_ENTRY_POINTS.size, "T75's text crosses one")
        assertTrue(T75_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T75's `partyOf` is exported")
        assertEquals(1, T72_ENTRY_POINTS.size, "T72's text crosses one")
        assertTrue(T72_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T72's `openOrderFromProposal` is exported")
        assertEquals(3, T71_ENTRY_POINTS.size, "T71's text crosses three")
        assertTrue(
            T71_ENTRY_POINTS.all { it in ENTRY_POINTS },
            "T71's `proposalFeeSighting`, `acceptanceFeeSighting` and `paymentRequestFeeSighting` are exported",
        )
        assertEquals(1, T65_ENTRY_POINTS.size, "T65's text crosses one")
        assertTrue(T65_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T65's `buildReleaseAfterPayment` is exported")
        assertEquals(1, T61_ENTRY_POINTS.size, "T61's text crosses one")
        assertTrue(T61_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T61's `buildProposalForBid` is exported")
        assertEquals(2, T60_ENTRY_POINTS.size, "T60's text crosses two")
        assertTrue(
            T60_ENTRY_POINTS.all { it in ENTRY_POINTS },
            "T60's `bidFeeSighting` and `privateBidFeeSighting` are exported",
        )
        assertEquals(1, T59_ENTRY_POINTS.size, "T59's text crosses one")
        assertTrue(T59_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T59's `decodePrivateBid` is exported")
        assertEquals(2, T55_ENTRY_POINTS.size, "T55's text crosses two")
        assertTrue(T55_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T55's `sealAsync` and `openAsync` are exported")
        assertEquals(1, T53_ENTRY_POINTS.size, "T53's text crosses one")
        assertTrue(T53_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T53's `matchesBoard` is exported")
        assertEquals(1, T52_ENTRY_POINTS.size, "T52's text crosses one")
        assertTrue(T52_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T52's `buildAgreementAgainst` is exported")
        assertEquals(1, T51_ENTRY_POINTS.size, "T51's text crosses one")
        assertTrue(T51_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T51's `buildProposalAgainst` is exported")
        assertEquals(1, T50_ENTRY_POINTS.size, "T50's text says one entry point")
        assertTrue(T50_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T50's `capabilities` is exported")
        assertTrue(T47_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T47's `buildBid` is exported")
        assertEquals(2, T48_ENTRY_POINTS.size, "T48's text names two entry points")
        assertTrue(T48_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T48's two are exported")
        assertEquals(3, T49_ENTRY_POINTS.size, "T49's text crosses three")
        assertTrue(T49_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T49's three are exported")
        assertEquals(
            6,
            (ENTRY_POINTS - T42_ENTRY_POINTS - T44_ENTRY_POINTS - T47_ENTRY_POINTS - T48_ENTRY_POINTS -
                T49_ENTRY_POINTS - T50_ENTRY_POINTS - T51_ENTRY_POINTS - T52_ENTRY_POINTS -
                T53_ENTRY_POINTS - T55_ENTRY_POINTS - T59_ENTRY_POINTS - T60_ENTRY_POINTS -
                T61_ENTRY_POINTS - T65_ENTRY_POINTS - T71_ENTRY_POINTS - T72_ENTRY_POINTS -
                T75_ENTRY_POINTS - T76_ENTRY_POINTS - T77_ENTRY_POINTS - T86_ENTRY_POINTS - T87_ENTRY_POINTS -
                REVIEW_ENTRY_POINTS - FEE_RECEIPT_ENTRY_POINTS).size,
            "T43's text says six: seal, open, the two settlement checks, openOrder and stepOrder",
        )
        assertTrue(T42_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T42's thirteen are still exported")
        assertTrue(T44_ENTRY_POINTS.all { it in ENTRY_POINTS }, "T44's five are exported")
        assertTrue(
            ENTRY_POINTS.none { it in NON_EXPORTED_HELPERS },
            "an entry point is also listed as a helper, so one of the two lists is not what it says",
        )
    }

    /**
     * T54: decision **P**'s refusal-by-value sweep reaches every entry point this package exports.
     *
     * `JsRefusalByValueTest.SWEPT_ENTRY_POINTS` is the set that file's one-`@Test` sweep must record as
     * having returned; this holds it, plus the named exemptions, equal to [ENTRY_POINTS] — which the
     * test above holds to the compiled file classes. So an export added without a hostile case there
     * turns this red, and so does a pinned name nothing exports.
     */
    @Test
    fun `the refusal-by-value sweep pins every entry point but the named exemptions`() {
        val pinned = JsRefusalByValueTest.SWEPT_ENTRY_POINTS
        assertEquals(
            emptySet<String>() to emptySet(),
            refusalSweepGap(pinned),
            "(entry points neither swept nor exempt) to (names swept or exempt that nothing exports)",
        )
        assertTrue(
            pinned.none { it in REFUSAL_BY_VALUE_EXEMPT },
            "an exempt entry point is also pinned as swept, so one of the two lists is not what it says",
        )
        assertEquals(67, pinned.size, "sixty-eight entry points less `capabilities`")
    }

    /** The control for the test above: a pin missing any one entry point fails the equality. */
    @Test
    fun `an entry point absent from the refusal-by-value pin fails the equality`() {
        val pinned = JsRefusalByValueTest.SWEPT_ENTRY_POINTS
        for (name in ENTRY_POINTS - REFUSAL_BY_VALUE_EXEMPT) {
            assertEquals(
                setOf(name) to emptySet(),
                refusalSweepGap(pinned - name),
                "a pin without `$name` must be reported as missing exactly that entry point",
            )
        }
        assertEquals(
            emptySet<String>() to setOf("notAnEntryPoint"),
            refusalSweepGap(pinned + "notAnEntryPoint"),
            "a pinned name nothing exports must be reported",
        )
    }

    // -----------------------------------------------------------------------------------------
    // The rule.
    // -----------------------------------------------------------------------------------------

    /**
     * No exported signature in this package mentions a type decision **P** forbids.
     *
     * Constructors **and** methods for the types a page constructs; methods only for the types it reads,
     * for the reason [CROSSED_OUT] gives. The entry points themselves are swept through their file
     * classes.
     */
    @Test
    fun `no exported signature mentions a Long a collection or a type of this library's own`() {
        var inspected = 0

        for (name in CROSSED_IN) {
            val type = typeNamed(name)
            for (executable in type.constructors.toList() + crossingMethods(type)) {
                inspected++
                assertNull(
                    forbiddenIn(executable),
                    "$name.${executable.name} crosses ${forbiddenIn(executable)}. Decision P: money, " +
                        "timestamps and byte counts cross as decimal strings, sealed results as plain " +
                        "objects with a `kind`, and no Kotlin type crosses at all. " +
                        "NON_EXPORTABLE_TYPE is only a warning, which is why this test is here.",
                )
            }
        }

        for (name in CROSSED_OUT) {
            val type = typeNamed(name)
            for (method in crossingMethods(type)) {
                inspected++
                assertNull(
                    forbiddenIn(method),
                    "$name.${method.name} crosses ${forbiddenIn(method)}. See the note above.",
                )
            }
        }

        // The entry points themselves, by name — the file classes also hold `internal` helpers that
        // reflection cannot tell apart from them, and those legitimately take Kotlin types. Which names
        // are entry points and which are helpers is pinned by `every top-level function is an entry
        // point or a named helper`, overload counts and all, so a leaked export cannot reach this loop
        // disguised as a helper without turning that test red first.
        var entryPointsSwept = 0
        for (name in FILE_CLASSES) {
            val type = typeNamed(name)
            for (method in crossingMethods(type).filter { it.name in ENTRY_POINTS }) {
                inspected++
                entryPointsSwept++
                assertNull(
                    forbiddenIn(method),
                    "$name.${method.name} crosses ${forbiddenIn(method)}. See the note above.",
                )
            }
        }

        assertEquals(
            ENTRY_POINTS.size,
            entryPointsSwept,
            "all ${ENTRY_POINTS.size} entry points must be swept; only $entryPointsSwept were, so one " +
                "is in a class $FILE_CLASSES does not name",
        )
        assertTrue(
            inspected > 300,
            "the sweep inspected only $inspected member(s) across " +
                "${CROSSED_IN + CROSSED_OUT + FILE_CLASSES}, which is not this facade. The floor " +
                "was 120 at T42's thirteen entry points and eight types a side, and 240 after T43 " +
                "doubled the package; T44 adds five entry points and eight types, so a floor that " +
                "stayed where it was would pass over the new ones.",
        )
    }

    /**
     * The control that proves the sweep is not erasure-blind, fed to the sweep's **own** predicate.
     *
     * A control exercising a re-implementation proves nothing about the one that runs, so every shape
     * here goes through [forbiddenIn]. The four wrapped shapes are the ones an erased check waves
     * through: `List<Long>`, `Map<String, Msat>` and `List<List<WireEvent>>` all erase to their raw
     * container. `bareLong` and `valueClass` are caught by an erased check too, which is what shows the
     * controls test different things — and `valueClass` is the one the whole rule turns on, because
     * `Msat` *is* a `long` in the class file and reads like neither in the source.
     */
    @Test
    fun `the sweep catches a Long a value class and a Kotlin type hidden inside a generic`() {
        for (name in listOf("bareLong", "valueClass", "wrappedLong", "keyedMoney", "nestedEvent", "sealedTerm")) {
            val method = probeMethod(name)
            assertTrue(
                forbiddenIn(method) != null,
                "ForbiddenTypeProbe.$name is a type decision P forbids and the sweep missed it — " +
                    "${method.genericReturnType.typeName} / " +
                    "${method.genericParameterTypes.map { it.typeName }}",
            )
        }
        for (name in listOf("strings", "rows", "nullableInt", "ownType")) {
            assertNull(
                forbiddenIn(probeMethod(name)),
                "a String, an Array of Arrays, a boxed Int and this package's own translation type " +
                    "are what the boundary is made of; flagging one would make the rule unsatisfiable",
            )
        }
    }

    /**
     * One probe method by name, allowing for the suffix Kotlin may add.
     *
     * A function whose signature mentions a value class can be given a `-<hash>` suffix in the class
     * file — which is itself part of what this sweep is about, since `Msat` is a `long` there — so the
     * lookup matches the prefix and says what it found if it finds nothing.
     */
    private fun probeMethod(name: String): Method {
        val probe = ForbiddenTypeProbe::class.java
        val candidates = probe.declaredMethods.filter { it.name == name || it.name.startsWith("$name-") }
        return candidates.singleOrNull() ?: fail(
            "ForbiddenTypeProbe has ${candidates.size} method(s) matching `$name`; it declares " +
                probe.declaredMethods.map { it.name },
        )
    }

    /**
     * A probe, not a fixture: six shapes decision **P** forbids and four it is built from.
     *
     * Declared here precisely so the sweep has something it is required to catch. Without it, "no
     * exported signature mentions a `Long`" is satisfied by a predicate that never matches anything.
     */
    @Suppress("unused")
    private class ForbiddenTypeProbe {
        fun bareLong(): Long = 0L
        fun valueClass(): Msat = Msat.ZERO
        fun wrappedLong(): List<Long> = emptyList()
        fun keyedMoney(): Map<String, Msat> = emptyMap()
        fun nestedEvent(): List<List<WireEvent>> = emptyList()
        fun sealedTerm(term: dev.eryalabs.nenya.money.FeeTerm): Int = term.basisPoints
        fun strings(): String = ""
        fun rows(): Array<Array<String>> = emptyArray()
        fun nullableInt(): Int? = null
        fun ownType(): JsText? = null
    }

    /** No class that crosses is a nested one, so filtering compiler-generated `$` names loses nothing. */
    @Test
    fun `no type that crosses is nested inside another`() {
        for (name in CROSSED_IN + CROSSED_OUT) {
            val type = typeNamed(name)
            assertNull(
                type.declaringClass,
                "$name is nested inside ${type.declaringClass?.simpleName}. The classification above " +
                    "drops every name containing `$` as compiler-generated, so a nested exported type " +
                    "would be swept by nobody.",
            )
        }
    }

    // -----------------------------------------------------------------------------------------
    // The crossing's own vocabulary, pinned.
    // -----------------------------------------------------------------------------------------

    /**
     * [JsCrossing] owns exactly five refusals, and the equality tests reach all five.
     *
     * A sixth appearing without anybody noticing is how a translation layer grows into a second
     * rulebook — the divergence STOP RULE 5 exists to prevent — so the set is held equal to the
     * constants the class declares, and the vocabulary name is held apart from every rejection enum
     * this library publishes.
     *
     * **Three at T42, five at T43, and the test turning red is how the widening was declared.**
     * Both additions are the same shape as the first three and neither is a rule about a value:
     * `NOT_A_BOUND_RUMOR` says the decoder's own parameter type has nothing to be handed (§7.4's
     * `kind:14` is outside the bound half), and `UNCONSTRUCTIBLE_VALUE` says the Kotlin value a
     * page named cannot be built from the fields that crossed. See each constant's note.
     */
    @Test
    fun `the crossing's vocabulary is five refusals and a name no section uses`() {
        assertEquals(
            setOf(
                JsCrossing.MALFORMED_DECIMAL,
                JsCrossing.WRONG_ROW_ARITY,
                JsCrossing.UNKNOWN_PAYEE_TOKEN,
                JsCrossing.NOT_A_BOUND_RUMOR,
                JsCrossing.UNCONSTRUCTIBLE_VALUE,
            ),
            JsCrossing.REASONS,
            "every reason this boundary can report must be one of the constants it declares",
        )
        assertEquals(5, JsCrossing.REASONS.size, "five refusals about the form of a crossing")

        // The vocabulary name must not collide with a rejection enum a caller could be branching on: a
        // page that read `JsCrossing` as a protocol refusal would act on a rule NENYA-1 does not have.
        for (packageName in MainClasses.allPackages()) {
            for (type in MainClasses.published(packageName)) {
                if (type.enumConstants == null) continue
                assertNotEquals(
                    JsCrossing.VOCABULARY,
                    type.simpleName,
                    "${type.name} is an enum this library publishes and it shares its name with the " +
                        "crossing's own vocabulary",
                )
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The field sweeps: the equality proof's "every field" is derived, not claimed.
    // -----------------------------------------------------------------------------------------

    /**
     * `JsFacadeEqualityTest` compares every field `JsListing` publishes. This is what makes "every"
     * true: the names it compares are held equal to the getters the compiled class has.
     *
     * Without this, "every field is compared" is a claim about the hand that wrote the list — the
     * vacuity every other vocabulary in this repository is anchored against. A getter added to
     * `JsListing` and not to `JsBoundaryFixtures.listingFields` turns this red, which is the only point
     * at which anybody is told.
     */
    @Test
    fun `the listing field comparison covers every value JsListing publishes`() {
        val event = ListingWriterFixtures.built(
            ListingWriterFixtures.build(NenyaKind.OFFER, ListingWriterFixtures.minimal(NenyaKind.OFFER)),
            "the minimal offer",
        )
        val answer = decodeListing(JsBoundaryFixtures.json(event))
        val crossed = answer.listing ?: fail("the minimal offer must decode: ${answer.reason}")
        val decoded = Listing.decode(CheckedEvent.checkEventId(EventId.of(event).toHex(), event))

        assertEquals(
            publishedPropertyNames(typeNamed("JsListing")),
            JsBoundaryFixtures.listingFields(crossed, decoded).map { it.name }.toSet(),
            "JsBoundaryFixtures.listingFields must name every value JsListing publishes and no other",
        )
    }

    /** The same for `JsBid`, on the same terms. */
    @Test
    fun `the bid field comparison covers every value JsBid publishes`() {
        val fixture = BidFixtures.bids(1).single()
        val event = WireEvent(
            TagFixtures.pubkeyFor(fixture.index),
            BidFixtures.CREATED_AT,
            NenyaKind.PUBLIC_BID,
            fixture.tags,
            fixture.content,
        )
        val answer = decodeBid(JsBoundaryFixtures.json(event))
        val crossed = answer.bid ?: fail("the generated bid must decode: ${answer.reason}")
        val decoded = Bid.decode(CheckedEvent.checkEventId(EventId.of(event).toHex(), event))

        assertEquals(
            publishedPropertyNames(typeNamed("JsBid")),
            JsBoundaryFixtures.bidFields(crossed, decoded).map { it.name }.toSet(),
            "JsBoundaryFixtures.bidFields must name every value JsBid publishes and no other",
        )
    }

    /**
     * The same for T44's three decoded messages, on the same terms.
     *
     * `JsMessageEqualityTest` compares every field each of them publishes; this is what makes
     * "every" true for those three as well. A getter added to `JsCommitmentMessage` and not to
     * `JsMessageFixtures.commitmentFields` turns this red.
     *
     * The floor is passed per type rather than left at the default: a commitment message publishes
     * seven values and a release six, which is what §10.1 and §10.3 give them, and a floor that
     * insisted on more than they have would be unsatisfiable rather than informative. Each number
     * is the exact count the type publishes today, so losing one is red here as well as in the
     * comparison below.
     */
    @Test
    fun `the message field comparisons cover every value the three decoded types publish`() {
        val fixture = ProposalFixtures.pairs(1).single()
        val proposalRumor = ProposalFixtures.bound(fixture.proposalTags, fixture.index)
        val proposal = decodeProposal(JsRumor(proposalRumor)).proposal
            ?: fail("the generated proposal must decode")
        assertEquals(
            publishedPropertyNames(typeNamed("JsOrderProposal"), floor = 18),
            JsMessageFixtures.proposalFields(proposal, OrderProposal.decode(proposalRumor))
                .map { it.name }.toSet(),
            "JsMessageFixtures.proposalFields must name every value JsOrderProposal publishes",
        )

        val delivery = DeliveryMessageFixtures.pairs(1).single()
        val commitmentRumor =
            DeliveryMessageFixtures.bound(delivery.commitmentTags, NenyaKind.ORDER_MESSAGE, delivery.index)
        val commitment = decodeCommitment(JsRumor(commitmentRumor)).commitment
            ?: fail("the generated commitment must decode")
        assertEquals(
            publishedPropertyNames(typeNamed("JsCommitmentMessage"), floor = 7),
            JsMessageFixtures.commitmentFields(
                commitment,
                DeliveryCommitmentMessage.decode(commitmentRumor),
            ).map { it.name }.toSet(),
            "JsMessageFixtures.commitmentFields must name every value JsCommitmentMessage publishes",
        )

        val releaseRumor =
            DeliveryMessageFixtures.bound(delivery.releaseTags, NenyaKind.FILE_MESSAGE, delivery.index)
        val release = decodeRelease(JsRumor(releaseRumor)).release
            ?: fail("the generated release must decode")
        assertEquals(
            publishedPropertyNames(typeNamed("JsReleaseMessage"), floor = 6),
            JsMessageFixtures.releaseFields(release, DeliverableReleaseMessage.decode(releaseRumor))
                .map { it.name }.toSet(),
            "JsMessageFixtures.releaseFields must name every value JsReleaseMessage publishes",
        )

        // T59's §6.1 private bid, on the same terms: sixteen values, the proposal's eighteen less the
        // order id a `type=6` does not carry and T72's `terms`. T94's `feeConfirmationRequired` is on both.
        val bidCase = RumorWriterFixtures.cases(RumorWriterFixtures.Shape.entries.size)
            .single { it.shape == RumorWriterFixtures.Shape.PRIVATE_BID }
        val bidRumor = RumorWriterFixtures.bound(RumorWriterFixtures.build(bidCase))
        val bid = decodePrivateBid(JsRumor(bidRumor)).privateBid
            ?: fail("the generated private bid must decode")
        assertEquals(
            publishedPropertyNames(typeNamed("JsPrivateBid"), floor = 16),
            JsMessageFixtures.privateBidFields(bid, PrivateBid.decode(bidRumor)).map { it.name }.toSet(),
            "JsMessageFixtures.privateBidFields must name every value JsPrivateBid publishes",
        )
    }

    /**
     * The same for T48's two answers, on the same terms.
     *
     * `JsVerdictEqualityTest` compares every field `JsStatusUpdate` and `JsAcceptanceCheck` publish;
     * this is what makes "every" true. `JsAcceptanceCheck`'s comparison is the body of that file's
     * `assertSameVerdict` rather than a field list, so its names are pinned here against the getters
     * the compiled class has — a getter added to the class and not to that comparison turns this
     * red. The floors are the exact counts each type publishes today: seven and twelve.
     */
    @Test
    fun `the verdict field comparisons cover every value T48's two types publish`() {
        val fixture = ProposalFixtures.pairs(1).single()
        val statusRumor = ProposalFixtures.bound(fixture.acceptanceTags, fixture.index + 1)
        val update = decodeStatusUpdate(JsRumor(statusRumor)).statusUpdate
            ?: fail("the generated acceptance must decode")
        assertEquals(
            publishedPropertyNames(typeNamed("JsStatusUpdate"), floor = 7),
            JsMessageFixtures.statusUpdateFields(update, OrderStatusMessage.decode(statusRumor))
                .map { it.name }.toSet(),
            "JsMessageFixtures.statusUpdateFields must name every value JsStatusUpdate publishes",
        )
        assertEquals(
            publishedPropertyNames(typeNamed("JsAcceptanceCheck"), floor = 12),
            setOf(
                "kind", "accepted", "orderIdHex", "provider", "terms", "divergentTerms",
                "claimedStatus", "claimedStatusToken", "reason", "reasonVocabulary", "tag", "detail",
            ),
            "JsVerdictEqualityTest.assertSameVerdict compares exactly these; a new getter must join it",
        )
    }

    /**
     * The same for T49's answer: `JsDeadlineEqualityTest` compares `kind`, `permitted`, `side` and
     * `reason` against `DeadlineGate.check`, and this holds that to every getter the class has.
     */
    @Test
    fun `the deadline comparison covers every value JsDeadlineCheck publishes`() {
        assertEquals(
            publishedPropertyNames(typeNamed("JsDeadlineCheck"), floor = 4),
            setOf("kind", "permitted", "side", "reason"),
            "JsDeadlineEqualityTest compares exactly these; a new getter must join it",
        )
    }

    /**
     * The same for T50's two: `JsCapabilitiesEqualityTest.differences` compares these six item fields
     * against `ConformanceItem`, and its other tests these five surface fields against `Capabilities`;
     * T114's `JsOpenItem` has its own `differences` over its four fields against `OpenItem`. A getter
     * added to any of the three classes and not to that comparison turns this red.
     */
    @Test
    fun `the capability comparisons cover every value T50's two types publish`() {
        assertEquals(
            publishedPropertyNames(typeNamed("JsConformanceItem"), floor = 6),
            setOf("number", "status", "specSections", "evidenceClasses", "notPerformed", "note"),
            "JsCapabilitiesEqualityTest.differences compares exactly these; a new getter must join it",
        )
        assertEquals(
            publishedPropertyNames(typeNamed("JsCapabilities"), floor = 5),
            setOf("specification", "items", "notPerformedHere", "openItems", "report"),
            "JsCapabilitiesEqualityTest compares exactly these; a new getter must join it",
        )
        assertEquals(
            publishedPropertyNames(typeNamed("JsOpenItem"), floor = 4),
            setOf("id", "status", "specSections", "note"),
            "JsCapabilitiesEqualityTest.differences compares exactly these; a new getter must join it",
        )
    }

    /**
     * The same for decision W's sixteen types: each one's getters are pinned here by name and count,
     * and `JsReviewEqualityTest` asserts every one of them against the Kotlin answer it translates. A
     * getter added to one of these types turns this red until it joins both.
     *
     * No review type publishes a preimage or a key's secret. A review of a provider carries the bill's
     * preimage on the wire (§19.4), and `Review` drops it after checking it; a getter named for it
     * here would put it one `console.log` away from a page's error reporter.
     */
    @Test
    fun `the review comparisons cover every value decision W's types publish`() {
        val compared = mapOf(
            "JsSignedEventResult" to setOf("kind", "ok", "verified", "event", "idHex", "reason", "reasonVocabulary", "detail"),
            "JsReviewStatement" to setOf(
                "type", "role", "signer", "reviewKey", "counterparty", "paymentHashHex", "idHex", "json",
            ),
            "JsStatementCheckResult" to setOf("kind", "ok", "verified", "statement", "reason", "reasonVocabulary", "detail"),
            "JsReviewStatementMessage" to setOf(
                "sender", "idHex", "createdAtSeconds", "orderIdHex", "reviewKey", "reviewKeyBackup", "salt",
                "statementJson", "event",
            ),
            "JsReviewStatementMessageResult" to setOf(
                "kind", "ok", "reviewStatement", "reason", "reasonVocabulary", "tag", "detail",
            ),
            "JsReviewStatementCheck" to setOf(
                "kind", "ok", "valid", "buyerReviewKey", "buyerSalt", "statement", "reason", "reasonVocabulary",
                "tag", "detail",
            ),
            "JsBillStatementCheck" to setOf(
                "kind", "ok", "valid", "statement", "reason", "reasonVocabulary", "tag", "detail",
            ),
            "JsReviewKeyTags" to setOf(
                "kind", "ok", "reviewKey", "backup", "salt", "reason", "reasonVocabulary", "tag", "detail",
            ),
            "JsReviewRows" to setOf("kind", "ok", "rows", "reason", "reasonVocabulary", "detail"),
            "JsReviewCreatedAt" to setOf("kind", "ok", "createdAtSeconds", "reason", "reasonVocabulary", "tag", "detail"),
            "JsReview" to setOf(
                "idHex", "subject", "author", "mode", "role", "stars", "reviewKey", "createdAtSeconds", "content",
            ),
            "JsReviewWithdrawal" to setOf("idHex", "subject", "author", "createdAtSeconds"),
            "JsReviewDecodeResult" to setOf(
                "kind", "ok", "verified", "review", "withdrawal", "reason", "reasonVocabulary", "detail",
            ),
            "JsScoreTally" to setOf("count", "points", "good", "okay", "bad"),
            "JsScoreSummary" to setOf("total", "asSeller", "asBuyer"),
            "JsReviewScore" to setOf("named", "anonymous", "counted", "notChecked"),
        )
        assertEquals(16, compared.size, "decision W's sixteen types")
        assertTrue(compared.keys.all { it in CROSSED_OUT }, "every one is a read type")
        for ((name, fields) in compared) {
            assertEquals(
                publishedPropertyNames(typeNamed(name), floor = fields.size),
                fields,
                "$name's getters; JsReviewEqualityTest compares exactly these, so a new one must join it",
            )
            for (property in fields) {
                for (word in listOf("preimage", "secret")) {
                    assertTrue(word !in property.lowercase(), "$name.$property names `$word`")
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // T94: every fee a page reads carries §8.1's confirmation line beside it.
    // -----------------------------------------------------------------------------------------

    /**
     * §8.1: above `500` bps the user confirms the fee before proposing or accepting. A page reads
     * whether that applies from `feeConfirmationRequired`, so every read type publishing
     * `feeBasisPoints` must publish it too — a sixth decoded type added without it would leave a page
     * hardcoding the line for that one.
     *
     * The rule covers the types with an `internal` constructor, [CROSSED_OUT], which are the ones a
     * page reads. The input types publishing `feeBasisPoints` take it *from* the page and decide
     * nothing; they are named below, so a seventh input type with a fee turns this red until somebody
     * says which kind it is. In `jvmTest` because it is `java.lang.reflect` over build output (STOP
     * RULE 15).
     */
    @Test
    fun `every read type publishing a fee publishes section 8_1's confirmation line`() {
        val read = CROSSED_OUT.map(::typeNamed)
        assertEquals(
            emptyList(),
            feeWithoutConfirmation(read),
            "these read types publish feeBasisPoints and no feeConfirmationRequired",
        )
        assertEquals(
            setOf("JsListing", "JsBid", "JsPrivateBid", "JsOrderProposal", "JsOrder"),
            read.filter { FEE_BASIS_POINTS in publishedProperties(it) }.map { it.simpleName }.toSet(),
            "the five decoded types T94 names, and the sweep is looking at them",
        )
        val inputs = CROSSED_IN.map(::typeNamed).filter { FEE_BASIS_POINTS in publishedProperties(it) }
        assertEquals(
            setOf("JsOrderTerms", "JsAuthoredListing", "JsAuthoredBid"),
            inputs.map { it.simpleName }.toSet(),
            "the input types carrying a fee, excluded from the rule by their public constructors",
        )
    }

    /** The control: a type publishing a fee without the line is reported, and one with both is not. */
    @Test
    fun `the confirmation sweep reports a probe publishing a fee without the line`() {
        assertEquals(
            listOf(FeeWithoutConfirmationProbe::class.java.simpleName),
            feeWithoutConfirmation(listOf(FeeWithoutConfirmationProbe::class.java, FeeWithConfirmationProbe::class.java)),
        )
    }

    private class FeeWithoutConfirmationProbe {
        val feeBasisPoints: Int? = 600
    }

    private class FeeWithConfirmationProbe {
        val feeBasisPoints: Int? = 600
        val feeConfirmationRequired: Boolean = true
    }

    /** The simple names of [types] publishing `feeBasisPoints` and no `feeConfirmationRequired`. */
    private fun feeWithoutConfirmation(types: List<Class<*>>): List<String> =
        types.filter {
            val properties = publishedProperties(it)
            FEE_BASIS_POINTS in properties && FEE_CONFIRMATION_REQUIRED !in properties
        }.map { it.simpleName }

    private val FEE_BASIS_POINTS: String = "feeBasisPoints"
    private val FEE_CONFIRMATION_REQUIRED: String = "feeConfirmationRequired"

    private fun publishedProperties(type: Class<*>): Set<String> =
        crossingMethods(type).mapNotNull { propertyName(it) }.toSet()

    /**
     * §10.3's key and nonce reach no published value of this package, which is the privacy half of
     * what [decodeRelease] claims.
     *
     * `DeliverableReleaseMessage` checks both and drops them (§12 item 11, STOP RULE 14), and the
     * crossing has to keep that true rather than restate it: a getter on `JsReleaseMessage` named
     * for either would be the one way the rule could be lost at the boundary, and this is the sweep
     * that would see it.
     */
    @Test
    fun `no value the release crossing publishes names a key or a nonce`() {
        val forbidden = listOf("key", "nonce", "secret", "preimage")
        for (name in listOf("JsReleaseMessage", "JsReleaseResult", "JsRelease")) {
            for (property in publishedPropertyNames(typeNamed(name), floor = 1)) {
                for (word in forbidden) {
                    assertTrue(
                        word !in property.lowercase(),
                        "$name.$property names `$word`. §10.2's key and nonce are checked by the " +
                            "decoder and dropped; a crossing that published one would put key " +
                            "material one `console.log` away from a page's error reporter.",
                    )
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Why the supply cap alone is not a control.
    // -----------------------------------------------------------------------------------------

    /**
     * The arithmetic behind `JsCrossingTest`'s choice of anchors, demonstrated rather than asserted in
     * prose: §4.4's supply cap survives a `Double` round trip and the value one below it does not.
     *
     * This is why T42's mutation — rounding one facade money value through a `Double` — has to be
     * checked against a sub-cap value, and why that file brackets each anchor instead of sitting on it.
     * A test suite whose only large money case was the cap itself would have stayed green through
     * exactly the defect the decimal-string rule exists to prevent.
     *
     * In `jvmTest` because it is about `Double` conversion semantics, and the JVM's are the ones this
     * reasoning was done against. Nothing in `src/commonMain` performs either conversion —
     * `no exported signature mentions ...` above is what holds that — so this proves a fact about the
     * trap, not about the library.
     */
    @Test
    fun `the supply cap survives a Double round trip and the value below it does not`() {
        val cap = Msat.SUPPLY_CAP_MSAT
        assertEquals(
            cap,
            cap.toDouble().toLong(),
            "the cap is a multiple of 256 and so exactly representable; a control sitting on it would " +
                "pass against a boundary that carried money as a JavaScript number",
        )
        assertNotEquals(
            cap - 1L,
            (cap - 1L).toDouble().toLong(),
            "one millisatoshi below the cap is where the low bits go, and so where a control belongs",
        )
        assertEquals(
            cap,
            (cap - 1L).toDouble().toLong(),
            "and it does not merely differ: it rounds up onto the cap itself, which is why a `>=` " +
                "sanity check on a rounded amount would see nothing wrong",
        )
        // `Long.MAX_VALUE` is the other trap: the conversion back saturates onto it, so it round-trips
        // while its neighbour does not.
        assertEquals(Long.MAX_VALUE, Long.MAX_VALUE.toDouble().toLong())
        assertNotEquals(Long.MAX_VALUE - 1L, (Long.MAX_VALUE - 1L).toDouble().toLong())
    }

    // -----------------------------------------------------------------------------------------
    // Helpers.
    // -----------------------------------------------------------------------------------------

    /**
     * The simple names of every class this package compiles to, minus the compiler-generated ones.
     *
     * `$` drops companion objects, the anonymous `object :` seam adapters and the `…$default` carriers
     * Kotlin emits for default arguments. `no type that crosses is nested inside another` is what makes
     * that drop safe.
     */
    private fun reflectedNames(): Set<String> =
        classes.map { it.name.removePrefix("$PACKAGE.") }.filter { '$' !in it }.toSet()

    /** [name] as the class the main output tree holds for it. */
    private fun typeNamed(name: String): Class<*> =
        classes.firstOrNull { it.name == "$PACKAGE.$name" }
            ?: fail("$PACKAGE.$name is not in the main output tree")

    /** The package's classes, read once: `MainClasses.of` lists a directory and loads every entry. */
    private val classes: List<Class<*>> by lazy { MainClasses.of(PACKAGE) }

    /** Every property [type] publishes, by name, excluding `toString` and the mangled `internal` ones. */
    private fun publishedPropertyNames(type: Class<*>, floor: Int = 11): Set<String> {
        val methods = crossingMethods(type)
        val properties = methods.mapNotNull { propertyName(it) }.toSet()
        assertEquals(
            PUBLISHED_FUNCTIONS[type.simpleName].orEmpty(),
            methods.filter { propertyName(it) == null }.map { it.name }.toSet(),
            "${type.simpleName} publishes a method that is not a no-argument getter and not pinned in " +
                "PUBLISHED_FUNCTIONS. The field sweep reads properties, so a published function would go " +
                "unchecked.",
        )
        assertEquals(
            methods.size,
            properties.size + PUBLISHED_FUNCTIONS[type.simpleName].orEmpty().size,
            "${type.simpleName} publishes a pinned function under more than one overload",
        )
        assertTrue(properties.size >= floor, "${type.simpleName} publishes only $properties")
        return properties
    }
}
