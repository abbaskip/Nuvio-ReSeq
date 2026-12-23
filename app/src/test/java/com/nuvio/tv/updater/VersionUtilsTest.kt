package com.nuvio.tv.updater

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionUtilsTest {
    @Test
    fun `local TV builds follow the release they were built from`() {
        for (installed in listOf("2.3.1.local.2", "2.3.1+local.2")) {
            assertTrue(VersionUtils.isRemoteNewer("v2.4.0", installed))
            assertTrue(VersionUtils.isRemoteNewer("v2.3.2", installed))
            assertFalse(VersionUtils.isRemoteNewer("v2.3.1", installed))
            assertFalse(VersionUtils.isRemoteNewer("v2.3.0", installed))
            assertFalse(VersionUtils.isPrerelease(installed))
        }
    }

    @Test
    fun `local beta builds keep the beta channel and ordering`() {
        for (installed in listOf("0.1.0-beta.9.10.local.12", "0.1.0-beta.9.10+local.12")) {
            assertTrue(VersionUtils.isPrerelease(installed))
            assertTrue(VersionUtils.isRemoteNewer("v0.1.0-beta.9.11", installed))
            assertFalse(VersionUtils.isRemoteNewer("v0.1.0-beta.9.10", installed))
        }
    }

    @Test
    fun `legacy handling is limited to installed versions with a valid local number`() {
        assertFalse(VersionUtils.isRemoteNewer("v2.4.0.local.1", "2.3.1"))
        for (suffix in listOf("0", "01", "foo", "2.more")) {
            assertFalse(VersionUtils.isRemoteNewer("v2.4.0", "2.3.1.local.$suffix"))
        }
    }

    @Test
    fun `beta users are offered the first ReSeq release candidate only once`() {
        val candidate = "v1.0.0-rc.1"
        val beta = "0.1.0-beta.10.12"
        assertTrue(VersionUtils.isRemoteNewer(candidate, beta))
        assertFalse(VersionUtils.isRemoteNewer(beta, candidate))
        assertFalse(VersionUtils.isRemoteNewer(candidate, "1.0.0-rc.1"))
        assertTrue(VersionUtils.isRemoteNewer("v1.0.0", candidate))
    }

    @Test
    fun `beta hotfix is offered to withdrawn beta installations only once`() {
        assertTrue(VersionUtils.isRemoteNewer("v0.1.0-beta.9.6.1", "0.1.0-beta.9.6"))
        assertFalse(VersionUtils.isRemoteNewer("v0.1.0-beta.9.6.1", "0.1.0-beta.9.6.1"))
        assertFalse(VersionUtils.isRemoteNewer("v0.1.0-beta.9.6", "0.1.0-beta.9.6.1"))
        assertTrue(VersionUtils.isRemoteNewer("v0.1.0-beta.9.7", "0.1.0-beta.9.6.1"))
    }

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
}
