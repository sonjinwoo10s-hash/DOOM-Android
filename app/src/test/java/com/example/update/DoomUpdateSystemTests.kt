package com.example.update

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DoomUpdateSystemTests {

    private lateinit var context: Context
    private val trustedProdCert = "1111111111111111111111111111111111111111111111111111111111111111"
    private val wrongCert = "9999999999999999999999999999999999999999999999999999999999999999"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sampleReleaseJson(
        tag: String = "v1.0.1",
        versionCode: Long = 5L,
        draft: Boolean = false,
        prerelease: Boolean = false,
        includeApk: Boolean = true,
        apkUrl: String = "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/$tag/DOOM-Android.apk",
        apkSize: Long = 1024L,
        includeChecksums: Boolean = true,
        checksumUrl: String = "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/$tag/SHA256SUMS.txt",
        appId: String = context.packageName
    ): String {
        val assets = mutableListOf<String>()
        if (includeApk) {
            assets += """{"name":"DOOM-Android.apk","browser_download_url":"$apkUrl","size":$apkSize}"""
        }
        if (includeChecksums) {
            assets += """{"name":"SHA256SUMS.txt","browser_download_url":"$checksumUrl","size":128}"""
        }
        return """
            {
              "tag_name": "$tag",
              "name": "DOOM Android $tag",
              "draft": $draft,
              "prerelease": $prerelease,
              "published_at": "2026-12-30T01:00:00Z",
              "html_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/tag/$tag",
              "body": "- **Application ID:** `$appId`\n- **Git Tag:** `$tag`\n- **Version Name:** `${tag.removePrefix("v")}`\n- **Version Code:** `$versionCode`",
              "assets": [${assets.joinToString(",")}]
            }
        """.trimIndent()
    }

    private fun fakeTransport(
        releaseResponse: () -> HttpTextResponse,
        sumsResponse: HttpTextResponse = HttpTextResponse(
            200,
            "${"a".repeat(64)}  DOOM-Android.apk\n"
        )
    ): UpdateHttpTransport = object : UpdateHttpTransport {
        override fun get(url: String, headers: Map<String, String>): HttpTextResponse {
            return if (url.endsWith("SHA256SUMS.txt")) sumsResponse else releaseResponse()
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    // 1 & 4. No newer version / equal versionCode rejected
    @Test
    fun test01_04_equalVersionCodeIsUpToDateAndNotOffered() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(tag = "v1.0.0", versionCode = 1L)) })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Success
        val checker = UpdateChecker(context.packageName, "1.0.0", 1L)
        val eval = checker.evaluate(outcome.release)
        assertEquals(VersionComparison.UP_TO_DATE, eval.comparison)
        assertEquals(UpdateCheckStatus.YOU_ARE_UP_TO_DATE, eval.status)
    }

    // 2. Newer version available
    @Test
    fun test02_higherVersionCodeDetectedAsUpdateAvailable() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(tag = "v1.0.1", versionCode = 2L)) })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Success
        val checker = UpdateChecker(context.packageName, "1.0.0", 1L)
        val eval = checker.evaluate(outcome.release)
        assertEquals(VersionComparison.UPDATE_AVAILABLE, eval.comparison)
        assertEquals(UpdateCheckStatus.NEW_UPDATE_AVAILABLE, eval.status)
    }

    // 3. Lower versionCode rejected
    @Test
    fun test03_lowerVersionCodeRejectedAsDowngrade() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(tag = "v1.0.0", versionCode = 1L)) })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Success
        val checker = UpdateChecker(context.packageName, "1.0.5", 5L)
        val eval = checker.evaluate(outcome.release)
        assertEquals(VersionComparison.DOWNGRADE_REJECTED, eval.comparison)
    }

    // 5. Malformed release JSON
    @Test
    fun test05_malformedJsonReturnsInvalidRelease() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, "{not-valid-json") })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 6. Draft release ignored
    @Test
    fun test06_draftReleaseIgnored() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(draft = true)) })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.RELEASE_NOT_FOUND, outcome.status)
    }

    // 7. Prerelease ignored
    @Test
    fun test07_prereleaseIgnored() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(prerelease = true)) })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.RELEASE_NOT_FOUND, outcome.status)
    }

    // 8. Missing APK asset
    @Test
    fun test08_missingApkAssetReturnsInvalidRelease() = runBlocking {
        val api = GitHubReleaseApi(
            transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(includeApk = false)) })
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 9. Wrong download domain rejected (and GitHub Actions artifacts rejected)
    @Test
    fun test09_wrongDownloadDomainAndActionsArtifactsRejected() = runBlocking {
        val api1 = GitHubReleaseApi(
            transport = fakeTransport({
                HttpTextResponse(200, sampleReleaseJson(apkUrl = "https://evil.attacker.invalid/DOOM-Android-release.apk"))
            })
        )
        val o1 = api1.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, o1.status)

        val api2 = GitHubReleaseApi(
            transport = fakeTransport({
                HttpTextResponse(
                    200,
                    sampleReleaseJson(apkUrl = "https://github.com/sonjinwoo10s-hash/DOOM-Android/actions/artifacts/12345/zip")
                )
            })
        )
        val o2 = api2.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, o2.status)
    }

    // 10. SHA-256 checksum mismatch rejected and .part removed
    @Test
    fun test10_checksumMismatchRejectedAndPartialDeleted() = runBlocking {
        val payload = "corrupted-apk-bytes".toByteArray()
        val dir = File(context.cacheDir, "ota_test_${UUID.randomUUID()}")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dl/DOOM-Android-release.apk") { ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.executor = Executors.newSingleThreadExecutor()
        server.start()
        try {
            val basePrefix = "http://127.0.0.1:${server.address.port}/dl/"
            val dm = UpdateDownloadManager(dir, allowedDownloadPrefix = basePrefix, allowLoopbackForTest = true)
            val rel = ReleaseMetadata(
                tagName = "v1.0.2",
                releaseName = "DOOM v1.0.2",
                versionName = "1.0.2",
                versionCode = 2L,
                publishedAt = "",
                releaseNotes = "",
                htmlUrl = "",
                apkAsset = ReleaseAssetInfo("DOOM-Android-release.apk", "${basePrefix}DOOM-Android-release.apk", payload.size.toLong()),
                expectedApkSha256 = "f".repeat(64)
            )
            val out = dm.downloadAndVerify(rel) { _, _ -> }
            assertTrue(out is DownloadOutcome.Failed)
            assertEquals(UpdateCheckStatus.DOWNLOAD_FAILED, (out as DownloadOutcome.Failed).status)
            assertFalse(File(dir, "doom_update_2.apk").exists())
            assertFalse(File(dir, "doom_update_2.apk.part").exists())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    // 11. Incomplete download rejected
    @Test
    fun test11_incompleteDownloadRejected() = runBlocking {
        val payload = "short".toByteArray()
        val dir = File(context.cacheDir, "ota_test_${UUID.randomUUID()}")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dl/DOOM-Android-release.apk") { ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.executor = Executors.newSingleThreadExecutor()
        server.start()
        try {
            val basePrefix = "http://127.0.0.1:${server.address.port}/dl/"
            val dm = UpdateDownloadManager(dir, allowedDownloadPrefix = basePrefix, allowLoopbackForTest = true)
            val rel = ReleaseMetadata(
                tagName = "v1.0.2",
                releaseName = "DOOM v1.0.2",
                versionName = "1.0.2",
                versionCode = 2L,
                publishedAt = "",
                releaseNotes = "",
                htmlUrl = "",
                apkAsset = ReleaseAssetInfo("DOOM-Android-release.apk", "${basePrefix}DOOM-Android-release.apk", 9999L),
                expectedApkSha256 = sha256Hex(payload)
            )
            val out = dm.downloadAndVerify(rel) { _, _ -> }
            assertTrue(out is DownloadOutcome.Failed)
            assertTrue((out as DownloadOutcome.Failed).message.contains("Incomplete", ignoreCase = true))
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    // 12, 13, 14, 15. Package name mismatch, wrong signing cert, debug cert rejected, valid cert accepted
    @Test
    fun test12_15_signatureVerifierChecksPackageCertDebugAndProduction() {
        val verifier = UpdateSignatureVerifier(
            expectedPackageName = context.packageName,
            installedVersionCode = 1L,
            archiveInspector = object : ApkArchiveInspector {
                override fun inspectArchive(apkFile: File): ParsedApkArchiveInfo? = null
                override fun getInstalledSigningCertSha256(packageName: String): String = trustedProdCert
            },
            configuredTrustedCertSha256 = trustedProdCert
        )

        val pkgMismatch = verifier.verifyParsedArchive(
            ParsedApkArchiveInfo("com.evil.spoof", 2L, "1.0.1", listOf(trustedProdCert))
        )
        assertEquals(SignatureVerdict.REJECTED_PACKAGE_MISMATCH, pkgMismatch.verdict)

        val certMismatch = verifier.verifyParsedArchive(
            ParsedApkArchiveInfo(context.packageName, 2L, "1.0.1", listOf(wrongCert))
        )
        assertEquals(SignatureVerdict.REJECTED_CERT_MISMATCH, certMismatch.verdict)

        val debugRejected = verifier.verifyParsedArchive(
            ParsedApkArchiveInfo(context.packageName, 2L, "1.0.1", listOf(UpdateConfig.KNOWN_DEBUG_CERT_SHA256))
        )
        assertEquals(SignatureVerdict.REJECTED_DEBUG_CERT, debugRejected.verdict)

        val verified = verifier.verifyParsedArchive(
            ParsedApkArchiveInfo(context.packageName, 2L, "1.0.1", listOf(trustedProdCert))
        )
        assertTrue(verified.isVerified)
        assertEquals(SignatureVerdict.VERIFIED, verified.verdict)

        // When no trusted prod cert exists (e.g., local debug build), verifier blocks cleanly.
        val unconfiguredVerifier = UpdateSignatureVerifier(
            expectedPackageName = context.packageName,
            installedVersionCode = 1L,
            archiveInspector = object : ApkArchiveInspector {
                override fun inspectArchive(apkFile: File): ParsedApkArchiveInfo? = null
                override fun getInstalledSigningCertSha256(packageName: String): String =
                    UpdateConfig.KNOWN_DEBUG_CERT_SHA256
            },
            configuredTrustedCertSha256 = ""
        )
        val blocked = unconfiguredVerifier.verifyParsedArchive(
            ParsedApkArchiveInfo(context.packageName, 2L, "1.0.1", listOf(trustedProdCert))
        )
        assertEquals(SignatureVerdict.CONFIGURATION_BLOCKED, blocked.verdict)
    }

    // 16. Duplicate download prevention (reuses verified cached APK without hitting network)
    @Test
    fun test16_duplicateDownloadPreventedWhenVerifiedApkExists() = runBlocking {
        val dir = File(context.cacheDir, "ota_test_${UUID.randomUUID()}")
        dir.mkdirs()
        try {
            val payload = "verified-apk-content".toByteArray()
            val sha = sha256Hex(payload)
            File(dir, "doom_update_3.apk").writeBytes(payload)

            // Intentionally invalid localhost URL: if network is hit, it will fail!
            val badPrefix = "http://127.0.0.1:1/dl/"
            val dm = UpdateDownloadManager(dir, allowedDownloadPrefix = badPrefix, allowLoopbackForTest = true)
            val rel = ReleaseMetadata(
                tagName = "v1.0.3",
                releaseName = "DOOM v1.0.3",
                versionName = "1.0.3",
                versionCode = 3L,
                publishedAt = "",
                releaseNotes = "",
                htmlUrl = "",
                apkAsset = ReleaseAssetInfo("DOOM-Android-release.apk", "${badPrefix}DOOM-Android-release.apk", payload.size.toLong()),
                expectedApkSha256 = sha
            )
            val out = dm.downloadAndVerify(rel) { _, _ -> }
            assertTrue(out is DownloadOutcome.Verified)
            assertEquals(sha, (out as DownloadOutcome.Verified).sha256)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 17. Network interruption / offline -> NO_INTERNET
    @Test
    fun test17_networkInterruptionMapsToNoInternet() = runBlocking {
        val api = GitHubReleaseApi(
            transport = object : UpdateHttpTransport {
                override fun get(url: String, headers: Map<String, String>): HttpTextResponse {
                    throw IOException("Network unreachable")
                }
            }
        )
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.NO_INTERNET, outcome.status)
    }

    // 18. WorkManager periodic background scheduling & cancellation
    @Test
    fun test18_workManagerSchedulesAndCancelsPeriodicUpdateWorker() {
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)

        UpdateWorker.schedule(context, intervalHours = 12L, replaceExisting = true)
        val wm = WorkManager.getInstance(context)
        val infos = wm.getWorkInfosForUniqueWork(UpdateWorker.UNIQUE_WORK_NAME).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos[0].state)

        UpdateWorker.schedule(context, intervalHours = 0L, replaceExisting = true)
        val cancelledInfos = wm.getWorkInfosForUniqueWork(UpdateWorker.UNIQUE_WORK_NAME).get()
        assertEquals(WorkInfo.State.CANCELLED, cancelledInfos[0].state)
    }

    // 19. Install permission Intent, FileProvider URI intent, and post-install confirmation
    @Test
    fun test19_installIntentsAndPostInstallConfirmation() = runBlocking {
        val installMgr = UpdateInstallManager(context)
        val settingsIntent = installMgr.buildManageUnknownSourcesIntent()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, settingsIntent.action)

        val updatesDir = File(context.filesDir, "apk_updates")
        updatesDir.mkdirs()
        val testApk = File(updatesDir, "doom_update_9.apk").apply { writeBytes("fake-apk".toByteArray()) }
        try {
            val viewIntent = installMgr.buildVerifiedInstallIntent(testApk)
            assertEquals(Intent.ACTION_VIEW, viewIntent.action)
            assertEquals("application/vnd.android.package-archive", viewIntent.type)
            assertNotNull(viewIntent.data)
            assertTrue(viewIntent.data.toString().startsWith("content://${context.packageName}.fileprovider/"))
            assertTrue((viewIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        } finally {
            testApk.delete()
        }

        // Verify post-install cleanup when pendingInstallVersionCode <= current installedVersionCode.
        val cache = UpdateCacheStore(context)
        cache.setPendingInstallVersionCode(2L)
        val repo = UpdateRepository(
            context = context,
            cacheStore = cache,
            checkerProvider = { UpdateChecker(context.packageName, "1.0.1", 2L) }
        )
        repo.hydrateFromCache()
        assertEquals(2L, repo.state.value.justUpdatedFromVersionCode)
        assertEquals(UpdateCheckStatus.YOU_ARE_UP_TO_DATE, repo.state.value.status)
    }

    // 20. APK-only release (ONLY DOOM-Android.apk, no SHA256SUMS.txt or release-metadata.json)
    @Test
    fun test20_apkOnlyReleaseParsesFromDescriptionAndValidates() = runBlocking {
        val apkSha = "a".repeat(64)
        val certSha = "b".repeat(64)
        val releaseJson = """
            {
              "tag_name": "v1.0.2",
              "name": "DOOM Android v1.0.2",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-30T10:00:00Z",
              "html_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/tag/v1.0.2",
              "body": "## DOOM Android v1.0.2\n- **Application ID:** `${context.packageName}`\n- **Version Name:** `1.0.2`\n- **Version Code:** `3` (previous max: `2`)\n- **Signing Cert SHA-256:** `$certSha`\n- **APK File Size:** `83376575` bytes\n- **APK SHA-256:** `$apkSha`",
              "assets": [
                {
                  "name": "DOOM-Android.apk",
                  "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk",
                  "size": 83376575
                }
              ]
            }
        """.trimIndent()
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Success
        val rel = outcome.release
        assertEquals("DOOM-Android.apk", rel.apkAsset.name)
        assertEquals(3L, rel.versionCode)
        assertEquals("1.0.2", rel.versionName)
        assertEquals(apkSha, rel.expectedApkSha256)
        assertEquals(context.packageName, rel.expectedApplicationId)
        assertEquals(null, rel.checksumAssetUrl)
        val eval = UpdateChecker(context.packageName, "1.0.1", 2L).evaluate(rel)
        assertEquals(VersionComparison.UPDATE_AVAILABLE, eval.comparison)
    }

    // 21. APK-only release missing APK SHA-256 (even if Signing Cert SHA-256 exists) is rejected
    @Test
    fun test21_apkOnlyReleaseWithoutApkSha256IsRejected() = runBlocking {
        val certSha = "b".repeat(64)
        val releaseJson = """
            {
              "tag_name": "v1.0.2",
              "name": "DOOM Android v1.0.2",
              "draft": false,
              "prerelease": false,
              "body": "- **Application ID:** `${context.packageName}`\n- **Version Code:** `3`\n- **Signing Cert SHA-256:** `$certSha`",
              "assets": [
                {
                  "name": "DOOM-Android.apk",
                  "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk",
                  "size": 1024
                }
              ]
            }
        """.trimIndent()
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 22. Debug and unsigned APK assets are rejected even if they are the only asset
    @Test
    fun test22_debugAndUnsignedApkAssetsAreRejected() = runBlocking {
        val apkSha = "c".repeat(64)
        for (badName in listOf("DOOM-Android-debug.apk", "DOOM-Android-unsigned.apk")) {
            val releaseJson = """
                {
                  "tag_name": "v1.0.2",
                  "name": "DOOM Android v1.0.2",
                  "draft": false,
                  "prerelease": false,
                  "body": "- **Application ID:** `${context.packageName}`\n- **Version Code:** `3`\n- **APK SHA-256:** `$apkSha`",
                  "assets": [
                    {
                      "name": "$badName",
                      "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/$badName",
                      "size": 1024
                    }
                  ]
                }
            """.trimIndent()
            val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
            val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
            assertEquals("Expected INVALID_RELEASE for $badName", UpdateCheckStatus.INVALID_RELEASE, outcome.status)
        }
    }

    // 23. Strict canonical asset selection rejects multiple APKs and accepts only single DOOM-Android.apk
    @Test
    fun test23_selectApkAssetRejectsMultipleAndAcceptsSingleCanonical() {
        val rejectedMultiple = GitHubReleaseApi.selectApkAsset(
            listOf(
                ReleaseAssetInfo("app-release.apk", "https://example.com/a", 10L),
                ReleaseAssetInfo("DOOM-Android-release.apk", "https://example.com/b", 20L),
                ReleaseAssetInfo("DOOM-Android.apk", "https://example.com/c", 30L)
            )
        )
        assertEquals(null, rejectedMultiple)

        val acceptedSingle = GitHubReleaseApi.selectApkAsset(
            listOf(ReleaseAssetInfo("DOOM-Android.apk", "https://example.com/c", 30L))
        )
        assertNotNull(acceptedSingle)
        assertEquals("DOOM-Android.apk", acceptedSingle?.name)
    }

    // 24. Duplicated DOOM-Android.apk assets rejected
    @Test
    fun test24_duplicateApkAssetsRejected() = runBlocking {
        val apkSha = "a".repeat(64)
        val releaseJson = """
            {
              "tag_name": "v1.0.2",
              "name": "DOOM Android v1.0.2",
              "draft": false,
              "prerelease": false,
              "body": "- **Application ID:** `${context.packageName}`\n- **Version Code:** `3`\n- **APK SHA-256:** `$apkSha`",
              "assets": [
                {"name": "DOOM-Android.apk", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk", "size": 1024},
                {"name": "DOOM-Android.apk", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk", "size": 1024}
              ]
            }
        """.trimIndent()
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 25. Unexpected non-canonical APK asset name rejected
    @Test
    fun test25_unexpectedApkAssetNameRejected() = runBlocking {
        val apkSha = "a".repeat(64)
        val releaseJson = """
            {
              "tag_name": "v1.0.2",
              "name": "DOOM Android v1.0.2",
              "draft": false,
              "prerelease": false,
              "body": "- **Application ID:** `${context.packageName}`\n- **Version Code:** `3`\n- **APK SHA-256:** `$apkSha`",
              "assets": [
                {"name": "DOOM-Android-release.apk", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android-release.apk", "size": 1024}
              ]
            }
        """.trimIndent()
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 26. Unexpected ZIP or AAB release asset rejected
    @Test
    fun test26_unexpectedZipOrAabAssetRejected() = runBlocking {
        val apkSha = "a".repeat(64)
        for (extra in listOf("bundle.aab", "archive.zip", "mapping.map")) {
            val releaseJson = """
                {
                  "tag_name": "v1.0.2",
                  "name": "DOOM Android v1.0.2",
                  "draft": false,
                  "prerelease": false,
                  "body": "- **Application ID:** `${context.packageName}`\n- **Version Code:** `3`\n- **APK SHA-256:** `$apkSha`",
                  "assets": [
                    {"name": "DOOM-Android.apk", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk", "size": 1024},
                    {"name": "$extra", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/$extra", "size": 512}
                  ]
                }
            """.trimIndent()
            val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
            val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
            assertEquals("Expected INVALID_RELEASE with extra asset $extra", UpdateCheckStatus.INVALID_RELEASE, outcome.status)
        }
    }

    // 27. Invalid non-SemVer tag rejected
    @Test
    fun test27_invalidSemverTagRejected() = runBlocking {
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, sampleReleaseJson(tag = "release-1.0")) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 28. Body versionName / Git Tag mismatch with tag_name rejected
    @Test
    fun test28_bodyMetadataMismatchWithTagRejected() = runBlocking {
        val apkSha = "a".repeat(64)
        val badBody = "- **Application ID:** `${context.packageName}`\n- **Git Tag:** `v1.0.9`\n- **Version Name:** `1.0.2`\n- **Version Code:** `3`\n- **APK SHA-256:** `$apkSha`"
        val releaseJson = """
            {
              "tag_name": "v1.0.2",
              "name": "DOOM Android v1.0.2",
              "draft": false,
              "prerelease": false,
              "body": "$badBody",
              "assets": [
                {"name": "DOOM-Android.apk", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk", "size": 1024}
              ]
            }
        """.trimIndent()
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Error
        assertEquals(UpdateCheckStatus.INVALID_RELEASE, outcome.status)
    }

    // 29. Exact android-release.yml markdown body template parses cleanly
    @Test
    fun test29_workflowReleaseBodyFormatParsesCleanly() = runBlocking {
        val apkSha = "d".repeat(64)
        val certSha = "e".repeat(64)
        val body = (
            "## DOOM Android v1.2.3\n\n" +
                "### Direct Download\n" +
                "- **APK Download:** https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/latest/download/DOOM-Android.apk\n" +
                "- **Asset Name:** `DOOM-Android.apk` (production-signed APK-only release)\n\n" +
                "### Release Verification & Metadata\n" +
                "- **Application ID:** `${context.packageName}`\n" +
                "- **Git Tag:** `v1.2.3`\n" +
                "- **Version Name:** `1.2.3`\n" +
                "- **Version Code:** `4` (previous max: `3`)\n" +
                "- **Release Date (UTC):** `2026-12-30`\n" +
                "- **Build Commit:** `${"a".repeat(40)}`\n" +
                "- **minSdk / targetSdk:** `24` / `36`\n" +
                "- **Packaged ABIs:** `arm64-v8a,x86_64`\n" +
                "- **Signing Cert SHA-256:** `$certSha`\n" +
                "- **APK File Size:** `83463599` bytes\n" +
                "- **APK SHA-256:** `$apkSha`"
            ).replace("\n", "\\n")
        val releaseJson = """
            {
              "tag_name": "v1.2.3",
              "name": "DOOM Android v1.2.3",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-30T12:00:00Z",
              "html_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/tag/v1.2.3",
              "body": "$body",
              "assets": [
                {"name": "DOOM-Android.apk", "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.2.3/DOOM-Android.apk", "size": 83463599}
              ]
            }
        """.trimIndent()
        val api = GitHubReleaseApi(transport = fakeTransport({ HttpTextResponse(200, releaseJson) }))
        val outcome = api.fetchLatestStableRelease() as ReleaseFetchOutcome.Success
        assertEquals("v1.2.3", outcome.release.tagName)
        assertEquals("1.2.3", outcome.release.versionName)
        assertEquals(4L, outcome.release.versionCode)
        assertEquals(apkSha, outcome.release.expectedApkSha256)
        assertEquals("DOOM-Android.apk", outcome.release.apkAsset.name)
    }

    // 30. Non-HTTPS initial download URL rejected outside loopback test mode
    @Test
    fun test30_httpInitialDownloadUrlRejected() = runBlocking {
        val dir = File(context.cacheDir, "ota_test_${UUID.randomUUID()}")
        try {
            val dm = UpdateDownloadManager(
                updatesDir = dir,
                allowedDownloadPrefix = "http://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/",
                allowLoopbackForTest = false
            )
            val rel = ReleaseMetadata(
                tagName = "v1.0.2",
                releaseName = "DOOM v1.0.2",
                versionName = "1.0.2",
                versionCode = 2L,
                publishedAt = "",
                releaseNotes = "",
                htmlUrl = "",
                apkAsset = ReleaseAssetInfo(
                    "DOOM-Android.apk",
                    "http://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.2/DOOM-Android.apk",
                    100L
                ),
                expectedApkSha256 = "a".repeat(64)
            )
            val out = dm.downloadAndVerify(rel) { _, _ -> }
            assertTrue(out is DownloadOutcome.Failed)
            assertEquals(UpdateCheckStatus.INVALID_RELEASE, (out as DownloadOutcome.Failed).status)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 31. Misconfigured debug/malformed configuredTrustedCertSha256 fails closed (no fallback to installed cert)
    @Test
    fun test31_misconfiguredTrustedCertFailsClosed() {
        val verifier = UpdateSignatureVerifier(
            expectedPackageName = context.packageName,
            installedVersionCode = 1L,
            archiveInspector = object : ApkArchiveInspector {
                override fun inspectArchive(apkFile: File): ParsedApkArchiveInfo? = null
                override fun getInstalledSigningCertSha256(packageName: String): String = trustedProdCert
            },
            configuredTrustedCertSha256 = UpdateConfig.KNOWN_DEBUG_CERT_SHA256
        )
        val blocked = verifier.verifyParsedArchive(
            ParsedApkArchiveInfo(context.packageName, 2L, "1.0.1", listOf(trustedProdCert))
        )
        assertEquals(SignatureVerdict.CONFIGURATION_BLOCKED, blocked.verdict)
    }
}
