package com.example.data.remote

/**
 * Walks every page of a PostgREST list endpoint.
 *
 * PostgREST caps a response at its configured limit and says nothing about it:
 * a query with no `limit` returns the first page and looks exactly like a
 * complete result. Several call sites treated that page as the whole set, and
 * because two of them delete local rows that the response did not mention
 * (`deleteRemoteCraftsmenNotIn`, `deleteOtherCustomersRemoteRequests`), the rows
 * past the first page were not merely missing — they were erased from the
 * device. On a catalogue or an inbox that grows, the visible set silently
 * shrinks back to one page.
 *
 * The walk stops on a short page. [onComplete] is invoked only when a page came
 * back short, i.e. when the walk really reached the end; a caller that prunes
 * must do so inside it, so a failed or truncated fetch can never be read as
 * "these rows are gone".
 */
object Pagination {

    /** Matches the PostgREST default cap, so one page is one round trip. */
    const val PAGE_SIZE = 1000

    /** Guard against a server that ignores `offset` and returns page 1 forever. */
    private const val MAX_PAGES = 200

    /**
     * @param fetch returns the page starting at the given offset.
     * @param onPage invoked with each page as it arrives.
     * @param onComplete invoked once, only if every page was read.
     * @return the total number of rows seen.
     */
    suspend fun <T> walk(
        fetch: suspend (limit: Int, offset: Int) -> List<T>,
        onPage: suspend (List<T>) -> Unit = {},
        onComplete: suspend () -> Unit = {}
    ): Int {
        var offset = 0
        var total = 0
        var pageNumber = 0
        while (true) {
            val page = fetch(PAGE_SIZE, offset)
            onPage(page)
            total += page.size
            pageNumber++
            if (page.size < PAGE_SIZE) {
                // Reached the end: the caller may now treat the local set as
                // authoritative.
                onComplete()
                return total
            }
            offset += PAGE_SIZE
            if (pageNumber >= MAX_PAGES) {
                // The server is not honouring the offset. Stop without calling
                // onComplete: we have not seen everything, so nothing may be
                // pruned.
                return total
            }
        }
    }
}
