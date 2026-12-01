package dev.eryalabs.nenya.wire

import dev.eryalabs.nenya.review.ReviewFixtures
import dev.eryalabs.nenya.seam.OptimisticSecp256k1Ops
import dev.eryalabs.nenya.seam.Secp256k1Ops
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * `SignedEvent.verify`: the JSON form, the id (§4.1), then BIP-340 through the injected verifier.
 */
class SignedEventTest {

    private val event = WireEvent(ReviewFixtures.seller, 1_767_225_600L, 1, listOf(listOf("t", "nenya")), "hello")

    @JsName("a_signature_by_the_events_own_key_over_its_recomputed_id_verifies")
    @Test
    fun `a signature by the event's own key over its recomputed id verifies`() {
        val secp = ReviewFixtures.secp()
        val check = SignedEvent.verify(ReviewFixtures.signed(event), secp)

        val verified = assertIs<SignedEventCheck.Verified>(check)
        assertEquals(EventId.of(event), verified.id)
        assertEquals(event.tags, verified.event.tags)
        assertEquals(1, secp.calls, "exactly one verdict was asked for")
    }

    @JsName("a_signature_made_by_another_key_is_refused_as_invalid")
    @Test
    fun `a signature made by another key is refused as invalid`() {
        val forged = ReviewFixtures.signed(event, by = ReviewFixtures.stranger)

        val check = SignedEvent.verify(forged, ReviewFixtures.secp())

        assertEquals(SignedEventRejection.SIGNATURE_INVALID, assertIs<SignedEventCheck.Refused>(check).reason)
    }

    @JsName("a_signature_over_another_events_id_is_refused_as_invalid")
    @Test
    fun `a signature over another event's id is refused as invalid`() {
        val other = WireEvent(event.pubkey, event.createdAt, event.kind, event.tags, "goodbye")
        val json = EventJson.writeSigned(event, EventId.of(event), ReviewFixtures.signature(other))

        val check = SignedEvent.verify(json, ReviewFixtures.secp())

        assertEquals(SignedEventRejection.SIGNATURE_INVALID, assertIs<SignedEventCheck.Refused>(check).reason)
    }

    @JsName("the_fail_closed_verifier_gives_not_checked_and_never_verified")
    @Test
    fun `the fail-closed verifier gives not-checked and never verified`() {
        assertIs<SignedEventCheck.NotChecked>(SignedEvent.verify(ReviewFixtures.signed(event)))
        assertIs<SignedEventCheck.NotChecked>(SignedEvent.verify(ReviewFixtures.signed(event), Secp256k1Ops.FAIL_CLOSED))
        // A forged signature is not checked either: no verdict, so no refusal and no claim.
        assertIs<SignedEventCheck.NotChecked>(
            SignedEvent.verify(ReviewFixtures.signed(event, by = ReviewFixtures.stranger), Secp256k1Ops.FAIL_CLOSED),
        )
    }

    @JsName("an_id_that_is_not_the_events_is_refused_before_the_verifier_is_asked")
    @Test
    fun `an id that is not the event's is refused before the verifier is asked`() {
        val other = WireEvent(event.pubkey, event.createdAt, event.kind, event.tags, "goodbye")
        val json = ReviewFixtures.signed(event).replace(EventId.of(event).toHex(), EventId.of(other).toHex())
        val secp = OptimisticSecp256k1Ops()

        val check = SignedEvent.verify(json, secp)

        assertEquals(SignedEventRejection.ID_MISMATCH, assertIs<SignedEventCheck.Refused>(check).reason)
    }

    @JsName("an_unsigned_event_is_refused_as_missing_its_signature")
    @Test
    fun `an unsigned event is refused as missing its signature`() {
        val json = EventJson.writeUnsigned(event, EventId.of(event))

        val check = SignedEvent.verify(json, OptimisticSecp256k1Ops())

        assertEquals(SignedEventRejection.MISSING_SIGNATURE, assertIs<SignedEventCheck.Refused>(check).reason)
    }

    @JsName("text_that_is_not_one_event_object_is_refused_as_malformed_json")
    @Test
    fun `text that is not one event object is refused as malformed JSON`() {
        for (text in listOf("", "[]", "{}", ReviewFixtures.signed(event) + "x")) {
            val check = SignedEvent.verify(text, OptimisticSecp256k1Ops())
            assertEquals(SignedEventRejection.MALFORMED_JSON, assertIs<SignedEventCheck.Refused>(check).reason)
        }
    }

    @JsName("an_event_past_a_s4_3_bound_is_refused_as_malformed")
    @Test
    fun `an event past a §4-3 bound is refused as malformed`() {
        val long = WireEvent(event.pubkey, event.createdAt, event.kind, listOf(listOf("t", "n".repeat(2_000))), "")
        val raised = WireLimits(maxTagValueBytes = 4_096)
        val json = ReviewFixtures.signed(long, limits = raised)

        val check = SignedEvent.verify(json, ReviewFixtures.secp())

        assertEquals(SignedEventRejection.MALFORMED_EVENT, assertIs<SignedEventCheck.Refused>(check).reason)
        assertIs<SignedEventCheck.Verified>(SignedEvent.verify(json, ReviewFixtures.secp(), raised))
    }

    @JsName("an_uppercase_id_and_signature_still_verify_and_the_answer_names_no_key")
    @Test
    fun `an uppercase id and signature still verify, and the answer names no key`() {
        val json = ReviewFixtures.signed(event)
        val id = EventId.of(event).toHex()
        val signature = ReviewFixtures.signature(event)
        val shouted = json.replace(id, id.uppercase()).replace(signature, signature.uppercase())

        val check = SignedEvent.verify(shouted, ReviewFixtures.secp())

        val verified = assertIs<SignedEventCheck.Verified>(check)
        assertFalse(verified.toString().contains(ReviewFixtures.seller))
        assertFalse(verified.toString().contains(id))
        assertTrue(verified.toString().contains("kind=1"))
    }
}
