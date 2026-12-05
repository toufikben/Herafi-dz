package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The account's role must come from the server, not from a default guess.
 *
 * `mergeRemoteUser()` resolved `userType` from `user_metadata` and fell back to
 * the caller's value; `loginUser()` passed `"CLIENT"`. A craftsman signing in
 * with an email and password therefore became a customer on that device — and
 * `ensureRemoteProfile()` derives the server role from the same type, so it
 * upserted `role = customer` and downgraded his profile for everyone.
 */
class UserTypeResolutionTest {

    @Test
    fun `the server role wins over a stale metadata value`() {
        assertEquals(
            UserTypeResolution.CRAFTSMAN,
            UserTypeResolution.resolve(
                serverProfileRole = "craftsman",
                metadataType = "CLIENT",
                existingLocalType = "CLIENT",
                fallback = "CLIENT"
            )
        )
    }

    @Test
    fun `the server role wins over the caller default`() {
        assertEquals(
            UserTypeResolution.CRAFTSMAN,
            UserTypeResolution.resolve("craftsman", null, null, "CLIENT")
        )
    }

    @Test
    fun `metadata is used when the profile could not be read`() {
        assertEquals(
            UserTypeResolution.CRAFTSMAN,
            UserTypeResolution.resolve(null, "craftsman", null, "CLIENT")
        )
    }

    @Test
    fun `the existing local row beats the default`() {
        assertEquals(
            UserTypeResolution.CRAFTSMAN,
            UserTypeResolution.resolve(null, null, "CRAFTSMAN", "CLIENT")
        )
    }

    @Test
    fun `an unknown account is a customer`() {
        assertEquals(UserTypeResolution.CLIENT, UserTypeResolution.resolve(null, null, null, null))
        assertEquals(
            UserTypeResolution.CLIENT,
            UserTypeResolution.resolve("customer", "customer", null, null)
        )
    }

    @Test
    fun `admin is preserved`() {
        assertEquals(UserTypeResolution.ADMIN, UserTypeResolution.resolve("admin", null, null, null))
    }

    @Test
    fun `the sign-in paths read the role before merging`() {
        val repo = java.io.File("src/main/java/com/example/data/UserRepository.kt").let { f ->
            listOf(
                f,
                java.io.File("../app/src/main/java/com/example/data/UserRepository.kt"),
                java.io.File("app/src/main/java/com/example/data/UserRepository.kt")
            ).first { it.exists() }.readText()
        }
        // Both loginUser and verifyPhoneOtp must pass what the server says.
        val occurrences = Regex("serverProfileRole = serverRole").findAll(repo).count()
        assertEquals(
            "email sign-in and phone OTP sign-in must both prefer the server role",
            2,
            occurrences
        )
        val mergeStart = repo.indexOf("private suspend fun mergeRemoteUser(")
        val mergeEnd = repo.indexOf("private fun normalizePhone(", mergeStart)
        val merge = repo.substring(mergeStart, mergeEnd)
        assertEquals(
            "the merge must route through the tested resolver",
            1,
            Regex("UserTypeResolution\\.resolve\\(").findAll(merge).count()
        )
    }
}
