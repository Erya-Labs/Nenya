package dev.eryalabs.nenya.order

import dev.eryalabs.nenya.channel.Acceptance
import dev.eryalabs.nenya.collections.readOnlySetOf
import dev.eryalabs.nenya.delivery.DeliverableCommitment
import dev.eryalabs.nenya.delivery.DeliverableRelease
import dev.eryalabs.nenya.delivery.DeliveryCheck
import dev.eryalabs.nenya.delivery.DeliveryEvidence
import dev.eryalabs.nenya.delivery.DeliveryRejection
import dev.eryalabs.nenya.seam.OrderId
import dev.eryalabs.nenya.settlement.AcceptedPaymentRequest
import dev.eryalabs.nenya.settlement.Settlement

/**
 * How §10.4's three steps failed, when they failed in the caller.
 *
 * §11.2's `released → disputed` row states two triggers on one line — "either hash mismatches, or
 * the blob does not decrypt" — and §10.4 makes three steps out of them. This library performs two
 * of the three itself (steps 1 and 3, in the delivery package) and never performs step 2, so the
 * failure that reaches the state machine is reported rather than recomputed here: the buyer's own
 * verification already ran, and what the transition function consumes is its outcome.
 *
 * A *success* is not on this enum. It is a `DeliveryEvidence`, which cannot be constructed except
 * by the two hash computations succeeding — §11.3 invariant 4 made structural rather than
 * enumerated.
 */
public enum class DeliveryFailure {

    /**
     * §10.4 step 1 — the SHA-256 of the served bytes is not `x`. The buyer has the wrong or a
     * tampered blob, MUST NOT decrypt it and MUST NOT settle.
     */
    SERVED_BYTES_HASH_MISMATCH,

    /**
     * §10.4 step 2 — AES-256-GCM authentication did not pass. Reported rather than computed:
     * this library performs no decryption at all, which every `DeliveryEvidence` records as
     * `DeliveryCheck.GCM_AUTHENTICATION`.
     */
    BLOB_DID_NOT_DECRYPT,

    /** §10.4 step 3 — the SHA-256 of the plaintext is not `ox`. §10.4: the order MUST dispute. */
    PLAINTEXT_BYTES_HASH_MISMATCH;

    public companion object {

        /**
         * The §10.4 step a delivery package refusal is the failure of, or `null` when it is none. T73.
         *
         * Exactly two refusals map, each to its own step: `SERVED_BYTES_MISMATCH` is step 1's digest
         * that is not `x`, and `PLAINTEXT_BYTES_MISMATCH` is step 3's digest that is not `ox`. Every
         * other `DeliveryRejection` answers `null`, because §10.4 names no step for it: a blob whose
         * length disagrees with `size`, a size above the caller's bound and a malformed value are each
         * refused before or apart from a step, and calling one a step's failure would give the order a
         * dispute ground §10.4 does not state.
         * [BLOB_DID_NOT_DECRYPT] is never an answer: this library performs no decryption, so no
         * refusal of its own can be step 2's.
         *
         * `SERVED_HASH_MISMATCH` and `PLAINTEXT_HASH_MISMATCH` are the trap the names set: they are
         * §10.3's identity check finding a release's `x` or `ox` unequal to the commitment's — two
         * signed statements disagreeing — and not a digest of any bytes, so they answer `null` too.
         *
         * The `when` names every constant and has no `else`, so a rejection added later does not
         * fall silently into either answer: it fails to compile until somebody decides which it is.
         *
         * A translation and no more. It performs no check and moves no order: a caller offers the
         * answer to `OrderMachine.on` as a `DeliveryRefused`, which is the caller's decision.
         */
        public fun of(rejection: DeliveryRejection): DeliveryFailure? = when (rejection) {
            DeliveryRejection.SERVED_BYTES_MISMATCH -> SERVED_BYTES_HASH_MISMATCH
            DeliveryRejection.PLAINTEXT_BYTES_MISMATCH -> PLAINTEXT_BYTES_HASH_MISMATCH
            DeliveryRejection.WRONG_LENGTH,
            DeliveryRejection.NOT_HEX,
            DeliveryRejection.NEGATIVE_SIZE,
            DeliveryRejection.MIME_TYPE_ABSENT,
            DeliveryRejection.FILE_TYPE_ABSENT,
            DeliveryRejection.FILE_TYPE_MISMATCH,
            DeliveryRejection.SERVED_HASH_MISMATCH,
            DeliveryRejection.PLAINTEXT_HASH_MISMATCH,
            DeliveryRejection.SIZE_MISMATCH,
            DeliveryRejection.SIZE_LIMIT_EXCEEDED,
            DeliveryRejection.SIZE_DISAGREEMENT,
            -> null
        }
    }
}

/**
 * Something that arrived, or happened, to an order.
 *
 * ### Message-shaped, never edge-shaped — and that is what makes the proofs mean anything
 *
 * A vocabulary of `CommittedToDisputed`, `ProposedToAccepted` and so on would turn the whole
 * `(state × event)` cross-product into a lookup of the transcribed §11.2 table and every proof
 * over it into a tautology: the function would be asserting the table against itself. So every
 * constant below names something that *arrives or happens* — a rumor kind and `type` (§7.4), a
 * clock crossing (§4.6), or a piece of evidence this library verified for itself (§9.2, §10.4) —
 * and no event names a pair of states. Several events can produce the same transition, and one
 * event produces different transitions from different states; both are facts about §11.2 rather
 * than accidents of this modelling.
 *
 * ### §11.2 does not fully supply this vocabulary, and the gap is recorded rather than papered
 *
 * Twelve of §11.2's fifteen rows name a trigger. Three say only "as above":
 * `accepted → cancelled / expired`, `committed → cancelled / expired / disputed` and
 * `awaiting_payment → cancelled / expired / disputed`. For `cancelled` and `expired` "above"
 * resolves — the `proposed` rows name both triggers. **For `disputed` it does not resolve at
 * all**, because the `committed` row is that token's first appearance in the table.
 *
 * So a trigger for the two pre-`paid` `→ disputed` edges is modelled here, and the obvious model
 * is forbidden: a `type=3` `status=disputed` would be a counterparty's assertion driving an order
 * to a **terminal** state, which is exactly what §11.3 invariant 5 refuses — only `cancelled` is
 * accepted from an assertion alone. It is modelled instead as [LocallyDisputed], a locally raised
 * non-wire event: this client's own user, or its own policy, declaring the order disputed. No new
 * wire message is invented either. §11.2 listing the edge as legal is a statement about the state
 * machine and not about what goes on the wire, so nothing here touches `spec/NENYA-1.md`.
 */
public sealed interface OrderEvent {

    /**
     * An event that arrived over the private channel (§7) — a rumor inside a gift wrap.
     *
     * Everything on one of these is hostile input, including [createdAt]. Nothing in
     * [OrderMachine] reads that field, and a test asserts the consequence: a rumor claiming a
     * `created_at` far past `deliver_by` fires no deadline (§4.6).
     */
    public sealed interface Rumor : OrderEvent {

        /**
         * The `created_at` the rumor carried, or `null` if the caller did not resolve one.
         *
         * **Carried so that §4.6's rule has a subject, and read by nothing.** §7.1 randomises
         * gift-wrap timestamps up to two days into the past on purpose, and §4.6 says every
         * deadline MUST be evaluated against the injected clock and never against a
         * counterparty's `created_at`. A field nothing reads is the only way to write a test
         * that would fail the day something starts reading it — the same shape as the seam
         * package's `LyingWallet`.
         */
        public val createdAt: Long?
    }

    /**
     * An event this implementation raised itself: a clock crossing, or evidence it verified.
     *
     * Nothing here arrives from a counterparty, which is why these are the only events that may
     * move an order into `paid`, `settled` or a pre-`paid` `disputed` (§9.1, §11.3).
     */
    public sealed interface Local : OrderEvent

    /**
     * `kind:16` `type=1` — the buyer's order proposal (§7.5).
     *
     * The genesis event, and the one event that opens an order rather than advancing one: §11.2's
     * first row has no from-state. [OrderMachine.open] consumes it; [OrderMachine.on] refuses it
     * from every state, because an order that already exists cannot be proposed again — §7.6 says
     * a counter-proposal is a **new** `type=1` with a **new** order id.
     *
     * It carries no [Party]: §7.4's table fixes the sender as the buyer, and there is nothing for
     * a sender field to discriminate.
     */
    public class Proposal internal constructor(

        /**
         * §7.4's `order` id this proposal mints the order under — 32 bytes of randomness the buyer
         * drew, and the handle every later message in the thread carries.
         *
         * Here because an order that does not know its own id cannot tell its own evidence from
         * somebody else's: a receipt verified for *another* order at the same price is otherwise
         * indistinguishable from this one's, and [ReceiptsVerified] would move the wrong order to
         * `paid`. `OrderProposal.asOrderEvent` supplies it from the decoded `type=1`, so the value
         * the machine records is the one that was on the wire rather than one a caller chose
         * alongside the terms.
         */
        public val order: OrderId,

        /** The terms the proposal states. A `FeeTerm.Absent` term is §8.1's zero-fee proposal. */
        public val terms: OrderTerms,

        override val createdAt: Long?,

        /**
         * The key §7.2 attributed the `type=1` to — §7.4's buyer — or `null` when nobody read one
         * off a sealed rumor. T80.
         *
         * **Not reachable from the published constructor.** `OrderProposal.asOrderEvent` is the one
         * path that fills it, with the decoded proposal's attributed author, so the order records the
         * buyer of the very `type=1` it was opened from. A caller assembling an id and terms by hand
         * has read no seal, and the honest answer for such an event is that nobody knows who sent it.
         * `Order.buyer` is what the `stepOrderWith…` doors compare a later proposal's author against.
         */
        public val buyer: String?,

        /**
         * §8.1's fee recipient the `type=1` named — the third element of its `fee` term — or `null`
         * when it named none, or when nobody read one off a sealed rumor. T90.
         *
         * **Not reachable from the published constructor**, for the reason [buyer] is not:
         * `OrderProposal.asOrderEvent` is the one path that fills it. `OrderTerms` carries no
         * recipient, so without it a second `type=1` under the same id and terms naming another
         * recipient is indistinguishable from the first. `Order.feeRecipient` is what
         * `OrderBinding.check` compares a later proposal's recipient against.
         */
        public val feeRecipient: String?,
    ) : Rumor {

        /** The published door: an id and terms, and **no** buyer or fee recipient — nothing here read a seal. */
        public constructor(
            order: OrderId,
            terms: OrderTerms,
            createdAt: Long? = null,
        ) : this(order, terms, createdAt, null, null)

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * `kind:16` `type=3` — a status update (§7.4), carrying a `["status", ...]` token from §11.1.
     *
     * **Announces; does not decide** (§11.3 invariant 5). Exactly *one* status can now move an
     * order through this event: `cancelled`, from either party before `paid`, which §11.2 names in
     * its own trigger column and §11.3 invariant 5 permits from an assertion alone. Every other
     * status — `paid`, `settled`, `disputed`, `released`, an unrecognised token that read as
     * [OrderState.UNKNOWN] — changes nothing, from any key, in any state.
     *
     * ### `accepted` is no longer one of them, and that is decision J
     *
     * §11.2's `proposed → accepted` row wants a `type=3` from the provider's **key** carrying terms
     * **byte-identical** to the proposal's (§7.6). Neither operand is reachable from here: this
     * event carries a [Party] the caller labelled and parsed [OrderTerms], so the comparison this
     * class could support was `OrderTerms.namesTheSameDealAs` — which compares the fee term by its
     * basis points and not by its recipient, and reads no seal at all. A caller assembling one of
     * these by hand therefore skipped §7.6's byte comparison and §8.6's sender rule at once, which
     * is gap G3.
     *
     * So a `status=accepted` update is refused wherever it arrives
     * ([TransitionRejection.ACCEPTANCE_NOT_DECIDED_BY_STATUS_UPDATE]) and the only door to
     * `accepted` is [AcceptanceReceived], which carries `OrderProposal.accepts`'s checked answer.
     * The old door is **shut**, not narrowed: there is no shape of these three fields that advances
     * an order.
     *
     * [status] is an [OrderState] and not a `String` because the token was already read by
     * [OrderStatusCodec], which is §11.1's codec and no other: a status-shaped `String` reaching
     * a transition function is the shape STOP RULE 12 exists to prevent, and the structural sweep
     * over this package asserts it cannot.
     */
    public class StatusUpdate(

        /** The state the update *claims*, as [OrderStatusCodec] read it. A claim, never a fact. */
        public val status: OrderState,

        /** Whose key sealed it (§7.2), as the layer above resolved it. */
        public val from: Party,

        /**
         * The terms the update asserts, or `null` when it asserted none.
         *
         * **Read by nothing, and kept for the reason [Rumor.createdAt] is kept.** It was §7.6's
         * operand while a `status=accepted` could still advance an order; now that it cannot, a
         * field a caller can fill in with any terms it likes is exactly what must not be consulted,
         * and a field nothing reads is the only way to write a test that would fail the day
         * something starts reading it. §7.6's comparison is `OrderProposal.accepts`', over the raw
         * signed tags, and its answer arrives on [AcceptanceReceived].
         */
        public val assertedTerms: OrderTerms? = null,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * §7.6's acceptance, **as the codec checked it** — the only way to reach `accepted` (§11.2).
     *
     * ### What an `Acceptance.Accepted` already establishes, and this event therefore need not
     *
     * It exists only where `OrderProposal.accepts(update, provider)` compared, in this order:
     * the `["order", ...]` id on the `type=3` against the proposal's; the **seal's** pubkey against
     * the provider key the caller resolved independently of both messages (§7.6, decision H); and
     * then §7.6's four terms over the **raw signed tags** — `item`, `amount_msat`, `fee` and
     * `deliver_by`, the `fee` pair including its recipient. A divergence in any of them is an
     * `Acceptance.CounterProposal` and a `status` that is not `accepted` is an
     * `Acceptance.NotAnAcceptance`; neither is constructible into this event, so §7.6's three
     * outcomes stay three outcomes all the way into §11.2.
     *
     * That is strictly more than the transition function could ever have checked for itself, and
     * two of the three are things it had no operand for: it holds no tags, so it cannot compare
     * bytes, and it holds no seal, so it cannot tell the provider's key from the buyer's. The order
     * therefore **never trusts whoever sealed an acceptance** — it trusts the comparison the codec
     * made against a key the caller resolved — and what is left for [OrderMachine] is the two
     * questions the codec cannot answer, because a checked acceptance is an ordinary value a caller
     * may offer to any order at any time: is this acceptance *this* order's
     * ([TransitionRejection.ACCEPTANCE_FOR_ANOTHER_ORDER])? And, where the terms carry §7.5's
     * `expiration` — the deadline for acceptance — has the injected clock reached it
     * ([TransitionRejection.ACCEPTANCE_DEADLINE_PASSED])?
     *
     * ### What is still open, stated rather than implied
     *
     * The acceptance's terms are **not** compared against the order's. For the pair of messages
     * §7.6 is about that comparison is already made, over bytes, inside `accepts` — so repeating it
     * here on parsed values would be `OrderTerms.namesTheSameDealAs` a second time, which is the
     * narrower comparison decision J exists to stop deciding acceptance.
     *
     * What that leaves open is the **genesis** row, not this one. [Proposal] is still a
     * caller-assembled event carrying a bare [OrderId] and parsed [OrderTerms], so a client can
     * open an order under a real proposal's id with terms that proposal never carried, and then
     * advance it with this event. The order would go on to compute `Payee.requiredPayees` from one
     * split while `AcceptedPaymentRequest.accept` checked §9.2 check 4 against another. That is a
     * client lying to itself about its own `type=1`, which §13 puts outside what this library
     * defends against, and the comparison it replaced was caller-value against caller-value and so
     * was never evidence of anything against a counterparty. It is named here because the signed
     * terms *are* in hand at this point, and closing it means the genesis row taking
     * `OrderProposal`'s checked output the way this row takes `accepts`' — a change to [Proposal],
     * not to this event.
     */
    public class AcceptanceReceived(

        /**
         * §7.6's checked answer, from `OrderProposal.accepts`.
         *
         * `Acceptance.Accepted` carries the order the two messages agreed on, the accepted terms,
         * and [Acceptance.Accepted.provider] — the key the seal was actually compared against,
         * which the order records as it advances so that §8.6's revision `1.5` sender rule has the
         * same operand one state later.
         */
        public val acceptance: Acceptance.Accepted,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * `kind:16` `type=5` — the provider's delivery commitment (§10.1).
     *
     * §11.2's trigger for `accepted → committed`: a sealed `type=5` from the provider with
     * well-formed `x` and `ox`. Well-formedness is `DeliverableCommitment`'s own `init` — a
     * malformed one cannot be constructed — so what is left for the transition to check is the
     * sender.
     */
    public class DeliveryCommitted internal constructor(

        /** §10.1's four values, already read out of the tags by whoever built this event. */
        public val commitment: DeliverableCommitment,

        /** Whose key sealed it. §11.2: the provider's, and nobody else's. */
        public val from: Party,

        override val createdAt: Long?,

        /**
         * The §10 obligations the code that built this event performed on the `type=5` itself
         * (§17), which the order records as it enters `committed`.
         *
         * **Not reachable from the published constructor, and that is the point rather than
         * tidiness.** This field is an assertion about what was verified, and §17's one prohibition
         * is reporting an unverified thing as verified. A public parameter here would let any
         * caller hand an order `DeliveryCheck.GCM_AUTHENTICATION` — §10.4 step 2, which this
         * library cannot perform at all — and `OrderMachine` would then record it as performed
         * *and subtract it* from the not-performed set a `DeliveryEvidence` had honestly reported.
         * So the primary constructor is `internal`, the published one is the three-parameter
         * secondary below, and [DECLARABLE_CHECKS] bounds what even an internal caller may assert.
         *
         * `DeliveryCommitmentMessage.asOrderEvent` is the one path that fills it, with
         * [dev.eryalabs.nenya.delivery.DeliveryCheck.COMMITMENT_CARRIES_NO_KEY], because that
         * decoder made the check itself over the tags it was refusing.
         */
        public val checksPerformed: Set<DeliveryCheck>,
    ) : Rumor {

        /**
         * The published door: a bare [DeliverableCommitment], and **no** capability claim.
         *
         * A caller that assembled four typed values has read the tags itself, and nothing here
         * knows whether it applied §10.1's rule that a commitment carrying `decryption-key` or
         * `decryption-nonce` MUST be rejected. So an event built this way records that nobody
         * checked, which is the honest answer and the only one this constructor can give.
         */
        public constructor(
            commitment: DeliverableCommitment,
            from: Party,
            createdAt: Long? = null,
        ) : this(commitment, from, createdAt, emptySet())

        init {
            requireNonNegativeCreatedAt(createdAt)
            requireDeclarable(checksPerformed, DECLARABLE_CHECKS, "a kind:16 type=5 commitment")
        }

        public companion object {

            /**
             * The only §10 obligations a `type=5` message can discharge, and therefore the only
             * ones this event may carry.
             *
             * §10.1's key-absence rule is a statement about the commitment's **own tags**, which is
             * exactly what a `type=5` is. Nothing else on [DeliveryCheck] is: §10.4's hashes need
             * the blob, §10.3's identity check needs a release beside it, and §10.2's parameters
             * need an implementation that encrypts. Enforced in `init` rather than trusted, so the
             * cap holds even for the Java caller `AttributedRumor`'s note says `internal` does not
             * stop.
             */
            public val DECLARABLE_CHECKS: Set<DeliveryCheck> =
                readOnlySetOf(linkedSetOf(DeliveryCheck.COMMITMENT_CARRIES_NO_KEY))
        }
    }

    /**
     * `kind:16` `type=2` — the payment requests **accepted and stored** for this order (§8.6),
     * as the records T24's `AcceptedPaymentRequest.accept` minted.
     *
     * Plural because §11.2's trigger is plural: "one valid `type=2` per **required** payee".
     *
     * ### Records, not payee labels — decision J
     *
     * This used to carry a `Set<Payee>`: three enum constants a caller wrote down, asserting that
     * it had accepted a request from each. Nothing about the invoices survived the trip, so
     * `committed → awaiting_payment` was entered on a caller's say-so and a caller that skipped
     * §8.4, §8.6 and §8.7 entirely looked exactly like one that had not.
     *
     * An [AcceptedPaymentRequest] is not assertable: the only door that mints one is
     * `AcceptedPaymentRequest.accept`, which first refuses the request unless §7.6's checked
     * acceptance names the same order, unless the seal is the right key for the payee (the
     * acceptance's provider key for `payee=provider`, §8.4 and §8.7 through
     * `Settlement.checkFeePaymentRequest` for `payee=fee`), unless the invoice parses under
     * Appendix C for §9.2 check 4's amount and check 5's expiry against the clock reading it took
     * itself, and unless §8.6's two uniqueness rules hold. So every record here is an invoice this
     * library read, checked and persisted, and the roles below are the ones the messages' own
     * `["payee", …]` tags carried rather than labels a caller chose.
     *
     * What the record still cannot establish is **whose order** it is and **whose key** it came
     * under *relative to this order*: a record is an ordinary value keyed by `(order, payee)`, and
     * an acceptance the caller resolved against a stranger's key mints a perfectly well-formed
     * `payee=provider` record. Both comparisons are therefore made again by [OrderMachine], against
     * `Order.id` and `Order.provider` (decision I).
     *
     * §8.5 is why this event exists as its own thing rather than folding into the receipt: the
     * fee **payment request** is accepted as part of `committed → awaiting_payment` and nowhere
     * earlier, while the fee **payment** may not happen while the order is `committed` at all. A rule
     * that rejected the fee `type=2` while the order was still `committed` would make
     * `awaiting_payment` unreachable for every fee-bearing order.
     *
     * An order that became `paid` from `committed` is past this event (revision `1.18`). A fee request
     * that arrives then is accepted into the store by `AcceptedPaymentRequest.accept` and offered
     * here no more: it moves no state, and its receipt goes to `OrderMachine.recordFeeReceipt`.
     */
    public class PaymentRequestsReceived(

        /**
         * The `type=2`s accepted and stored for this order, one per payee (§8.6).
         *
         * The payees they name MUST equal the required set (§9.2, §11.2): a missing one, or a fee
         * request with the payment hash of the provider's (§8.6), leaves the order `committed`, and a
         * surplus one is refused — §8.6 and §8.3 both say a fee request
         * for an expected amount of `0` MUST be rejected, and §8.1 says every fee invoice for an
         * order proposed with no `fee` tag MUST be refused.
         */
        public val requests: Set<AcceptedPaymentRequest>,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * `kind:15` — the provider's release of the deliverable (§10.3).
     *
     * §11.2's trigger for `paid → released`: a `kind:15` from the provider whose `order` tag names
     * **this** order, carrying key and nonce, with `x`, `ox`, `size` and `file-type`
     * byte-identical to the commitment. The `order`-tag routing is §10.3's *binding* and belongs
     * to whatever holds the open orders; the four-operand identity check is
     * `DeliverableCommitment.checkReleaseIdentity`, and §10.3 says any mismatch in any of the
     * four MUST move the order to `disputed` — which is a legal `paid → disputed` pair of §11.2
     * reached by a trigger §10.3 states rather than §11.2's own row.
     *
     * The key and nonce are deliberately not here: this library does not decrypt, and holding
     * key material in a type with no use for it would put it one careless `toString` from a log
     * (§12 item 11).
     */
    public class DeliverableReleased internal constructor(

        /** §10.3's four values, already read out of the tags by whoever built this event. */
        public val release: DeliverableRelease,

        /** Whose key sealed it. §11.2: the provider's. */
        public val from: Party,

        override val createdAt: Long?,

        /**
         * §10.3's `["order", ...]` tag, when this event was built from a decoded `kind:15`, and
         * `null` when it was built from a bare [DeliverableRelease] that carried no tags.
         *
         * Carried for the reason [Proposal.order] is, one row of §11.2 later: an order that does
         * not know whose evidence this is cannot tell its own from somebody else's. §10.3's binding
         * is checked by `DeliverableReleaseMessage.asOrderEvent` against the [Order] it was handed
         * — but the *event* it returns is an ordinary value a caller may then offer to any order,
         * and one offered to a different order with the same commitment would otherwise record
         * [dev.eryalabs.nenya.delivery.DeliveryCheck.RELEASE_ORDER_BINDING] for a binding that was
         * checked against a different thread. So the id travels, and [OrderMachine] compares it
         * again ([TransitionRejection.RELEASE_FOR_ANOTHER_ORDER]).
         *
         * `null` is not a pass: it means the event carries no claim about which order it is for,
         * and such an event carries no [checksPerformed] either.
         */
        public val order: OrderId?,

        /**
         * The §10 obligations the code that built this event performed on the `kind:15` itself
         * (§17), which the order records as it enters `released`.
         *
         * **Not reachable from the published constructor**, for the reason
         * [DeliveryCommitted.checksPerformed] is not: a field asserting what was verified must not
         * be something a caller can simply assert. A caller holding a bare [DeliverableRelease] has
         * four typed values and no `order` tag, so nothing here can know whether §10.3's binding
         * was ever checked, and the published door says so by having no parameter for it.
         *
         * `DeliverableReleaseMessage.asOrderEvent` is the one path that fills it, with
         * [dev.eryalabs.nenya.delivery.DeliveryCheck.RELEASE_ORDER_BINDING]: it takes the [Order]
         * and makes both halves of that comparison, and it is the only way to build this event from
         * a decoded release.
         */
        public val checksPerformed: Set<DeliveryCheck>,
    ) : Rumor {

        /**
         * The published door: a bare [DeliverableRelease], no order id and **no** capability claim.
         *
         * Four typed values carry no `["order", ...]` tag, so there is nothing for §10.3's binding
         * to be about and nothing for this event to claim about it.
         */
        public constructor(
            release: DeliverableRelease,
            from: Party,
            createdAt: Long? = null,
        ) : this(release, from, createdAt, null, emptySet())

        init {
            requireNonNegativeCreatedAt(createdAt)
            requireDeclarable(checksPerformed, DECLARABLE_CHECKS, "a kind:15 release")
            if (order == null && checksPerformed.isNotEmpty()) {
                throw OrderStateException(
                    OrderStateRejection.UNBOUND_CAPABILITY_CLAIM,
                    "§10.3 binds a release to its order by its `order` tag, so an event carrying no " +
                        "order id cannot have had that binding checked against anything; §17 " +
                        "forbids reporting an unverified thing as verified",
                )
            }
        }

        public companion object {

            /**
             * The only §10 obligation a `kind:15` message plus an [Order] can discharge, and
             * therefore the only one this event may carry.
             *
             * Not [dev.eryalabs.nenya.delivery.DeliveryCheck.RELEASE_IDENTITY]: §10.3's comparison
             * is `DeliverableReleaseMessage.divergenceFrom`, a separate call the caller may not
             * have made, and that constant's own KDoc says evidence produced without it MUST NOT be
             * read as having performed it. Enforced in `init` for the reason
             * [DeliveryCommitted.DECLARABLE_CHECKS] is.
             */
            public val DECLARABLE_CHECKS: Set<DeliveryCheck> =
                readOnlySetOf(linkedSetOf(DeliveryCheck.RELEASE_ORDER_BINDING))
        }
    }

    /**
     * `kind:16` `type=6` — a private bid (§6.1). **Advances nothing, in any state, from any key.**
     *
     * §11.2 names it as one of two message classes that appear in no row of the table: it
     * precedes the existence of an order id, so there is no order for it to advance, and §7.4
     * says it is the only `type` that carries no `order` tag at all. An implementation MUST NOT
     * treat it as an acceptance, a cancellation, or evidence of anything.
     *
     * It is modelled here *because* it advances nothing. A vocabulary containing only events that
     * move an order cannot express the rule that these two do not.
     */
    public class PrivateBid(

        /** Whose key sealed it. §11.2: from any key, and it changes nothing. */
        public val from: Party,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * `kind:14` — free-text chat inside the order thread (§7.4).
     * **Advances nothing, in any state, from any key** (§11.2).
     *
     * §7.6 names it specifically: an implementation MUST NOT treat a chat message as acceptance.
     * It carries no terms and moves no state, which is also why §7.4 exempts it from the `order`
     * tag requirement and forbids deriving anything from that tag's presence or absence.
     */
    public class ChatMessage(

        /** Whose key sealed it. §11.2: from any key, and it changes nothing. */
        public val from: Party,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * `kind:16` `type=4` — GammaMarkets' shipping update. **Reserved; advances nothing.**
     *
     * §7.4: Nenya v1 MUST NOT emit `type=4` and MUST ignore it on read, and it advances no state
     * (§11.2). Modelled for the same reason as [PrivateBid]: a rule that a message class does
     * nothing needs that class to exist in order to be executable.
     */
    public class ShippingUpdate(

        /** Whose key sealed it. It changes nothing whoever sent it. */
        public val from: Party,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * `kind:16` `type=7` — a review statement (§19). **Advances nothing, in any state, from any
     * key** (§11.2).
     *
     * It carries the buyer's review key, salt and signed order statement, which only the provider's
     * review check reads. It is not an acceptance, a cancellation or evidence of anything, and it
     * is modelled here so that rule is executable.
     */
    public class ReviewStatement(

        /** Whose key sealed it. It changes nothing whoever sent it. */
        public val from: Party,

        override val createdAt: Long? = null,
    ) : Rumor {

        init {
            requireNonNegativeCreatedAt(createdAt)
        }
    }

    /**
     * The receipts (`kind:17`) this library has **verified for itself**, per §9.2.
     *
     * Local rather than a [Rumor] on purpose. A `kind:17` arrives over the wire, but what this
     * event carries is not the rumor: it is a `Settlement.Evidenced`, which cannot be constructed
     * except from a preimage whose SHA-256 this library computed and compared to the payment hash
     * (§9.1, §9.2 checks 2 and 3) **and** a BOLT-11 string it compared byte-identically against
     * the `type=2` it stored for the same order and payee (§9.2 check 1). A wallet's
     * `CLAIMS_SETTLED`, a counterparty's `status=paid` and a relay's acceptance are none of them
     * constructible into one, which is what makes `paid` unreachable from an assertion.
     *
     * Legal from `awaiting_payment`, and from `committed` while the fee's request has not come
     * (revision `1.18`): a payment to the provider that is verified ends that wait (§8.8, §11.2).
     *
     * ### Why the element type is `Settlement.Evidenced` and not `VerifiedPayment`
     *
     * A bare `VerifiedPayment` needs only a preimage and a hash the caller chose, so it says
     * nothing about *which invoice* was paid or *whose* it was. Two shapes followed from that and
     * both reached `paid`: a receipt for an invoice the buyer issued to itself, and a receipt
     * whose payee label had been swapped by the caller on the way in. Neither is expressible here
     * any more — the payee is the one the `kind:17`'s own `["payee", …]` tag carried, the invoice
     * is the one the store held, and `Settlement.Unverified` (§9.4's rail with no verification
     * rule) is structurally unable to appear in this set at all, which is §9.4 made structural
     * rather than checked.
     *
     * §17's honesty rule crosses this layer with the evidence: every settlement result says which
     * §9.2 checks produced it and which it did not perform — the invoice's **amount** (check 4)
     * above all — and [Order] carries **that** record forward rather than the `VerifiedPayment`'s,
     * so an order reports exactly the checks the evidence behind it actually passed. Honouring
     * §17 one layer down and dropping it one layer up is the same lie with an extra step.
     *
     * ### Verified is not sufficient: the checks must have been performed (decision B)
     *
     * This event carrying the provider's `Settlement.Evidenced` does not by itself mean the order
     * will advance. §9.2 requires **all** of its checks before a payment may be treated as made,
     * and `OrderMachine.receipts` refuses with
     * [TransitionRejection.PAYMENT_CHECKS_NOT_PERFORMED] when any check that applies to these
     * receipts was performed by nobody — naming which, on
     * [OrderOutcome.Refused.ChecksNotPerformed.missing]. All six checks are performed on the
     * `Settlement` path (§17 item 6), so that refusal answers a provider receipt put through a door
     * that skipped one and never a receipt every applicable check was performed on.
     */
    public class ReceiptsVerified(

        /**
         * The provider's verified receipt (§9.2, §11.2), and the fee recipient's if the caller has
         * it, each naming **this** order.
         *
         * Without the provider's the order stays where it is. The fee recipient's is not
         * waited for (revision `1.18`): offer the provider's alone as soon as it verifies, and give
         * the fee's to `OrderMachine.recordFeeReceipt`. One offered here is recorded when that
         * function would record it and left out when it would refuse it, and the order moves either
         * way. A provider receipt naming another order is refused before anything else is asked
         * ([TransitionRejection.RECEIPT_FOR_ANOTHER_ORDER]), and so is one whose sender was compared
         * with nobody, on an order that records no buyer
         * ([TransitionRejection.RECEIPT_SENDER_NOT_CHECKED]).
         */
        public val receipts: Set<Settlement.Evidenced>,
    ) : Local

    /**
     * The buyer's own §10.4 verification **succeeded** — both hashes computed here.
     *
     * §11.3 invariant 4: `settled` is reachable only after the buyer's own hash computation,
     * never on the provider's assertion. `DeliveryEvidence` is unforgeable through the published
     * API and cannot be obtained except by passing §10.4 step 1 and then step 3, in that order,
     * so this event is the invariant rather than a claim about it.
     */
    public class DeliveryVerified(

        /** The evidence, whose commitment is checked against the order's own (§10.3, §10.4). */
        public val evidence: DeliveryEvidence,
    ) : Local

    /**
     * The buyer's own §10.4 verification **failed**, at the step [failure] names.
     *
     * §11.2's `released → disputed` row. Local, because §10.4 is the buyer's own computation:
     * nothing a counterparty says can produce this event, and nothing a counterparty says can
     * prevent it.
     */
    public class DeliveryRefused(

        /** Which of §10.4's three steps failed. */
        public val failure: DeliveryFailure,
    ) : Local

    /**
     * This implementation re-read its injected clock (§4.6).
     *
     * The one event behind every deadline row of §11.2, and it carries **no time**: the time comes
     * from the `NenyaClock` injected into [OrderMachine], never from a parameter and never from
     * an ambient source. That is the whole of §4.6 made structural — a counterparty's `created_at`
     * cannot reach a deadline comparison because there is no parameter for it to arrive on.
     *
     * Which transition it produces depends on the state and on which deadline the terms carry:
     * `→ expired` before `paid` when the proposal's `expiration` has passed, and `paid → disputed`
     * when `deliver_by` has. §11.2 is explicit that these are two distinct terms and that §7.5
     * keeps them from inverting.
     */
    public data object ClockChecked : Local

    /**
     * This client's own user or its own policy declares the order disputed — a **non-wire** event.
     *
     * §11.2 states `committed → disputed` and `awaiting_payment → disputed` as legal and names no
     * trigger for either: both rows say "as above", and `disputed` makes its first appearance in
     * the `committed` row, so there is nothing above for it to resolve to. That gap is recorded
     * here rather than filled with a `type=3` `status=disputed`, which §11.3 invariant 5 forbids —
     * a counterparty-asserted dispute driving an order to a terminal state is precisely the bug
     * that reading would ship, and it would ship green under an invariant-5 test exercising only
     * `paid` and `settled`.
     *
     * Legal from `committed` and `awaiting_payment` only. The two later `→ disputed` edges have
     * triggers the specification does name — the release deadline (§11.2) and §10.3's and §10.4's
     * failures — so they are reached by [ClockChecked], [DeliverableReleased] and
     * [DeliveryRefused], not by this.
     */
    public data object LocallyDisputed : Local
}

/**
 * §17's one prohibition, made structural on the two events that carry a capability claim: an event
 * may assert only the checks its **own message** could have discharged.
 *
 * The `internal` primary constructors already keep a Kotlin caller out; this is the cap that holds
 * regardless — a `type=5` cannot establish that the blob decrypted, and no path through this
 * library may say it did. Checked rather than documented, because a record of what was verified
 * that a caller can write is not a record.
 */
private fun requireDeclarable(
    claimed: Set<DeliveryCheck>,
    declarable: Set<DeliveryCheck>,
    what: String,
) {
    val overclaimed = claimed - declarable
    if (overclaimed.isNotEmpty()) {
        throw OrderStateException(
            OrderStateRejection.UNDECLARABLE_CHECK,
            "$what can discharge only $declarable, and this event claims ${overclaimed.size} " +
                "obligation(s) it could not have: $overclaimed. §17 forbids reporting an " +
                "unverified thing as verified",
        )
    }
}

/**
 * §4.3's timestamp rule, applied to a rumor's [OrderEvent.Rumor.createdAt]: unix seconds, never
 * negative.
 *
 * `WireEvent` already refuses a negative `created_at`, so a value that reaches here negative was
 * not read off the wire — it was made up by the caller, and is refused rather than carried.
 */
private fun requireNonNegativeCreatedAt(createdAt: Long?) {
    if (createdAt != null && createdAt < 0L) {
        throw OrderStateException(
            OrderStateRejection.NEGATIVE_TIMESTAMP,
            "§4.3 fixes a timestamp as a non-negative integer of unix seconds, and a rumor's " +
                "created_at is one",
        )
    }
}
