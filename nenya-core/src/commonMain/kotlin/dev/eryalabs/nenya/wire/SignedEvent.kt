package dev.eryalabs.nenya.wire

import dev.eryalabs.nenya.seam.SeamAnswer
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.seam.SignatureVerdict

/**
 * Why a signed event was refused by [SignedEvent.verify].
 *
 * Tests assert on these constants rather than on wording.
 */
public enum class SignedEventRejection {

    /** The text is not one event object in §7.1's object form; the JSON reader refused it. */
    MALFORMED_JSON,

    /** The event's fields broke a §4.1 or §4.3 rule: a bound, a hex length, a surrogate. */
    MALFORMED_EVENT,

    /** The claimed `id` is not the SHA-256 of the event's canonical serialisation (§4.1). */
    ID_MISMATCH,

    /** The object carries no `sig` key, so there is no signature to verify. */
    MISSING_SIGNATURE,

    /**
     * The injected BIP-340 verifier checked the signature against the event's own `pubkey`, over
     * the id this library recomputed, and refused it.
     */
    SIGNATURE_INVALID,
}

/**
 * What [SignedEvent.verify] answers: verified, not checked, or refused.
 *
 * Three answers rather than a `Boolean`, for §17's reason: "signature verified" and "no verdict was
 * obtained" must stay distinguishable, and a checked-and-bad signature is a refusal rather than a
 * third kind of event.
 */
public sealed interface SignedEventCheck {

    /**
     * The id recomputes (§4.1) and the injected [Secp256k1Ops] answered [SignatureVerdict.VALID]
     * for the signature, against the event's own `pubkey`, over that id.
     */
    public class Verified internal constructor(

        /** §4.1's five id-bearing fields, as read. */
        public val event: WireEvent,

        /** The id this library recomputed, equal to the claimed one. */
        public val id: EventId,

        /** The `sig` as read: 128 hexadecimal characters, in the case it arrived in. */
        public val signatureHex: String,
    ) : SignedEventCheck {

        /** Names the kind only. A private event's id and keys are §12 item 11 values. */
        override fun toString(): String = "SignedEventCheck.Verified(kind=${event.kind})"
    }

    /**
     * The id recomputes, and no verdict was obtained: the injected verifier answered
     * [SeamAnswer.Unavailable]. Nothing here says the signature is good or bad.
     */
    public class NotChecked internal constructor(

        /** §4.1's five id-bearing fields, as read. */
        public val event: WireEvent,

        /** The id this library recomputed, equal to the claimed one. */
        public val id: EventId,
    ) : SignedEventCheck {

        override fun toString(): String = "SignedEventCheck.NotChecked(kind=${event.kind})"
    }

    /** The event was refused, with the [reason] as data and a [detail] that echoes no input. */
    public class Refused internal constructor(
        public val reason: SignedEventRejection,
        public val detail: String,
    ) : SignedEventCheck {

        override fun toString(): String = "SignedEventCheck.Refused(reason=$reason)"
    }
}

/**
 * Reads one signed event and checks it: the JSON form (§7.1), the id (§4.1), then the BIP-340
 * signature through the injected [Secp256k1Ops].
 *
 * The verifier is handed the event's own `pubkey` and the 32 bytes of the id this library
 * recomputed, never the id the text claimed. No cryptography is performed here beyond SHA-256.
 *
 * Pure computation: no clock, no randomness, no I/O.
 */
public object SignedEvent {

    /**
     * [text] read as one signed event and checked.
     *
     * @param secp the BIP-340 verifier. Its default answers `Unavailable`, which makes every answer
     *   [SignedEventCheck.NotChecked] or [SignedEventCheck.Refused] and never
     *   [SignedEventCheck.Verified].
     * @param limits §4.3's bounds, applied to the text and to the event.
     */
    public fun verify(
        text: String,
        secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED,
        limits: WireLimits = WireLimits.DEFAULT,
    ): SignedEventCheck {
        val read = try {
            EventJson.read(text, limits)
        } catch (refused: JsonException) {
            return refused(SignedEventRejection.MALFORMED_JSON, "the JSON reader refused it as ${refused.reason}")
        } catch (refused: WireException) {
            return refused(SignedEventRejection.MALFORMED_EVENT, "the event rules refused it as ${refused.reason}")
        }
        return verify(read, secp, limits)
    }

    /**
     * An event already read by [EventJson.read], checked as [verify] checks text: the id, then
     * the signature.
     */
    public fun verify(
        read: ReadEvent,
        secp: Secp256k1Ops = Secp256k1Ops.FAIL_CLOSED,
        limits: WireLimits = WireLimits.DEFAULT,
    ): SignedEventCheck {
        val checked = try {
            CheckedEvent.checkEventId(read.claimedIdHex, read.event, limits)
        } catch (refused: WireException) {
            return if (refused.reason == WireRejection.ID_MISMATCH) {
                refused(SignedEventRejection.ID_MISMATCH, "the claimed id is not this event's id (§4.1)")
            } else {
                refused(SignedEventRejection.MALFORMED_EVENT, "the event rules refused it as ${refused.reason}")
            }
        }
        val signature = read.signatureHex ?: return refused(
            SignedEventRejection.MISSING_SIGNATURE,
            "the object carries no `sig`, so there is no signature to verify",
        )
        val verdict = secp.verifySchnorr(
            hexBytes(read.event.pubkey),
            checked.id.bytes(),
            hexBytes(signature),
        )
        return when (verdict) {
            is SeamAnswer.Unavailable -> SignedEventCheck.NotChecked(read.event, checked.id)
            is SeamAnswer.Provided ->
                if (verdict.value == SignatureVerdict.VALID) {
                    SignedEventCheck.Verified(read.event, checked.id, signature)
                } else {
                    refused(
                        SignedEventRejection.SIGNATURE_INVALID,
                        "the injected BIP-340 verifier refused the signature against the event's own " +
                            "pubkey, over the id this library recomputed",
                    )
                }
        }
    }

    private fun refused(reason: SignedEventRejection, detail: String): SignedEventCheck.Refused =
        SignedEventCheck.Refused(reason, detail)

    /**
     * Hex to bytes, in either case. Only reached with a `pubkey` [WireEvent] checked as 64 hex
     * characters and a `sig` [EventJson] checked as 128, so every character is a hex digit.
     */
    private fun hexBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (index in out.indices) {
            out[index] = ((nibble(hex[2 * index]) shl 4) or nibble(hex[2 * index + 1])).toByte()
        }
        return out
    }

    private fun nibble(character: Char): Int = when (character) {
        in '0'..'9' -> character - '0'
        in 'a'..'f' -> character - 'a' + 10
        else -> character - 'A' + 10
    }
}
