# Integrating Nenya into a JavaScript client

This guide is for a developer adding Nenya to a nostr web client. It covers how to load the
build, what the client has to supply, how values cross between JavaScript and the library, and
the order of calls in one trade. The contract is [`spec/NENYA-1.md`](../spec/NENYA-1.md); where
this guide and the specification disagree, the specification is right.

This guide makes no promise about what the library checks. The library states that itself: call
`capabilities()` (see [What Nenya does not check](#what-nenya-does-not-check)) and show your users
what it says.

---

## Loading the build

Nenya's JavaScript target is configured in `nenya-core/build.gradle.kts` (the `js(IR)` block). It
produces a library (`binaries.library()`) as plain ES modules (`useEsModules()`) with TypeScript
declarations (`generateTypeScriptDefinitions()`). The module is named `nenya`. Nothing in it needs
Node at run time, so a page loads it directly.

Compile it with:

```sh
./gradlew :nenya-core:compileProductionLibraryKotlinJs
```

This needs no Node and no network. The packaged library, with its `package.json`, lands in
`nenya-core/build/dist/js/productionLibrary/`:

- `nenya.mjs` — the library, and the module you import;
- `nenya.d.ts` — the TypeScript declarations for every name listed under [Entry points](#entry-points);
- `kotlin-kotlin-stdlib.mjs` and the other `.mjs` files beside it — the Kotlin standard library,
  which `nenya.mjs` imports by relative path. Keep them in the same directory.

Every entry point is a named export:

```js
import { decodeListing, buildProposalAgainst, sealAsync, capabilities } from "./nenya/nenya.mjs";
```

Nothing is published to a package registry yet. Copy the directory into your client, or point
your bundler at it.

---

## What your client supplies

Nenya holds no keys, opens no sockets, has no wallet, and does not read the time on its own.
Your client supplies each of those through a **seam**: an object whose functions the library
calls. A seam is the trust boundary. Nenya protects your user against counterparties and relays,
not against your client, and nothing a seam *says* counts as evidence. A wallet reporting
"paid" proves nothing; only a preimage the library hashes itself does (§9.1, §9.2).

**`null` means unavailable.** Every seam function may return (or complete with) `null`. The library
then reports that capability as *not performed* — never as a negative answer. For example, a
`verifySchnorr` that returns `null` means signatures are not checked, and the answers say so. They
do not say "invalid".

**Which functions you may leave out.** Every function of `JsEnvironment` and `JsPaymentRequestStore`
is optional, and one you leave out is treated as always answering `null`. The four functions of
`JsSigner` and of `JsAsyncSigner` are **required**. Supply all four, and return `null` from any you
cannot serve. A missing one is a JavaScript `TypeError` when the library calls it, and that error is
not turned into a refusal.

### `JsSigner` — the user's key, answering straight away

```js
const signer = new JsSigner(
  () => pubkeyHex,                        // 64 hex characters, or null
  (serialisation) => signHex(serialisation), // BIP-340 signature, 128 hex characters, or null
  (peerHex, plaintext) => nip44Encrypt(peerHex, plaintext), // or null
  (peerHex, payload) => {                 // a JsDecryption, or null
    const text = nip44Decrypt(peerHex, payload);
    return text === undefined ? new JsDecryption(false) : new JsDecryption(true, text);
  },
);
```

`JsDecryption(false)` means the signer *checked* the payload and it did not authenticate. Returning
`null` means the signer did not try. They are different facts, and the library keeps them apart.

### `JsAsyncSigner` — the same four functions, answering later

Browser signer extensions (NIP-07: `window.nostr`) answer with Promises, and `JsSigner` cannot wait for
a Promise. `JsAsyncSigner` takes the same four functions, each with an extra final argument,
`complete`, which you call once the answer arrives:

```js
const asyncSigner = new JsAsyncSigner(
  (complete) => window.nostr.getPublicKey().then(complete, () => complete(null)),
  (serialisation, complete) => signThroughExtension(serialisation).then(complete, () => complete(null)),
  (peerHex, plaintext, complete) =>
    window.nostr.nip44.encrypt(peerHex, plaintext).then(complete, () => complete(null)),
  (peerHex, payload, complete) =>
    window.nostr.nip44.decrypt(peerHex, payload).then(
      (text) => complete(new JsDecryption(true, text)),
      () => complete(null),
    ),
);
```

A rejected Promise completes with `null`, not `JsDecryption(false)`. The rejection may mean the user
declined, which is "not tried", not "checked and refused".

`signThroughExtension` stands for your own few lines that hand the extension the event the
serialisation describes and return its `sig`. Only `sealAsync` and `openAsync` take a
`JsAsyncSigner` (decision **R**). See [Sealing with a browser extension](#sealing-with-a-browser-extension).

### `JsEnvironment` — clock, randomness, signature checks, throwaway keys

```js
const environment = new JsEnvironment(
  () => String(Math.floor(Date.now() / 1000)),       // now, unix seconds, as a decimal string
  (count) => randomHex(count),                       // `count` secure random bytes as lowercase hex
  (pubkeyHex, messageHex, sigHex) => schnorrVerify(pubkeyHex, messageHex, sigHex) ? "VALID" : "INVALID",
  () => newThrowawaySigner(),                        // a fresh JsSigner with a new key, for each gift wrap
);
```

Each of the four is optional and independent. Without a clock, no deadline can be judged:
a listing or bid with an `expiration` answers `CANNOT_SAY`, and an action that has to judge a
deadline is refused. Randomness must return exactly
`count` bytes. A short or long answer counts as unavailable. `verifySchnorr` must return
exactly `"VALID"` or `"INVALID"`. Anything else counts as *not checked*. Return `"INVALID"` for a
key or signature your verifier cannot parse, and when it throws, as BIP-340 does. Return `null` only
when you have no verifier. The environment is synchronous even for `sealAsync` and `openAsync`.

### `JsPaymentRequestStore` — the payment requests your user accepted

```js
const store = new JsPaymentRequestStore(
  (orderIdHex, payeeToken) => saved.get(orderIdHex + "/" + payeeToken) ?? null, // a JsAcceptedRequest, or null
  (accepted) => saved.set(accepted.orderIdHex + "/" + accepted.payee, accepted),
  (orderIdHex, payeeToken) => saved.delete(orderIdHex + "/" + payeeToken),
);
```

`acceptPaymentRequest` hands `store` the record it made. `verifySettlement` and `verifyFeeReceipt`
read it back through `find`. `remove` is called in one case: a stored fee request gives way to the
provider's request when both invoices have one payment hash (§8.6). Without `remove` the provider's
request is refused instead, and the order cannot be paid. Keep the records out of anything
unencrypted: an order id is private (§12).

The store knows an order by its id alone, whether your user bought or sold there. Two orders with one id
would share one record, so a proposal under an id that is already in use is refused (§7.4). Step 2 of
[The provider's side](#the-providers-side) says how.

### Messages you have counted

The library keeps no messages. Your client does, and once it has counted one it has to go on counting
it (§7.1). The sender of a gift wrap holds the wrap's throwaway key, so it can sign a deletion request
(`kind:5`) for a message it sent you, and relays and local event stores honour that. Keep every message
that an order's state rests on in storage of your own that no relay event removes from, and rebuild an
order from there. Do not rebuild it only from what relays return now.

What goes to disk is the JSON text of the gift wrap: the wrap as you received it, or `toSelf.json` for a
message of your own. An opened message (`JsRumor`) cannot be written to disk and read back. JSON and
IndexedDB lose what the library reads from it, and no call turns the text of its `unsignedJson()` back
into one. After a restart, open each kept wrap again, and rebuild the order from the opened messages.

Keep two more things with each wrap: the time this device first saw it, and its place in the order
in which the messages counted. Rebuild an order in that order, with a clock that answers the kept time
of the message being read. The library checks a payment request against the clock when it accepts it.
With a clock that answers today's time, a request that was paid last week is refused `INVOICE_EXPIRED`,
the receipt for it is refused `NO_STORED_REQUEST`, the paid order reads `COMMITTED`, and the next
invoice the provider sends is accepted as if nothing had been paid.

A message can arrive before one it depends on, and count only once that one is there. Judge it at the
time this device first saw it then too, or the rebuilt order can differ from the first one.

Count a message of your own only once a relay has taken the copy for its recipient. `seal` answers two
copies. Write both to disk with the time you sealed them, apart from the kept messages, before you send
anything, and publish `toRecipient`. Once a relay has accepted it, publish `toSelf`, step your order with
that copy and add it to the kept messages with the current time. Until then, show the step as not sent
yet, and publish the same copy again at intervals and after a restart. Sending an event again does no
harm, but a message that is built anew can leave the other side with two different ones. An order that
counts an unsent message goes on as if the other side had it: a provider whose release reached no relay
sees the order as `released`, and the buyer, who has paid, never receives the key.

A relay can also take a message while its answer is lost. The other side then has a message that your
program shows as not sent. When a message from the other side shows this, such as a receipt that names
your payment request, count your own message first, with the time you sealed it in place of the current
time. Do not publish a payment request again once its invoice has expired, but keep its two copies until
the order has another payment request or has ended. A provider that publishes it again and counts it with
the current time refuses it `INVOICE_EXPIRED`, refuses the receipt of a buyer who paid in time
`NO_STORED_REQUEST`, and never releases the file. Treat a proposal and its acceptance in the same way once
the proposal's `expiration` has passed.

A receipt that waits to be sent means that the user has paid, although the order still reads as unpaid.
Until it counts, do not show the invoice for payment again, and do not step the order with a cancellation
or with `clock_checked`. While a cancellation of your own waits to be sent, do not show an invoice either.

The store of accepted payment requests has to be rebuilt with the order. A `JsAcceptedRequest` cannot be
written to disk either, so after a restart your `JsPaymentRequestStore` is empty. Of the following two
functions, the first opens the kept messages, and the second rebuilds an order up to `paid` and puts its
payment requests back into that store. The buyer's client and the provider's client use them in the same
way, each with its own copies of the messages:

```js
// `saved` is what was read from disk for one order, such as JSON.parse(text): a list of { wrap, seenAt }
// in the order in which the messages counted. `wrap` is the gift wrap's JSON, as a string. `seenAt` is
// the kept time: unix seconds, as a decimal string.
// The answer is null when a wrap did not open. Do not rebuild the order without it.
function openKept(saved, signer, environment) {
  const kept = saved.map(({ wrap, seenAt }) => ({ rumor: open(wrap, signer, environment).rumor, seenAt }));
  return kept.every(({ rumor }) => rumor) ? kept : null;
}

// `kept` lists the messages of one order, as `openKept` answered them.
// The proposal comes first and, once the order is accepted, the provider's acceptance second.
// `store` is your client's own JsPaymentRequestStore. It holds the order's payment requests afterwards.
function rebuildOrder(kept, providerPubkey, store) {
  let now = null;
  const environment = new JsEnvironment(() => now); // answers the kept time, not today's
  const machine = new JsOrderMachine(environment);
  const event = (type, requests, settlements) =>
    new JsOrderEvent(type, ...Array(10).fill(undefined), requests, settlements);

  const proposal = kept[0].rumor;
  let order = openOrderFromProposal(machine, proposal).order;
  if (kept.length === 1) return order; // nobody has answered the proposal yet
  const acceptance = kept[1].rumor;
  const { terms, buyer } = decodeProposal(proposal).proposal;
  const points = [proposalFeeSighting(proposal).sighting, acceptanceFeeSighting(acceptance).sighting];

  for (const { rumor, seenAt } of kept.slice(1)) {
    now = seenAt;
    let step = null;
    if (rumor.messageType === "STATUS_UPDATE") {
      step = stepOrderWithStatusUpdate(machine, order, proposal, rumor, providerPubkey);
    } else if (rumor.messageType === "DELIVERY_COMMITMENT") {
      step = stepOrderWithCommitment(machine, order, proposal, rumor, providerPubkey);
    } else if (rumor.messageType === "PAYMENT_REQUEST") {
      acceptPaymentRequest(rumor, proposal, acceptance, providerPubkey, store, environment, points, order);
      const requests = ["provider", "fee"].map((payee) => store.find(order.idHex, payee)).filter(Boolean);
      step = stepOrder(machine, order, event("payment_requests_received", requests));
    } else if (rumor.kind === "RECEIPT") {
      const { settlement } = verifySettlement(rumor, store, terms, buyer);
      if (settlement?.evidenced) step = stepOrder(machine, order, event("receipts_verified", [], [settlement]));
    }
    if (step?.ok) order = step.order; // a refused step leaves the order as it was
  }
  return order;
}
```

When `openKept` answers `null`, for example because the signer is locked, tell the user and try again
later. An order rebuilt without its payment request or its receipt can ask for a second payment. With a
`JsAsyncSigner`, open each wrap with `openAsync`, and call `rebuildOrder` once all of them have answered,
with the messages in the kept order.

An order that was paid reads `PAID` here however long ago its invoices expired. Rebuild every order
before you read new messages from relays, and go on with the order and the same store. Steps 7 to 9 of
[One trade, in order](#one-trade-in-order) read the store: with an empty one the buyer's true receipt is
refused `NO_STORED_REQUEST`, and a second invoice from the provider is accepted as if it were the first.
Record the fee's receipt, and step a release, with the calls of steps 8 and 9. A provider that still has
to release the file calls `verifySettlement` again with the kept receipt, for the settlement that
`buildReleaseAfterPayment` takes. After the rebuild, use your ordinary environment again, so that
deadlines are judged at today's time. A device that has never seen the messages holds no kept times. It
judges them at its own clock, so a request that has expired by then is refused there.

`open` refuses a wrap that carries an `expiration` tag with `WRAP_HAS_EXPIRATION`, before it asks the
signer for anything: relays and event stores delete such an event by themselves. Drop the message. A
proposal's own `expiration` tag, inside the rumor, is a term of the order and is read as before. If you
keep opened rumors in an event store that deletes events by that tag, such a proposal disappears from
it, so keep it elsewhere.

Do not send order messages with disappearing messages switched on. Clients that offer them put the same
tag on the gift wrap (NIP-17), so the other side's client refuses the message without showing it, and
nothing tells the sender. `seal` never sets the tag. If your client has such a setting for private
messages, leave it out of order messages and say so beside the setting.

---

## How values cross

These rules come from decision **P**:

- **Money, timestamps and byte counts are decimal strings.** Millisatoshi amounts reach
  2.1 × 10¹⁸, and a JavaScript number cannot hold them exactly. Write `"120000000"`, never
  `120000000`. Unix seconds are decimal strings too.
- **Answers are plain objects with a `kind`.** Most results name their case in `kind` (`"built"`
  or `"refused"`, `"sealed"` or `"refused"`, …) and carry `ok`. **`ok` only says the call produced
  an answer rather than a refusal. It is never the verdict.** Read the field that carries the verdict:
  - `checkAcceptance` — `accepted` (and `kind`: acceptance, counter-proposal, or neither);
  - `checkDeadlines` — `permitted`;
  - `partyOf` — `party`. An `ok` answer with no `party` (`kind` `"not_a_party"`) means the key is
    none of the three, or holds two roles at once; never fill in a party yourself;
  - `verifySettlement` and `verifyFeeReceipt` — the answer's `settlement.evidenced` and
    `settlement.buyerChecked`. An `ok` answer can hold a receipt that proves nothing.
    `settlement.checksNotPerformedHere` names which of §9.2's numbered checks were not made.
    `settlement.buyerChecked` is false when the call was not told the buyer's key, so nobody compared
    it with the key that sealed the receipt. An order that knows no buyer refuses such a settlement
    with `RECEIPT_SENDER_NOT_CHECKED`. Never treat a payment as made on `ok` alone;
  - `decodeListing` and `decodeBid` — `notPerformedHere` names `BIP340_VERIFICATION`: the event reads
    well, and nobody has checked yet that its author signed it. `verifySignedEvent` does that;
  - `buildAgreementAgainst` — `checksNotPerformedHere` names `PRICE` when the proposal's price is not the
    offer's own, and always on a request. Compare the price yourself before you send the acceptance;
  - `stepOrder` — the order it answers, and that order's `state`;
  - `verifySignedEvent`, `checkStatement` and `decodeReview` — `verified`. An answer whose `kind` is
    `not_checked` is `ok` and verified nothing;
  - `checkReviewStatementMessage` and `checkBillStatement` — `valid`.
- **Some answers are not objects.** `listingActivity` and `bidActivity` answer a string (`ACTIVE`,
  `EXPIRED` or `CANNOT_SAY`). `matchesBoard` answers a boolean. `capabilities` answers the
  statement described [below](#what-nenya-does-not-check). `sealAsync` and `openAsync` return
  nothing and answer through `onResult`.
- **Refusals are values, never thrown.** A refused call answers with `ok: false`, a `reason`
  (a constant's name), a `reasonVocabulary` (which list that name comes from — `ListingRejection`,
  `ChannelRejection`, `TransitionRejection`, `JsCrossing`, …), and often a `tag` and a `detail`.
  Branch on `reason` and `reasonVocabulary`. Do not wrap calls in `try`/`catch` to find refusals.
  An error thrown by your own seam function is the exception: it is not a refusal, and it is not
  caught for you.
- **Builders sign nothing.** A `build…` call returns an unsigned event in `event`. Your client
  signs a public event and publishes it. A private-channel event goes through `seal` or
  `sealAsync` instead, which ask your signer to sign the seal.
- **Some values are handles.** `JsRumor`, `JsOrder`, `JsSettlement`, `JsAcceptedRequest` and
  `JsReviewStatement` come only from the library's own answers. Pass them back as they are. Your
  client cannot construct them.

---

## Sealing with a browser extension

`seal` and `open` need a signer that answers straight away. `sealAsync` and `openAsync` take a
`JsAsyncSigner` instead, and an `onResult` callback that is called **exactly once** with the same
answer `seal` or `open` would give:

```js
sealAsync(built.event, recipientPubkeyHex, asyncSigner, async (result) => {
  if (!result.ok) return showRefusal(result.reason, result.reasonVocabulary);
  saveUnsent(result.toRecipient.json, result.toSelf.json);
  if (await publish(result.toRecipient.json)) await publish(result.toSelf.json);
}, environment);
```

`saveUnsent` and `publish` stand for your own code. `publish` answers true once a relay has taken the
event. What to do when none has is in [Messages you have counted](#messages-you-have-counted).

There is no timeout. If the extension never completes a question, `onResult` is never called, and
nothing is thrown. A completion that arrives twice, or late, changes nothing.

---

## One trade, in order

The names in brackets are sections of `spec/NENYA-1.md`. "Seal and send" means `seal` or
`sealAsync`, then publishing both copies, `toRecipient` first and `toSelf` once a relay has taken
it. Your own message counts from then on ([Messages you have counted](#messages-you-have-counted)).
"Open" means `open` or `openAsync` on a gift wrap addressed to you, which answers a `JsRumor`. That
includes the `toSelf` copy of a message you sent yourself, which is how your client gets a `JsRumor`
for it.

The order steps below follow **the buyer's client**. It receives every message the order machine
needs, and it holds the stored payment requests the receipt checks compare against. Every order
state named in this section is the state of the buyer's own order. The provider's
client builds and sends its own messages at the matching steps; [The provider's side](#the-providers-side)
walks them in its own order.

Every step ends with a `Calls:` line naming the entry points the step uses, in the order it uses
them. Where a step names two calls as alternatives, both are listed. `seal` and `open` stand for
`sealAsync` and `openAsync` too.

1. **Post to the board** (§5). The provider builds an offer with `buildListingOffer`, or the buyer
   builds a request with `buildListingRequest`. Sign it and publish it.

   Calls: `buildListingOffer`, `buildListingRequest`.
2. **Read the board** (§5.5, §5.6). Check each event with `verifySignedEvent` and read it with
   `decodeListing`. A relay can serve a listing that its author never wrote, and `decodeListing` does not
   look at the signature, so drop every event that is not `verified`. Relays OR a multi-value
   filter, so re-check each result with `matchesBoard`. Before acting on a listing, ask
   `listingActivity` or `checkDeadlines`. Show `totalMsat`, which is what the buyer pays, with the price
   and the fee that make it up.

   Calls: `verifySignedEvent`, `decodeListing`, `matchesBoard`, `listingActivity`, `checkDeadlines`.
3. **Bid** (§6), where the listing invites it: `buildBid` for a public bid, or `buildPrivateBid`
   sealed to the listing's author. Check each public bid with `verifySignedEvent` and read it with
   `decodeBid`, as in step 2: a bid that nobody signed can name any bidder, and a fee for whoever wrote
   it. Open private bids and read them with `decodePrivateBid`. A bid creates no obligation and moves no
   order, but a `fee` tag on it binds the bidder (§8.4). Show each bid's `totalMsat` and its fee, and
   compare bids by the total: a fee can make the bid with the lower price the dearer one.

   Calls: `buildBid`, `buildPrivateBid`, `seal`, `verifySignedEvent`, `decodeBid`, `open`, `decodePrivateBid`.
4. **Propose** (§7.5). The buyer draws a new order id — 32 bytes from a secure random source, as
   64 hex characters (§7.4) — builds the proposal with `buildProposalAgainst`, then seals and sends
   it. If the buyer chose a public bid, build it with `buildProposalForBid` instead: it copies the
   bid's price, `fee`, fee recipient and `deliver_by`, so do not type them again. It is refused unless
   the buyer sends it to the provider — on a request, the request's author to the bidder; on an
   offer, the bidder to the offer's author. Its `acceptBy` is the proposal's `expiration`, and must
   be before the bid's `deliver_by`; once the clock has reached either, nothing is built.
   `buildProposalAgainst` too builds nothing once the `deliver_by` in your terms has passed
   (`DELIVERY_PASSED`): nobody can deliver such an order in time. On a request, only its author orders
   (§7.5): the provider's client refuses anybody else's proposal. `buildProposalAgainst` does not check
   this, so compare the request's `authorPubkey` with your user's key first. Either call
   also builds nothing when the fee recipient is the buyer's own key, the envelope's author
   (`FEE_RECIPIENT_IS_BUYER`): §8.1 says the buyer is never its own fee recipient. For a bid, that is
   the fee recipient the bid names.

   Before publishing the proposal, open the `toSelf` copy of it that `seal` answered and read it with
   `decodeProposal`. Always show the user `totalMsat`, and for every fee `feeBasisPoints`, `feeMsat` and
   `feeRecipient`, however small the fee is. When `feeConfirmationRequired` is true, the fee is above
   §8.1's line: publish nothing until the user confirms it. That
   value is an answer, not a refusal: nothing in this library checks that you asked. The listing and
   the bid carry `feeConfirmationRequired` and `totalMsat` too, so you can show both before building.

   Ask the same decoded proposal `feeRecipientIsProvider`, with the provider's key as you know it
   from the listing or the bid. When it is true, the provider is also the fee recipient. §8.1 allows
   that only where the provider really acts as an agent, so tell the user before you publish the
   proposal. This too is a warning, not a refusal: the proposal still builds, and nothing in this
   library checks that you told them. Once the order is accepted, the order answers
   `feeRecipientIsProvider` as well, for the provider key it accepted.

   The buyer keeps the `toSelf` copy of its proposal. It starts its order from that copy with
   `openOrderFromProposal`, which takes the order id and terms from the proposal itself, so do not type
   them again. That call *is* the proposal step: the order starts in `proposed`, and stepping it again
   with a `proposal` event is refused. It checks nothing about the provider; only step 5 moves the order
   on. Read the proposal with `decodeProposal` and keep its `terms`: step 8 checks the provider's
   receipt against them. Keep the opened proposal itself too: steps 5, 6 and 9 hand it back. They
   refuse, with `NOT_THIS_ORDERS_PROPOSAL`, a proposal written by another key, one with other terms, or
   one naming another fee recipient, even under the same order id. Always hand back the copy you kept.

   Calls: `buildProposalAgainst`, `buildProposalForBid`, `seal`, `open`, `openOrderFromProposal`, `decodeProposal`.
5. **Accept** (§7.6). The provider opens the proposal and reads it with `decodeProposal`. It checks the
   order id and the price, shows the user the fee and the total, and gets a confirmation when
   `feeConfirmationRequired` is true, as
   [The provider's side](#the-providers-side) says. It then builds the acceptance with
   `buildAgreementAgainst`, then seals and sends it. The buyer opens it, can ask
   `checkAcceptance` whether it is an acceptance or a counter-proposal, and steps the order with
   `stepOrderWithStatusUpdate`. Give it the proposal you kept in step 4, the acceptance as `open`
   answered it, and the provider's key as you know it from the listing or the bid, not from either
   message. It checks that both messages are for this order, and makes the same acceptance check as
   `checkAcceptance`, so a counter-proposal or an acceptance from another key does not move the order.
   Once the order is accepted, it records the provider key the acceptance was checked against. From then
   on, steps 6 and 9 and every later status update must be given that same key: another key is refused
   with `PROVIDER_NOT_THIS_ORDERS`, and the order does not move.

   Calls: `open`, `decodeProposal`, `buildAgreementAgainst`, `seal`, `checkAcceptance`, `stepOrderWithStatusUpdate`.
6. **Commit to the deliverable** (§10.1). The provider builds `buildCommitment`, seals and sends it. The
   buyer opens it and steps the order with `stepOrderWithCommitment`, giving it the proposal, the
   commitment and the provider's key as in step 5. Like step 5's call, it refuses a proposal from
   another key or with other terms, and a provider key that is not the accepted one. It refuses a commitment for another
   order, one that carries the decryption key (§10.1), and one sealed by a key that is not a party to the
   order. A commitment the fee recipient sealed is refused too, with `WRONG_SENDER`: only the provider
   commits. Otherwise the order records that the key check was made. Read the commitment with `decodeCommitment` for
   its `url`, which step 10 fetches from.

   Calls: `buildCommitment`, `seal`, `open`, `stepOrderWithCommitment`, `decodeCommitment`.
7. **Request payment** (§8.6, §8.7). Where the terms give a non-zero fee, the buyer first tells the fee
   recipient about the order: once the order is `committed`, call `proposalForFeeRecipient` with the
   order, the proposal you kept in step 4 and the provider's key as in step 5. It answers the proposal,
   unchanged, as an `event`, and the fee recipient's key, read from the fee term, as `recipientPubkey`.
   Seal and send that `event` to `recipientPubkey`. It is refused, and gives nothing to send, for an
   order that is not `committed` (`ORDER_NOT_COMMITTED`), for a proposal another key wrote, with other
   terms or naming another fee recipient (`NOT_THIS_ORDERS_PROPOSAL`), and for an order that owes no fee
   (`NO_FEE_TO_REQUEST`). Without this copy the fee recipient
   knows of no order and sends no request, so the order cannot reach `awaiting_payment`. The provider
   builds `buildPaymentRequest`, seals and sends it; the fee recipient builds its own from the copy, as
   [The fee recipient's side](#the-fee-recipients-side) says. The buyer opens each and accepts it with
   `acceptPaymentRequest`, which writes the record to the store. For a fee request, give
   `acceptPaymentRequest` its `earlierPoints` parameter: a `JsFeeTermSighting` for each earlier point
   where the `fee` tag appeared, or was absent (§8.4). At least the proposal (`ORDER_PROPOSAL`) and
   the acceptance (`ACCEPTANCE`) must be among them, or the request is refused
   `FEE_TERM_POINT_MISSING`. Get them from the library rather than copying a `fee` tag yourself:
   `proposalFeeSighting` on the proposal you kept in step 4, and `acceptanceFeeSighting` on the
   acceptance. Each answers a result: take its `sighting` when `ok`. They only read the message's own
   `fee` tag; comparing the points is `acceptPaymentRequest`'s job. Keep both sightings for step 8. If
   the order came from a bid, add the bid's point too: get it from `bidFeeSighting` for a public bid or
   `privateBidFeeSighting` for a private one. A bid with no `fee` tag gives a sighting with no `feeTag`,
   which the comparison skips (§8.4). Then the buyer steps the order with `payment_requests_received`,
   passing the accepted records. A second request for a payee whose request is already stored changes
   nothing, whatever it is refused for (§8.6).

   One payment can settle only one of the two payees. Of two requests with one payment hash, the fee's
   is the one refused, whichever came first (§8.6). A fee request with the payment hash of the stored
   provider request is refused `INVOICE_STORED_FOR_OTHER_PAYEE`. Do not pay it. A provider request with
   the payment hash of the stored fee request is accepted, and the fee request is taken out of the
   store. Pass the order to `acceptPaymentRequest` as its last argument: a fee request whose receipt is
   recorded on the order stays, and then the provider's request is the one refused. After accepting a
   provider request, read the store again before you show or pay a fee invoice. An order that lost its
   fee request this way waits for a valid one, and the user can cancel.

   A request whose fee term differs from the agreed one is refused `FEE_TERM_MISMATCH` and changes no
   state (§8.4). Show it as a terms mismatch. The user can cancel before the provider is paid. Do not
   cancel on the user's behalf: the message can come from the fee recipient, which has no say in the
   order.

   Before any payment, an order whose `fee_msat` is not `0` waits in `committed` for the fee request
   (§8.8). Show the provider's invoice as payable only once the order is `awaiting_payment`. The text
   after step 10 says what to show while the order waits.

   Calls: `proposalForFeeRecipient`, `seal`, `buildPaymentRequest`, `open`, `proposalFeeSighting`, `acceptanceFeeSighting`, `bidFeeSighting`, `privateBidFeeSighting`, `acceptPaymentRequest`, `stepOrder`.
8. **Pay and check the receipts** (§9). The buyer pays each invoice with its own wallet, builds
   `buildReceipt` for each payment, then seals and sends it. The buyer opens its own `toSelf` copy of
   each receipt and checks it against the stored request. For the provider's payment, use
   `verifySettlement` with the proposal's `terms` you kept in step 4 and the buyer's own key as
   `buyerPubkey`. A receipt counts only when the buyer sealed it (§9.2): the provider knows the
   preimage of its own invoice before anybody pays it, so one sealed by any other key is refused
   `RECEIPT_NOT_FROM_BUYER`. Without `buyerPubkey` nothing is compared, and `settlement.buyerChecked` is
   false. An order started from the proposal then compares the key itself. An order started from typed
   terms knows no buyer, and refuses the settlement with `RECEIPT_SENDER_NOT_CHECKED`.
   Read `settlement.evidenced` on the answer, not `ok`. Then the buyer steps the
   order with `receipts_verified`, passing that settlement alone, as soon as it has it. The order enters
   `paid` on the provider's receipt and does not wait for the fee's (§11.2). It does so from
   `awaiting_payment`, and from `committed` where the fee request has not arrived (§8.8). Read
   `stepOrder`'s answer rather than assuming the order moved.

   The fee's receipt is checked and recorded on its own, before or after that. Use
   `verifyFeeReceipt` with the order and `earlierPoints`: step 7's sightings plus the fee payment
   request's (`FEE_PAYMENT_REQUEST`), from `paymentRequestFeeSighting`. Give it the fee request, the
   proposal, the acceptance and the provider's key. It reads the request against that acceptance, as step
   7's acceptance of the request did, and compares its `fee` tag with no other point. The order can be
   `awaiting_payment`, `paid`, `released` or `settled`. An order started from typed terms instead of from
   the proposal records no buyer: name the buyer in `buyerPubkey` here too, or the receipt is refused
   with `RECEIPT_SENDER_NOT_CHECKED`. When `settlement.evidenced`
   is true, hand the settlement to `recordFeeReceipt`, which answers the order in the same state with the
   receipt recorded:

   ```js
   const fee = verifyFeeReceipt(feeReceipt, store, order, earlierPoints);
   if (fee.ok && fee.settlement.evidenced) {
     const recorded = recordFeeReceipt(order, fee.settlement);
     if (recorded.ok) order = recorded.order; // same state, order.feeOpen is now false
   }
   ```

   `feeOpen` on the order is true while the terms name a fee and no receipt for it has been recorded. It
   says nothing more. A `paid`, `released` or `settled` order can answer true: show that next to the
   order's state, not in place of it. A fee invoice that cannot be paid keeps the order from nothing.

   Ask the user for the fee only while it can be paid: the store holds a fee request and its invoice has
   not expired. A fee invoice that expired unpaid is not replaced (§8.6), so the fee can no longer be paid
   through this order. Where the order became `paid` from `committed`, a fee request that arrives
   afterwards can still be accepted as in step 7 and paid. It moves no state: do not step the order with
   `payment_requests_received`, and record the fee's receipt as above.

   Calls: `buildReceipt`, `seal`, `open`, `verifySettlement`, `stepOrder`, `paymentRequestFeeSighting`, `verifyFeeReceipt`, `recordFeeReceipt`.
9. **Release** (§10.3). The provider builds `buildReleaseAfterPayment` from its own commitment and
   the settlement its own `verifySettlement` call answered for the buyer's receipt of its invoice. It
   is refused unless that settlement is evidenced, is the provider's payment and is for the
   commitment's order. For a free order, which has no payment to check, the provider builds
   `buildRelease` instead. The provider seals and sends the release. The buyer opens it and
   steps the order with `stepOrderWithRelease`, giving it the proposal, the release and the provider's
   key as in step 5. Like step 5's call, it refuses a proposal from another key or with other terms,
   and a provider key that is not the accepted one. It refuses a release for another order, and one sealed by
   a key that is not a party to the order. Otherwise the order records that the release was checked
   against this order.
   A release whose values differ from the commitment moves the order to `disputed`, so read the
   answer's state rather than assuming `released`.
   A release can arrive while the buyer's order is still `awaiting_payment`, because the provider
   checks the receipt for itself; `stepOrderWithRelease` then refuses it `RELEASE_ORDER_NOT_PAID`. Keep
   the release, and step the order with it once the order is `paid`, before any deadline check (§10.3).

   Calls: `verifySettlement`, `buildReleaseAfterPayment`, `buildRelease`, `seal`, `open`, `stepOrderWithRelease`.
10. **Check the delivery** (§10.4). The buyer fetches the file and checks it with `verifyServedBytes`.
    Only if that answers `ok`, decrypt the file. If it decrypts, step the order with
    `delivery_verified`, passing the served and decrypted bytes. If it does not, step it with
    `delivery_refused` and `BLOB_DID_NOT_DECRYPT`. When `verifyServedBytes` or the
    `delivery_verified` step refuses, read `deliveryFailure` on the answer.
    If it is set, step the order with `delivery_refused` and that value. It is set only when the bytes
    do not hash to the commitment's value. For any other refusal, such as a size refusal, it is not set,
    and the library names no `delivery_refused` value. Reading it never moves the order.

    Calls: `verifyServedBytes`, `stepOrder`.

Along the way, either side can send a chat message with `buildChat` and a status update (for
example `cancelled`) with `buildStatusUpdate`, reading a status update with `decodeStatusUpdate`.
Step the order on a status update you receive with `stepOrderWithStatusUpdate`, as in step 5. It
works out from the proposal which party sent the update, so do not say who sent it yourself: an
update from a key that is not exactly one of the buyer, the provider and the fee recipient moves
nothing, and the order decides what each party may do. As in step 5, the proposal must have the
author, the terms and the fee recipient of the one the order was started from (a proposal naming
another fee recipient is refused `NOT_THIS_ORDERS_PROPOSAL`), and
once the order is accepted the provider key must be the accepted one; otherwise nothing moves. The three `stepOrderWith…` calls work only on an order started with
`openOrderFromProposal`. An order started with `openOrder`, from an order id and terms you typed, has
no proposal of its own to compare with, so all three refuse it with `NOT_THIS_ORDERS_PROPOSAL`.
To show who sent a chat message on an order, ask `partyOf` with the proposal, the provider's key and the key `open` gave for the message,
rather than labelling it yourself. It answers no party for a key that is not exactly one of those
three. A private bid comes before any proposal, so `partyOf` cannot label one: its sender is the key
`open` gave. Step the order with `clock_checked` whenever your client wants deadlines applied. An
order only moves when `stepOrder` or one of the `stepOrderWith…` calls says it did, so always read
its answer.

Before any payment, a fee-bearing order can wait at `committed` for the fee request (§8.8). Read the
wait from the order and the store: its `state` is `COMMITTED`, `feePayeeRequired` is true, and the
store's `find` for the order id and `fee` answers no record. Show it as waiting for the fee request,
not as any party's fault, and offer the user a cancellation while it lasts. A fee request refused
`FEE_TERM_MISMATCH` is §8.4's terms mismatch, not this wait, so show that instead.

The wait ends on a deadline only when you step the order with `clock_checked` (§8.8, §7.5): once the
terms' `expiration` has passed, the order reads `EXPIRED`. When that step is refused
`NO_DEADLINE_TO_CHECK`, the terms carry no `expiration`, so show that the wait has no deadline.

A verified payment to the provider ends the wait too (§8.8). Check the buyer's receipt and step the
order with `receipts_verified` while it is `COMMITTED`, as in step 8, and it reads `PAID`. From then on
neither a cancellation nor the `expiration` changes it. Offer the receipt before you step the order with
a cancellation or with `clock_checked`, so that an order that was paid is not closed as unpaid.

To cancel (§8.8), build a `cancelled` status update with `buildStatusUpdate`, seal it and send it to
the provider. Open the `toSelf` copy `seal` answered and step the order with it through
`stepOrderWithStatusUpdate`, as in step 5; the order reads `CANCELLED`. A fee request that arrives
later can still be accepted into the store, because `acceptPaymentRequest` does not read the order's
state, but it does not move the order: `payment_requests_received` is refused `STATE_IS_TERMINAL`. Do
not pay it.
A cancel does not recover a payment the user already made, and it does not stop a provider's
release, which reads the provider's own check of the receipt rather than your order.

If the provider's invoice expires while the order waits, the order still enters `awaiting_payment`
once the fee request arrives, and the store does not replace that invoice: a second request from the
provider is refused `REQUEST_ALREADY_STORED` (§8.8). Cancel instead. To start again, go back to step
4 with a new order id; the provider need not accept. `buildProposalForBid` keeps the bid's `fee`, so
changing the fee needs another bid or, on an offer, a proposal built with `buildProposalAgainst`.

---

## The provider's side

The same trade, followed by **the provider's client**. The provider never pays, so it never builds a
receipt. What it has to get right is that it releases the deliverable only once the library has
checked the buyer's payment of its own invoice (§10.3).

These steps open no order machine. The release rests on the evidenced settlement that step 5 answers
for the provider's own invoice (§9.2). The release does not wait for the fee, and a provider that is
not also the fee recipient does not see the fee request or the fee paid. A provider that keeps an order
of its own steps it like the buyer's. Step it with `receipts_verified` and the settlement step 5
answers: the order goes from `committed` to `paid` without the fee request (§11.2).

Several later calls take a `JsRumor` for a message the provider handled earlier: the buyer's
proposal, and its own acceptance, commitment and payment request. `open` answers each of them, its
own messages from their `toSelf` copies. Keep each one.

1. **Post or bid** (§5, §6). Post an offer with `buildListingOffer`, sign it and publish it. Or read
   the requests on the board: check each event with `verifySignedEvent`, read it with `decodeListing`,
   re-check it with `matchesBoard`, ask `checkDeadlines` before acting on one, and bid: `buildBid` for a
   public bid, or `buildPrivateBid` sealed to the request's author. Keep the price of each bid: step 2
   compares an order with it.

   Calls: `buildListingOffer`, `verifySignedEvent`, `decodeListing`, `matchesBoard`, `checkDeadlines`, `buildBid`, `buildPrivateBid`, `seal`.
2. **Open and answer a proposal** (§7.5, §7.6). Open the buyer's proposal and read its terms with
   `decodeProposal`, and keep its `terms`: step 5 checks the buyer's receipt against them. The library
   holds neither your user's orders nor the prices your user agreed to, so two checks are yours:

   - **The order id.** It belongs to the first proposal that used it (§7.4). Keep a record of every order
     of your user by its id, bought and sold, and keep it when the order has ended. Refuse a proposal
     under an id that another order has, whoever sent it, and let it replace nothing. A proposal with the
     same `idHex` is the same message again, and not a second one.
   - **The price.** `priceMsat` is what the buyer wrote, and can be `0`. Compare it with the price your
     user asks for: the offer's, the one in the bid your user made on the request, or the one in a
     counter-offer that your user agreed to. Do not accept another price, unless your user saw that price
     and agreed to it. `buildAgreementAgainst` refuses no price, and compares it with an offer's only:
     `checksNotPerformedHere` on its answer names `PRICE` when the two differ, and always on a request.

   Show the user `totalMsat`, and for every fee `feeBasisPoints`, `feeMsat` and `feeRecipient`. When
   `feeConfirmationRequired` is true, the fee is above §8.1's line: build no acceptance until the user
   confirms it.
   Nothing in this library checks that you asked. Ask the decoded proposal `feeRecipientIsProvider`
   with your own key, too. When it is true, the proposal names you as the fee recipient: tell the
   user so before building the acceptance, because §8.1 allows that only where the provider really
   acts as an agent. It is a warning, not a refusal, and nothing checks that you told them.

   To accept, build the acceptance with `buildAgreementAgainst`, giving it the listing the proposal is
   for: your user's own offer, or a request your user bid on. Take it from your own records, by the whole
   coordinate that the proposal names, and answer no proposal for a listing that is not there. Do not take
   it from a relay instead: anybody can post an offer with the same `d` value or title as your user's, at a
   price of their own, and order on it. The acceptance is refused, and nothing is built, when the
   proposal is for another listing, when the listing is a request and somebody other than its author
   ordered on it (§7.5), when the listing is an offer that your user did not post (§7.6), when the
   listing has expired, when the clock has reached the proposal's own `deliver_by` (`DELIVERY_PASSED`),
   or when it has reached the proposal's own `expiration`, which is the deadline for accepting it
   (`PROPOSAL_EXPIRED`). Where one of them carries a deadline and your clock gives no reading, it is
   refused too. Seal and send the acceptance, then open its `toSelf` copy.

   Calls: `open`, `decodeProposal`, `buildAgreementAgainst`, `seal`.
3. **Commit to the deliverable** (§10.1). Encrypt the file (§10.2) and build the commitment with
   `buildCommitment`. It goes before any payment request. Seal and send it, then open its `toSelf`
   copy: step 6 builds the release from that copy.

   Calls: `buildCommitment`, `seal`, `open`.
4. **Request payment and keep the request** (§8.6). Keep the invoice that you make for the order with
   the order's record. Before you send a payment request, ask the store's `find` for the order id and
   `provider`. When it answers a request with another `invoice`, somebody else's bill is stored under your
   order id. Stop the order for good: send no payment request, and release nothing. When the `invoice` is
   the order's own, the order has its bill, and a second one is refused. Otherwise build a payment request
   for the invoice with `buildPaymentRequest`, payee `provider`, for exactly the price. When it was not
   sealed, for example because the signer declined, build it again for the same invoice. Seal and send
   it, then open its `toSelf` copy and accept it into your own store with `acceptPaymentRequest`, giving
   it the proposal, your acceptance and your own key as the provider. `acceptPaymentRequest` reads your
   clock, and refuses with `CLOCK_UNAVAILABLE` if it has none.

   An order can need another invoice in two cases. Your store refused the request because its invoice is
   not for the price (`INVOICE_AMOUNT_MISMATCH`, or `INVOICE_AMOUNT_MISSING`): the buyer's client refuses
   it for the same reason. Or the invoice expired before any relay took the request, and your wallet has
   no payment for it. Take the invoice out of the order's record then, and bill the order with another
   one. In every other case the order keeps its invoice, because the buyer may have paid it.

   Step 5 checks a receipt against the request that is in the store, whoever sealed it. With none there,
   every receipt is refused `NO_STORED_REQUEST`: keep such a receipt, and check it again once your request
   is in the store, as it is after the orders are rebuilt. When your own was refused
   `REQUEST_ALREADY_STORED`, a receipt for the one that is there passes step 5, although nobody paid
   yours. So ask `find` again before you release, and stop the order when it answers another `invoice`
   than the order's own.

   Calls: `buildPaymentRequest`, `seal`, `open`, `acceptPaymentRequest`.
5. **Check the buyer's receipt** (§9.2). When the buyer's receipt for your invoice arrives, open it
   and check it with `verifySettlement`, giving it your store, the proposal's `terms` from step 2 and
   the proposal's `buyer` as `buyerPubkey`, so that a receipt from any other key is refused
   `RECEIPT_NOT_FROM_BUYER`.
   Your acceptance copied those terms, so they are the terms you accepted. Read
   `settlement.evidenced` on the answer, not `ok`: a receipt on a rail with no evidence rule, such as
   `bitcoin`, is answered `ok` and evidences nothing (§9.4). Your wallet saying "paid" is not
   evidence either (§9.1).

   Calls: `open`, `verifySettlement`.
6. **Release** (§10.3). Build the release with `buildReleaseAfterPayment`, giving it your commitment
   from step 3, the settlement step 5 answered, and the key and nonce you encrypted the file with. It
   copies the order and the commitment's values, so do not type them again. It is refused, and builds
   nothing, unless the settlement is evidenced, is the provider's payment, and is for the commitment's
   order, unless the commitment was sealed by the author you are building as, and unless the receipt
   was sealed by a key the release is addressed to, which is the buyer's. It is refused
   `RELEASE_REQUEST_NOT_OWN` when the payment request that was paid is not one you sealed yourself: the
   writer of a bill knows its preimage without anybody paying it (§9.2). The fee invoice and
   the fee receipt pass only between the buyer and the fee recipient. This call does not ask for them,
   and the release does not wait for the fee. A free order, with a price of `0`, has no payment to check, and `buildReleaseAfterPayment`
   refuses it: build its release with `buildRelease` instead, skipping steps 4 and 5. Do this only for an
   order whose price your user set to `0`, as step 2 checks. Seal and send the
   release.

   Calls: `buildReleaseAfterPayment`, `buildRelease`, `seal`.

A buyer can cancel before its own order is `paid` (§8.8). Its `cancelled` status update reaches
you sealed like any other message; read it with `decodeStatusUpdate`. An order machine you keep stays
`paid` when the cancel arrives after you counted the buyer's receipt. If it counted the cancel first, it
reads `cancelled` even when you were paid, so do not show that as unpaid. A cancel changes nothing
`buildReleaseAfterPayment` checks. If the buyer proposes a
new order, it needs a new file key (§10.2), a new commitment and a new invoice.

The following three functions are the checks of steps 2 and 4 to 6, in the order in which a provider's
client calls them. Each one answers what there is to seal and send, or why there is nothing:

```js
// `client` stands for your own code. `environment` and `store` are the ones of "What your client
// supplies". `envelopeTo(pubkey)` answers a JsRumorEnvelope with the user's key, the
// current time and that one `p` key.
// `orders` is a Map from order id to your record of that order, for every order of the user, bought or
// sold. Nothing is ever taken out of it. An order that the user places goes in before its proposal is
// sent, as { bought: true }. On disk, a record holds gift wraps in place of the opened messages.
// `listing` is the user's own offer, or the request that the user bid on, from the user's own records.
const refused = (reason) => ({ ok: false, reason });

// Step 2. `rumor` is the opened proposal. `askedMsat` is the price that the user asks for, as a string:
// the offer's, or the one in the user's bid on the request. Put the opened `toSelf` copy of the answer
// into the order's record as `acceptance`, and that of the commitment of step 3 as `commitment`.
function answerProposal(rumor, listing, askedMsat, client) {
  const { proposal, reason } = decodeProposal(rumor);
  if (!proposal) return refused(reason);
  const order = client.orders.get(proposal.orderIdHex) ?? { proposalIdHex: rumor.idHex, proposal: rumor };
  if (order.proposalIdHex !== rumor.idHex) return refused("ORDER_ID_IN_USE"); // in either role
  client.orders.set(proposal.orderIdHex, order);
  if (order.acceptance) return refused("ALREADY_ACCEPTED");
  if (proposal.priceMsat !== askedMsat) return refused("ANOTHER_PRICE"); // "0" is one, too
  if (proposal.feeConfirmationRequired && !order.feeConfirmed) return refused("FEE_NOT_CONFIRMED");
  return buildAgreementAgainst(listing, client.environment, client.envelopeTo(proposal.buyer), rumor);
}

// Step 4, before anything is sent. `invoice` is the user's own, for exactly the price. Until the answer
// is sealed, the function can be called again with the same invoice. `delete order.invoice` makes way for
// another one, in the two cases that step 4 names.
function billOrder(orderIdHex, invoice, client) {
  const order = client.orders.get(orderIdHex);
  if (!order?.commitment) return refused("NOTHING_COMMITTED");
  const stored = client.store.find(orderIdHex, "provider");
  if (stored && stored.invoice !== order.invoice) order.stopped = true; // not this order's bill
  if (order.stopped) return refused("ORDER_STOPPED");
  if (stored) return refused("ALREADY_BILLED");
  if (order.invoice && order.invoice !== invoice) return refused("ANOTHER_INVOICE_IS_OUT");
  const { buyer } = decodeProposal(order.proposal).proposal;
  const built = buildPaymentRequest(client.envelopeTo(buyer), orderIdHex, "provider", invoice);
  if (built.ok) order.invoice = invoice;
  return built;
}

// Steps 5 and 6. `rumor` is the opened receipt. `key` and `nonce` are those the file was encrypted with.
function releaseOrder(rumor, key, nonce, client) {
  const order = client.orders.get(rumor.orderIdHex);
  if (!order?.invoice || order.stopped) return refused("NOTHING_TO_RELEASE");
  const stored = client.store.find(rumor.orderIdHex, "provider"); // nothing: NO_STORED_REQUEST, below
  if (stored && stored.invoice !== order.invoice) return refused("ANOTHER_BILL");
  const { terms, buyer } = decodeProposal(order.proposal).proposal;
  const { settlement, reason } = verifySettlement(rumor, client.store, terms, buyer);
  if (!settlement?.evidenced) return refused(reason ?? "NOT_EVIDENCED");
  return buildReleaseAfterPayment(client.envelopeTo(buyer), order.commitment, settlement, key, nonce);
}
```

`answerProposal` can be called again with the same proposal, for example with the price in it as
`askedMsat` once the user has seen that price and agreed to it, or with `feeConfirmed: true` in the
order's record once the user has confirmed the fee. Between `billOrder` and `releaseOrder`,
accept the opened `toSelf` copy of the payment request into the store, as step 4 says.

---

## The fee recipient's side

The same trade, followed by **the fee recipient's client**, where the terms give a non-zero fee. The
fee recipient learns of the order only from the copy of the proposal the buyer sends it (§8.7), and it
acts only on that copy: it types no order id, no terms and no buyer key. Where the fee recipient is the
provider (§8.1), the provider receives the proposal a second time, as this copy.

1. **Open the copy** (§8.7). Open the gift wrap the buyer sealed to you. `open` answers the proposal,
   and its `author` is the buyer's key. Read its terms with `decodeProposal` if you want to show them.
   The copy is not evidence that the provider accepted, committed or was paid (§8.7): it only tells you
   what the buyer says the order is and what fee it would owe you. Keep the copy as `open` answered it.

   Calls: `open`, `decodeProposal`.
2. **Request the fee and seal it to the buyer** (§8.6). Build the request with
   `buildFeeRequestFromProposal`, giving it an envelope with your own key as the author and the copy's
   `author` as the one `p` key, the copy, and your invoice for exactly the fee. It reads the order id,
   the terms and your key as the fee recipient from the copy. It is refused, and builds nothing, when
   your key is not the fee recipient the copy names (`NOT_THE_FEE_RECIPIENT`), when the envelope's `p`
   keys are anything but the copy's `author` alone (`NOT_ADDRESSED_TO_BUYER`), when the copy owes no fee
   (`PAYEE_NOT_REQUIRED`), and when the invoice is not for exactly the fee (`INVOICE_AMOUNT_MISMATCH`, or
   `INVOICE_AMOUNT_MISSING` for an invoice with no amount). The answer's `buyerPubkey` is the copy's
   author: seal and send the `event` to that key.

   Calls: `buildFeeRequestFromProposal`, `seal`.

A fee recipient that is not also the provider holds no acceptance, so `acceptPaymentRequest` cannot
store its invoice, and `verifySettlement` and `verifyFeeReceipt` have no stored request to check its
receipt against. It holds no order in this role. A fee is not enforced against the buyer, so the
provider can release the file and the fee may never be paid. The fee recipient cannot tell an unpaid
fee from an order that never went ahead. A buyer that cancels tells only the provider (§8.8), so a
fee recipient that is not also the provider is not told.

---

## Reviews

Reviews are optional (§19). After an order, the buyer and the provider can each publish one review of
the other: one to five stars and optional text, in a `kind:31555` event. For each review the reviewer
chooses a mode. A `NAMED` review is signed by the reviewer's own key, and the public learns that the
two traded. An `ANONYMOUS` review is signed by a key made for that one order, and the public learns
only who was reviewed. A client that does not offer reviews needs none of this section: an older
reader treats a `type=7` as an unknown type and ignores it (§7.4).

The library builds the messages and the statements, checks what arrives, verifies reviews and counts
them. Your client makes the keys and salts, signs, sends, publishes and fetches.

Each party makes two values for each order (§19.1):

- a review key: a new secp256k1 key pair for this order and this party. The buyer's public key is
  called R and the provider's Q. Keep the secret key in your client. Its backup is the secret key as
  64 lowercase hex characters, encrypted with NIP-44 from the user's own key to that same key: ask
  the user's signer to encrypt it. That is the only time the secret key leaves your client. The
  backup travels with the public key, so the user can recover the secret on another device. Only the
  user can decrypt it.
- a salt: 32 bytes from a secure random source, as 64 lowercase hex characters.

Store both per order and per role, so a browser that holds a buyer account and a provider account
keeps them apart. A statement is an event the subject signs with its own key: build it, have the
user's signer sign it, and keep the signed event as JSON with exactly the fields `id`, `pubkey`,
`created_at`, `kind`, `tags`, `content` and `sig`. A statement is never published on its own. Do not
ask a signer for standing permission to sign `kind:20404` events; a signer that shows the event's
`alt` text tells the user what the statement allows (§19.3).

An order paid with a test or simulated payment is not a real trade. Do not offer a review of it.

1. **Offer the review values** (§19.2). The provider makes Q, its backup (encrypted by the user's
   signer, as above) and a salt, and builds the two rows with `reviewKeyTags`, giving its own key
   and the buyer's key, the proposal's author. It is refused for a key or salt that is not 64
   lowercase hex characters, an empty backup, and a key equal to either party's key. Add the rows to the envelope's `extraTags` when building the acceptance
   with `buildAgreementAgainst`, then seal and send it. The rows are not terms and do not change the
   acceptance check (§7.6).

   Calls: `reviewKeyTags`, `buildAgreementAgainst`, `seal`.
2. **Send the buyer's statement** (§19.2, §19.3). Once the buyer's order is `accepted`, the buyer reads
   Q and the provider's salt off the acceptance with `readReviewKeyTags`, giving the provider's key
   and its own. Use them only when its `kind` is `carried`, and ignore its `backup`, which is the
   provider's. The buyer makes R, its backup (encrypted by the user's signer, as above) and a salt,
   builds the order statement with `buildOrderStatement`, has it signed with its own key, and builds
   the `type=7` with `buildReviewStatementMessage` from R, the backup, the salt and the signed
   statement. Seal and send
   it to the provider. Send at most one for an order, and none for an order the buyer cancelled. It
   moves no order (§11.2).

   Calls: `readReviewKeyTags`, `buildOrderStatement`, `buildReviewStatementMessage`, `seal`.
3. **Check the buyer's statement** (§19.2). The provider opens the `type=7` and checks it with
   `checkReviewStatementMessage`, giving the proposal it kept, its own key, Q and its salt. Use the
   first one whose answer is `valid` and ignore any later one. Keep its `buyerReviewKey`, its
   `buyerSalt` and its `statement`. `decodeReviewStatementMessage` reads the message without checking
   it, for display only.

   Calls: `open`, `checkReviewStatementMessage`, `decodeReviewStatementMessage`.
4. **Put the bill statement on the bill** (§19.2, §19.3). With a valid `type=7`, the provider builds
   the bill statement with `buildBillStatement` from its own key, the invoice of its payment request,
   and the buyer's review key, salt and key. It reads the payment hash off the invoice. The provider
   has it signed with its own key, reads the signed JSON back with `checkStatement`, and turns the
   `statement` it answers into a row with `reviewStatementTag`. Add the row to the envelope's
   `extraTags` when building the `payee=provider` request with `buildPaymentRequest`, then seal and
   send it. Without a valid `type=7`, the provider can tell the user it will not be able to review the
   buyer, and sends the request without the row. Never hold the request back for that reason.

   Calls: `buildBillStatement`, `checkStatement`, `reviewStatementTag`, `buildPaymentRequest`, `seal`.
5. **Check the bill before paying** (§19.2). Before showing the pay form, a buyer that sent a `type=7`
   checks the provider's request with `checkBillStatement`, giving the proposal and the acceptance it
   kept, the provider's key as in step 5 of [One trade, in order](#one-trade-in-order), R and its
   salt. Unless the answer is `valid`,
   tell the user before payment that this order cannot be reviewed. An `absent` answer means the
   request carries no statement. Keep the `statement` of a `valid` answer.

   Calls: `open`, `checkBillStatement`.
6. **Write the review** (§19.4, §19.8). A buyer can review once its order is `paid`, and in every later
   state. When the provider's cancellation arrived before the buyer's receipt was counted, the
   buyer can still review once its own receipt for the provider invoice verifies and the bill
   statement is valid. A free order has no bill, so its buyer cannot review the provider. A
   provider can review from the time it holds a valid `type=7`, in every later state, `cancelled`
   included. Build the
   review with `buildReview`: the `statement` from step 3 or 5, the mode token `NAMED` or `ANONYMOUS`,
   the stars, the text and the clock reading. A review of a provider also takes the preimage of the
   paid invoice. A named review also takes the reviewer's own key and its own salt. Pass the order
   id, the listing coordinate and the listing title as `forbidden`, so text that contains one of them
   is refused, as text containing an invoice is. For an anonymous review, also pass the reviewer's
   own key, as hex and as npub. The review's `created_at` is the start of the UTC day, which
   `reviewCreatedAt` answers on its own. Sign a named review with the user's own key. Sign an
   anonymous review in your client with the review key's secret: a BIP-340 signature over the event
   id that `unsignedJson()` carries. Never ask the user's signer to sign with that secret.

   Calls: `buildReview`, `reviewCreatedAt`.
7. **Publish the review** (§19.9). Check the signed review with `decodeReview` first; publish it only
   when its `kind` is `review`. Publish a named review to the reviewer's write relays, the subject's
   read relays (NIP-65) and your default relays. Publish an anonymous review, and every later version
   of it, after a random delay of 1 to 48 hours, over a new relay connection that does not
   authenticate (NIP-42) and carries nothing else, one review per connection, to the subject's read
   relays and your default relays. Do not send it through the user's own relays or local store, and
   add no `client` tag. Keep the queue of waiting anonymous reviews in your client's own storage, as
   the inputs of step 6 rather than signed events: build, sign and check each one only when its delay
   has passed, so its `created_at` is the day it is published, not the day it was written.

   Calls: `decodeReview`.
8. **Edit, withdraw or change the mode** (§19.7). An edit is a new version built with `buildReview`
   from the same statement, mode, key and salt, with the earlier version's `created_at` as
   `previousSeconds`. To get the statement back, read the `review_statement` of the earlier version
   with `checkStatement`. A withdrawal is built with `buildReviewWithdrawal`, giving the subject, the
   key that signed the review and the earlier `created_at`, and is signed and published the same way.
   To change a named review to an anonymous one, withdraw the named one first. Warn the user before
   either change of mode: a named review ties the reviewer to its review key, and copies of a
   withdrawn review can remain. A reviewer has one named review of each person: a named review of a
   later order with the same person replaces the earlier one, so tell the user before publishing it.

   Calls: `buildReview`, `checkStatement`, `buildReviewWithdrawal`.
9. **Fetch and count** (§19.6, §19.9). Fetch reviews from your default relays and the subjects' read
   relays with the filter `{"kinds": [31555], "#p": [...], "#t": ["nenya"]}`. Pass every event a
   subject has, as JSON, to `scoreReviews`, with the keys the user muted. The score is
   `named.total.points`, shown with `named.total.count`. Show the `anonymous` tallies apart and never
   add them to the score. `counted` lists the reviews that count, each with its `mode` and `role`;
   `notChecked` counts the events whose signatures got no verdict. With no `verifySchnorr` in the
   environment, nothing counts. Show a subject's reviews only from `counted`: a review read on its own
   with `decodeReview` can be an older version that a newer version or a withdrawal replaced (§19.6).
   `verifySignedEvent` checks the id and signature of any other signed event the same way.

   Calls: `scoreReviews`, `decodeReview`, `verifySignedEvent`.
10. **Recover on a new device** (§19.1). Replay the sealed messages. The provider opens its own copy of
    its acceptance, and the buyer its own copy of its `type=7`, and each reads its review key, backup
    and salt with `readReviewKeyTags`. Decrypt the backup with NIP-44 from the user's own key to get
    the secret key. Run step 3's or step 5's check again on the replayed messages to get the statement
    back. The buyer gets the preimage back from its own copy of its receipt (`kind:17`): it is the
    fourth element of the receipt's `payment` tag (§9.2).

    Calls: `open`, `readReviewKeyTags`, `checkReviewStatementMessage`, `checkBillStatement`.

If your client offers reviews, the specification (§13) requires it to surface these residual risks as
well. No check in the library removes any of them:

- a person can review themselves from extra accounts, in either mode, and only a named review lets a
  reader weigh who wrote it
- the person reviewed knows who wrote a review of them, an anonymous one included, and could prove it
- a review of a provider publishes the payment hash and preimage of the buyer's payment, which wallet
  providers and the Lightning nodes that carried the payment can match to that payment, and from
  which the payer's wallet provider can learn which node belongs to the provider's key
- people who saw the public bids on a listing may guess who wrote a review and what the order was
- a review's day is public, and relays see when it arrives and from which network address
- a named review shows that its author and the person reviewed traded, and on which day, which
  narrows who wrote an anonymous review of its author
- a fee recipient holds the `type=1` of each order it takes a fee on (§8.7) and can match an
  anonymous review's subject and day to those orders

---

## What Nenya does not check

`capabilities()` answers the library's own statement (§17) of each conformance item: whether it is
`PERFORMED_HERE`, `PARTIAL` or `NOT_PERFORMED_HERE`, which sections it covers, and what is left to
your client. `notPerformedHere` lists the checks of signatures, payments and deliveries that the library
leaves undone, and `report` is the same statement as text. What else is left to your client is in the
`note` of each item, such as the order id and the price that a provider compares before it accepts
(§7.4, §7.6). Read both before you ship, and do not tell your users the library checks something
it reports as not performed. The library does not enforce a fee. A provider can build a release with
no fee paid, a buyer's order can be `paid` with no fee receipt recorded, and a buyer can read a release
while its own order is not `paid`; the order state reports what that party verified, not whether the
file was delivered.

Some results also report what was not done on that call. For example, `seal`'s answer carries
`notPerformedHere`, naming any signature check your environment could not perform. Show those, too.

`capabilities()` also answers `openItems`. Each is an open question of NENYA-1 (§16.2, `OPEN-4`,
`OPEN-5` and `OPEN-7`) that the library leaves unsupported: its `status` is `UNSUPPORTED`, and its
`note` says what the library does instead. Show them to your user rather than choosing a value for
any of them.

The specification (§13) requires these residual risks to be surfaced. The library has no screen, so
showing them to your user is your client's job. No check in the library removes any of them:

- a paid provider can withhold the key (§11.4)
- a buyer can receive the deliverable without paying the fee (§8)
- a blob host can disappear between commitment and download
- a partitioned relay set can hide an acceptance
- a `kind:5` deletion is advisory

---

## Entry points

Every function the JavaScript build exports, each listed once. The parameters and fields are in
`nenya.d.ts`.

- `decodeListing` — reads a listing event's JSON (§5): an offer, a draft or a request.
- `decodeBid` — reads a public bid event's JSON (§6).
- `buildListingRequest` — builds an unsigned request, `kind:30404` (§5.2).
- `buildListingOffer` — builds an unsigned offer, `kind:30402` (§5.1).
- `buildListingDraft` — builds an unsigned offer draft, `kind:30403` (§5.1).
- `buildBid` — builds an unsigned public bid, `kind:1111` (§6).
- `listingActivity` — whether a listing is still active by your clock (§4.6).
- `bidActivity` — whether a bid is still active by your clock (§4.6).
- `checkDeadlines` — whether you may act on a listing, and optionally a bid, by your clock (§5.6).
- `matchesBoard` — whether a decoded listing meets every condition of a board query (§5.5).
- `buildChat` — builds a chat rumor, `kind:14` (§7.4).
- `buildProposal` — builds an order proposal rumor, `kind:16` `type=1`, from a coordinate (§7.5).
- `buildProposalAgainst` — the same, against a decoded listing, refused if the listing has expired (§5.6) or the order's `deliver_by` has passed (§7.5).
- `buildProposalForBid` — the same, from the decoded public bid the buyer chose, with the bid's terms copied (§6, §7.5).
- `buildAgreementAgainst` — builds the provider's acceptance of a proposal against a decoded listing (§7.6).
- `buildStatusUpdate` — builds a status update rumor, `kind:16` `type=3` (§11.1).
- `buildCommitment` — builds a delivery commitment rumor, `kind:16` `type=5` (§10.1).
- `buildRelease` — builds the deliverable release rumor, `kind:15` (§10.3).
- `buildReleaseAfterPayment` — the same, from the provider's own commitment, refused unless the payment of a request the provider sealed itself was evidenced (§9.2, §10.3).
- `buildPrivateBid` — builds a private bid rumor, `kind:16` `type=6` (§6.1).
- `buildPaymentRequest` — builds a payment request rumor, `kind:16` `type=2` (§8.6).
- `buildReceipt` — builds a payment receipt rumor, `kind:17` (§9).
- `seal` — gift-wraps a rumor for the recipient and for yourself (§7.1).
- `open` — unwraps a gift wrap addressed to you and attributes its rumor (§7.1, §7.2).
- `sealAsync` — `seal`, for a signer that answers later (§7.1).
- `openAsync` — `open`, for a signer that answers later (§7.1).
- `decodeProposal` — reads an order proposal from an opened rumor (§7.5).
- `decodeStatusUpdate` — reads a status update from an opened rumor (§7.4).
- `decodePrivateBid` — reads a private bid from an opened rumor (§6.1).
- `checkAcceptance` — compares a status update with the proposal it answers: acceptance, counter-proposal or neither (§7.6).
- `partyOf` — says whether the key a rumor came from is the buyer, the provider or the fee recipient of a proposal, or none of them (§7.2, §11.2).
- `decodeCommitment` — reads a delivery commitment from an opened rumor (§10.1).
- `decodeRelease` — reads a deliverable release from an opened rumor (§10.3).
- `acceptPaymentRequest` — accepts a payment request against the proposal and acceptance, and stores it (§8.6).
- `verifySettlement` — checks a payment receipt against the stored payment request (§9.2).
- `verifyFeeReceipt` — the same, for the buyer's check of its own fee payment; it reads the buyer's order (§8.5, §9.2).
- `recordFeeReceipt` — records a verified fee receipt on the buyer's order, whose state it leaves as it is (§9.2).
- `bidFeeSighting` — the `fee` tag of a decoded public bid, as a `BID` sighting for `earlierPoints` (§8.4).
- `privateBidFeeSighting` — the same, for a private bid read from an opened rumor (§6.1, §8.4).
- `proposalFeeSighting` — the `fee` tag of an order proposal read from an opened rumor, as an `ORDER_PROPOSAL` sighting (§7.5, §8.4).
- `acceptanceFeeSighting` — the same, for the provider's acceptance, refused if the update is not `status=accepted` (§7.6, §8.4).
- `paymentRequestFeeSighting` — the same, for a payment request read against the proposal and acceptance; the point comes from its `payee` (§8.6, §8.4).
- `verifyServedBytes` — compares the bytes a provider served with the commitment (§10.4).
- `openOrder` — starts an order in the state machine (§11).
- `openOrderFromProposal` — the same, from an order proposal read from an opened rumor, so its order id and terms are the ones it carried (§7.5, §11.2).
- `stepOrder` — applies one event to an order and answers the new order or the refusal (§11.2).
- `stepOrderWithStatusUpdate` — applies a received status update to an order, with the sender's party and the order id read from the messages (§7.6, §11.2).
- `stepOrderWithCommitment` — applies a received delivery commitment to an order, read from the message, so the order records §10.1's check that it carries no key (§10.1, §11.2).
- `stepOrderWithRelease` — applies a received release to an order, read from the message, so the order records §10.3's check that it names this order (§10.3, §11.2).
- `proposalForFeeRecipient` — gives the buyer the order's proposal, unchanged, to seal to the fee recipient once the order is committed, and the fee recipient's key read from the fee term (§8.7).
- `buildFeeRequestFromProposal` — builds the fee recipient's payment request from the proposal the buyer sent it, with the order, the terms and the buyer's key to seal it to read from that proposal (§8.6, §8.7).
- `verifySignedEvent` — checks a signed event's id and its signature through your verifier (§4.1, §19.5).
- `buildBillStatement` — builds the provider's unsigned bill statement, `kind:20404`, its payment hash read off the invoice (§19.3).
- `buildOrderStatement` — builds the buyer's unsigned order statement, `kind:20404` (§19.3).
- `checkStatement` — reads a signed statement strictly and checks its signature (§19.3).
- `buildReviewStatementMessage` — builds the buyer's review statement rumor, `kind:16` `type=7` (§19.2).
- `decodeReviewStatementMessage` — reads a review statement from an opened rumor, without checking it (§19.2).
- `checkReviewStatementMessage` — the provider's check of the buyer's `type=7` (§19.2).
- `checkBillStatement` — the buyer's check of the statement on the provider's `type=2`, before paying (§19.2).
- `readReviewKeyTags` — reads a review key, its backup and a salt off a `type=3` acceptance or a `type=7` (§19.1, §19.2).
- `reviewKeyTags` — builds the provider's `review_key` and `review_salt` rows for its acceptance (§19.2).
- `reviewStatementTag` — builds the provider's `review_statement` row for its payment request (§19.2).
- `buildReview` — builds an unsigned review, `kind:31555`, named or anonymous (§19.4).
- `buildReviewWithdrawal` — builds an unsigned withdrawal of a review (§19.7).
- `reviewCreatedAt` — a review's `created_at`: the start of the UTC day, or one second after the version it replaces (§19.8).
- `decodeReview` — verifies one review (§19.5).
- `scoreReviews` — selects and counts a subject's reviews, named and anonymous apart (§19.6).
- `capabilities` — the library's own statement of what it does and does not check (§17).
