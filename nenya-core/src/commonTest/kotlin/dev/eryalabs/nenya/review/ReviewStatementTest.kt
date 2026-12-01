package dev.eryalabs.nenya.review

import dev.eryalabs.nenya.crypto.sha256
import dev.eryalabs.nenya.seam.SeamFixtures
import dev.eryalabs.nenya.seam.Secp256k1Ops
import dev.eryalabs.nenya.tag.NenyaKind
import dev.eryalabs.nenya.wire.EventId
import dev.eryalabs.nenya.wire.EventJson
import dev.eryalabs.nenya.wire.WireLimits
import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** §19's statements: the two templates, the closed shape, and the strict reader. */
class ReviewStatementTest {

    private val f = ReviewFixtures

    private fun refusal(json: String, secp: Secp256k1Ops = f.secp()): ReviewRejection =
        assertIs<StatementCheck.Refused>(ReviewStatements.check(json, secp)).reason

    // ---------------------------------------------------------------- templates

    @JsName("the_bill_template_has_the_closed_shape_with_its_tags_in_order")
    @Test
    fun `the bill template has the closed shape, with its tags in order`() {
        val event = f.built(ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer))

        assertEquals(NenyaKind.STATEMENT, event.kind)
        assertEquals(0L, event.createdAt)
        assertEquals("", event.content)
        assertEquals(f.seller, event.pubkey)
        assertEquals(
            listOf(
                listOf("nenya", "1"),
                listOf("statement", "bill"),
                listOf("payment_hash", f.paymentHash.toHex()),
                listOf("review_key", f.buyerReviewKey),
                listOf("counterparty", ReviewStatements.counterpartyCommitment(f.buyerSalt, f.buyer)),
                listOf("alt", ReviewTags.BILL_ALT),
            ),
            event.tags,
        )
        assertEquals(ReviewStatements.BILL_TAG_ORDER, event.tags.map { it[0] })
    }

    @JsName("the_order_template_has_the_closed_shape_with_its_tags_in_order")
    @Test
    fun `the order template has the closed shape, with its tags in order`() {
        val event = f.built(ReviewStatements.order(f.buyer, f.sellerReviewKey, f.sellerSalt, f.seller))

        assertEquals(NenyaKind.STATEMENT, event.kind)
        assertEquals(0L, event.createdAt)
        assertEquals("", event.content)
        assertEquals(f.buyer, event.pubkey)
        assertEquals(
            listOf(
                listOf("nenya", "1"),
                listOf("statement", "order"),
                listOf("review_key", f.sellerReviewKey),
                listOf("counterparty", ReviewStatements.counterpartyCommitment(f.sellerSalt, f.seller)),
                listOf("alt", ReviewTags.ORDER_ALT),
            ),
            event.tags,
        )
        assertEquals(ReviewStatements.ORDER_TAG_ORDER, event.tags.map { it[0] })
    }

    @JsName("the_counterparty_commitment_is_sha256_of_the_salt_bytes_then_the_pubkey_bytes")
    @Test
    fun `the counterparty commitment is SHA-256 of the salt bytes then the pubkey bytes`() {
        val expected = SeamFixtures.lowerHex(
            sha256(dev.eryalabs.nenya.seam.FakeCrypto.hexToBytes(f.buyerSalt)!! + dev.eryalabs.nenya.seam.FakeCrypto.hexToBytes(f.buyer)!!),
        )
        assertEquals(expected, ReviewStatements.counterpartyCommitment(f.buyerSalt, f.buyer))
        // Order matters: pubkey then salt is another value.
        assertFalse(expected == ReviewStatements.counterpartyCommitment(f.buyer, f.buyerSalt))
        assertNull(ReviewStatements.counterpartyCommitment(f.buyerSalt.uppercase(), f.buyer))
        assertNull(ReviewStatements.counterpartyCommitment(f.buyerSalt, f.buyer.dropLast(2)))
    }

    @JsName("a_template_refuses_values_that_are_not_64_lowercase_hex")
    @Test
    fun `a template refuses values that are not 64 lowercase hex`() {
        val bad = listOf(f.buyerReviewKey.uppercase(), f.buyerReviewKey.dropLast(1), f.buyerReviewKey + "0", "")
        for (value in bad) {
            assertEquals(
                ReviewRejection.MALFORMED_INPUT,
                assertIs<StatementBuild.Refused>(ReviewStatements.bill(f.seller, f.paymentHash, value, f.buyerSalt, f.buyer)).reason,
            )
            assertEquals(
                ReviewRejection.MALFORMED_INPUT,
                assertIs<StatementBuild.Refused>(ReviewStatements.order(f.buyer, f.sellerReviewKey, value, f.seller)).reason,
            )
            assertEquals(
                ReviewRejection.MALFORMED_INPUT,
                assertIs<StatementBuild.Refused>(ReviewStatements.order(value, f.sellerReviewKey, f.sellerSalt, f.seller)).reason,
            )
        }
    }

    @JsName("a_template_refuses_a_review_key_equal_to_either_partys_key")
    @Test
    fun `a template refuses a review key equal to either party's key`() {
        for (key in listOf(f.seller, f.buyer)) {
            assertEquals(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                assertIs<StatementBuild.Refused>(ReviewStatements.bill(f.seller, f.paymentHash, key, f.buyerSalt, f.buyer)).reason,
            )
            assertEquals(
                ReviewRejection.REVIEW_KEY_COLLIDES,
                assertIs<StatementBuild.Refused>(ReviewStatements.order(f.buyer, key, f.sellerSalt, f.seller)).reason,
            )
        }
    }

    // ---------------------------------------------------------------- the reader, accepting

    @JsName("a_signed_template_reads_back_with_every_value_and_re_serialises_byte_for_byte")
    @Test
    fun `a signed template reads back with every value, and re-serialises byte for byte`() {
        val json = f.billJson()
        val statement = f.verified(json)

        assertEquals(StatementType.BILL, statement.type)
        assertEquals(ReviewRole.SELLER, statement.role)
        assertEquals(f.seller, statement.signer)
        assertEquals(f.buyerReviewKey, statement.reviewKey)
        assertEquals(ReviewStatements.counterpartyCommitment(f.buyerSalt, f.buyer), statement.counterparty)
        assertEquals(f.paymentHash, statement.paymentHash)
        assertEquals(json, statement.toJson())

        val order = f.verified(f.orderJson())
        assertEquals(StatementType.ORDER, order.type)
        assertEquals(ReviewRole.BUYER, order.role)
        assertNull(order.paymentHash)
    }

    @JsName("a_statement_with_no_verdict_is_not_checked_and_carries_no_statement")
    @Test
    fun `a statement with no verdict is not checked, and carries no statement`() {
        assertIs<StatementCheck.NotChecked>(ReviewStatements.check(f.billJson(), Secp256k1Ops.FAIL_CLOSED))
        assertIs<StatementCheck.NotChecked>(ReviewStatements.check(f.billJson()))
    }

    @JsName("a_statement_re_serialised_with_other_key_order_still_reads")
    @Test
    fun `a statement re-serialised with other JSON key order still reads`() {
        val event = f.built(ReviewStatements.order(f.buyer, f.sellerReviewKey, f.sellerSalt, f.seller))
        val id = EventId.of(event).toHex()
        val sig = f.signature(event)
        val reordered = f.orderJson()
            .replace("{\"id\":\"$id\",", "{")
            .replace(",\"sig\":\"$sig\"}", ",\"sig\":\"$sig\",\"id\":\"$id\"}")

        assertTrue(reordered != f.orderJson())
        assertIs<StatementCheck.Verified>(ReviewStatements.check(reordered, f.secp()))
    }

    // ---------------------------------------------------------------- the reader, refusing

    @JsName("a_forged_statement_signature_is_refused")
    @Test
    fun `a forged statement signature is refused`() {
        val event = f.built(ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer))
        assertEquals(ReviewRejection.STATEMENT_SIGNATURE_INVALID, refusal(f.signed(event, by = f.buyer)))
        assertEquals(ReviewRejection.STATEMENT_SIGNATURE_INVALID, refusal(f.signed(event, by = f.stranger)))
    }

    @JsName("a_statement_whose_id_is_not_its_own_is_refused")
    @Test
    fun `a statement whose id is not its own is refused`() {
        val bill = f.built(ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer))
        val order = f.built(ReviewStatements.order(f.buyer, f.sellerReviewKey, f.sellerSalt, f.seller))
        val json = f.billJson().replace(EventId.of(bill).toHex(), EventId.of(order).toHex())

        assertEquals(ReviewRejection.STATEMENT_ID_MISMATCH, refusal(json))
    }

    @JsName("an_unsigned_statement_or_text_that_is_no_event_is_malformed")
    @Test
    fun `an unsigned statement, or text that is no event, is malformed`() {
        val event = f.built(ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer))
        assertEquals(ReviewRejection.STATEMENT_MALFORMED, refusal(EventJson.writeUnsigned(event, EventId.of(event))))
        assertEquals(ReviewRejection.STATEMENT_MALFORMED, refusal(""))
        assertEquals(ReviewRejection.STATEMENT_MALFORMED, refusal("{}"))
        assertEquals(ReviewRejection.STATEMENT_MALFORMED, refusal("[\"nenya\"]"))
    }

    @JsName("a_statement_with_an_extra_tag_is_refused_wherever_the_tag_sits")
    @Test
    fun `a statement with an extra tag is refused, wherever the tag sits`() {
        val planted = listOf("a", "30402:${f.seller}:listing")
        for (position in 0..f.billTags().size) {
            val tags = f.billTags().also { it.add(position, planted) }
            assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = tags)), "at $position")
        }
        // A repeated tag is an extra tag too.
        val repeated = f.billTags().also { it.add(it[2]) }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = repeated)))
    }

    @JsName("a_statement_missing_a_tag_is_refused")
    @Test
    fun `a statement missing a tag is refused`() {
        for (index in f.billTags().indices) {
            val tags = f.billTags().also { it.removeAt(index) }
            assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = tags)), "without $index")
        }
        // A bill without its payment hash is not an order statement either.
        val noHash = f.billTags().filter { it[0] != "payment_hash" }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = noHash)))
    }

    @JsName("a_statement_with_its_tags_in_another_order_is_refused")
    @Test
    fun `a statement with its tags in another order is refused`() {
        val swapped = f.billTags().also { val t = it[3]; it[3] = it[4]; it[4] = t }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = swapped)))
        val reversed = f.orderTags().asReversed().toList()
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(signer = f.buyer, tags = reversed)))
    }

    @JsName("a_statement_with_a_non_zero_created_at_is_refused")
    @Test
    fun `a statement with a non-zero created_at is refused`() {
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(createdAt = 1L)))
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(createdAt = f.NOW)))
    }

    @JsName("a_statement_with_non_empty_content_is_refused")
    @Test
    fun `a statement with non-empty content is refused`() {
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(content = " ")))
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(content = "listing title")))
    }

    @JsName("a_statement_of_another_kind_is_refused")
    @Test
    fun `a statement of another kind is refused`() {
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(kind = NenyaKind.STATEMENT + 1)))
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(kind = NenyaKind.REVIEW)))
    }

    @JsName("a_statement_with_extra_elements_on_a_tag_is_refused")
    @Test
    fun `a statement with extra elements on a tag is refused`() {
        for (index in f.billTags().indices) {
            val tags = f.billTags().also { it[index] = it[index] + "x" }
            assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = tags)), "on $index")
        }
    }

    @JsName("a_statement_with_another_alt_text_version_or_type_token_is_refused")
    @Test
    fun `a statement with another alt text, version or type token is refused`() {
        val alt = f.billTags().also { it[5] = listOf("alt", ReviewTags.ORDER_ALT) }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = alt)))
        val version = f.billTags().also { it[0] = listOf("nenya", "2") }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = version)))
        val token = f.billTags().also { it[1] = listOf("statement", "Bill") }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = token)))
    }

    @JsName("uppercase_hex_in_any_statement_tag_value_is_refused")
    @Test
    fun `uppercase hex in any statement tag value is refused`() {
        for (index in listOf(2, 3, 4)) {
            val tags = f.billTags().also { it[index] = listOf(it[index][0], it[index][1].uppercase()) }
            assertEquals(ReviewRejection.STATEMENT_NOT_LOWERCASE_HEX, refusal(f.rawStatement(tags = tags)), "on ${tags[index][0]}")
        }
        // One uppercase digit is enough.
        val key = f.buyerReviewKey
        val at = key.indexOfFirst { it in 'a'..'f' }
        val oneUpper = key.substring(0, at) + key[at].uppercaseChar() + key.substring(at + 1)
        val one = f.billTags().also { it[3] = listOf("review_key", oneUpper) }
        assertEquals(ReviewRejection.STATEMENT_NOT_LOWERCASE_HEX, refusal(f.rawStatement(tags = one)))
    }

    @JsName("the_statements_own_id_pubkey_and_signature_are_read_in_either_case")
    @Test
    fun `the statement's own id, pubkey and signature are read in either case`() {
        // §4.3's general read rule covers the event's own fields; only §19's values are exact.
        val event = f.built(ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer))
        val id = EventId.of(event).toHex()
        val sig = f.signature(event)
        assertEquals(f.seller, f.verified(f.billJson().replace(id, id.uppercase())).signer)
        assertEquals(f.seller, f.verified(f.billJson().replace(sig, sig.uppercase())).signer)
        assertEquals(f.seller, f.verified(f.rawStatement(signer = f.seller.uppercase())).signer)
    }

    @JsName("a_statement_value_that_is_not_hex_is_refused")
    @Test
    fun `a statement value that is not hex is refused`() {
        val tags = f.billTags().also { it[3] = listOf("review_key", "g" + it[3][1].drop(1)) }
        assertEquals(ReviewRejection.STATEMENT_WRONG_SHAPE, refusal(f.rawStatement(tags = tags)))
    }

    @JsName("a_statement_over_1024_bytes_is_refused_before_it_is_parsed")
    @Test
    fun `a statement over 1024 bytes is refused before it is parsed`() {
        val raised = WireLimits(maxTagValueBytes = 4_096)
        val tags = f.billTags().also { it[5] = listOf("alt", "x".repeat(1_100)) }
        val json = f.rawStatement(tags = tags, limits = raised)

        assertTrue(json.length > WireLimits.DEFAULT_MAX_TAG_VALUE_BYTES)
        assertEquals(ReviewRejection.STATEMENT_TOO_LARGE, refusal(json))
        // The bound is the statement's text, so even a well-formed one is about 650 bytes.
        assertTrue(f.billJson().length < WireLimits.DEFAULT_MAX_TAG_VALUE_BYTES)
    }

    @JsName("no_statement_type_shows_a_key_or_the_commitment")
    @Test
    fun `no statement type shows a key or the commitment`() {
        val statement = f.bill
        val shown = listOf(
            statement.toString(),
            StatementCheck.Verified(statement).toString(),
            ReviewStatements.check(f.billJson()).toString(),
            ReviewStatements.bill(f.seller, f.paymentHash, f.buyerReviewKey, f.buyerSalt, f.buyer).toString(),
        )
        for (text in shown) {
            for (value in listOf(f.seller, f.buyerReviewKey, statement.counterparty, f.paymentHash.toHex(), f.buyerSalt)) {
                assertFalse(text.contains(value), "$text shows a value")
            }
        }
    }
}
