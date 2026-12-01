package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.crypto.sha256

/**
 * Lowercase hex, as §19 uses it: exactly that many characters, each `0-9` or `a-f`. No other case
 * and no other alphabet is read, because §19 compares these values exactly.
 */
internal object ReviewHex {

    /** Characters in a 32-byte value. */
    const val HEX_32: Int = 64

    /** Whether [text] is exactly [length] characters of lowercase hex. */
    fun isLower(text: String, length: Int = HEX_32): Boolean =
        text.length == length && text.all { it in '0'..'9' || it in 'a'..'f' }

    /** Whether [text] is hex of that length in either case, with at least one uppercase digit. */
    fun isUpper(text: String, length: Int = HEX_32): Boolean =
        text.length == length &&
            text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } &&
            text.any { it in 'A'..'F' }

    /** Bytes of [text], which the caller has checked with [isLower]. */
    fun bytes(text: String): ByteArray {
        val out = ByteArray(text.length / 2)
        for (index in out.indices) {
            out[index] = ((nibble(text[2 * index]) shl 4) or nibble(text[2 * index + 1])).toByte()
        }
        return out
    }

    /** [bytes] in lowercase hex. */
    fun lower(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            out.append(DIGITS[value ushr 4]).append(DIGITS[value and 0x0f])
        }
        return out.toString()
    }

    /**
     * §19's counterparty commitment: `hex(SHA-256(salt ‖ pubkey))`, each part 32 bytes.
     *
     * Both arguments must already be 64 lowercase hex characters.
     */
    fun commitment(salt: String, pubkey: String): String = lower(sha256(bytes(salt) + bytes(pubkey)))

    private fun nibble(character: Char): Int =
        if (character in '0'..'9') character - '0' else character - 'a' + 10

    private const val DIGITS: String = "0123456789abcdef"
}
