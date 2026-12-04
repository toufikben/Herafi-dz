package com.example.data.db

import kotlinx.coroutines.flow.Flow
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A DAO method that is neither `suspend` nor returns a `Flow` runs its query on
 * the calling thread and calls `RoomDatabase.assertNotMainThread()` first.
 *
 * `RoomDatabase` is built without `allowMainThreadQueries()`, so that assertion
 * throws `IllegalStateException: Cannot access database on the main thread`.
 * Every call site in this app is inside `viewModelScope.launch`, which is
 * `Dispatchers.Main.immediate`, so such a method cannot work at all: it throws
 * wherever it is called, and `runCatching` at the call site turns the crash into
 * a silent failure.
 *
 * `ServiceRequestDao.findByRemoteId` was exactly that method. It is used by
 * `refreshCurrentUserRequests` (so a customer's list never picked up a status
 * change) and by `updateRequestStatus` (so a status the server accepted was
 * reported to the user as failed, and the local row kept the old status).
 *
 * The rule is structural, so it is checked structurally: every declared DAO
 * method must be suspending or return a Flow. A future query added in the old
 * shape fails here instead of on a user's phone.
 */
class DaoMainThreadSafetyTest {

    private val daos = listOf(
        ServiceRequestDao::class.java,
        CraftsmanDao::class.java,
        CustomerReviewDao::class.java,
        UserDao::class.java
    )

    private fun isSuspend(method: java.lang.reflect.Method): Boolean =
        method.parameterTypes.lastOrNull()?.name == "kotlin.coroutines.Continuation"

    private fun returnsFlow(method: java.lang.reflect.Method): Boolean =
        Flow::class.java.isAssignableFrom(method.returnType)

    @Test
    fun `every DAO method is suspend or returns a Flow`() {
        val offenders = daos.flatMap { dao ->
            dao.declaredMethods
                .filterNot { it.isSynthetic || it.declaringClass == Any::class.java }
                .filterNot { isSuspend(it) || returnsFlow(it) }
                .map { "${dao.simpleName}.${it.name}" }
        }.sorted()

        assertTrue(
            "these DAO methods block the calling thread, which is the main thread " +
                "at every call site: they throw IllegalStateException instead of " +
                "returning data. Make them suspend: $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun `the request lookup is suspending`() {
        val lookup = ServiceRequestDao::class.java.declaredMethods
            .first { it.name == "findByRemoteId" }
        assertTrue(
            "findByRemoteId must be suspend so Room dispatches it off the main thread",
            isSuspend(lookup)
        )
    }
}
