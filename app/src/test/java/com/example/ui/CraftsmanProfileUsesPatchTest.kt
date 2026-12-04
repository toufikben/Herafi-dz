package com.example.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A craftsman's profile edit never reached the server.
 *
 * `saveCraftsmanProfile()` and `toggleCraftsmanAvailability()` both wrote the row
 * to Room, then sent it with
 *
 *     api.upsertOwnedCraftsman(profile = body)
 *
 * which is `POST /rest/v1/craftsmen` with `Prefer: resolution=merge-duplicates`.
 * That header merges on the PRIMARY KEY only, and the body carries no `id`, so
 * PostgreSQL generated a fresh one. `craftsmen` has
 *
 *     CREATE UNIQUE INDEX craftsmen_owner_unique_idx
 *         ON public.craftsmen (owner_id) WHERE owner_id IS NOT NULL
 *
 * so every such POST hit that index and came back 409. Both call sites swallow
 * the failure and report "saved locally, will send later" — but there is no retry
 * queue for a profile, and the 60-second catalogue sync then overwrites the local
 * row with the server's version. The edit was lost, silently, every time.
 *
 * The row always exists at both call sites (each returns early when it does not),
 * so the correct request is the PATCH that targets `owner_id`.
 */
class CraftsmanProfileUsesPatchTest {

    private val vm: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/MainViewModel.kt"),
            java.io.File("../app/src/main/java/com/example/ui/MainViewModel.kt"),
            java.io.File("app/src/main/java/com/example/ui/MainViewModel.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private fun body(funName: String, nextFunName: String): String {
        val start = vm.indexOf("fun $funName(")
        assertTrue("$funName must exist", start > 0)
        val end = vm.indexOf("fun $nextFunName(", start)
        assertTrue("could not bound $funName", end > start)
        return vm.substring(start, end)
    }

    @Test
    fun `the profile save updates the existing row`() {
        val save = body("saveCraftsmanProfile", "resetCraftsman")
        assertTrue(
            "an existing craftsman row must be PATCHed by owner_id",
            save.contains("updateOwnedCraftsman(")
        )
        assertFalse(
            "POST without an id collides with the unique index on owner_id and always fails",
            save.contains("upsertOwnedCraftsman(")
        )
    }

    @Test
    fun `the availability toggle updates the existing row`() {
        val toggle = body("toggleCraftsmanAvailability", "saveCraftsmanProfile")
        assertTrue(
            "the row exists here (the function returns early otherwise), so PATCH it",
            toggle.contains("updateOwnedCraftsman(")
        )
        assertFalse(
            "a POST here is a guaranteed 409 on craftsmen_owner_unique_idx",
            toggle.contains("upsertOwnedCraftsman(")
        )
    }

    @Test
    fun `the patch endpoint targets the owner`() {
        val api = java.io.File("src/main/java/com/example/data/remote/SupabaseApi.kt").let { f ->
            val candidates = listOf(f, java.io.File("../app/src/main/java/com/example/data/remote/SupabaseApi.kt"))
            candidates.first { it.exists() }.readText()
        }
        val start = api.indexOf("suspend fun updateOwnedCraftsman(")
        assertTrue(start > 0)
        val end = api.indexOf("suspend fun deleteOwnedCraftsman(", start)
        val signature = api.substring(start, end)
        assertTrue(
            "the update must be filtered by owner_id, which RLS also enforces",
            signature.contains("@Query(\"owner_id\")")
        )
    }
}
