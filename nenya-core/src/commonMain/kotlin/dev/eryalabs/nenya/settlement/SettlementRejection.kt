package dev.eryalabs.nenya.settlement

import dev.eryalabs.nenya.channel.ChannelTags
import dev.eryalabs.nenya.channel.ChannelVocabulary
import dev.eryalabs.nenya.collections.readOnlySetOf
import dev.eryalabs.nenya.payment.PaymentRejection
import dev.eryalabs.nenya.tag.TagRejection

/**
 * Why a §8.6 payment request, or a §9.2 receipt checked against the store, was refused.
 *
 * The reason is part of the API and not merely diagnostic text, following the convention every
 * other package in this library already uses — `MoneyRejection`, `PaymentRejection`,
 * `DeliveryRejection`, `SeamRejection`, `OrderStateRejection`, `WireRejection`, `TagRejection`,
 * `ListingRejection`, `BidRejection`, `ChannelRejection`. Tests assert on these constants rather
 * than on wording.
 *
 * Several exist because §9.2 check 1 and §9.3 give a *reason* and not merely a verdict, and an
 * implementer who collapses them tells the user something false. The three sharpest are
 * [NO_STORED_REQUEST], [INVOICE_NOT_IDENTICAL] and [INVOICE_UPPERCASE_NOT_PERMITTED]: check 1
 * names all three situations separately, and a caller told "mismatch" when nothing was ever
 * stored goes looking for a wrong invoice that does not exist.
 */
public enum class SettlementRejection {

    /**
     * §8.6's decoder was handed a rumor that is not a `kind:16` `type=2`.
     *
     * The caller's mistake rather than the peer's, and its own constant for the reason
     * `ChannelRejection.NOT_A_PROPOSAL` has one: a `type=3` is a perfectly well-formed message
     * this entry point has nothing to say about, and reporting it as malformed would send a
     * reader looking for a bug in the sender's implementation.
     */
    NOT_A_PAYMENT_REQUEST,

    /** §9.2's decoder was handed a rumor that is not a `kind:17`. See [NOT_A_PAYMENT_REQUEST]. */
    NOT_A_RECEIPT,

    /**
     * §8.4's second point is "the acceptance (`type=3`, `status=accepted`)" and the `type=3` handed
     * to it announces something else.
     *
     * Its own constant for the reason [NOT_A_RECEIPT] has one. A `["status", "cancelled"]` is a
     * well-formed message about this order — §11.2 accepts a cancellation from either party before
     * `paid` — and §7.6 requires the four terms be repeated on an **acceptance** and on nothing
     * else, so reading one as §8.4 point 2 would compare terms §7.6 never asked for and report a
     * terms mismatch where there was a cancellation.
     */
    NOT_AN_ACCEPTANCE,

    /**
     * An entry point for §8.4's `payee=fee` point was handed a `payee=provider` message.
     *
     * The caller's mistake rather than the peer's, and distinct from every §8.4 divergence below:
     * §8.4 makes the `fee` tag OPTIONAL on both provider messages and MUST NOT be required there,
     * so a provider request or receipt carrying no `fee` tag is entirely conformant. Refusing one
     * *as a terms mismatch* would be the over-strict direction §8.4 names, which breaks conformant
     * peers while looking correct.
     */
    PAYEE_IS_NOT_FEE,

    /**
     * §8.6 or §9.2 marks a tag MUST on this message and the event carries no readable one.
     * See [SettlementException.tag].
     */
    MISSING_REQUIRED_TAG,

    /**
     * A second `payment` or `payee` tag.
     *
     * §5.3's table contains neither — they are §8.6's, as `order` and `type` are §7.4's — so
     * §4.3's duplicate rule, stated over "any tag **this document** marks with cardinality `1` or
     * `0–1`", does not literally reach them and neither the tag codec nor the channel codec checks
     * them. §8.6 states the cardinality itself, in its own words: a `type=2` "MUST carry exactly
     * one `["payment", "lightning", "<bolt11>"]` tag", and it names exactly one payee role. §4.3's
     * rationale reaches them unchanged and is at its sharpest here — two implementations resolving
     * two `payment` tags by first and by last disagree about which invoice an order was settled
     * against, which is the one comparison §9.2 check 1 exists to make.
     */
    DUPLICATE_TAG,

    /**
     * A `payment` or `payee` tag with the wrong number of elements for the message it is on.
     *
     * §8.6 prints the request's `payment` tag with three elements and §9.2 prints the receipt's
     * with four — `["payment", "<medium>", "<medium-reference>", "<proof>"]` — because a request
     * carries no proof and a receipt is nothing without one. The payee tag has two legal arities
     * and §8.6 pins each to its role: two elements for `provider`, three for `fee`, the third
     * being the fee recipient's pubkey.
     */
    WRONG_ARITY,

    /**
     * §8.6: a `type=2` payment request MUST carry exactly one
     * `["payment", "lightning", "<bolt11>"]` tag.
     *
     * Distinct from [UNKNOWN_PAYEE_ROLE] and from the §9.4 treatment a *receipt* gets, and that
     * asymmetry is the point: §9.4 says a `bitcoin` or `ecash` receipt MAY be parsed and simply
     * evidences nothing, while §8.6 makes the medium of a *request* a MUST. Conflating the two is
     * how a codec either refuses a conformant receipt or stores a request it can never verify.
     */
    MEDIUM_NOT_LIGHTNING,

    /**
     * A `payee` token that is neither of §8.6's two roles.
     *
     * Not mapped onto the nearest known one: §8.6 gives two roles and there is no third, so a
     * request naming one is a message this implementation does not understand rather than a
     * provider invoice with a typo. Same reading §7.4 requires for an unknown `type` and §11.1 for
     * an unknown `status`.
     */
    UNKNOWN_PAYEE_ROLE,

    /** A `["payee", "fee", …]` third element that is not 64 hex characters (§4.3, §8.6). */
    MALFORMED_PAYEE_RECIPIENT,

    /**
     * A payment request for a payee whose expected amount is `0`, which §8.3 and §8.6 say may not
     * exist at all.
     *
     * §8.6: "When that amount is `0`, **no fee payment request exists at all** and any that
     * arrives MUST be rejected (§8.3)." §18's zero-fee probe is the mirror of this on the *receipt*
     * side; this is the request side, where an implementation that accepts one strands the order —
     * it now holds an invoice for a payee no receipt may ever be required from.
     *
     * The same clause reaches a zero **price**, by §9.2's generic "expected amount is non-zero"
     * wording rather than as a case of its own, and the answer is read out of
     * `Payee.requiredPayees` rather than re-derived here.
     */
    PAYEE_NOT_REQUIRED,

    /**
     * A `type=2` offered against an [dev.eryalabs.nenya.channel.Acceptance.Accepted] for a
     * **different** order.
     *
     * Every other refusal [AcceptedPaymentRequest.accept] makes is derived from that acceptance —
     * the provider's key, the expected amount, the fee term's recipient — so a request judged
     * against another order's acceptance would be checked against a provider, a price and a fee
     * nobody signed for it, and every one of those checks would report itself performed. Refused
     * first and by name for that reason, rather than being left to fail confusingly at whichever
     * of the derived checks happened to notice.
     *
     * The caller's mistake rather than the peer's, and its own constant for the reason
     * [NOT_A_PAYMENT_REQUEST] has one:
     * [dev.eryalabs.nenya.channel.ChannelRejection.DIFFERENT_ORDER] is this refusal's counterpart
     * one message earlier.
     */
    REQUEST_FOR_ANOTHER_ORDER,

    /**
     * §8.6 (revision `1.5`): a `payee=provider` `type=2` that did not arrive sealed by the
     * provider's key — "the same key the acceptance for that order was checked against (§7.6,
     * §11.2)".
     *
     * The provider-side counterpart of [FEE_SEAL_NOT_RECIPIENT], and it is kept apart from it for
     * the reason the whole enum exists: the two name different keys and send a reader to different
     * places. §8.7's operand is the recipient in the signed fee term, and this one's is the key
     * the acceptance was checked against — which is why this refusal cannot be made without an
     * `Acceptance.Accepted` and why `accept` takes one.
     *
     * Gap G1c, closed: the standard shape of the attack is the **buyer's** own key, reached by a
     * buyer that also sealed the acceptance. Both halves are needed —
     * [dev.eryalabs.nenya.channel.ChannelRejection.ACCEPTANCE_NOT_FROM_PROVIDER] stops the
     * acceptance, and this stops a request offered against an honest acceptance by anyone else.
     */
    PROVIDER_REQUEST_NOT_FROM_PROVIDER,

    /**
     * §8.6 (revision `1.5`): a second `type=2` for an `(order, payee)` pair one has already been
     * accepted for. The first record is left exactly as it was.
     *
     * §9.2 check 1 compares a receipt against *the* stored payment request, and a replacement
     * re-points that comparison after the fact: whoever can get a second request accepted can aim
     * the order's payment evidence at an invoice of their choosing, including after the buyer has
     * paid the first. Before revision `1.5` this library documented the opposite — a second request
     * replaced the first, silently — which is gap G1d.
     *
     * It refuses one flow that looks conformant, and saying so is the point rather than a caveat: a
     * provider re-sending its own invoice, because the first went unanswered, is refused too. §8.6
     * states why — an invoice that expires unpaid is not re-issued inside the order.
     */
    REQUEST_ALREADY_STORED,

    /**
     * §8.6 (revisions `1.5` and `1.18`): a `type=2` whose invoice has the **payment hash** of one
     * already accepted for a **different** payee on the same order. The record held is left untouched.
     *
     * The fee recipient's request is the one refused, whichever of the two came first, so this answers
     * a fee request that repeats the provider's hash. A provider's request is refused with it in two
     * cases only: the order holds a receipt for the fee request, or the store did not drop that
     * request ([PaymentRequestStore.remove]).
     *
     * §8.6's non-custodial rule, enforced at the moment of storage rather than at settlement: one
     * invoice presented as both payees' bills is a combined invoice with extra steps, and whoever
     * is paid holds `price_msat + fee_msat` and owes somebody the difference. Keying the store by
     * `(order, payee)` makes the two records two records; it does not, on its own, make them two
     * *invoices*.
     *
     * Decision I as amended, from the test program's own run: the app issued one combined bill and
     * had both the provider and itself send it, and the library stored it twice without comment —
     * catching the trick only when the two payment proofs arrived, which is after the buyer has
     * paid. Revision `1.18` compares the payment hash rather than the string: two different invoices
     * can commit to one payment, and a buyer that paid the first could then never pay the second.
     */
    INVOICE_STORED_FOR_OTHER_PAYEE,

    /**
     * A BOLT-11 reference carrying an uppercase character (§4.3, Appendix C).
     *
     * Appendix C: an invoice is "all of it lowercase; a mixed-case invoice is invalid", and §4.3
     * names the BOLT-11 string as one of exactly two values where no normalisation of any kind is
     * permitted. Its own constant rather than [INVOICE_MALFORMED] for the reason
     * `PaymentRejection.UPPERCASE_NOT_PERMITTED` has one: the string *is* hex-ish and well formed,
     * and a caller told "malformed" would go looking for the wrong bug in its own encoder.
     */
    INVOICE_UPPERCASE_NOT_PERMITTED,

    /**
     * §9.3: a static Lightning address — an `lud16` `name@example.com` or an `lnurl1…` string —
     * offered where §8.6 requires a BOLT-11 invoice.
     *
     * Its own constant and never [INVOICE_MALFORMED], because §9.3 refuses these for a reason that
     * is not about their syntax: "A reused address links every order the user has ever settled,
     * and an LNURL fetch discloses the payer's IP to the recipient's server." A peer sending one is
     * conformant with GammaMarkets and not with Nenya, and telling it its invoice is malformed
     * sends it to fix the wrong thing.
     */
    INVOICE_STATIC_ADDRESS,

    /**
     * A BOLT-11 reference that does not have the shape Appendix C describes: no `ln` prefix and
     * network, no `1` separator, a data part carrying a character outside the bech32 set, or a data
     * part too short to hold Appendix C's 7-character timestamp and 104-character signature.
     *
     * **This is a recogniser's answer and not a parser's.** See [Bolt11Reference] for what is and
     * is not checked, and in particular for the bech32 checksum that is not.
     */
    INVOICE_MALFORMED,

    // ---------------------------------------------------------------------------------------
    // Appendix C's parser — [Bolt11Invoice.parse]. Every constant below is one that parse can
    // actually produce; a rejection the recogniser makes first has no duplicate here, which is
    // why there is no NO_SEPARATOR and no DATA_TOO_SHORT.
    // ---------------------------------------------------------------------------------------

    /**
     * Appendix C: an implementation that skips the signature "MUST still parse past it correctly
     * and MUST verify the bech32 checksum", and this reference's checksum does not check out.
     *
     * The rejection that makes every other one below meaningful, and it is checked **first**. Two of
     * the vendored document's invalid examples fail more than one rule at once — its bad-checksum
     * example also carries no payment secret — so a control asserting only "rejected" would pass
     * with the checksum check deleted entirely. That is why the tests name the reason and not merely
     * the refusal.
     */
    CHECKSUM_INVALID,

    /**
     * A human-readable part the recogniser's `ln[a-z]+([0-9]+[munp]?)?` pattern admits and BOLT-11
     * forbids: an amount with a leading zero, or an amount of zero.
     *
     * BOLT-11 requires a present amount to be "a positive decimal integer with no leading zeroes".
     * The recogniser's pattern cannot express that, so it is the parser's. Distinct from
     * [INVOICE_MALFORMED], which is the recogniser's answer for a shape that is not Appendix C's at
     * all — including an unknown multiplier letter, which therefore never reaches this constant.
     */
    HRP_INVALID,

    /**
     * A `p`-multiplier amount that is not a multiple of ten — a fraction of a millisatoshi.
     *
     * Appendix C: "A `p` amount MUST be a multiple of 10, because msat is the smallest representable
     * unit; an invoice violating that is invalid." Its own constant rather than
     * [AMOUNT_OUT_OF_RANGE] for the reason `MoneyRejection.SUB_MILLISATOSHI` has one: the figure
     * parsed fine and is nowhere near a bound, it simply cannot be represented — and §4.4 requires
     * that fail loudly rather than be rounded.
     */
    AMOUNT_SUB_MSAT,

    /**
     * An amount above §4.4's bitcoin supply cap, or one whose figure is too large to read at all.
     *
     * The two are one constant on purpose: a figure that overflows a 64-bit reader is, at every
     * multiplier Appendix C defines, already above supply — so reporting "malformed" for it would
     * name the wrong fix. The product is computed through `Msat`'s checked arithmetic and bounded
     * before the multiply, never after, because after is too late (§8.3).
     */
    AMOUNT_OUT_OF_RANGE,

    /**
     * A tagged field whose declared `data_length` runs past the start of the signature.
     *
     * Skipping it is not available: Appendix C's "Unknown tagged fields MUST be skipped by length"
     * is what makes the rest of the data part readable, and a length that runs off the end is the
     * one case where following it would read the signature as field data. Kept apart from every
     * *wrong-length* rule below, which is the opposite situation: a field whose length is
     * well-formed but not the one its type calls for is skipped, not refused.
     */
    FIELD_TRUNCATED,

    /**
     * No `p` tagged field of the correct length — so §9.2 check 3 has no operand.
     *
     * Still a MUST after revision `1.4` relaxed Appendix C's wrong-length rule, and saying so is the
     * point: what changed is that a wrong-length `p` is skipped rather than rejecting the invoice,
     * and an invoice left with no correct-length `p` at all is refused exactly as before.
     */
    PAYMENT_HASH_MISSING,

    /**
     * A **second** `p` tagged field of the correct length.
     *
     * Also still a MUST, and the other half of the same rule. §4.3's reasoning applies unchanged:
     * "first wins" and "last wins" are both defensible, which is exactly the problem — two readers
     * would then disagree about which payment settles the order, and §9.2 check 3 compares against
     * *the* payment hash of the stored invoice.
     */
    PAYMENT_HASH_DUPLICATED,

    /**
     * A second `x` (expiry) tagged field.
     *
     * §9.2 check 5 measures one deadline. Two candidates for it are refused rather than resolved,
     * for the reason [PAYMENT_HASH_DUPLICATED] gives. Note the asymmetry with `c` and `9`, which are
     * repeated by BOLT-11's own first-wins reader rule and which no Nenya check reads: nothing this
     * library decides turns on either, so there is no disagreement for a duplicate to cause.
     */
    EXPIRY_DUPLICATED,

    /**
     * An `x` or `c` field whose **value** is 2^64 seconds or more.
     *
     * The bound is on the value and never on the field's width: a 13-group field holding 2^64 − 1
     * parses (saturated at `Long.MAX_VALUE`, which for check 5 reads as an expiry that never runs
     * out), and a wide field of leading zeros holding a small number parses as that number.
     */
    EXPIRY_OUT_OF_RANGE,

    /**
     * No `s` (payment secret) tagged field of the correct length.
     *
     * **This refuses an invoice Appendix C's older text accepted**, and it is named in revision
     * `1.4`'s compatibility paragraph rather than left to be discovered. BOLT-11 requires the field
     * and every deployed wallet refuses an invoice without one — the vendored document lists such an
     * invoice among its *invalid* examples — so an implementation that accepted one would store an
     * invoice no wallet would pay.
     */
    PAYMENT_SECRET_MISSING,

    /**
     * Not exactly one of `d` (a short description) and `h` (a description hash).
     *
     * BOLT-11 requires exactly one. With both, the two say different things about what is being paid
     * for and no reader can tell which the issuer meant; with neither, the invoice says nothing at
     * all about it. A wrong-length `h` is not one of them — it is skipped as unknown — so an invoice
     * carrying a `d` and two malformed `h` fields, which the vendored valid example 14 is, satisfies
     * this rule with exactly one.
     */
    DESCRIPTION_NOT_EXACTLY_ONE,

    /**
     * The `<proof>` element of a `lightning` receipt is not §9.2 check 2's lowercase 32-byte hex.
     *
     * The precise reason is **not** lost: it is the [PaymentRejection] on the `cause`, which is the
     * `PaymentException` T3's `Preimage.ofHex` threw — [PaymentRejection.UPPERCASE_NOT_PERMITTED]
     * for an `A`–`F`, [PaymentRejection.WRONG_LENGTH] for §18's 31- and 33-byte controls,
     * [PaymentRejection.NOT_HEX] for anything else.
     */
    PREIMAGE_MALFORMED,

    /**
     * The injected [dev.eryalabs.nenya.seam.NenyaClock] answered `Unavailable`, so the moment of
     * acceptance §9.2 check 5 and §17 item 6 require cannot be recorded — and the request is
     * therefore **not accepted at all**.
     *
     * Not a default of "now", which this library has no way to read, and not a stored `null`,
     * which would leave check 5 permanently unperformable against a request that looks stored. §4.6
     * makes the injected clock authoritative for every deadline; a library that invented one here
     * would be recording a time the client never chose against an invoice it will later be asked to
     * judge.
     */
    CLOCK_UNAVAILABLE,

    /**
     * The injected clock reported a time before 1970.
     *
     * §4.3 fixes every timestamp as a non-negative integer, so a clock answering before the epoch
     * is not reporting an unusual time — it is broken, and no acceptance moment can honestly be
     * recorded from it. The same reading, and the same fail-closed answer, as
     * `TransitionRejection.CLOCK_READING_BEFORE_EPOCH` and `ListingActivity.CANNOT_SAY`.
     */
    CLOCK_BEFORE_EPOCH,

    /**
     * §9.2 check 1, second half: "If no such payment request was received and stored, the receipt
     * MUST be rejected."
     *
     * Its own constant, and check 1 names it separately from a mismatch for a reason a caller acts
     * on: told "mismatch" it looks for a wrong invoice; told this, it looks for a `type=2` its
     * store never saw — a receipt for an order nobody asked it to pay.
     */
    NO_STORED_REQUEST,

    /**
     * §9.2 check 1, first half: the BOLT-11 string in the receipt is not **byte-identical** to the
     * stored one. "No normalisation, no case folding, no re-encoding, no bech32 round-trip."
     */
    INVOICE_NOT_IDENTICAL,

    /**
     * §9.2 check 4: the stored invoice names no amount at all — BOLT-11's "any amount" form.
     *
     * "A zero-amount ("any amount") invoice MUST be rejected", and it is rejected *as* an
     * any-amount invoice rather than as a mismatch. The two are different facts about the issuer
     * and send a reader to different places: a mismatch is an invoice for the wrong figure, and
     * this is an invoice that names no figure and would let the payer choose one — which is the
     * shape a payee cannot be held to and the buyer cannot be protected by.
     *
     * **Not** [AMOUNT_OUT_OF_RANGE] and not [HRP_INVALID]: both of those are Appendix C's parser
     * refusing a human-readable part, and an any-amount invoice is perfectly well-formed BOLT-11.
     * What refuses it is §9.2's comparison against an amount the parser has never been told.
     */
    INVOICE_AMOUNT_MISSING,

    /**
     * §9.2 check 4: the stored invoice's amount is not the expected amount for its payee —
     * `price_msat` for `provider`, §8.3's `fee_msat` for `fee`.
     *
     * **In either direction**, and that is worth stating because only one of the two is the attack
     * anyone pictures. An invoice for ten times `price_msat` is the provider overcharging; an
     * invoice for less is an invoice that settles an order for a figure the terms never named, and
     * a payee who accepted it has evidence of a payment that does not discharge the order. §9.2
     * says the amount MUST *equal* the expected one, so there is no lenient side to be generous on.
     *
     * The comparison is against the amount read out of the **stored** invoice and never the
     * receipt's copy: check 1 has just made the two byte-identical, and reading the receipt's would
     * make this check depend on a string a counterparty sent rather than on the one this library
     * accepted.
     */
    INVOICE_AMOUNT_MISMATCH,

    /**
     * §9.2 check 5: the stored invoice's `timestamp + expiry` was already in the past when the
     * invoice was accepted.
     *
     * Measured against the clock reading persisted at acceptance
     * ([AcceptedPaymentRequest.acceptedAt]) and deliberately **not** against the clock at
     * verification: §9.2 says so in as many words — "an invoice that was live when the buyer paid
     * it does not become unpaid because it has since expired." A check that re-read the clock here
     * would expire every honest receipt that arrived late, which is the failure mode this
     * constant's own tests pin with a receipt verified years after acceptance.
     */
    INVOICE_EXPIRED,

    /**
     * A `fee` tag that is not §8.1's shape at all: another tag's name, an arity §8.1 does not give,
     * or a recipient element that is not §4.3's 64-character hex.
     *
     * A refusal about the **operand** of §8.4's comparison rather than about the comparison, and
     * kept apart from [FEE_TERM_MISMATCH] for the reason that runs through this whole enum: a
     * caller told "terms mismatch" tells its user the counterparty re-quoted the fee, and a caller
     * told this looks at the tag it handed in.
     *
     * §8.1's bps-to-arity correspondence is deliberately **not** checked here, and the omission is
     * load-bearing rather than an oversight. §8.1 names a three-element `["fee", "0", "<pubkey>"]`
     * and a two-element `["fee", "250"]` as malformed, and T9's tag codec refuses both on read, so
     * neither reaches this package through a decoded message. Through [FeeTermSighting.of] one
     * can, and it must be **comparable**: `["fee", "0", X]` against a signed `["fee", "0"]` is
     * precisely somebody adding a fee recipient to a signed zero-fee term, which §8.4 calls a
     * divergence. Refusing it as malformed here would report a syntax error where a term was
     * substituted.
     */
    MALFORMED_FEE_TERM,

    /**
     * A §8.4 point that MUST already exist by the time this message is judged was not among the
     * ones handed in.
     *
     * The failure this exists for is the one that makes a check-6 result a lie rather than a
     * refusal. §8.4 names the fee term as REQUIRED on four points and the order is a message
     * order: a fee `type=2` cannot exist before the proposal and the acceptance that signed the
     * term it charges, and a fee `kind:17` cannot exist before the `type=2` it settles. A caller
     * that handed in none of them would have the message under test compared only against
     * **itself** — which always agrees, and which lets a stranger who names themselves in both
     * their own `payee` tag and their own `fee` tag satisfy §8.7 out of a term nobody signed. So
     * the sequence is refused rather than compared, and no `Settlement` claiming
     * `PaymentCheck.FEE_TERM_MATCH` is produced for it.
     *
     * Distinct from [FEE_TERM_NOT_COMPARABLE], which is the emptier case and a different mistake:
     * that one is a comparison with fewer than two points, this one is a comparison with points
     * enough and without the signed term among them.
     */
    FEE_TERM_POINT_MISSING,

    /**
     * §8.4's comparison has fewer than two points left to compare.
     *
     * §8.4 is a statement about a pair appearing at **several** places, so there is no answer over
     * a sequence with nothing to compare against — and the answer an implementation reaches for is
     * "consistent", which reports a fee term as agreed on the strength of having seen it once.
     * That vacuous `true` is the failure this constant exists to make loud rather than silent, and
     * a single point is the same vacuity with a point attached to it: a term compared against
     * itself always agrees.
     *
     * Reachable three ways: an empty sequence; a sequence of §8.4 OPTIONAL points that all carried
     * no `fee` tag, which are dropped rather than compared because §8.4 says an implementation
     * MUST NOT require one there; and a sequence that reduces to one point.
     */
    FEE_TERM_NOT_COMPARABLE,

    /**
     * §8.4: the `(bps, recipient)` pair is not byte-identical at every point it appears.
     *
     * The message is refused and changes no state of the order; before the provider is paid the user
     * may cancel. It "MUST be surfaced to the user as a terms mismatch, not as a transient error", and
     * an implementation "MUST NOT 'take the newest', 'take the smaller', or renegotiate silently."
     * The point and the side that diverged travel on [SettlementException.feeTermDivergence], because
     * a caller that cannot say which point diverged cannot tell its user whether the fee was re-quoted
     * or the recipient substituted.
     */
    FEE_TERM_MISMATCH,

    /**
     * §8.7: a fee invoice that did not arrive sealed by the fee recipient's own key.
     *
     * "A `type=2` payment request with `["payee", "fee", ...]` MUST arrive in a gift wrap whose
     * seal (`kind:13`) `pubkey` equals the fee-recipient pubkey named in the signed fee term. A fee
     * invoice forwarded by the provider, or arriving from any other key, MUST be rejected."
     *
     * Deliberately **not** [MALFORMED_PAYEE_RECIPIENT] and not [MISSING_REQUIRED_TAG], and those
     * are the two an implementer conflates it with: the `payee` tag here is present, well formed
     * and names the right recipient — what is wrong is who sealed the message, which is a fact
     * about the transport and not about the tag. A peer told its `payee` tag is malformed goes and
     * fixes a tag that was correct.
     */
    FEE_SEAL_NOT_RECIPIENT,

    /**
     * §9.2: a `kind:17` receipt whose seal is not the order's buyer's (revision `1.18`).
     *
     * The payee makes its own preimage, so it can write a receipt for its own invoice that passes
     * every numbered check. What it cannot do is seal one as the buyer. Raised by
     * [Settlement.verify] when the caller names the buyer, by [Settlement.verifyFeeReceipt] against
     * [dev.eryalabs.nenya.order.Order.buyer], and by [PaymentWriter.release] when the receipt was
     * not sealed by the party the release is addressed to.
     */
    RECEIPT_NOT_FROM_BUYER,

    /**
     * §9.2 check 6: a `payee=fee` **receipt** presented while the order is in a state other than
     * `awaiting_payment`, `paid`, `released` and `settled`.
     *
     * The distinction §8.5 calls load-bearing, and the half that bites is the receipt: the fee
     * **payment request** is accepted as part of `committed → awaiting_payment`, or once the order
     * became `paid` without it, and is not refused here or anywhere. "A rule that rejected the fee
     * `type=2` while the order was still `committed` would therefore make `awaiting_payment`
     * unreachable for every fee-bearing order, and would make NENYA-1's own worked order (Appendix A,
     * step 6, in the companion) illegal." §11.3 invariant 2 is the direct test of the pairing.
     *
     * Until revision `1.18` the state had to be `awaiting_payment` itself, and the constant is named
     * for that. The order no longer waits for the fee receipt (§9.2), so one that arrives once the
     * order is `paid` or later is verified like any other. `cancelled`, `expired` and `disputed` are
     * still refused.
     */
    FEE_RECEIPT_STATE_NOT_AWAITING_PAYMENT,

    /**
     * An `order` value this codec could not read as §7.4's 32-byte id.
     *
     * Cannot fire on a rumor T13 already decoded — it reads the `order` tag through T5's codec —
     * and is mapped rather than dropped, so a loosening of §7.4's rule there cannot fall through
     * to a wrong reason here.
     */
    ORDER_ID_MALFORMED,

    /**
     * §5.3's Encoding column refused a value this package read through the tag layer.
     *
     * The precise §5.3 reason is the [TagRejection] on the `cause`, which is the `TagException` the
     * tag codec threw.
     */
    MALFORMED_TAG,

    /**
     * §9.4's unrecognised `<medium>` sink has no wire form, so [PaymentWriter] cannot emit one.
     *
     * `PaymentMedium.UNKNOWN` carries a `null` token on purpose: §9.4 makes it the required
     * *treatment* of a rail this implementation has never heard of — "parsed", and evidencing
     * nothing — rather than a rail of its own. A writer handed it has been asked to put a medium on
     * the wire that NENYA-1 does not name, and emitting a sentinel would republish an invented rail
     * as though this implementation had defined one.
     *
     * Its own constant rather than [MEDIUM_NOT_LIGHTNING], and the two are genuinely different
     * questions. That one is §8.6's: `bitcoin` and `ecash` are real rails a conformant peer may
     * name on a *receipt*, and refusing them on a *request* is a rule about which rail an invoice
     * may arrive on. This one is about a token that names no rail at all, and it is refused on both
     * messages.
     *
     * Raised only by [PaymentWriter]: no decoder can reach it, because `PaymentMedium.of` answers
     * `UNKNOWN` precisely so that reading one is possible.
     */
    UNKNOWN_MEDIUM_IS_NOT_EMITTABLE,

    // ---------------------------------------------------------------------------------------
    // §10.3's release, gated on payment evidence — [PaymentWriter.release]. T65. Each is the
    // caller's mistake rather than a peer's, and each is raised before any tag is written.
    // ---------------------------------------------------------------------------------------

    /**
     * §10.3: the release is sent "once the payment evidence §9.2 requires for a release has
     * verified", and the payment handed in is not [Settlement.Evidenced].
     *
     * §9.4's `Unverified` is the one other answer a `Settlement` can be: a `bitcoin` or `ecash`
     * receipt, which §9.4 says MUST be treated as unverified and MUST NOT advance state. Releasing
     * the decryption key on one would hand over the deliverable for a payment this library reports
     * as evidencing nothing.
     */
    RELEASE_WITHOUT_EVIDENCE,

    /**
     * The evidence handed in is the **fee recipient's** payment, not the provider's.
     *
     * §8.6's two payments are separate, and the provider's own is the one it is owed `price_msat`
     * for. A fee receipt proves the buyer paid somebody else; it says nothing about the provider's
     * invoice.
     */
    RELEASE_NOT_PROVIDER_PAYMENT,

    /**
     * The evidence names one order and the commitment another.
     *
     * §10.3 binds a release to its order by the `order` tag, and the release's `order` is read off
     * the commitment. Evidence for another order would release this order's deliverable on the
     * strength of a payment made for something else. Kept apart from
     * [dev.eryalabs.nenya.channel.ChannelRejection.RELEASE_FOR_ANOTHER_ORDER], which is the buyer's
     * refusal of a release that arrived; this one stops the release being written.
     */
    RELEASE_FOR_ANOTHER_ORDER,

    /**
     * The commitment handed in was not sealed by the key this release is being written under.
     *
     * §10.1's commitment is the provider's, and the release repeats its four values (§10.3). A
     * commitment some other key sealed — the buyer's, a stranger's — is not this author's promise
     * about its own file, so copying its `x`, `ox`, `m` and `size` would publish another party's
     * values under this author's key.
     */
    RELEASE_OF_ANOTHER_COMMITMENT,

    /**
     * The payment request behind the evidence was not sealed by the release's author (§10.3).
     *
     * A provider releases on a payment of its **own** request. A request the buyer sealed itself
     * carries an invoice the buyer can pay to itself, so a receipt for it verifies and pays the
     * provider nothing.
     */
    RELEASE_REQUEST_NOT_OWN;

    public companion object {

        /**
         * Every reason [Bolt11Invoice.parse] can produce, and no other.
         *
         * Published for two reasons. A caller that wants to tell "this invoice does not decode" from
         * "this receipt does not match the store" branches on membership here rather than on eleven
         * separate constants. And the tests enumerate **this set** rather than a list of their own,
         * so a constant added to the parser without a control that produces it turns them red — a
         * rejection nothing can reach, and a rejection nothing tests, are both defects the parser's
         * own test file is required to catch.
         *
         * Exactly the constants above this line's own block, and deliberately **not**
         * [INVOICE_MALFORMED], [INVOICE_UPPERCASE_NOT_PERMITTED] or [INVOICE_STATIC_ADDRESS]: those
         * three are `Bolt11Reference.recognise`'s, reported before any [Bolt11Reference] — and
         * therefore any parse — exists at all.
         */
        public val APPENDIX_C_PARSER: Set<SettlementRejection> = readOnlySetOf(
            listOf(
                CHECKSUM_INVALID,
                HRP_INVALID,
                AMOUNT_SUB_MSAT,
                AMOUNT_OUT_OF_RANGE,
                FIELD_TRUNCATED,
                PAYMENT_HASH_MISSING,
                PAYMENT_HASH_DUPLICATED,
                EXPIRY_DUPLICATED,
                EXPIRY_OUT_OF_RANGE,
                PAYMENT_SECRET_MISSING,
                DESCRIPTION_NOT_EXACTLY_ONE,
            ),
        )
    }
}

/**
 * A payment request or a receipt was refused, carrying the [reason] and the [tag] it is about as
 * data.
 *
 * One exception type for the whole settlement surface, as every other package in this library
 * does: a caller has one thing to catch and one field to branch on.
 *
 * **The message never echoes the caller's input**, and here that is §12 rather than convention.
 * §12 item 11 and STOP RULE 14 name the order id alongside key material and preimages, and §12
 * items 1 and 2 put the invoice string and the counterparty pubkey in the same company — every one
 * of which travels through this package. A message may name a tag *name*, a *kind*, a *count*, a
 * *length*, a *role* and a *reason*; it may never name a pubkey, an order id, an invoice or a
 * preimage.
 */
public class SettlementException internal constructor(
    public val reason: SettlementRejection,

    /** The §8.6, §9.2 or §5.3 tag this refusal is about, or `null` where the rule names no tag. */
    public val tag: String?,
    message: String,
    cause: Throwable? = null,

    /**
     * §8.4's first divergence, on a [SettlementRejection.FEE_TERM_MISMATCH] and `null` on every
     * other reason.
     *
     * §8.4 requires the divergence be "surfaced to the user as a terms mismatch", and a user
     * cannot be told which point diverged by an exception that dropped it on the way out. The
     * message never names the pair (see below), so this field is the only way the *structured*
     * answer survives the throw — and it carries vocabulary constants only, never a value a
     * counterparty chose.
     */
    public val feeTermDivergence: FeeTermAgreement.Diverged? = null,
) : IllegalArgumentException(message, cause)

/**
 * §8.6's and §9.2's tag names and tokens, kept **out** of `NenyaTags` on purpose.
 *
 * `NenyaTags` is held *equal* to §5.3's table parsed at test time, and neither `payment` nor
 * `payee` is a row in it — they are §8.6's, exactly as `order` and `type` are §7.4's and live in
 * `ChannelTags`. Adding one to `NenyaTags` would turn `TagVocabularyTest` red for a reason that has
 * nothing to do with the tag: the table would no longer equal the document.
 *
 * The two **role** tokens are not written here either. They are `Payee.PROVIDER.token` and
 * `Payee.FEE.token`, which T3 declared from §8.6 and which this package MUST NOT re-declare — a
 * wire constant duplicated across a codebase is how two call sites end up disagreeing (§5.2).
 *
 * Pure values: no clock, no randomness, no I/O.
 */
internal object SettlementVocabulary {

    /** §8.6's and §9.2's `["payment", "<medium>", "<medium-reference>", "<proof>"]`. */
    const val PAYMENT: String = "payment"

    /** §8.6's `["payee", "provider"]` / `["payee", "fee", "<pubkey>"]`. */
    const val PAYEE: String = "payee"

    /** §7.4's `order` row, read through `ChannelTags` rather than spelled a second time. */
    const val ORDER: String = ChannelTags.ORDER

    /**
     * §5.3's `status` row, which §8.4's second point names as `status=accepted`.
     *
     * Read through `ChannelVocabulary` rather than spelled again, and the **token** is
     * `OrderState.ACCEPTED.token` from §11.1's vocabulary: a wire constant duplicated across a
     * codebase is how two call sites come to disagree (§5.2).
     */
    const val STATUS: String = ChannelVocabulary.STATUS

    /** §5.3's and §8.1's `fee` row, read through `ChannelVocabulary` for the same reason. */
    const val FEE: String = ChannelVocabulary.FEE

    /** The tags whose second occurrence is a rejection here, because no layer below reaches them. */
    val SINGLE_OCCURRENCE: List<String> = listOf(PAYMENT, PAYEE)

    /** A tag's name sits first. */
    const val NAME_INDEX: Int = 0

    /** `["payment", "<medium>", …]` — the medium is the second element. */
    const val MEDIUM_INDEX: Int = 1

    /** `["payment", "<medium>", "<medium-reference>", …]` — the reference is the third. */
    const val REFERENCE_INDEX: Int = 2

    /** `["payment", …, "<proof>"]` on a `kind:17` — the proof is the fourth (§9.2). */
    const val PROOF_INDEX: Int = 3

    /** `["payee", "<role>"]` — the role token is the second element. */
    const val ROLE_INDEX: Int = 1

    /** `["payee", "fee", "<fee-recipient-pubkey-hex>"]` — the recipient is the third. */
    const val RECIPIENT_INDEX: Int = 2

    /** §8.6's request form: name, medium, reference. No proof — nothing has been paid yet. */
    const val PAYMENT_ELEMENTS_REQUEST: Int = 3

    /** §9.2's receipt form: name, medium, reference, proof. */
    const val PAYMENT_ELEMENTS_RECEIPT: Int = 4

    /** §8.6's `["payee", "provider"]`. */
    const val PAYEE_ELEMENTS_PROVIDER: Int = 2

    /** §8.6's `["payee", "fee", "<fee-recipient-pubkey-hex>"]`. */
    const val PAYEE_ELEMENTS_FEE: Int = 3
}
