package com.example.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-08 behaviour: the walk must see every row, and must not signal "complete"
 * when the server did not honour the offset.
 *
 * The shape tests pin that the call sites use the paginator; these pin that the
 * paginator itself is right, against a fake server that behaves like PostgREST
 * (returns at most `limit` rows and ignores everything past the end).
 */
class PaginationWalkTest {

    /** Behaves like PostgREST: a hard cap per response, offset-aware. */
    private class FakeServer(val total: Int, val honoursOffset: Boolean = true) {
        var requests = 0
        val seen = mutableSetOf<Int>()

        fun page(limit: Int, offset: Int): List<Int> {
            requests++
            val start = if (honoursOffset) offset else 0
            val end = minOf(start + limit, total)
            if (start >= total) return emptyList()
            val rows = (start until end).toList()
            seen += rows
            return rows
        }
    }

    @Test
    fun `P1-08 a catalogue larger than one page is fully read`() = runBlocking {
        val server = FakeServer(total = Pagination.PAGE_SIZE * 2 + 37)
        val all = mutableListOf<Int>()
        var completed = false

        Pagination.walk(
            fetch = { limit, offset -> server.page(limit, offset) },
            onPage = { all += it },
            onComplete = { completed = true }
        )

        assertEquals("every row must be fetched", server.total, all.size)
        assertEquals("no row may be fetched twice", server.total, all.toSet().size)
        assertTrue("the walk must report completion", completed)
        assertEquals("exactly three pages were needed", 3, server.requests)
    }

    @Test
    fun `P1-08 an exactly-full last page still terminates`() = runBlocking {
        // A catalogue whose size is a multiple of PAGE_SIZE needs one extra empty
        // page to know it is done. If the walk treated a full page as the end, it
        // would either stop early or loop forever.
        val server = FakeServer(total = Pagination.PAGE_SIZE * 2)
        val all = mutableListOf<Int>()
        var completed = false

        Pagination.walk(
            fetch = { limit, offset -> server.page(limit, offset) },
            onPage = { all += it },
            onComplete = { completed = true }
        )

        assertEquals(server.total, all.size)
        assertTrue("completion must be reported", completed)
    }

    @Test
    fun `P1-08 a server that ignores the offset must not be read as complete`() = runBlocking {
        // If the server ignores `offset`, every response is page 1. The walk must
        // give up rather than loop, and — crucially — must NOT call onComplete,
        // because it never saw the rest. onComplete is what triggers the prune,
        // so calling it here would delete every row past page 1.
        val server = FakeServer(total = Pagination.PAGE_SIZE * 5, honoursOffset = false)
        var completed = false
        var rows = 0

        Pagination.walk(
            fetch = { limit, offset -> server.page(limit, offset) },
            onPage = { rows += it.size },
            onComplete = { completed = true }
        )

        assertTrue(
            "a walk that never reached the end must not report completion",
            !completed
        )
        assertTrue("the walk must have given up, not hung", server.requests <= 201)
        assertTrue("rows were seen, but they are all the same page", rows > 0)
    }

    @Test
    fun `P1-08 an empty catalogue completes immediately`() = runBlocking {
        val server = FakeServer(total = 0)
        var completed = false
        var rows = 0

        Pagination.walk(
            fetch = { limit, offset -> server.page(limit, offset) },
            onPage = { rows += it.size },
            onComplete = { completed = true }
        )

        assertEquals(0, rows)
        assertTrue("an empty catalogue is a complete walk", completed)
        assertEquals("one request is enough", 1, server.requests)
    }
}
