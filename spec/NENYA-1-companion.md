# NENYA-1 companion

This document is non-normative. It gives the reasons for NENYA-1's rules, the alternatives
considered, the revision history and a worked order. The contract is [`spec/NENYA-1.md`](NENYA-1.md):
where the two disagree, NENYA-1 governs and this document is in error. Conformance is defined by
NENYA-1 §17 alone. Section numbers and `OPEN-n` identifiers are NENYA-1's and are never renumbered;
sections with nothing to add are omitted. No RFC 2119 keyword in capitals appears outside the §0
table, whose rows describe past changes rather than state rules.

## 0. Status of this document

NENYA-1 §0 names the current revision. No revision has changed the `["nenya", "1"]` version tag
(Appendix B).

| Revision | Date | Change |
|---|---|---|
| `1.0` | 2026-09-09 | First published revision. Eight items open (`OPEN-1`–`OPEN-8`). |
| `1.1` | 2026-09-09 | `OPEN-1`, `OPEN-2` and `OPEN-3` closed: the request kind is `30404`, replacing a placeholder throughout; fee basis points are legal from `0` to `10000` with mandatory disclosure and no lower protocol ceiling; public bidding is the default. `OPEN-4`–`OPEN-8` remain open under their original numbers. Closing an OPEN item is not a major change. |
| `1.2` | 2026-09-09 | Consistency repair; no new wire semantics. §4.1 escaping aligned with deployed implementations (the seven shortcut escapes; every other character below `0x20` as `\u00XX`), deviating from NIP-01's literal wording; only ids of events containing such other characters change, and those events had no valid serialisation under `1.1`. Twenty internal contradictions resolved, among them the fee-invoice deadlock (§8.5, §11.2), the zero-`fee_msat` deadlock (§8.3, §11.1), the `fee` tag stated as both mandatory and optional (§7.5, §8.1), the undefined release deadline (§11.2), the unbound `kind:15` release (§7.4, §10.3) and the `m`/`file-type` identity (§10.1, §10.3). `kind:16` `type=6` assigned to the private bid, a minor change; `item` given a row in §5.3. The confirmation floor above `500` bps (§8.1) made a standing duty as part of the `OPEN-2` closure. `OPEN-8` broadened to `type=6`; `OPEN-9` (registering `30404`) added. Two example timestamps corrected (§6, §7.5); all worked numbers recomputed, usable as fixtures apart from `<…>` stand-ins. |
| `1.3` | 2026-09-16 | §4.1: text with no UTF-8 encoding, including an unpaired UTF-16 surrogate, is rejected rather than serialised with a substitute character. Cross-referenced from §4.3; added to §18's event-id vectors. No computed id changed: a newly rejected event had no id two implementations agreed on. |
| `1.4` | 2026-09-17 | Appendix C corrected against BOLT-11 and completed as a reader specification. The lowercase-invoice rule restated as Nenya's, not BOLT-11's (§4.3, Appendix C); a tagged field of the wrong length is skipped as unknown instead of rejecting the invoice; the payment secret `s` is required. The reader rules Nenya enforces, and the BOLT-11 checks it does not perform, are stated. No tag meaning, fee arithmetic or state changed; the skip and `s` rules change which invoices §9.2 can read. |
| `1.5` | 2026-09-19 | Four refusals stated. §7.6: the provider's key is known independently of the proposal, and a `type=3` acceptance sealed by any other key, the buyer's included, is rejected. §8.6: a `payee=provider` `type=2` sealed by a key other than the provider's is rejected; a second `type=2` for an accepted `(order, payee)` is rejected; an invoice accepted for one payee is rejected for another payee on the same order; an invoice already expired when it would be accepted is rejected then. No tag meaning, fee arithmetic or state changed. A tightening: §7.4 and §7.6 already named each sender, so a `1.4`-conformant sender emits nothing `1.5` rejects; the one flow refused is a provider re-sending its invoice. |
| `1.6` | 2026-09-23 | A verification deadline out of `released`, as a second `released → disputed` row in §11.2. The deadline is local: the clock reading at release plus a window the implementation applies and displays, falling back to the reading at `paid`, then to `deliver_by`; with none of the three, the order reports that it has no deadline rather than that it is pending. §10.4, §11.4 and §18 updated. No tag meaning, fee arithmetic, evidence rule or state changed; the set of `(from, to)` pairs is unchanged, and nothing new is sent. |
| `1.7` | 2026-09-23 | The gift-wrap envelope written as a procedure, with bounds that make it representable. §4.3's defaults refused wraps whose rumor JSON exceeded 7 168 bytes, so `kind:13` and `kind:1059` are bounded by NIP-44 instead: plaintext at most 65 535 bytes, wrap `content` at most 87 472 characters, rumor JSON at most 40 960 bytes on write. §7.1 restated as numbered write and read procedures with six previously unstated refusals; §3 gained the one-time signer; §4.1 states what a signature covers; §7.2 states when a message can be reported as signature-verified; §18 records the offline gift-wrap checks. No tag meaning, fee arithmetic, evidence rule or state changed. A tightening: NIP-59 already required an unsigned rumor and an empty-tagged seal, and the raised bounds refuse nothing previously accepted. |
| `1.8` | 2026-10-06 | Non-normative material moved to this companion: §11.4's residual-risk discussion, §13's trust model, three §15 notes, §16's decision narratives and Appendix A's worked order. No requirement changed; nothing renumbered. |
| `1.9` | 2026-10-07 | The rest of the extraction: this table, §1's motivation, §3's rationale and the rationale paragraphs of §4.2, §4.5, §6.1, §8.2, §8.6, §9.3, §10.5 and §10.6 moved here. The notes for `1.1`, `1.2`, `1.3` and `1.5` moved with the table; those for `1.4`, `1.6` and `1.7` stayed in NENYA-1. No requirement changed; nothing renumbered. `nenya-1-11.2-transitions.psv` regenerated, its `(from, to)` pairs unchanged. |
| `1.10` | 2026-10-23 | A plain-language pass over the prose of §0, §2, §4.1, §4.3, §6, §7.1, §7.4, §7.5, §8.1, §8.5, §9, §9.2, §9.4, §10.3, §11.1, §11.2 and Appendix C. No requirement, keyword, identifier, wire value, example, vector, bound or section number changed; sentences that could not be simplified safely were left as they were and listed for the maintainer. `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1766–1780 to 1767–1781), its `(from, to)` pairs unchanged. |
| `1.11` | 2026-10-24 | The request-side `t` token renamed from `wtb` to `request` (§5.2, §5.3), after feedback on nips issue #2467; nothing was deployed, so nothing migrates. The offer-side `wts` token, the `["nenya", "1"]` tag and every other value unchanged. The five places quoting the token updated: §5.2's example, §5.3's prose, §5.5's filter example, §6's note and companion Appendix A. `nenya-1-11.2-transitions.psv` not regenerated: NENYA-1 still had 2 307 lines and the row block had not moved. |
| `1.12` | 2026-10-31 | Prose condensed from 2 307 to 1 435 lines (45% fewer words). Each rule is stated once, in its home section; restatements removed; rationale and history moved here, including the `1.4`, `1.6` and `1.7` notes formerly in NENYA-1 §0; explanatory passages replaced by figures in `docs/`. No requirement changed: every keyword sentence of `1.11` was checked against `1.12`. Section numbers, `OPEN-n` identifiers, tables, worked examples, vectors and bounds unchanged. `spec/NENYA-1-overview.md` added (non-normative). `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1767–1781 to 1079–1093), its `(from, to)` pairs unchanged. |
| `1.13` | 2026-10-31 | Citation typo fixed: §5.3's `image` row and §5.4 cited "§12.10", but §12 is a numbered list with no subsections; both now cite §12 item 10. No requirement, keyword, identifier, wire value or section number changed; no line of NENYA-1 moved, so `nenya-1-11.2-transitions.psv` is unchanged. |
| `1.14` | 2026-11-03 | §8.7: when an order whose `fee_msat` is not `0` enters `committed`, the buyer sends the fee recipient that order's `type=1`, unchanged, by §7.1's write procedure; the fee recipient does not treat the copy as evidence of an acceptance, a commitment or a payment. Before this revision nothing told a fee recipient that an order existed, so a fee-bearing order could not reach `awaiting_payment`. No tag, kind, state, transition or fee arithmetic changed, and the version tag is unchanged (Appendix B). `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1079–1093 to 1083–1097), its `(from, to)` pairs unchanged. |
| `1.15` | 2026-11-04 | A fee is not enforced against the buyer (§8). §9.2: a buyer's order becomes `paid` only with a verified receipt from each payee with a non-zero expected amount, as before; a provider's release needs only a verified receipt for its own `payee=provider` request; the six checks do not bind a fee recipient in that role. §10.3: the release is sent once the evidence §9.2 requires for a release has verified, and a buyer MAY hold a release received before its order is `paid` and apply it then. §11's lead: §11.1 and §11.2 state the buyer's order, a provider MAY keep an order by the same table, and a fee recipient holds no order state in that role. §2, §8.5, §8.6, §13, §16.3 and §18 worded to match. No tag, kind, state, transition, fee arithmetic or evidence rule changed, and the version tag is unchanged (Appendix B). `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1083–1097 to 1095–1109), its `(from, to)` pairs unchanged. |
| `1.16` | 2026-11-05 | A buyer's fee-bearing order waits for the fee request (§8.8). Without a valid fee request it does not reach `awaiting_payment`; while it waits in `committed` the buyer SHOULD NOT pay the provider's invoice; an implementation MUST surface the wait as *waiting for the fee request* and MUST offer a cancellation, sent to the provider as §11.2's sealed `type=3`; a fee request received once the order is `cancelled`, `expired` or `disputed` advances nothing, and the buyer MAY propose a new order, keeping a bid's `fee` term (§8.4). §7.5: `expiration` is also applied to an order not yet `paid`, which §11.2's rows already applied. §16.3 and §18 worded to match. No tag, kind, state, transition, fee arithmetic or evidence rule changed, and the version tag is unchanged (Appendix B). `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1095–1109 to 1114–1128), its `(from, to)` pairs unchanged. |
| `1.17` | 2026-12-01 | `OPEN-6` closed as an OPTIONAL review primitive, a new §19. After an order, its buyer and its provider MAY review each other with 1 to 5 stars in a GammaMarkets `kind:31555` event, named or anonymous. Each review carries a closed-shape `kind:20404` statement signed by the person reviewed: the buyer's rides a new `kind:16` `type=7`, which advances no state, and the provider's rides its `type=2` as a `review_statement` tag; `review_key` and `review_salt` MUST NOT ride a `type=1`, which §8.7 forwards to the fee recipient. A review's signature and its statement's are verified, nothing unverified is shown or counted, and at most one review counts per statement, a named one first. §0, §1, §4.3, §4.5, §7.4, §7.5, §7.6, §9.1, §11.2, §12, §13, §15, §16, §17, §18 and Appendix B worded to match. No existing tag, kind, state, transition, fee arithmetic or evidence rule changed, and the version tag is unchanged (Appendix B, which now names a kind used only by an OPTIONAL feature as minor). `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1114–1128 to 1128–1142), its `(from, to)` pairs unchanged. |
| `1.18` | 2026-12-17 | Four ways for a counterparty to stop or undo an order closed. §9.2: a receipt counts only when the order's buyer sealed it, and one sealed by any other key, the provider's and the fee recipient's included, MUST be rejected; §9.2's example already showed the buyer's key. §9.2 also: a receipt whose sender was compared with no buyer does not count. §9.2, §11.1, §11.2 and §11.3: a buyer's order becomes `paid` when the provider's receipt verifies; a fee receipt is recorded separately, before or after that, and never holds the order. The order waits in `committed` for the fee request only before any payment (§8.8): a verified payment to the provider makes it `paid` from there, by a new transition `committed → paid`, and §11 no longer keeps a provider's copy in `committed`. §8.5: a fee receipt is accepted in `paid`, `released` and `settled` too, and a fee request once in those states where the order became `paid` without one; neither moves a state. §8.6: of two requests whose invoices have one payment hash, the fee recipient's is rejected, whichever arrived first, where before only the same invoice string was rejected and the later request was the one that lost; an expired fee invoice is not replaced, and the fee is then no longer payable through the order. §8.4 and §6: a message whose fee term diverges is rejected and changes no state, where before it aborted the order. §9.2 check 6 now says which message each party seals: the fee request the fee recipient, the receipt the buyer. §7.1: a gift wrap MUST NOT carry an `expiration` tag and a reader rejects one that does, so disappearing messages are ruled out for an order; a deletion request or a missing wrap never undoes an accepted message; accepted messages are kept with the times they were first seen and with their order, a message is judged at that time, and an order is rebuilt from them at those times. Four rules for a provider's program added, each of which a program could miss while it followed the text: §7.4: an order id belongs to the first `type=1` that used it, and one under an id that another order of the user has, in either role and whoever sealed it, is rejected; §7.5: only the author of a request orders on it, and an order whose `deliver_by` has passed is neither proposed nor accepted; §7.6: the provider compares the price of a `type=1` with the price it asks for before it accepts; §8.6 and §9.2: a provider whose own `type=2` is rejected because another is stored under that order id stops the order, and a release rests only on a receipt for a `type=2` the provider sealed itself. §16.3, §17 and §18 worded to match. Checks 1 to 5 on a receipt are unchanged, and the time recorded with a request is the one at which it was first seen. Every tag, kind and state and the fee arithmetic are unchanged; the set of `(from, to)` pairs gains the one above. Appendix B counts a change of the evidence rule as major, and names this revision as an exception: the version tag stays `1` because no implementation of `1.17` was deployed. A tightening for senders only where they set an expiry on a wrap, sealed a receipt that was not theirs, reused a payment hash or an order id, ordered on somebody else's request, proposed or accepted an order after its `deliver_by`, accepted a price that the provider does not ask for, or released on a receipt for somebody else's `type=2`. `nenya-1-11.2-transitions.psv` regenerated (row block moved from lines 1128–1142 to 1189–1204), with the new pair. |

## 1. Motivation and scope

NIP-99 defines a listing that offers something for sale. No NIP, registered kind or surveyed client
defines the buying side, and NIP-99 has no vocabulary for a bid, order, delivery, payment, fee or
dispute. Clients invent these or borrow them from NIP-15, which is deprecated and whose checkout uses
deprecated encryption. NENYA-1 §1 lists what Nenya adds and what is out of scope. The first intended
users are people without generative media tools commissioning people who have them. The wire format
does not depend on that audience: the deliverable's type is an `m` (MIME type) tag.

## 3. Roles and client-supplied interfaces

In the payment-evidence rule (§9) and the signed fee term (§8), the convenient design believes a
client-supplied interface, and believing it loses the user money. That is why all five interfaces
are untrusted. The one-time signer is its own interface: one returning only a signature cannot
produce the NIP-44 conversation key a gift wrap needs, and one returning the secret key would pass a
secret key across the interface.

## 4. Preliminaries

### 4.1 Event ids and signatures

Read literally, NIP-01 puts raw control bytes such as `0x01` inside a JSON string, which RFC 8259
forbids. The output is not JSON, and its id differs from the one deployed implementations compute,
so each side would see the other's events as forged. §4.1 states what `nostr-tools` and `go-nostr`
do: `JSON.stringify` and the Go escaper both emit lowercase `\u00XX` for control characters outside
the seven, and agree byte for byte. For an event with no such character, which includes every
NENYA-1 example, both readings give the same bytes.

An unpaired surrogate can arrive as a JSON escape such as `\uD800`, which common parsers accept.
Encoders then substitute differently (`?` on the JVM, U+FFFD in JavaScript), so substitution gives
one event several ids. Rejection keeps ids equal everywhere.

### 4.2 Addressable coordinates

NIP-15 binds auction bids to an event id and warns that an auction cannot be edited once bid on,
because each edit detaches every bid. A coordinate is unchanged by edits.

### 4.3 Encodings, tags and hostile input

Duplicate single-cardinality tags are rejected because "first wins" and "last wins" are both
defensible, so two conformant implementations could read different prices from one signed event.
Resource bounds are practical: relays returning 100 MiB "events" exist.

A wrap's `content` is base64 over a NIP-44 payload holding the seal's JSON, whose `content` is
base64 over a payload holding the rumor's JSON. Each layer adds a version byte, a 32-byte nonce, a
2-byte length and a 32-byte MAC and pads to a power-of-two-derived size; base64 adds a third. Under
the 16 KiB default, a 7 169-byte rumor already produced a wrap the reader had to refuse. The rumor
keeps the ordinary defaults. A rumor of 40 961 bytes or more pads to a seal too large to wrap, so
that bound applies on write, where the sender sees the error. The 65 535-byte plaintext ceiling
follows NIP-44's published vectors, which list 65 536 among the lengths encryption refuses, and
every deployed application, not a later revision's extended-length prefix that nothing emits. As in
§4.1 and Appendix C, where a document's text and every working implementation disagree, NENYA-1
follows the implementations.

### 4.4 Money

NIP-99 suggests ISO 4217 codes and uses `btc` in its own example. `SAT` keeps decimals out of the
money path and matches nostr's settlement vocabularies, which count in satoshis or millisatoshis.
Some NIP-99 clients render `SAT` poorly, hence the display in both units. The supply in
millisatoshis exceeds 2^53, so a double, the default number type in JavaScript, TypeScript and Lua,
cannot hold every amount exactly.

### 4.5 Version and discovery tags

Relays index single-letter tags only. A discriminator in `price`, `status`, `fee` or any other
multi-letter tag is invisible to relays and makes each client download the whole board.

## 5. The board

An offer (§5.1) is an unmodified NIP-99 `kind:30402`, so existing NIP-99 clients render it without
knowing Nenya. NIP-99 allows only `active` and `sold` as an offer's `status`, so order states stay in
the private thread (§11).

`30404` (§5.2) is a single named constant because duplicated wire constants diverge, not because the
value can change (Appendix B). Generic clients render an unregistered kind only through `alt`, which
is why requests carry it. The extended request `status` vocabulary is possible because the kind is
Nenya's own.

Applying the listing rules of §5.3 to every event would reject NENYA-1's own bid example, which has
one `["t", "nenya"]` and no `request` or `wts`; the validator therefore takes kind and `type` as
input. Several values in one tag filter widen it (§5.5): `{"#t": ["nenya", "request"]}` matches
either tag. A relay that silently drops an unregistered kind looks like a publisher bug; the
read-back check and the distinct "relay did not accept" condition tell the two apart.

## 6. Bids

A bid scoped by event id would detach when the listing is edited (§4.2). Public bids give price
discovery and a record of who bid what. Users accustomed to private quotes do not expect that, so
they are told before their first bid. Text generated from the tags cannot drift from them, and
generic NIP-22 clients show only the text and `alt` (§15).

### 6.1 Private bidding

Revision `1.1` specified a private bid's contents but no rumor kind, so implementations could encode
it incompatibly. Revision `1.2` assigned `kind:16` `type=6`. `kind:14` was rejected because it is
free text and terms are carried in tags (§5.4); `kind:15` is a file message; `type=1` is a proposal.
A `1.1` implementation ignores `type=6` (§7.4), so a private bid sent to it is not received, the
same failure as a missing `kind:10050` (§7.3). This is why §17 requires public bidding.

An order id exists only once the buyer proposes, and a bid shaped like a proposal could be processed
as one and advance state. A `type=6` with an `order` tag is therefore rejected, not accepted with the
tag ignored. With no public thread to scope to, `item` carries the binding. A bid
silently made private leaves a bidder without the reputation trail and price signal it expected.

## 7. The private channel

The envelope's numbered procedures (§7.1) state refusals that NIP-59 implied but did not state as
checkable rules. Every layer carries the object form, so one escaping routine serves all layers and a
rumor's `content` round-trips byte for byte; §4.1's array form exists only to be hashed. Kind
`21059` is defined elsewhere for another purpose. A wrap key that either party uses elsewhere links
the two copies, and a seal carrying the true time restores the timing correlation the random
timestamps remove.

The read steps that need no cryptography come first, so a wrap addressed to someone else is
discarded before any decryption. Relays and event stores drop an event at the time its NIP-40
`expiration` tag names, so a wrap carrying one could be counted once and be gone at the next load; a
reader that refuses it never counts it. The wrap's throwaway key belongs to its sender, who can
therefore also sign a valid deletion request for a wrap it sent. That is why an accepted message is
kept by the implementation and not looked up again on relays. It is kept with the time it was first
seen, because an order rebuilt later is otherwise judged by a later clock: the provider's
invoice has expired by then, it is refused, the receipt for it finds no stored request, and an order
that was paid reads as unpaid and asks for a second payment. The order of the messages is kept for
the same reason, since each one is judged against the state the earlier ones produced. A message can
also arrive before one it depends on and be accepted only later. It is judged at the time it was first
seen there too, so that the first reading and a later rebuild have the same result. A program that
counts its own copy of a message before a relay has taken the recipient's copy can read an order as
`released` while the buyer, who has paid, never receives the key. Some NIP-17
clients offer disappearing messages, which put the NIP-40 tag on the wrap. A sender that used them
would believe its message was sent, while every reader refuses it. NIP-59 requires an unsigned
rumor: a `sig` key on one comes from a sender that misunderstands the construction or from an
attempt to pass the rumor off as signed. An unknown top-level key indicates another protocol or a
value smuggled past a lenient parser. Seal and wrap timestamps are never grounds for rejection
(§4.6), because the write procedure backdates them by up to two days. The signature steps are
conditional because a reader without a verifier would otherwise receive nothing; verifying and then
ignoring the result is what is ruled out.

The fee term is signed by the seal that carries it (§7.2), not by a signature on the rumor.
Reporting a message as signature-verified is permitted, not required, since "authenticated by
decryption" is always truthful; one label for both kinds of message claims the stronger property
for the weaker case. The fee recipient has no delivery role (§2) but counts as a counterparty for
§7.3, because its invoice reaches the buyer sealed by its own key.

Shipping NIP-99 clients already implement the GammaMarkets vocabulary (§7.4), which references items
by coordinate and counts in satoshis. `kind:15` carries `order` because revision `1.1` bound a
release to its order only by hash equality, which gave no way to route releases between two
concurrent orders with the same provider (§10.3).

The buyer draws the order id, and everything that follows names the order by it: the stored payment
requests, the receipts and the release. A counterparty learns the id of every order it takes part in, and
so does the fee recipient (§8.7). Either can use it again in a proposal of its own. A program that let the
later proposal replace the earlier one lost the buyer's paid order. One that kept both held one stored
invoice for two orders, and the seller of the first could prove the payment of the second with an invoice
nobody had paid. The rule covers both roles because the stored requests of both are found by the id alone.

An order on a request is a promise to its author. A stranger who could place one would receive the work
that the bidder offered to somebody else. An offer is made to everybody, so its orders and counter-offers
come from any key.

A proposal (§7.5) still acceptable after its own `deliver_by` would make acceptance and `expired`
both correct, so `expiration` falls strictly earlier; in NENYA-1's example the window is four hours
and `deliver_by` is copied from the bid. `expiration` is optional, so it does not keep an order from
being accepted after its `deliver_by`, and such an order would be `disputed` as soon as it is paid.
Revision `1.1`'s "exactly one `fee` tag" contradicted
§8.1's reading of an omitted tag as zero fee; the read rule governs. Without the sealing-key check of
§7.6, a buyer could seal a `type=3` carrying its own terms byte for byte, reach `accepted`, and then
send itself the provider's invoice (§8.6). The term comparison establishes what was agreed and the
key check who agreed; neither replaces the other.

The comparison of §7.6 is between the acceptance and the proposal, and both carry the buyer's price. A
provider that only compares those two sells for whatever the buyer wrote: for `0` without any payment,
or for one satoshi with a valid one. Only the provider knows what it asks for when the price is in a
private bid or a counter-offer, so the rule names the prices and leaves the comparison to its program.

## 8. The fee term

A fee held in client configuration is indistinguishable on the wire from skimming. The buyer pays P,
the provider expects P, and the client settles the provider at P·(1−f). Nothing on the wire records
f, so no party can detect or audit it. A signed term puts f on the wire.

The `OPEN-2` closure chose disclosure over a cap (§16.1). A local limit (§8.1) is reported as its
own condition so that local policy is not presented as a peer's fault. Without §8.1's reachability
check, the buyer's order for a term naming an unreachable fee recipient is wire-valid but cannot
reach `awaiting_payment`, because §8.7 needs the fee invoice sealed by that recipient and §11.2
waits for it: the dead end §7.3 prevents, one party further out. A fee deducted from the price
instead of added (§8.2) would make one listing show a different price in each client, defeating
comparison and hiding the fee from the provider.

§8.5 governs payment, not the arrival of the fee invoice. §11.2 makes that invoice part of entering
`awaiting_payment`, so rejecting it in `committed`, as revision `1.1`'s wording did, leaves every
fee-bearing order unable to reach `awaiting_payment`, Appendix A step 6 included. A test of §11.3
invariant 2 that forbids the request rather than the payment tests the wrong thing. A fee paid
earlier could not be recovered on a refund, because the fee recipient has no refund obligation.

A message with another fee term is refused and does nothing else (§8.4). Until revision `1.18` it
aborted the order, which gave anyone who could send such a message a way to end a trade: the fee
recipient by repeating its request with another rate, and either party after the payment. Refusing it
protects the buyer as well, because the term it agreed to is the only one that counts. A user that
does not want to go on with a party that tried it cancels before paying.

A combined invoice (§8.6) makes one party receive and forward money that is not its own. That is
custody, and in most jurisdictions money transmission. One invoice offered as both payees' bills
amounts to the same, and refusing it at storage stops it before the buyer pays. So do two different
invoices with one payment hash: whoever pays the first cannot pay the second, because a Lightning
node pays a hash once. A fee recipient that has learnt the provider's payment hash can send such an
invoice before the provider's arrives. If the later of the two were the one refused, the provider's
invoice would be, and the order could not be paid. So the fee recipient's is refused in both orders of
arrival. The exception is a fee receipt that was already recorded: that payment is made, and the
provider has to bill with a hash of its own. A provider invoice
sealed by another key is someone else's bill, and §9.2 check 1 would anchor the order's evidence to
it. The provider's own copy has the same weakness. Its store finds a request by the order id alone, so a
bill that a counterparty sealed under that id can stand where the provider's own belongs. Its writer
knows the preimage, so a receipt for it verifies although nobody paid. A provider that finds such a bill
therefore stops the order, and a release asks who sealed the request that was paid (§9.2). Check 1
compares against a stored string, so a second accepted `type=2` would change which
payment settles the order. This refuses a provider re-sending an unanswered invoice: an invoice that
expires unpaid is not re-issued, and the order follows §11.2 instead. The same holds for a fee
invoice. The order goes on without it, and the fee can then not be paid through the order at all, so
asking the buyer for it would ask for something the buyer cannot do. An expired invoice is refused
at acceptance because the buyer would otherwise be shown a bill nothing will settle; §9.2 check 5
remains for evidence checked against a store the implementation did not write. The fee-invoice
binding of §8.7 uses only the checks §7.2 already requires, and makes the fee recipient a
participant in the conversation rather than a line in a configuration file. The buyer sends the
fee recipient its copy of the proposal because the buyer wrote the fee term and is the one the fee
invoice is addressed to, and sends it at `committed` because §8.5 and §11.2 refuse a fee invoice any
earlier.

A fee is not enforced against the buyer. The fee invoice and receipt pass only between the buyer
and the fee recipient, so a provider that is not also the fee recipient cannot see a fee paid from
evidence it verified itself (§11). The alternative, in which the buyer also sends the provider the
fee invoice and receipt and the provider waits, was rejected. A buyer and a provider can settle
privately outside the protocol, so such a check would bind only an honest provider, and the wait
would add a further dependence on the fee recipient.

A buyer's order does not wait for the fee receipt either (§9.2). Until revision `1.18` it did, and a
fee recipient could use that: an invoice that no route can pay, or that its node refuses, left a
buyer that had paid the provider in `awaiting_payment` until the order expired, with the release
refused. The provider's payment is the one the file depends on. A client shows that no fee receipt
has come. That is all it records: a fee whose invoice ran out cannot be paid any more.

Before any payment, a buyer's order waits for the fee request (§8.8). A buyer cannot tell
a fee recipient that did not answer from a message that did not arrive, and §8.1's check does not
cover this case, because a fee recipient with a `kind:10050` can still fail to answer. A buyer that
has paid neither invoice has moved no money, so it loses none by cancelling and proposing a new
order. The alternative, in which the buyer is asked for the provider's payment without the fee
request, was rejected: it would let a buyer pay into a trade whose fee nobody has billed, in a case
the buyer can end by cancelling. Once the provider is paid, a cancellation recovers nothing, and the
wait has nothing left to protect. So a verified payment to the provider makes the order `paid` from
`committed`. Without that transition an order could not be read from its own messages: on a buyer's new
device, or in the provider's copy, where no fee request arrives, an order that was paid would read
`committed`, and a cancellation or the order's expiry would close it. A fee request that comes after
that is accepted and can be paid, and it moves no state. A fee recipient that
is not also the provider is not told of a cancellation, and a fee recipient holds no order state in
that role.

## 9. Payment evidence

Zap receipts (§9.1) are also public events linking payer, payee and amount. The payee releases the
preimage only when the payment settles (§9.2), so a buyer obtains it only by paying. The payee itself
holds the preimage from the moment it makes the invoice, so it can fabricate a receipt against its own
invoice that passes all six checks. Such a receipt would move a buyer that has not paid to `paid`,
where it can no longer cancel. The buyer's seal is the one thing the payee cannot supply, so §9.2
counts no receipt without it. An order that was opened from its terms alone, without the `type=1` they
came in, knows no buyer to compare the seal with, and an order that took the receipt all the same
would be open to the same forgery. The check needs only SHA-256. Each
accepted request is stored with its acceptance time (§17 item 6) because a receipt cannot be checked
against a discarded invoice, and an invoice live when paid does not become unpaid by expiring later.
A fee that computes to zero has no invoice; waiting for one would leave the order to expire. Ecash
(§9.4) offers the most privacy and a likely basis for future escrow; on-chain settlement is too
slow, too costly and too public for these amounts.

### 9.3 Invoice binding and privacy

An order id in the invoice description would reach the payer's wallet, the payee's node and every
routing hop (§12). A reused static address links every order its owner settles, and an LNURL fetch
discloses the payer's IP address to the recipient's server.

## 10. Deliverables and hash commitments

The commitment (§10.1) precedes payment; a decryption key in it would let the buyer decrypt without
paying. As an ordinary NIP-17 file message, the release (§10.3) renders in generic clients.
The two name the MIME type by their own kinds' conventions (`m`, `file-type`), so the mapping is
stated explicitly. A wrong length, a download bound or an incomplete download (§10.4) says nothing
about the committed bytes, and the blob can later be served correctly; such an order leaves
`released` at the verification deadline (§11.2), as does one whose buyer never verifies. A host that
strips metadata server-side (§10.6) has already seen the original, and hashes are computed after
stripping, so a file stripped after commitment fails the `ox` check.

### 10.5 What the commitment does and does not prove

`ox` is published before the buyer pays or holds the key, so no other file can match it afterwards.
It says nothing about quality, and Nenya defines no quality check. In a public bid, `ox` lets a third
party judge a claim that the delivered file differs from the committed one without either party's
help. If the plaintext ever becomes public, the hash links it to the bid, so publication is opt-in.

## 11. Order lifecycle

`expiration` and `deliver_by` bound acts the counterparty owes, so both parties fix them in advance
as wire terms. At `released` the only outstanding act is the buyer's own hash check, which the
provider cannot affect. A wire term for it would add to the terms §7.6 compares, for a risk §11.4
does not describe, so the §11.2 verification window is local and can differ between
implementations. With no anchor the order stays in `released`, because §4.6 rules out taking a time
from elsewhere. Revision `1.1` named a "release deadline" defined nowhere; each of §11.2's three
deadlines now states what it runs from and what follows once it has passed.

### 11.4 Where escrow would go

v1 is pay-on-delivery plus reputation (§19). The buyer pays before receiving the key, so a provider
can take the payment and withhold the key. The provider is publicly identified by its bid, the
commitment is signed, and the loss is bounded by the price; NENYA-1 §11.4 also recommends a visible
cap on value transacted without escrow. `paid → disputed` is the only v1 transition acting on that
risk. It is bound to `deliver_by` so that an abandoned order reaches a terminal, visible state at a
time both parties agreed in advance. `disputed` resolves nothing (§14 item 3); it marks the order as
no longer live. The verification deadline does the same for `released`, where the key is already
out and the cause is not the provider's: a wrong-length blob, an incomplete download, or a buyer who
never checked. A fee recipient bears a separate risk: its fee can go unpaid while the provider is
paid and the file is released.

## 13. Security considerations

The embedding client supplies the signer, which sees every event before signing; the wallet, which
sees every invoice; and the transport. A malicious client can do anything the user can do. Within
that model:

- a dishonest counterparty cannot advance state by assertion (§9), substitute the deliverable after
  commitment (§10) or impersonate another party in the private channel (§7.2);
- a dishonest buyer can pay the provider, receive the file and leave the fee unpaid. A provider
  that is not also the fee recipient does not see this, and a fee recipient has no order state in
  that role that records it;
- a dishonest client can refuse to transact, misrepresent in its UI or exfiltrate through its
  signer, but cannot produce a wire-valid order that underpays the provider against the signed
  terms, because the fee is signed and a disagreeing split can be refused (§8);
- a dishonest relay can withhold, delay and reorder events and sees every public event. It cannot
  forge an event or read a gift wrap, and it sees each wrap's recipient but not its sender.

## 15. Interoperability notes

- NIP-99 clients render a Nenya offer as an ordinary `kind:30402`, since Nenya's tags are additive;
  `SAT` can render oddly. They cannot render a `kind:30404` request, so generic clients show `alt`.
- NIP-22 clients render a bid as a comment on an address they may not resolve; the text and `alt`
  carry the terms. This is a convention, not a guarantee, and the text is display only (§5.4).
- NIP-17 clients show order traffic as a direct-message thread: `kind:14` and `kind:15` normally,
  `kind:16` and `kind:17` as unknown kinds that are usually hidden.
- GammaMarkets shares the `kind:16`/`kind:17` vocabulary and the `item`, `amount` and `payment` tag
  shapes. Nenya adds `type=5`, `type=6`, `type=7`, `amount_msat`, `fee`, `payee` and order-scoped
  hash commitments, and is stricter about evidence and static Lightning addresses. Each side parses
  the other's messages up to unknown tags; one without `["nenya", "1"]` is not a Nenya order
  message.
- A Nenya review (§19) reuses GammaMarkets' `kind:31555` and its `rating` tag. GammaMarkets clients
  look reviews up by a listing's `a:` `d` value, so they attach no Nenya review, whose `d` is `p:`
  and a pubkey, to a listing.

## 16. Decisions, closed and open

`OPEN-n` numbers are cited across NENYA-1, so none is ever changed. `OPEN-4`–`OPEN-8` keep their
`1.0` numbers; `1.2` added `OPEN-9` and widened `OPEN-8` in place, and `1.17` widened both in place
again. The client-local policies that closed decisions permit are §8.1's fee limit and §6.1's
private bidding, each with its own visibility rule, and whether to offer §19's reviews. Of the
decisions in §16.3, §4.4 gives the reason for `SAT`, §4.3 for rejecting duplicate tags, §8 for a fee
not enforced against the buyer, for a buyer's order that waits for the fee request before any
payment and for one that becomes `paid` on the payment to the provider alone, and §11.4 the cost of
pay-on-delivery.

### 16.1 Closed decisions

`OPEN-1`, `OPEN-2` and `OPEN-3` were decided on 2026-09-09, in revision `1.1`. `OPEN-6` was closed
in revision `1.17`.

`OPEN-1`, the request kind number (closed: `30404`). The kind is addressable because a request is
edited and retracted by `(kind, pubkey, d)`.

| Candidate | For | Against | Outcome |
|---|---|---|---|
| `30404` | unclaimed in the NIPs table and the kind registry; reads as a neighbour of NIP-99's `30402`/`30403` | the obvious number for a future NIP-99 extension, so unregistered use is squatting, as GammaMarkets did with `30405`/`30406` | chosen |
| `33402` | empty band, no collision risk, echoes `402` | conveys nothing to a reader | rejected |
| `32767` / `32768` | already used by SatShoot | inherits another project's semantics and its changes | rejected |

Legibility outweighed the squatting risk. A later official claim on `30404` would be a major
version and a migration (Appendix B), not a silent reinterpretation. Registration is `OPEN-9`.
Fixtures and test vectors can use the fixed number; `1.0` barred fixtures until this decision.

`OPEN-2`, a hard ceiling on fee basis points (closed: no ceiling below `10000`).

| Candidate | For | Against | Outcome |
|---|---|---|---|
| No cap, mandatory disclosure | keeps the protocol neutral; disclosure protects the provider at every rate; no number to revisit | a 9000 bps term is legal | chosen |
| Cap at 1000 bps (10%) | matches the usual marketplace fee | sets fee policy for every deployment without evidence; conformant peers reject each other's legal events | rejected |
| Cap at 2000 bps (20%) | more headroom | the same objection; the number is arbitrary | rejected |

The fee §8 guards against is a hidden one, not a large one. A cap does nothing about a fee absent
from the tag, and a capped implementation refuses legal, signed, disclosed events. Disclosure is the
protection: a fee both parties see in bps and msat, in a term neither can alter, because a message
with another one is refused. Lower limits are client-local policy (§8.1), which leaves the choice
with the operator who bears it. The `500` bps confirmation floor was interim in `1.0`, tied to this
item; `1.2` kept it as a standing part of the decision, because disclosure without active
acknowledgement lets a 9000 bps term be clicked past. The floor refuses no legal term and rejects no
peer. `500` is a UI threshold that appears in no event, and a client can confirm more often.

`OPEN-3`, public versus private bids as the default (closed: public is the default). Public bids
give price discovery and a reputation trail. Private bids give the bidder anonymity but make the
board look empty, and a visitor who sees no bids cannot tell an unserved market from an inactive
one. With no escrow (§11.4), a record of public bids and deliveries was v1's only reputation
material until `OPEN-6` closed. Anonymity is why private bidding remains as a per-bid choice (§6.1).

`OPEN-6`, reputation (closed: an optional review primitive, §19).

| Candidate | For | Against | Outcome |
|---|---|---|---|
| GammaMarkets `kind:31555` reviews as published | existing marketplace clients read them | nothing ties a review to a trade, so anyone can review anyone | kind and `rating` tag reused |
| A Nenya primitive | can show that the reviewer and the person reviewed were parties to one order | a new kind that other clients do not read | its statement and checks added to `kind:31555` |
| None in v1, reputation left to the client | nothing to specify | without escrow (§11.4) reputation is a buyer's main protection, and each client would count it differently | rejected |

Reviews are optional because a required feature would make earlier conformant implementations
non-conformant without a version change. The reasons for the parts of §19 follow in this document's
§19.

### 16.2 Still open

Each item is reserved for a human maintainer. `OPEN-4` and `OPEN-7` are described in NENYA-1 §9.4
and §8.7.

- `OPEN-5`, the `license` vocabulary. Candidates: SPDX identifiers, which are precise but shaped for
  software rather than commissioned work; a small enumeration such as `exclusive`, `non-exclusive`,
  `cc0` and `personal-use`; free text with no machine meaning.
- `OPEN-8`, the `type=5`, `type=6` and `type=7` assignments, which extend a vocabulary GammaMarkets
  defines. All three are normative and usable now, since an unimplementable section is worse than a
  coordination risk, and §7.4's rule for a foreign `type` keeps them safe meanwhile. Candidates:
  propose them upstream before publication; move them to a Nenya-specific rumor kind, giving up
  `kind:16` interoperability for them; treat the `nenya`-tag disambiguation as sufficient.
  Revision `1.17` added `type=7`.
- `OPEN-9`, registering Nenya's kinds. Candidates: file before publishing, which prevents a
  collision but announces the project early; publish first and file later, which leaves a window in
  which the number can be taken; never file, relying on Appendix B's migration, which `OPEN-1`
  accepted as bounded. In `1.1` the question had no number and appeared in no index, so nothing
  would have raised it before publication, after which it cannot be reversed. Revision `1.17`
  widened it from `30404` to the statement kind `20404` and to Nenya's use of `31555`, whose `p:`
  `d` form GammaMarkets does not define.

## 19. Reviews

A review has to show that its author and the person reviewed were parties to one order, without
telling the public which order. Each party therefore signs a statement for the other during the
order, and the reviewer publishes it with the review. Most of §19 follows from what that statement
may and may not reveal.

The reviewer publishes a statement the other party wrote. If its shape were open, that party could
add the listing, the amount, the order id or a line of text, and the reviewer's public review would
carry them without the reviewer having seen them. Every statement therefore has an exact list of
tags, empty `content` and `created_at` `0`, and the reviewer re-serialises it instead of copying the
text it received. Any real timestamp would date the order: one drawn at random from the two days
before signing still dates it to within two days, and the receiver cannot check that a random value
was drawn honestly. `0` needs no clock, and nothing reads it. The cost is that a signer app that
shows the date shows 1970. The kind lies in NIP-01's ephemeral range, so a relay that receives a
statement on its own does not store it, and the `alt` tag tells the user of a signer that displays
it what the signature permits.

§8.7 has the buyer forward its `type=1`, unchanged, to the fee recipient. A fee recipient is often
an operator that takes fees on many orders. With R on the proposal, it would hold R beside the
buyer's key and could name the author of every anonymous review that buyer writes. R and the
buyer's salt therefore ride the `type=7`, sent only after acceptance. Q rides the acceptance, which
is never forwarded. Sending the buyer's statement only after acceptance also stops a provider from
obtaining one with a counter-proposal it never accepts.

An alternative considered let the holder of a review key sign a link naming the account that wrote
a named review. One key could then name any number of accounts, each publishing a counted review of one
order, and could name an account that never traded. The counterparty commitment binds exactly one
public key, the one the subject saw in the order channel, and the salt keeps that key hidden until
a named review reveals the salt. An anonymous review never reveals it.

Each party has one review key per order, and the other party signs one statement for it. Counting
at most one review per statement, a named one before an anonymous one, keeps one order from
yielding more than one counted review in either direction. A statement is named by its review key
and its counterparty commitment together, and only the holder of the key, or the account the
commitment names with its salt, can add a review to that group. Grouping by the review key alone
was rejected: the key is public in every review, so the person reviewed could sign a second
statement for it, committing to an account of its own, whose newer named review would then replace
the reviewer's, named or anonymous. Under the statement grouping that review only adds a
self-review, which §13 already names. Muting is applied after this step:
applied before it, a muted author's named review would let the anonymous review of the same order
count instead. The newest version per author and `d` is chosen before the other checks, so a
withdrawal or a newer, invalid version cannot be undone by an older copy that a relay kept. Copies
whose signature fails are dropped before that choice, because anyone can publish a copy with a bad
signature under another author's key, and a relay the subject chose could serve one to hide a real
review.

For an anonymous review, the review key's signature is the only proof that the reviewer wrote it.
Without checking it, anyone could copy the statement and preimage out of a real review, set the
author to the review key, change the rating and publish the result. Checking the statement's
signature alone does not prevent this. Reviews have no fallback like the channel's
authenticated-by-decryption, so a review whose signatures could not be checked is neither shown nor
counted.

A review of a provider has to show that the reviewer paid. The preimage does so with one SHA-256,
and the buyer can check the whole bill statement before paying, since the payment hash in it must
be the invoice's. The alternative was a salted proof: the statement would bind a hash of the
preimage combined with a secret salt, and the review would reveal only an intermediate value, which
routing nodes could not match. The buyer, however, could check that value only after paying, so a
provider that signed a false one would block the review and the buyer would learn of it too late.
The preimage was kept, with its cost stated in §13: the payer's wallet provider and the Lightning
nodes that carried the payment can match a review of a provider to that payment, and the payer's
wallet provider can also learn which node belongs to the provider's key. Because the preimage becomes
public, §13 rules out carrying one from which a deliverable key is derived.

The bill statement rides the provider's `type=2` rather than a message of its own, so it cannot
arrive before or after the invoice it names. A provider whose buyer sent no statement still sends
its invoice: a buyer whose signer refused the statement, or whose client does not implement §19,
would otherwise hold up the order. `d` is `p:` and the subject's key, so a named reviewer has one
review per person and each review key has one; it cannot collide with GammaMarkets' `a:` reviews of
a listing. A named review of a later order with the same person therefore replaces the earlier one.
A review's `created_at` is the start of the UTC day, so it dates the review only to the day; an
edit takes the previous value plus one when that is later, so it still replaces the earlier
version, and it keeps its statement, so a reviewer's later orders with the same person are not
revealed through edits. Anonymous reviews are published after a random delay, on a connection that
carries nothing else and does not authenticate, because the time, the connection and the relay set
can each name the author. They are built when they are published, so their `created_at` dates the
publication rather than the order.

The secret of a review key leaves the client only to the user's own signer, which encrypts it to
the user's own key; the encrypted copy rides the party's own `review_key` tag, so a new device that
replays the order channel recovers it. The counterparty cannot decrypt it and ignores it.

## Appendix A. A complete worked order

Buyer `B` posts a request, provider `P` bids, and client operator `F` is owed 2.5%. In this order
the buyer pays the fee. States in the right column are the buyer's unless a line names another
party. The same trade is drawn in [`../docs/trade-sequence.svg`](../docs/trade-sequence.svg).

```
1.  B  → relays      kind:30404  d=lighthouse-loop-2026-09
                     price 120000 SAT, t=nenya, t=request, m=video/mp4, expiration set
2.  P  → relays      kind:1111  A/a = 30404:B:lighthouse-loop-2026-09, K/k = 30404, P/p = B
                     price 90000 SAT, fee 250 bps → F, deliver_by set
                     (public, the default; a private bid, §6.1, is a sealed kind:16
                      type=6 to B with the same terms, item=<coordinate>, no order tag)
3.  B  → P  (sealed) kind:16 type=1  order=9f2c…  item=<coordinate>
                     amount_msat=90000000  fee=250,F                   state: proposed
4.  P  → B  (sealed) kind:16 type=3  status=accepted                   state: accepted
5.  P  → B  (sealed) kind:16 type=5  url, x, ox, m, size               state: committed
    B  → F  (sealed) kind:16 type=1, unchanged (§8.7); not evidence of anything else.
6.  P  → B  (sealed) kind:16 type=2  payee=provider
                     bolt11 for exactly 90 000 000 msat
    F  → B  (sealed) kind:16 type=2  payee=fee,F
                     bolt11 for exactly  2 250 000 msat
                     (sealed by F's own key, §8.7; F publishes a kind:10050, §8.1.
                      Both invoices are accepted in this transition. A fee invoice is
                      refused before it, §8.5. A fee of 0 msat would mean no fee
                      invoice and none awaited, §8.3.)
                                                                       state: awaiting_payment
7.  B pays both.
    B  → P  (sealed) kind:17  payee=provider  payment=lightning,<bolt11>,<preimage>
    B  → F  (sealed) kind:17  payee=fee,F     payment=lightning,<bolt11>,<preimage>
    P verifies the preimage against the invoice it issued and may release.
    F verifies the preimage against the invoice it issued; F holds no order.
    B verifies the provider's receipt.                             B's state: paid
    B verifies the fee receipt, before or after that, and records it.
8.  P  → B  (sealed) kind:15  order=9f2c…  url, decryption-key,
                     decryption-nonce, x, ox, size, file-type
                     (routed by the order tag, §7.4; file-type equals the commitment's m, §10.3)
                     P does not see F's receipt and does not wait for it.
                                                                       state: released
9.  B downloads, checks SHA-256(ciphertext) == x, decrypts,
    checks SHA-256(plaintext) == ox.                                   state: settled
10. B  → relays      kind:30404  same d, status=fulfilled
                     (and a kind:5 deletion request if the request is withdrawn)
                     Listing status, not order state, which is never read from it (§11.1).
```

The money, with no combined 92 250 SAT invoice anywhere (§8.6):

```
provider receives   90 000 SAT   ( 90 000 000 msat )
fee recipient gets   2 250 SAT   (  2 250 000 msat, = floor(90 000 000 × 250 / 10 000) )
buyer pays          92 250 SAT
```

## Appendix C. The BOLT-11 fields Nenya requires

The lowercase-only rule is Nenya's. BOLT-11 prescribes uppercase for QR codes and lists an
all-uppercase invoice among its valid examples; revision `1.4` corrected an attribution of the rule
to BOLT-11, not the rule itself. Skipping a wrong-length tagged field is BOLT-11's own reader rule.
Deployed wallets implement it, and BOLT-11's valid example 14 carries eight such fields, so
rejecting them refused invoices wallets pay. §9.2 is unaffected: exactly one 52-group `p` is still
required, and the evidence is the preimage. `s` is required because BOLT-11 and every deployed
wallet require it; BOLT-11's invalid examples include one whose only defect is its absence. Nenya
reads nothing from it.

An invoice carrying both `d` and `h` gives two descriptions, with no way to tell which the issuer
meant. An `x` value from 2^63 to 2^64 − 1 is an expiry that never runs out in practice; saturating
keeps that meaning, where a negative reading would invert it. Signature, node-key, low-S and feature-bit checks
belong to the paying wallet.
