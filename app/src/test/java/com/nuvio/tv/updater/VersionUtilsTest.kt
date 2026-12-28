package com.nuvio.tv.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionUtilsTest {
    @Test
    fun `stable release is newer than its prerelease`() {
        assertTrue(VersionUtils.isRemoteNewer("1.1.0", "1.1.0-rc.2"))
    }

    @Test
    fun `beta identifiers use numeric ordering`() {
        assertTrue(VersionUtils.isRemoteNewer("1.1.0-beta.10", "1.1.0-beta.9"))
    }

    @Test
    fun `prerelease for a later minor is newer than current stable`() {
        assertTrue(VersionUtils.isRemoteNewer("1.1.0-beta.1", "1.0.3"))
    }

    @Test
    fun `stable channel patch is not newer than later minor beta`() {
        assertFalse(VersionUtils.isRemoteNewer("1.0.4", "1.1.0-beta.2"))
    }

    @Test
    fun `version prefix and build metadata do not affect precedence`() {
        assertFalse(VersionUtils.isRemoteNewer("v1.0.0+18", "1.0.0+17"))
    }

    @Test
    fun `invalid remote version is not offered`() {
        assertFalse(VersionUtils.isRemoteNewer("latest", "1.0.0"))
    }

    @Test
    fun `current beta naming is recognized as prerelease`() {
        assertTrue(VersionUtils.isPrerelease("0.8.12-beta"))
    }

    @Test
    fun `personal builds order between their upstream version and the next one`() {
        val ascending = listOf(
            "1.1.1",
            "1.1.1+personal.1",
            "1.1.1+personal.2",
            "1.1.1+personal.10",
            "1.2.0-beta.1",
            "1.2.0",
            "1.2.0+personal.1"
        )

        ascending.zipWithNext().forEach { (older, newer) ->
            assertTrue("$newer > $older", VersionUtils.isRemoteNewer(newer, older))
            assertFalse("$older < $newer", VersionUtils.isRemoteNewer(older, newer))
        }
    }

    @Test
    fun `malformed personal suffix counts as no suffix`() {
        listOf(
            "personal", "personal.x", "personal.2a", "personal2", "notpersonal.2", "other.2",
            "personal.2.x", "other.personal.2", "personal.99999999999999999999"
        )
            .forEach { suffix ->
                assertEquals(suffix, VersionUtils.parse("1.1.1"), VersionUtils.parse("1.1.1+$suffix"))
            }
    }

    @Test
    fun `personal build is not a prerelease`() {
        assertFalse(VersionUtils.isPrerelease("1.1.1+personal.1"))
    }
}
