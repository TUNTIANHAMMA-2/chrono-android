package com.personal.cardvault.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateModelsTest {

    @Test
    fun autoChannelPrioritizesDomesticMirrorsWithDirectFallback() {
        val raw = "https://github.com/TUNTIANHAMMA-2/chrono-android/releases/download/v1.1.0/app-release.apk"
        val candidates = resolveDownloadCandidateUrls(raw, UpdateMirrorChannel.AUTO)
        assertEquals(
            listOf(
                "https://ghfast.top/$raw",
                "https://gh-proxy.com/$raw",
                "https://ghproxy.net/$raw",
                raw,
            ),
            candidates,
        )
    }

    @Test
    fun directAndCustomChannelsResolveExpectedOrder() {
        val raw = "https://github.com/TUNTIANHAMMA-2/chrono-android/releases/download/v1.1.0/app-release.apk"
        assertEquals(listOf(raw), resolveDownloadCandidateUrls(raw, UpdateMirrorChannel.DIRECT))
        assertEquals(
            listOf("https://mirror.example.com/$raw", raw),
            resolveDownloadCandidateUrls(raw, UpdateMirrorChannel.CUSTOM, "https://mirror.example.com"),
        )
    }

    @Test
    fun semanticVersionAndCodeComparisonDetectsUpgradesAccurately() {
        assertTrue(isRemoteReleaseNewer("v1.0.1", "1.0"))
        assertTrue(isRemoteReleaseNewer("1.1.0", "1.0"))
        assertFalse(isRemoteReleaseNewer("v1.0.0", "1.0"))
        assertFalse(isRemoteReleaseNewer("v1.0.0-beta.1", "1.0.0"))
        assertTrue(isRemoteReleaseNewer("v1.0.0", "1.0.0-beta.1"))
        assertTrue(isRemoteReleaseNewer("v1.1.4-beta.1", "1.1.3"))
        assertTrue(isRemoteReleaseNewer("v1.1.4-beta.2", "1.1.4-beta.1"))
        assertTrue(isRemoteReleaseNewer("v1.1.4-beta.10", "1.1.4-beta.2"))
        assertTrue(isRemoteReleaseNewer("v1.1.4-rc.1", "1.1.4-beta.10"))
        assertFalse(isRemoteReleaseNewer("v1.1.4-beta.1", "1.1.4-beta.2"))
        assertFalse(isRemoteReleaseNewer("v1.1.4-beta.2", "1.1.4-beta.2"))
        assertTrue(
            isRemoteReleaseNewer(
                remoteVersionName = "1.0",
                localVersionName = "1.0",
                remoteVersionCode = 2L,
                localVersionCode = 1L,
            ),
        )
    }

    @Test
    fun selectBestApkAssetIsolatesReleaseAndProtoPackages() {
        val assets = listOf(
            ReleaseAssetCandidate("chrono-v1.1.0-proto-debug.apk", "https://example.com/proto.apk"),
            ReleaseAssetCandidate("chrono-v1.1.0-release.apk", "https://example.com/release.apk"),
            ReleaseAssetCandidate("chrono-v1.1.0-release.apk.sha256", "https://example.com/sha256"),
        )
        assertEquals(
            "chrono-v1.1.0-release.apk",
            selectBestApkAsset(assets, "com.personal.cardvault")?.name,
        )
        assertEquals(
            "chrono-v1.1.0-proto-debug.apk",
            selectBestApkAsset(assets, "com.personal.cardvault.proto")?.name,
        )
        assertNull(
            selectBestApkAsset(
                listOf(ReleaseAssetCandidate("chrono-proto.apk", "https://example.com/proto.apk")),
                "com.personal.cardvault",
            ),
        )
    }

    @Test
    fun extractSha256HexParsesPrefixedAndPlainDigests() {
        val hex = "a1b2c3d4e5f60718293a4b5c6d7e8f90123456789abcdef0123456789abcdef0"
        assertEquals(hex, extractSha256Hex("sha256:${hex.uppercase()}"))
        assertEquals(hex, extractSha256Hex("$hex  app-release.apk"))
        assertNull(extractSha256Hex("not-a-hash"))
    }
}
