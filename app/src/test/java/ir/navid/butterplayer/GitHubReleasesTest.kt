package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The updater's pure half: the GitHub release feed it reads, the versions it compares, and the
 * bars a downloaded APK must clear before the package installer sees it. Keeping these as plain
 * functions is what lets the whole decision matrix run without a device.
 */
class GitHubReleasesTest {

    @Test
    fun parsesTheLatestReleaseFeed() {
        val release = parseLatestRelease(FEED_WITH_DIGEST)!!

        assertEquals("v0.0.1", release.tagName)
        assertEquals("https://github.com/navidesma/butter-player/releases", release.pageUrl)
        val apk = release.apkAsset!!
        assertEquals("butter-player-0.0.1.apk", apk.name)
        assertEquals("https://github.com/navidesma/butter-player/releases/download/v0.0.1/butter-player-0.0.1.apk", apk.downloadUrl)
        assertEquals(12_345_678L, apk.size)
        assertEquals("sha256:$APK_SHA256", apk.digest)
        // A release using GitHub's published digest carries no sidecar.
        assertNull(release.checksumAsset)
    }

    @Test
    fun pairsTheShasumSidecarWithItsApk() {
        val release = parseLatestRelease(FEED_WITH_SIDECAR)!!

        val apk = release.apkAsset!!
        assertEquals("butter-player-0.0.1.apk", apk.name)
        assertNull(apk.digest)
        val sidecar = release.checksumAsset!!
        assertEquals("butter-player-0.0.1.apk.sha256", sidecar.name)
        assertEquals("https://example.invalid/download/butter-player-0.0.1.apk.sha256", sidecar.downloadUrl)
    }

    @Test
    fun picksTheApkAssetFromMixedReleaseAssets() {
        val release = parseLatestRelease(
            """
            {
              "tag_name": "v1.0.0",
              "html_url": "https://example.invalid/releases",
              "assets": [
                {"name": "butter-player-1.0.0.zip", "size": 100, "browser_download_url": "https://example.invalid/a.zip", "digest": null},
                {"name": "butter-player-1.0.0.apk.sha256", "size": 73, "browser_download_url": "https://example.invalid/a.apk.sha256", "digest": null},
                {"name": "butter-player-1.0.0.apk", "size": 200, "browser_download_url": "https://example.invalid/a.apk", "digest": null},
                {"name": "README.txt", "size": 10, "browser_download_url": "https://example.invalid/r.txt", "digest": null}
              ]
            }
            """.trimIndent(),
        )!!

        assertEquals("butter-player-1.0.0.apk", release.apkAsset!!.name)
        // The sidecar is matched to the APK by name, not by extension alone.
        assertEquals("butter-player-1.0.0.apk.sha256", release.checksumAsset!!.name)
    }

    @Test
    fun aReleaseWithoutAnApkAssetHasNone() {
        val release = parseLatestRelease(
            """
            {
              "tag_name": "v1.0.0",
              "html_url": "https://example.invalid/releases",
              "assets": [{"name": "source.zip", "size": 100, "browser_download_url": "https://example.invalid/s.zip", "digest": null}]
            }
            """.trimIndent(),
        )!!

        assertNull(release.apkAsset)
        assertNull(release.checksumAsset)
    }

    @Test
    fun aMissingTagIsNotARelease() {
        assertNull(parseLatestRelease("""{"html_url": "https://example.invalid", "assets": []}"""))
    }

    @Test
    fun malformedJsonIsNotARelease() {
        assertNull(parseLatestRelease("not json"))
        assertNull(parseLatestRelease("""{"html_url": "https://example.invalid", "assets": []}"""))
    }

    @Test
    fun assetsWithoutNamesAreSkipped() {
        val release = parseLatestRelease(
            """{"tag_name": "v1.0.0", "assets": [{"name": 5}, {"size": 10}]}""",
        )!!
        assertEquals("v1.0.0", release.tagName)
        assertNull(release.apkAsset)
    }

    @Test
    fun jsonReaderHandlesEscapesAndNestedObjects() {
        val release = parseLatestRelease(
            """
            {
              "tag_name": "v1.0.0",
              "author": {"login": "navidesma"},
              "name": "Light\u0020Player \"safe\" release \u00e9 back\\slash",
              "html_url": "https://example.invalid/releases",
              "assets": [{"name": "butter-player-1.0.0.apk", "size": 7000000000, "browser_download_url": "https://example.invalid/a.apk", "digest": "sha256:$APK_SHA256"}]
            }
            """.trimIndent(),
        )!!

        assertEquals("v1.0.0", release.tagName)
        assertEquals(7_000_000_000L, release.apkAsset!!.size)
    }

    @Test
    fun parsesVersionNumbersFromTagsAndVersionNames() {
        assertEquals(listOf(0, 0, 1), parseVersionNumber("v0.0.1"))
        assertEquals(listOf(0, 0, 1), parseVersionNumber("0.0.1"))
        assertEquals(listOf(1), parseVersionNumber("V1"))
        assertEquals(listOf(1, 2, 3, 4), parseVersionNumber("1.2.3.4"))
    }

    @Test
    fun refusesVersionsThatAreNotPlainStableNumbers() {
        assertNull(parseVersionNumber(""))
        assertNull(parseVersionNumber("v"))
        assertNull(parseVersionNumber("1.0.0-beta"))
        assertNull(parseVersionNumber("1.0.x"))
    }

    @Test
    fun newerVersionsAreComparedNumericallyWithZeroPadding() {
        assertTrue(isVersionNewer(listOf(0, 0, 1), listOf(0, 0, 0)))
        assertTrue(isVersionNewer(listOf(1), listOf(0, 9, 9)))
        // A segment count shorter than the other side is padded with zeros, so 1.0 equals 1.0.0.
        assertFalse(isVersionNewer(listOf(1, 0), listOf(1, 0, 0)))
        assertFalse(isVersionNewer(listOf(1, 0, 0), listOf(1, 0)))
        // 0.0.10 really is newer than 0.0.9 — a lexicographic compare would say otherwise.
        assertTrue(isVersionNewer(listOf(0, 0, 10), listOf(0, 0, 9)))
        assertFalse(isVersionNewer(listOf(0, 9, 9), listOf(0, 9, 9)))
    }

    @Test
    fun equalVersionsAreNotNewer() {
        assertTrue(versionsEqual(listOf(1, 0), listOf(1, 0, 0)))
        assertFalse(versionsEqual(listOf(1, 0, 1), listOf(0, 0, 1)))
    }

    @Test
    fun readsChecksumsFromDigestsAndShasumFiles() {
        assertEquals(APK_SHA256, parseSha256Hex("sha256:$APK_SHA256"))
        assertEquals(APK_SHA256, parseSha256Hex(APK_SHA256))
        // sha256sum writes "<hex>  filename".
        assertEquals(APK_SHA256, parseSha256Hex("$APK_SHA256  butter-player-0.0.1.apk"))
        assertNull(parseSha256Hex("sha1:" + "a".repeat(64)))
        assertNull(parseSha256Hex("a".repeat(63)))
        assertNull(parseSha256Hex("not a checksum"))
        assertNull(parseSha256Hex(null))
    }

    @Test
    fun acceptsADownloadThatClearsEveryBar() {
        val installed = installedApp(versionCode = 1, versionName = "0.0.0", digests = setOf(SIGNER_ONE))
        val asset = ReleaseAsset("butter-player-0.0.1.apk", "https://example.invalid/a.apk", SIZE, null)
        val downloaded = DownloadedApk(
            packageName = "ir.navid.butterplayer",
            versionCode = 2,
            versionName = "0.0.1",
            signerCertificateDigests = setOf(SIGNER_ONE),
            size = SIZE,
            sha256Hex = APK_SHA256,
        )
        assertNull(verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded, APK_SHA256))
        // No published checksum to compare against still accepts a size-matched download.
        assertNull(verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded.copy(sha256Hex = null), null))
    }

    @Test
    fun rejectsEachBarItFails() {
        val installed = installedApp(versionCode = 1, versionName = "0.0.0", digests = setOf(SIGNER_ONE))
        val asset = ReleaseAsset("butter-player-0.0.1.apk", "https://example.invalid/a.apk", SIZE, "sha256:$APK_SHA256")

        assertEquals(
            UpdateRejection.SizeMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(size = SIZE - 1), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.ChecksumMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(sha256 = "b".repeat(64)), APK_SHA256),
        )
        // A checksum the app could not read off the file is not trusted either.
        assertEquals(
            UpdateRejection.ChecksumMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(sha256 = null), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.NotAnApk,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(packageName = null), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.PackageMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(packageName = "ir.other.app"), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.NotNewer,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(versionCode = 1), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.VersionMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(versionName = "0.0.0"), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.MissingSignature,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(digests = emptySet()), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.MissingSignature,
            verifyDownloadedUpdate(installed.copy(signerCertificateDigests = emptySet()), listOf(0, 0, 1), asset, downloaded(), APK_SHA256),
        )
        assertEquals(
            UpdateRejection.SignerMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(digests = setOf(SIGNER_TWO)), APK_SHA256),
        )
    }

    @Test
    fun aReleaseThatDeclaresNoSizeSkipsTheLengthBar() {
        val installed = installedApp(versionCode = 1, versionName = "0.0.0", digests = setOf(SIGNER_ONE))
        val asset = ReleaseAsset("butter-player-0.0.1.apk", "https://example.invalid/a.apk", 0L, null)
        assertNull(
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(size = SIZE), null),
        )
    }

    @Test
    fun shortenedDownloadsAreIncompleteWhenTheFeedDeclaresNoChecksum() {
        val installed = installedApp(versionCode = 1, versionName = "0.0.0", digests = setOf(SIGNER_ONE))
        val asset = ReleaseAsset("butter-player-0.0.1.apk", "https://example.invalid/a.apk", SIZE, null)
        assertEquals(
            UpdateRejection.SizeMismatch,
            verifyDownloadedUpdate(installed, listOf(0, 0, 1), asset, downloaded(size = SIZE / 2), null),
        )
    }

    private fun installedApp(versionCode: Long, versionName: String, digests: Set<String>) =
        InstalledAppIdentity(
            packageName = "ir.navid.butterplayer",
            versionCode = versionCode,
            versionName = versionName,
            signerCertificateDigests = digests,
        )

    private fun downloaded(
        packageName: String? = "ir.navid.butterplayer",
        versionCode: Long = 2,
        versionName: String? = "0.0.1",
        digests: Set<String> = setOf(SIGNER_ONE),
        size: Long = SIZE,
        sha256: String? = APK_SHA256,
    ) = DownloadedApk(packageName, versionCode, versionName, digests, size, sha256)

    private companion object {
        const val SIZE = 12_345_678L
        const val APK_SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val SIGNER_ONE = "1111111111111111111111111111111111111111111111111111111111111111"
        const val SIGNER_TWO = "2222222222222222222222222222222222222222222222222222222222222222"

        const val FEED_WITH_DIGEST = """
            {
              "url": "https://api.github.com/repos/navidesma/butter-player/releases/1",
              "html_url": "https://github.com/navidesma/butter-player/releases",
              "tag_name": "v0.0.1",
              "name": "Butter Player 0.0.1",
              "draft": false,
              "prerelease": false,
              "author": {"login": "navidesma", "type": "User"},
              "assets": [
                {
                  "name": "butter-player-0.0.1.apk",
                  "state": "uploaded",
                  "content_type": "application/vnd.android.package-archive",
                  "size": 12345678,
                  "digest": "sha256:$APK_SHA256",
                  "download_count": 3,
                  "browser_download_url": "https://github.com/navidesma/butter-player/releases/download/v0.0.1/butter-player-0.0.1.apk"
                }
              ]
            }
        """

        const val FEED_WITH_SIDECAR = """
            {
              "tag_name": "v0.0.1",
              "html_url": "https://github.com/navidesma/butter-player/releases",
              "assets": [
                {
                  "name": "butter-player-0.0.1.apk",
                  "size": 12345678,
                  "digest": null,
                  "browser_download_url": "https://example.invalid/download/butter-player-0.0.1.apk"
                },
                {
                  "name": "butter-player-0.0.1.apk.sha256",
                  "size": 73,
                  "digest": null,
                  "browser_download_url": "https://example.invalid/download/butter-player-0.0.1.apk.sha256"
                }
              ]
            }
        """
    }
}
