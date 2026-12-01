package dev.eryalabs.nenya.order

import kotlin.js.JsName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** §19's `type=7` review statement advances nothing, from every state, from either party (§11.2). */
class ReviewStatementEventTest {

    @JsName("a_type_7_advances_nothing_from_every_state_under_either_clock_from_either_party")
    @Test
    fun `a type=7 advances nothing from every state, under either clock, from either party`() {
        var checked = 0
        for (machine in listOf(OrderFixtures.machineBeforeDeadlines(), OrderFixtures.machineAfterDeadlines())) {
            for (orders in listOf(OrderFixtures.orders(), OrderFixtures.orders(OrderFixtures.freeTerms()))) {
                for (state in OrderState.entries) {
                    val order = orders.getValue(state)
                    for (party in Party.entries) {
                        val event = OrderEvent.ReviewStatement(party, createdAt = OrderFixtures.AFTER_DEADLINES)
                        val refusal = OrderFixtures.refusal(machine, order, event)
                        assertEquals(TransitionRejection.EVENT_ADVANCES_NO_STATE, refusal.reason, "type=7 at $state")
                        assertEquals(state, refusal.order.state, "the order at $state did not move")
                        checked++
                    }
                }
            }
        }
        assertEquals(2 * 2 * OrderState.entries.size * Party.entries.size, checked)
    }

    @JsName("a_type_7_event_refuses_a_negative_created_at_and_carries_a_missing_one_as_null")
    @Test
    fun `a type=7 event refuses a negative created_at, and carries a missing one as null`() {
        assertFailsWith<OrderStateException> { OrderEvent.ReviewStatement(Party.BUYER, createdAt = -1L) }
        assertEquals(null, OrderEvent.ReviewStatement(Party.BUYER).createdAt)
        assertEquals(0L, OrderEvent.ReviewStatement(Party.PROVIDER, createdAt = 0L).createdAt)
    }
}
