package dev.eryalabs.nenya.channel

import dev.eryalabs.nenya.bid.DeadlineGate
import dev.eryalabs.nenya.bid.DeadlineRefusal
import dev.eryalabs.nenya.listing.Listing
import dev.eryalabs.nenya.listing.ListingFixtures
import dev.eryalabs.nenya.money.FeeTerm
import dev.eryalabs.nenya.money.Msat
import dev.eryalabs.nenya.order.OrderState
import dev.eryalabs.nenya.order.OrderTerms
import dev.eryalabs.nenya.seam.FakeClock
import dev.eryalabs.nenya.seam.NenyaClock
import dev.eryalabs.nenya.seam.SeamAnswer
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.tag.PubkeyRef
import dev.eryalabs.nenya.wire.WireEvent
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * T52 — §5.6's "MUST NOT … advance an order against an expired listing", on the provider's side:
 * [ListingOrderWriter.agreement] builds §7.6's acceptance only for a proposal naming this listing, and
 * only while this listing's deadline permits. T57 — and only before the proposal's own `expiration`,
 * §7.5's deadline for acceptance.
 *
 * Every proposal here is one T51's [ListingOrderWriter.proposal] built, so the agreement is to a
 * proposal this library wrote — the case the task's proof names — and the provider is a key distinct
 * from the buyer, because `OrderProposal.accepts` refuses a buyer accepting its own order.
 */
class ListingAgreementTest {

    private companion object {

        /** A deadline well clear of the fixtures' fixed `created_at`. */
        const val DEADLINE: Long = ListingFixtures.CREATED_AT + 10_000L

        /** Offsets the provider's fixture key clear of every key `RumorWriterFixtures` draws for a case. */
        const val PROVIDER_OFFSET: Int = 10_000

        val PROPOSALS: List<RumorWriterFixtures.Case> =
            RumorWriterFixtures.cases(160).filter { it.shape == RumorWriterFixtures.Shape.PROPOSAL }

        val EXPIRATIONS: List<Long?> = listOf(null, 0L, DEADLINE)

        /** Every clock the grid runs under: silent, broken, and either side of each deadline. */
        val CLOCKS: List<NenyaClock> = listOf(
            NenyaClock.FAIL_CLOSED, FakeClock(-1L), FakeClock(Long.MIN_VALUE), FakeClock(0L),
            FakeClock(DEADLINE - 1), FakeClock(DEADLINE), FakeClock(DEADLINE + 1), FakeClock(Long.MAX_VALUE),
        )

        /** A listing of [kind] carrying [expiration], or none, authored by fixture key [index]. */
        fun listing(kind: Int, expiration: Long?, index: Int = 1, dValue: String? = null): Listing {
            var tags: List<List<String>> = ListingFixtures.minimal(kind)
            if (dValue != null) tags = ListingFixtures.with(ListingFixtures.without(tags, "d"), listOf("d", dValue))
            if (expiration != null) tags = ListingFixtures.with(tags, listOf("expiration", expiration.toString()))
            return ListingFixtures.decode(tags, kind, index = index)
        }

        /**
         * [case]'s envelope, sealed by somebody who may order on [listing]: the request's author on a
         * request (§7.5), and on an offer the key the case drew.
         */
        fun buyerEnvelope(listing: Listing, case: RumorWriterFixtures.Case): RumorEnvelope =
            if (listing.kind != NenyaKind.REQUEST) case.envelope
            else RumorEnvelope(listing.authorPubkey, case.envelope.createdAt, case.envelope.counterparties)

        /**
         * [case]'s proposal against [listing], built by T51's writer before every deadline, and decoded
         * as the provider receives it.
         */
        fun proposalAgainst(
            listing: Listing,
            case: RumorWriterFixtures.Case,
            envelope: RumorEnvelope = buyerEnvelope(listing, case),
        ): OrderProposal? {
            val built = ListingOrderWriter.proposal(
                listing, FakeClock(ListingFixtures.CREATED_AT), envelope,
                case.order ?: fail("$case must carry an order id"),
                case.terms ?: fail("$case must carry terms"),
                case.feeRecipient, case.amountSat,
            )
            return (built as? ListingOrderBuild.Built)?.let { OrderProposal.decode(RumorWriterFixtures.bound(it.event)) }
        }

        /** Who answers [proposal]: the offer's author on an offer (§7.6), and on a request a bidder. */
        fun provider(case: RumorWriterFixtures.Case, proposal: OrderProposal): String =
            if (proposal.item.coordinate.kind != NenyaKind.REQUEST) proposal.item.coordinate.pubkey
            else RumorWriterFixtures.pubkeyFor(case.index + PROVIDER_OFFSET)

        /** The provider's envelope: its own key, the buyer as `p`. */
        fun providerEnvelope(case: RumorWriterFixtures.Case, proposal: OrderProposal): RumorEnvelope =
            RumorEnvelope(provider(case, proposal), case.envelope.createdAt + 1, listOf(PubkeyRef(proposal.buyer)))

        fun agree(listing: Listing, clock: NenyaClock, case: RumorWriterFixtures.Case, proposal: OrderProposal) =
            ListingOrderWriter.agreement(listing, clock, providerEnvelope(case, proposal), proposal)

        /** What `RumorWriter.statusUpdate` builds for `accepted` with [proposal]'s own terms. */
        fun direct(case: RumorWriterFixtures.Case, proposal: OrderProposal): RumorBuild = RumorWriter.statusUpdate(
            providerEnvelope(case, proposal), proposal.order, OrderState.ACCEPTED, proposal.item, proposal.terms,
            proposal.feeRecipient,
        )

        /**
         * A reading before every deadline: the proposal's own two, where it carries them, and the
         * listing's.
         */
        fun before(proposal: OrderProposal): Long =
            listOfNotNull(proposal.terms.expiration, proposal.terms.deliverBy, DEADLINE).min() - 1

        /**
         * The proposal's own two deadlines, judged here from [clock] and the decoded terms rather than
         * through the writer under test: `null` when neither refuses.
         */
        fun proposalDeadline(proposal: OrderProposal, clock: NenyaClock): ProposalDeadlineRefusal? {
            val expiration = proposal.terms.expiration
            val deliverBy = proposal.terms.deliverBy
            if (expiration == null && deliverBy == null) return null
            return when (val reading = clock.now()) {
                is SeamAnswer.Unavailable -> ProposalDeadlineRefusal.PROPOSAL_CANNOT_SAY
                is SeamAnswer.Provided -> when {
                    reading.value < 0L -> ProposalDeadlineRefusal.PROPOSAL_CANNOT_SAY
                    deliverBy != null && reading.value >= deliverBy -> ProposalDeadlineRefusal.DELIVERY_PASSED
                    expiration != null && reading.value >= expiration -> ProposalDeadlineRefusal.PROPOSAL_EXPIRED
                    else -> null
                }
            }
        }

        fun built(answer: ListingOrderBuild, what: String): ListingOrderBuild.Built =
            answer as? ListingOrderBuild.Built ?: fail("$what: expected a build, got $answer")

        /** Every (listing, proposal) pair this suite runs, the listing expiring at [expiration]. */
        fun pairs(expiration: Long?): List<Triple<Listing, RumorWriterFixtures.Case, OrderProposal>> = buildList {
            for (kind in ListingFixtures.KINDS) {
                val listing = listing(kind, expiration)
                for (case in PROPOSALS) proposalAgainst(listing, case)?.let { add(Triple(listing, case, it)) }
            }
        }
    }

    /** A clock that answers [reading] and counts how often it was asked. */
    private class CountingClock(private val reading: Long) : NenyaClock {
        var reads: Int = 0
        override fun now(): SeamAnswer<Long> {
            reads++
            return SeamAnswer.Provided(reading)
        }
    }

    @JsName("the_agreement_corpus_is_the_one_this_test_is_about")
    @Test
    fun `the agreement corpus is the one this test is about`() {
        val pairs = pairs(DEADLINE)
        assertTrue(pairs.size >= 30, "${pairs.size} built proposal(s) is not a corpus")
        assertTrue(pairs.any { it.third.feeRecipient != null }, "§8.1's fee recipient must be drawn")
        assertTrue(pairs.any { it.third.terms.deliverBy != null }, "§7.5's `deliver_by` must be drawn")
        assertTrue(pairs.all { it.third.buyer != provider(it.second, it.third) }, "the provider must not be the buyer")
        assertTrue(pairs.any { it.third.terms.expiration != null }, "§7.5's `expiration` must be drawn")
        assertTrue(pairs.any { it.third.terms.expiration == null }, "a proposal without one must be drawn too")
        assertTrue(
            pairs.all { val e = it.third.terms.expiration; e == null || e in (ListingFixtures.CREATED_AT + 1) until DEADLINE },
            "every proposal's own deadline must fall after `CREATED_AT` and before the listing's",
        )
    }

    @JsName("an_agreement_to_a_T51_proposal_decodes_and_accepts_answers_Accepted")
    @Test
    fun `an agreement to a T51 proposal decodes and accepts answers Accepted`() {
        var accepted = 0
        for ((listing, case, proposal) in pairs(DEADLINE)) {
            val what = "$case against kind ${listing.kind}"
            val event = built(agree(listing, FakeClock(before(proposal)), case, proposal), what).event
            val update = OrderStatusMessage.decode(RumorWriterFixtures.bound(event))
            assertEquals(OrderState.ACCEPTED, update.status, what)
            assertEquals(proposal.order, update.order, what)
            val answer = assertIs<Acceptance.Accepted>(proposal.accepts(update, provider(case, proposal)), what)
            assertEquals(proposal.order, answer.order, what)
            assertTrue(answer.terms.namesTheSameDealAs(proposal.terms), what)
            accepted++
        }
        assertTrue(accepted > 0, "no agreement was accepted, so §7.6 was never exercised")
    }

    @JsName("a_permitted_agreement_is_RumorWriter_statusUpdate_with_the_proposal_s_terms")
    @Test
    fun `a permitted agreement is RumorWriter statusUpdate with the proposal's terms`() {
        for ((listing, case, proposal) in pairs(DEADLINE)) {
            val what = "$case against kind ${listing.kind}"
            val answer = agree(listing, FakeClock(before(proposal)), case, proposal)
            when (val expected = direct(case, proposal)) {
                is RumorBuild.Built ->
                    RumorWriterFixtures.assertSameBytes(built(answer, what).event, expected.event, what)
                is RumorBuild.Refused -> {
                    val refused = assertIs<ListingOrderBuild.Refused>(answer, what)
                    assertEquals(expected.reason, refused.refusal.reason, what)
                    assertEquals(expected.tag, refused.refusal.tag, what)
                }
            }
        }
    }

    @JsName("clock_past_the_listing_s_expiration_refuses_as_LISTING_EXPIRED_and_builds_nothing")
    @Test
    fun `clock past the listing's expiration refuses as LISTING_EXPIRED and builds nothing`() {
        var seen = 0
        for ((listing, case, proposal) in pairs(DEADLINE)) {
            for (reading in listOf(DEADLINE, DEADLINE + 1, Long.MAX_VALUE)) {
                assertEquals(
                    ListingOrderBuild.DeadlineRefused(DeadlineRefusal.LISTING_EXPIRED),
                    agree(listing, FakeClock(reading), case, proposal),
                    "$case against kind ${listing.kind} at $reading",
                )
                seen++
            }
        }
        assertTrue(seen > 0, "no expired agreement was attempted")
    }

    @JsName("an_expiring_listing_under_a_silent_or_negative_clock_refuses_as_LISTING_CANNOT_SAY")
    @Test
    fun `an expiring listing under a silent or negative clock refuses as LISTING_CANNOT_SAY`() {
        for ((listing, case, proposal) in pairs(DEADLINE)) {
            for (clock in listOf(NenyaClock.FAIL_CLOSED, FakeClock(-1L), FakeClock(Long.MIN_VALUE))) {
                assertEquals(
                    ListingOrderBuild.DeadlineRefused(DeadlineRefusal.LISTING_CANNOT_SAY),
                    agree(listing, clock, case, proposal),
                    "$case against kind ${listing.kind} under $clock",
                )
            }
        }
    }

    @JsName("an_open_ended_listing_agrees_under_FAIL_CLOSED_and_never_reads_the_clock")
    @Test
    fun `an open-ended listing agrees under FAIL_CLOSED and never reads the clock`() {
        // T57: only a proposal without a deadline of its own leaves none to judge.
        val pairs = pairs(null).filter { it.third.terms.expiration == null && it.third.terms.deliverBy == null }
        assertTrue(pairs.isNotEmpty(), "no open-ended proposal was built against an open-ended listing")
        for ((listing, case, proposal) in pairs) {
            val what = "$case against kind ${listing.kind}"
            if (direct(case, proposal) !is RumorBuild.Built) continue
            built(agree(listing, NenyaClock.FAIL_CLOSED, case, proposal), "$what under FAIL_CLOSED")
            val counting = CountingClock(Long.MAX_VALUE)
            built(agree(listing, counting, case, proposal), what)
            assertEquals(0, counting.reads, "$what: no deadline on either side must not consult the clock")
        }
    }

    @JsName("a_proposal_for_another_listing_is_ForAnotherListing_before_the_clock_is_read")
    @Test
    fun `a proposal for another listing is ForAnotherListing before the clock is read`() {
        val kind = ListingFixtures.KINDS[1]
        val against = listing(kind, null)
        // Three other listings, each differing from [against] in exactly one of §4.2's three fields —
        // and each expired, so a writer that asked the deadline first would answer LISTING_EXPIRED.
        val others = listOf(
            "another author" to listing(kind, 0L, index = 2),
            "another d" to listing(kind, 0L, dValue = "another-listing"),
            "another kind" to listing(ListingFixtures.KINDS[2], 0L),
        )
        var seen = 0
        for ((name, other) in others) {
            assertNotEquals(against.coordinate, other.coordinate, name)
            for (case in PROPOSALS) {
                val proposal = proposalAgainst(against, case) ?: continue
                for (reading in listOf(DEADLINE - 1, Long.MAX_VALUE)) {
                    val counting = CountingClock(reading)
                    assertEquals(
                        ListingOrderBuild.ForAnotherListing,
                        ListingOrderWriter.agreement(other, counting, providerEnvelope(case, proposal), proposal),
                        "$case agreed against $name at $reading",
                    )
                    assertEquals(0, counting.reads, "$case against $name: the item is compared before the clock")
                    seen++
                }
            }
        }
        assertTrue(seen > 0, "no proposal for another listing was refused")
    }

    @JsName("every_agreement_is_the_item_check_s_then_the_deadline_gate_s_then_the_writer_s")
    @Test
    fun `every agreement is the item check's, then the deadline gate's, then the writer's`() {
        // T57: between the gate and the writer, the proposal's own deadline, as [proposalDeadline] judges it.
        var refusals = 0
        var proposalRefusals = 0
        var permits = 0
        for (expiration in EXPIRATIONS) {
            for ((listing, case, proposal) in pairs(expiration)) {
                for (clock in CLOCKS) {
                    val what = "$case, kind ${listing.kind}, expiration $expiration, clock $clock"
                    val answer = agree(listing, clock, case, proposal)
                    when (val gate = DeadlineGate.check(listing, null, clock)) {
                        is DeadlineGate.Refused -> {
                            assertEquals(ListingOrderBuild.DeadlineRefused(gate.reason), answer, what)
                            refusals++
                        }
                        DeadlineGate.Permitted -> {
                            val refusal = proposalDeadline(proposal, clock)
                            if (refusal != null) {
                                assertEquals(ListingOrderBuild.ProposalDeadlineRefused(refusal), answer, what)
                                proposalRefusals++
                                continue
                            }
                            when (val expected = direct(case, proposal)) {
                                is RumorBuild.Built ->
                                    RumorWriterFixtures.assertSameBytes(built(answer, what).event, expected.event, what)
                                is RumorBuild.Refused -> assertEquals(
                                    expected.reason,
                                    assertIs<ListingOrderBuild.Refused>(answer, what).refusal.reason,
                                    what,
                                )
                            }
                            permits++
                        }
                    }
                }
            }
        }
        assertTrue(
            refusals > 0 && proposalRefusals > 0 && permits > 0,
            "$refusals listing refusal(s), $proposalRefusals proposal refusal(s) and $permits permit(s): all must be drawn",
        )
    }

    /** Every pair whose proposal carries its own `expiration`, against a listing expiring at [expiration]. */
    private fun expiringProposals(expiration: Long?) = pairs(expiration).filter { it.third.terms.expiration != null }

    @JsName("one_second_before_the_proposal_s_expiration_builds_and_accepts_answers_Accepted")
    @Test
    fun `one second before the proposal's expiration builds and accepts answers Accepted`() {
        var seen = 0
        for (listingExpiration in listOf(null, DEADLINE)) {
            for ((listing, case, proposal) in expiringProposals(listingExpiration)) {
                if (direct(case, proposal) !is RumorBuild.Built) continue
                val what = "$case, kind ${listing.kind}, listing expiration $listingExpiration"
                val at = proposal.terms.expiration!! - 1
                val event = built(agree(listing, FakeClock(at), case, proposal), what).event
                val update = OrderStatusMessage.decode(RumorWriterFixtures.bound(event))
                assertIs<Acceptance.Accepted>(proposal.accepts(update, provider(case, proposal)), what)
                seen++
            }
        }
        assertTrue(seen > 0, "no agreement just before a proposal's deadline was built")
    }

    @JsName("clock_at_the_proposal_s_expiration_with_the_listing_live_refuses_as_PROPOSAL_EXPIRED")
    @Test
    fun `clock at the proposal's expiration, with the listing live, refuses as PROPOSAL_EXPIRED`() {
        var seen = 0
        for (listingExpiration in listOf(null, DEADLINE)) {
            for ((listing, case, proposal) in expiringProposals(listingExpiration)) {
                val expiration = proposal.terms.expiration!!
                // §7.5 puts `expiration` strictly before `deliver_by`, so the first reading is always this
                // refusal's; a later one is, until the `deliver_by` has passed too.
                val late = proposal.terms.deliverBy ?: Long.MAX_VALUE
                for (reading in listOf(expiration, expiration + 1, DEADLINE - 1).filter { it < late }) {
                    val what = "$case, kind ${listing.kind}, listing expiration $listingExpiration, at $reading"
                    assertEquals(DeadlineGate.Permitted, DeadlineGate.check(listing, null, FakeClock(reading)), what)
                    assertEquals(
                        ListingOrderBuild.ProposalDeadlineRefused(ProposalDeadlineRefusal.PROPOSAL_EXPIRED),
                        agree(listing, FakeClock(reading), case, proposal),
                        what,
                    )
                    seen++
                }
            }
        }
        assertTrue(seen > 0, "no agreement past a proposal's deadline was attempted")
    }

    @JsName("a_proposal_whose_deliver_by_has_passed_is_refused_as_DELIVERY_PASSED")
    @Test
    fun `a proposal whose deliver_by has passed is refused as DELIVERY_PASSED`() {
        var withoutExpiration = 0
        val pairs = pairs(null).filter { it.third.terms.deliverBy != null }
        assertTrue(pairs.isNotEmpty(), "no proposal with a `deliver_by` was built")
        for ((listing, case, proposal) in pairs) {
            val deliverBy = proposal.terms.deliverBy!!
            val what = "$case against kind ${listing.kind}"
            for (reading in listOf(deliverBy, deliverBy + 1, Long.MAX_VALUE)) {
                assertEquals(
                    ListingOrderBuild.ProposalDeadlineRefused(ProposalDeadlineRefusal.DELIVERY_PASSED),
                    agree(listing, FakeClock(reading), case, proposal),
                    "$what at $reading",
                )
            }
            if (proposal.terms.expiration != null || direct(case, proposal) !is RumorBuild.Built) continue
            built(agree(listing, FakeClock(deliverBy - 1), case, proposal), "$what a second before")
            withoutExpiration++
        }
        assertTrue(withoutExpiration > 0, "no proposal without an `expiration` was drawn")
    }

    @JsName("a_request_is_ordered_on_by_its_author_alone_and_an_offer_by_anybody")
    @Test
    fun `a request is ordered on by its author alone, and an offer by anybody`() {
        // The request expired, so a writer that asked the deadline first would answer LISTING_EXPIRED.
        val request = listing(NenyaKind.REQUEST, 0L)
        val offer = listing(NenyaKind.OFFER, null)
        val live = listing(NenyaKind.REQUEST, null)
        var refused = 0
        for (case in PROPOSALS) {
            if (case.envelope.authorPubkey.lowercase() == request.coordinate.pubkey) continue
            val stranger = proposalAgainst(live, case, case.envelope) ?: continue
            val counting = CountingClock(Long.MAX_VALUE)
            assertEquals(ListingOrderBuild.NotFromRequestAuthor, agree(request, counting, case, stranger), "$case")
            assertEquals(0, counting.reads, "$case: the buyer is compared before the clock")
            refused++
            val buyer = proposalAgainst(offer, case) ?: continue
            assertNotEquals(offer.coordinate.pubkey, buyer.buyer, "$case: the offer's author is not its buyer")
            if (direct(case, buyer) is RumorBuild.Built) {
                built(agree(offer, FakeClock(before(buyer)), case, buyer), "$case on an offer")
            }
        }
        assertTrue(refused > 0, "no stranger's order on a request was attempted")
    }

    @JsName("an_order_on_an_offer_is_accepted_by_the_offer_s_author_alone")
    @Test
    fun `an order on an offer is accepted by the offer's author alone`() {
        // The offer expired, so a writer that asked the deadline first would answer LISTING_EXPIRED.
        val expired = listing(NenyaKind.OFFER, 0L)
        val live = listing(NenyaKind.OFFER, null)
        var refused = 0
        for (case in PROPOSALS) {
            val proposal = proposalAgainst(live, case) ?: continue
            for (other in listOf(RumorWriterFixtures.pubkeyFor(case.index + PROVIDER_OFFSET), proposal.buyer)) {
                val envelope = RumorEnvelope(other, case.envelope.createdAt + 1, listOf(PubkeyRef(proposal.buyer)))
                val counting = CountingClock(Long.MAX_VALUE)
                assertEquals(
                    ListingOrderBuild.NotByOfferAuthor,
                    ListingOrderWriter.agreement(expired, counting, envelope, proposal),
                    "$case",
                )
                assertEquals(0, counting.reads, "$case: the provider is compared before the clock")
                refused++
            }
            if (direct(case, proposal) !is RumorBuild.Built) continue
            // §4.3 accepts uppercase on read, so a key is compared in lowercase.
            val author = RumorEnvelope(
                live.authorPubkey.uppercase(), case.envelope.createdAt + 1, listOf(PubkeyRef(proposal.buyer)),
            )
            built(ListingOrderWriter.agreement(live, FakeClock(before(proposal)), author, proposal), "$case")
        }
        assertTrue(refused > 0, "no acceptance of an order on a stranger's offer was attempted")
    }

    @JsName("a_price_that_is_not_the_offer_s_is_named_as_not_checked_and_refused_by_nothing")
    @Test
    fun `a price that is not the offer's is named as not checked, and refused by nothing`() {
        val case = PROPOSALS.first { it.terms?.deliverBy == null && it.feeRecipient == null }
        val price = listing(NenyaKind.OFFER, null).price
        val open = setOf(AgreementCheck.PRICE)
        val expected = listOf(
            Triple(NenyaKind.OFFER, price, emptySet()),
            Triple(NenyaKind.OFFER, Msat.ofMsat(0L), open),
            Triple(NenyaKind.OFFER, Msat.ofMsat(1_000L), open),
            Triple(NenyaKind.OFFER, Msat.ofMsat(price.millisatoshis - 1L), open),
            Triple(NenyaKind.OFFER, Msat.ofMsat(price.millisatoshis + 1L), open),
            // A request's price is the buyer's budget, so an order at exactly that price says nothing
            // about the provider's bid.
            Triple(NenyaKind.REQUEST, listing(NenyaKind.REQUEST, null).price, open),
        )
        for ((kind, proposed, notChecked) in expected) {
            val listing = listing(kind, null)
            val what = "kind $kind at ${proposed.millisatoshis} msat"
            val proposal = OrderProposal.decode(
                RumorWriterFixtures.bound(
                    built(
                        ListingOrderWriter.proposal(
                            listing, FakeClock(ListingFixtures.CREATED_AT), buyerEnvelope(listing, case), case.order!!,
                            OrderTerms.of(proposed, FeeTerm.Absent),
                        ),
                        what,
                    ).event,
                ),
            )
            val answer = built(agree(listing, FakeClock(ListingFixtures.CREATED_AT), case, proposal), what)
            assertEquals(notChecked, answer.checksNotPerformedHere, what)
        }
    }

    @JsName("an_expiring_proposal_under_a_silent_or_negative_clock_refuses_as_PROPOSAL_CANNOT_SAY")
    @Test
    fun `an expiring proposal under a silent or negative clock refuses as PROPOSAL_CANNOT_SAY`() {
        val pairs = expiringProposals(null)
        assertTrue(pairs.isNotEmpty(), "no expiring proposal was built against an open-ended listing")
        for ((listing, case, proposal) in pairs) {
            for (clock in listOf(NenyaClock.FAIL_CLOSED, FakeClock(-1L), FakeClock(Long.MIN_VALUE))) {
                assertEquals(
                    ListingOrderBuild.ProposalDeadlineRefused(ProposalDeadlineRefusal.PROPOSAL_CANNOT_SAY),
                    agree(listing, clock, case, proposal),
                    "$case against kind ${listing.kind} under $clock",
                )
            }
        }
    }

    @JsName("the_listing_s_deadline_is_answered_before_the_proposal_s")
    @Test
    fun `the listing's deadline is answered before the proposal's`() {
        val pairs = expiringProposals(DEADLINE)
        assertTrue(pairs.isNotEmpty(), "no expiring proposal was built against an expiring listing")
        for ((listing, case, proposal) in pairs) {
            // Both deadlines passed, and both unjudgeable: the listing is named each time.
            assertEquals(
                ListingOrderBuild.DeadlineRefused(DeadlineRefusal.LISTING_EXPIRED),
                agree(listing, FakeClock(DEADLINE), case, proposal),
                "$case",
            )
            assertEquals(
                ListingOrderBuild.DeadlineRefused(DeadlineRefusal.LISTING_CANNOT_SAY),
                agree(listing, NenyaClock.FAIL_CLOSED, case, proposal),
                "$case",
            )
        }
    }

    @JsName("both_deadlines_are_judged_against_at_most_one_clock_reading")
    @Test
    fun `both deadlines are judged against at most one clock reading`() {
        var both = 0
        for (listingExpiration in EXPIRATIONS) {
            for ((listing, case, proposal) in pairs(listingExpiration)) {
                val own = listOfNotNull(proposal.terms.expiration, proposal.terms.deliverBy).size
                val deadlines = listOfNotNull(listingExpiration).size + own
                if (listingExpiration != null && own > 0) both++
                for (reading in listOf(0L, before(proposal), DEADLINE - 1, DEADLINE, Long.MAX_VALUE)) {
                    val counting = CountingClock(reading)
                    agree(listing, counting, case, proposal)
                    val what = "$case, kind ${listing.kind}, listing expiration $listingExpiration, at $reading"
                    assertTrue(counting.reads <= 1, "$what: the clock was read ${counting.reads} times")
                    if (deadlines == 0) assertEquals(0, counting.reads, "$what: no deadline, no read")
                    else assertEquals(1, counting.reads, "$what: a deadline to judge is one read")
                }
            }
        }
        assertTrue(both > 0, "no pair carried both deadlines, so a second read was never possible")
    }

    @JsName("the_deadline_is_never_judged_against_the_agreement_s_created_at")
    @Test
    fun `the deadline is never judged against the agreement's created_at`() {
        val (listing, case, proposal) = pairs(DEADLINE).first { direct(it.second, it.third) is RumorBuild.Built }
        for (createdAt in listOf(0L, DEADLINE - 1, DEADLINE + 1_000_000L)) {
            val envelope = RumorEnvelope(provider(case, proposal), createdAt, listOf(PubkeyRef(proposal.buyer)))
            val at = { reading: Long -> ListingOrderWriter.agreement(listing, FakeClock(reading), envelope, proposal) }
            assertEquals(
                ListingOrderBuild.DeadlineRefused(DeadlineRefusal.LISTING_EXPIRED),
                at(DEADLINE),
                "created_at $createdAt",
            )
            assertIs<ListingOrderBuild.Built>(at(before(proposal)), "created_at $createdAt")
        }
    }

    /**
     * The closed direction the writer's KDoc names: a stranger's proposal spelling its coordinate's
     * pubkey in uppercase decodes — §4.3 accepts uppercase on read — so the agreement is built, with
     * the coordinate in this library's lowercase. §7.6 compares bytes, so `accepts` answers a
     * counter-proposal naming `item`, never `Accepted`.
     */
    @JsName("a_proposal_spelled_another_way_is_answered_as_a_counter_proposal_never_accepted")
    @Test
    fun `a proposal spelled another way is answered as a counter-proposal, never accepted`() {
        val (listing, case, proposal) = pairs(null).first { direct(it.second, it.third) is RumorBuild.Built }
        val lowercase = listing.coordinate.toTagValue()
        val uppercase = "${listing.coordinate.kind}:${listing.coordinate.pubkey.uppercase()}:${listing.coordinate.dValue}"
        assertNotEquals(lowercase, uppercase, "the fixture pubkey must carry a hex letter")

        val original = proposal.encode()
        val respelled = WireEvent(
            original.pubkey,
            original.createdAt,
            original.kind,
            original.tags.map { if (it[0] == ChannelVocabulary.ITEM) listOf(it[0], uppercase) + it.drop(2) else it },
            original.content,
        )
        val stranger = OrderProposal.decode(RumorWriterFixtures.bound(respelled))
        assertEquals(listing.coordinate, stranger.item.coordinate, "uppercase decodes to the same coordinate")

        val event = built(agree(listing, FakeClock(before(stranger)), case, stranger), "the respelled proposal").event
        assertEquals(lowercase, event.tags.single { it[0] == ChannelVocabulary.ITEM }[1])
        val answer = stranger.accepts(OrderStatusMessage.decode(RumorWriterFixtures.bound(event)), provider(case, stranger))
        assertEquals(listOf(ChannelVocabulary.ITEM), assertIs<Acceptance.CounterProposal>(answer).divergentTerms)
    }
}
