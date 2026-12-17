package ir.navid.butterplayer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

private const val UPDATES_DIRECTORY = "updates"
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 30_000
private const val DOWNLOAD_CHUNK_BYTES = 64 * 1024
private const val PROGRESS_MIN_INTERVAL_MS = 200L
/**
 * GitHub refuses API requests that carry no `User-Agent`; the value only has to name the app.
 */
private const val USER_AGENT = "ButterPlayer-internal-updater"
private const val INSTALL_STATUS_REQUEST_CODE = 0x4_50C1

/**
 * The release feed the updater checks and the human page its manual fallback opens, injected
 * through `local.properties` at build time (`butterplayerUpdateApiUrl` and
 * `butterplayerUpdateReleasesUrl`). Both stay empty until the public repository is rolled out:
 * a build with no feed configured reports that honestly instead of pretending to check.
 */
private object UpdateSourceConfig {
    val apiUrl: String = BuildConfig.UPDATE_API_URL.trim()
    val releasesPageUrl: String = BuildConfig.UPDATE_RELEASES_PAGE_URL.trim()
    val isConfigured: Boolean = apiUrl.isNotEmpty()
}

/**
 * The updater's state machine, one line per thing the user can see: not configured at all,
 * waiting, checking, a newer release available, downloading it, verifying it, ready to install,
 * installing, installed, or any step failed with a message the manual fallback sits next to.
 */
internal sealed interface UpdateState {
    /** No update feed is configured for this build, so nothing is checked and nothing implied. */
    object Unavailable : UpdateState
    object Idle : UpdateState
    object Checking : UpdateState
    data class UpToDate(val currentVersion: String) : UpdateState
    data class Available(val version: String, val sizeBytes: Long, val notice: String? = null) : UpdateState
    data class Downloading(val version: String, val progressPercent: Int?) : UpdateState
    data class Verifying(val version: String) : UpdateState
    data class Ready(val version: String, val notice: String? = null) : UpdateState
    data class Installing(val version: String) : UpdateState
    data class Installed(val version: String) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * The process-scoped owner of the update pipeline: the release check, the download with its
 * progress and cancellation, the verification of everything the APK must prove before the
 * installer sees it, and the handoff to Android's package installer.
 *
 * The state lives here rather than in the composition so a configuration change — the activity
 * is recreated while a download keeps running — and the installer's permission round trip, which
 * can stop and restart the activity, both come back to the same update. The activity's own
 * teardown cancels an in-flight download through [cancelDownload], the same path the Cancel
 * button uses.
 *
 * The installer reports back through a `PendingIntent` on [MainActivity], so [handleInstallStatus]
 * is where the system's install permission flow, the user's confirmation, and the install
 * outcome all arrive — including the `PENDING_USER_ACTION` confirmation intent the app must
 * start itself.
 */
internal class AppUpdateController private constructor(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val updatesDirectory = File(appContext.cacheDir, UPDATES_DIRECTORY)

    var state: UpdateState by mutableStateOf(
        if (UpdateSourceConfig.isConfigured) UpdateState.Idle else UpdateState.Unavailable,
    )
        private set

    private var launchCheckRequestedInProcess = false
    private var promptAfterCheck = false
    var launchUpdateVersion: String? by mutableStateOf(null)
        private set

    fun checkForUpdatesOnLaunch(restoringActivity: Boolean = false) {
        // A restored task may be the first activity in a new process. Recreation within the
        // same process keeps the current check and any pending dialog.
        if (restoringActivity && launchCheckRequestedInProcess) return
        launchCheckRequestedInProcess = true
        launchUpdateVersion = null
        when (state) {
            UpdateState.Unavailable, is UpdateState.Downloading, is UpdateState.Verifying,
            is UpdateState.Installing -> return
            else -> Unit
        }
        promptAfterCheck = true
        checkForUpdates()
    }

    fun dismissLaunchUpdate() {
        launchUpdateVersion = null
    }

    private var currentRelease: LatestRelease? = null
    private var downloadJob: Job? = null
    /**
     * The connection the running download reads from, so [cancelDownload] can close it and
     * unblock a stalled read instead of waiting for the read timeout.
     */
    @Volatile
    private var downloadConnection: HttpURLConnection? = null

    private val installedPackageInfo: PackageInfo by lazy {
        packageInfoWithFlags(appContext.packageName, PackageManager.GET_SIGNATURES)
    }

    val canOpenReleasesPage: Boolean get() = UpdateSourceConfig.releasesPageUrl.isNotEmpty()

    /**
     * Checks the configured feed for a newer release. A check already in flight, or a download
     * or install that would be invalidated by a new check, is ignored; every other state can
     * start one, which is also how a failed step retries.
     */
    fun checkForUpdates() {
        if (!UpdateSourceConfig.isConfigured) return
        when (state) {
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.Installing -> return
            else -> Unit
        }
        val previouslyReady = state as? UpdateState.Ready
        scope.launch {
            state = UpdateState.Checking
            val outcome = runCatching { withContext(Dispatchers.IO) { checkLatestRelease() } }
                .getOrNull() ?: CheckFailure
            when (outcome) {
                is CheckRelease ->
                    handleCheckResult(outcome.release)
                NoApkAsset ->
                    state = UpdateState.Failed("The latest release has no APK asset.")
                CheckFailure ->
                    state = UpdateState.Failed("Could not check for updates.")
            }
            if (promptAfterCheck) {
                promptAfterCheck = false
                launchUpdateVersion = when (val result = state) {
                    is UpdateState.Available -> result.version
                    is UpdateState.Ready -> result.version
                    else -> null
                }
                // A silent check that failed upstream leaves an already verified download
                // available without presenting it as a freshly discovered release.
                if (state is UpdateState.Failed && previouslyReady != null) state = previouslyReady
            }
        }
    }

    private suspend fun handleCheckResult(release: LatestRelease) {
        val apkAsset = release.apkAsset
        val version = parseVersionNumber(release.tagName)
        when {
            apkAsset == null -> state = UpdateState.Failed("The latest release has no APK asset.")
            version == null -> state = UpdateState.Failed("Could not read the release version.")
            !isVersionNewer(version, installedVersionNumbers()) ->
                state = UpdateState.UpToDate(installedVersionName.orEmpty())
            else -> {
                currentRelease = release
                // A file the downloader already verified for this release may still be in the
                // cache — most importantly after the installer's permission round trip stopped
                // the app — so it is re-verified and offered for install without re-downloading.
                val cached = runCatching { withContext(Dispatchers.IO) { verifyCachedApk(release, apkAsset) } }
                    .getOrNull()
                state = cached
                    ?: UpdateState.Available(releaseVersionName(release.tagName), apkAsset.size)
            }
        }
    }

    /**
     * Downloads the current release's APK and hands the download through every verification bar
     * before it can be installed. A failure of any bar deletes the file and reports its message;
     * the user can then check again or fall back to the releases page.
     */
    fun downloadUpdate() {
        val release = currentRelease ?: return
        val asset = release.apkAsset ?: return
        downloadJob?.cancel()
        downloadJob = scope.launch {
            // The Download button stays enabled until the first progress report, and a second
            // tap in that window would start a second download into the same partial file —
            // the first job's cleanup would then delete the second's. The indeterminate
            // Downloading state is set here, on the tap itself, so the control becomes Cancel
            // immediately and cannot be re-entered while a job is in flight.
            state = UpdateState.Downloading(releaseVersionName(release.tagName), progressPercent = null)
            try {
                val failure = withContext(Dispatchers.IO) { downloadAndVerify(release, asset) }
                state = if (failure != null) {
                    UpdateState.Failed(failure)
                } else {
                    UpdateState.Ready(releaseVersionName(release.tagName))
                }
            } catch (cancellation: CancellationException) {
                // Both the Cancel button and the activity's teardown land here; either way the
                // user is back at the release the download never finished.
                state = availableState()
                throw cancellation
            } catch (networkFailure: IOException) {
                // A failed transfer — unreachable host, a dropped connection, an error status —
                // leaves no usable file behind: the partial download is removed by the finally
                // below, and the manual fallback sits next to the message.
                //
                // Closing the connection on cancel surfaces as a stream IOException rather than
                // a cancellation, so a job that is no longer running is the user's own cancel:
                // the user goes back to the release, not to a failure that never happened.
                state = if (downloadJob?.isActive != true) {
                    availableState()
                } else {
                    UpdateState.Failed("Could not download the update.")
                }
            }
        }
    }

    fun cancelDownload() {
        val job = downloadJob ?: return
        job.cancel()
        // Cancelling the coroutine cannot interrupt a blocked socket read, so the connection is
        // dropped too: without it, a cancel on a stalled server keeps waiting on the read
        // timeout, and one on a fast server keeps transferring the whole file before the
        // cancellation is ever observed.
        runCatching { downloadConnection?.disconnect() }
    }

    /**
     * Hands the verified download to Android's package installer, which then asks for the
     * install permission and the user's confirmation. Its status arrives later through
     * [handleInstallStatus]; until then the state is Installing.
     */
    fun installUpdate() {
        val release = currentRelease ?: return
        val apk = cachedApkFile(releaseVersionName(release.tagName))
        if (!apk.exists()) return
        when (state) {
            is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.Installing -> return
            else -> Unit
        }
        scope.launch {
            state = UpdateState.Installing(releaseVersionName(release.tagName))
            val failure = withContext(Dispatchers.IO) { handApkToPackageInstaller(apk) }
            if (failure != null) state = UpdateState.Failed(failure)
        }
    }

    /**
     * The install status arrives through a relaunch of this app's activity, which Android does
     * not guarantee once the installer's own screens were in front of it: backing out of the
     * install-unknown-apps consent page abandons the session without delivering anything, and
     * cancelling the confirmation after that consent round trip can leave the settings page
     * covering the app so no relaunch reaches it. A successful update kills this process first,
     * so an install still marked in progress when this app's own activity starts again cannot
     * still be running: the verified download is offered once more with a neutral notice, so
     * the action stays usable instead of sitting disabled forever. A status that did arrive is
     * consumed before the activity starts, so a reported cancellation or failure is not
     * overwritten by this recovery.
     */
    fun handleActivityStarted() {
        val installing = state as? UpdateState.Installing ?: return
        state = if (cachedApkFile(installing.version).exists()) {
            UpdateState.Ready(installing.version, notice = "The install did not finish.")
        } else {
            availableState()
        }
    }

    /**
     * The manual fallback: opens the release page in the browser, whenever the automatic check,
     * the download, or the installer handoff is unavailable or declined. Returns whether
     * anything on the device could open the page.
     */
    fun openReleasesPage(): Boolean {
        val pageUrl = UpdateSourceConfig.releasesPageUrl
        if (pageUrl.isEmpty()) return false
        return runCatching {
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
    }

    /**
     * The installer's report, delivered on the activity the install pending intent targets.
     * `PENDING_USER_ACTION` is the system asking the app to start the install confirmation
     * itself; the other statuses are the outcome, including the user's declining. The screen
     * that status carries — the confirmation, or the install-unknown-apps consent page when
     * the permission is not held yet — is started with its task cleared: the installer reuses
     * one task for the whole round trip, and one install's leftover keeps sitting in it, so
     * `NEW_TASK` alone would raise that stalled task with the stale page on top instead of the
     * new screen, and the confirmation would never be visible (reproduced on the emulator
     * before this flag). The system starts its confirmation above the consent page when the
     * permission round trip is part of the same install, so cancelling the confirmation can
     * still drop the user back onto that page with this app stopped behind it;
     * [handleActivityStarted] accounts for that.
     *
     * Returns whether the intent carried an install status, so the activity's intent routing
     * knows not to treat it as anything else.
     */
    internal fun handleInstallStatus(intent: Intent): Boolean {
        if (!intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return false
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val version = currentRelease?.let { release -> releaseVersionName(release.tagName) }
            ?: installedVersionName.orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirmation == null) {
                    state = UpdateState.Failed("The install confirmation did not open.")
                    return true
                }
                val opened = runCatching {
                    appContext.startActivity(
                        confirmation.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                        )
                    )
                    true
                }.getOrDefault(false)
                if (!opened) state = UpdateState.Failed("The install confirmation did not open.")
            }

            PackageInstaller.STATUS_SUCCESS -> {
                currentRelease?.let { release -> cachedApkFile(releaseVersionName(release.tagName)).delete() }
                state = UpdateState.Installed(version)
            }

            // Declined or blocked leaves the verified download in place, so the user can install
            // it again without downloading it twice.
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                state = UpdateState.Ready(version, notice = "The install was cancelled.")
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                state = UpdateState.Ready(version, notice = statusMessage ?: "The install was blocked.")

            else ->
                state = UpdateState.Failed(statusMessage ?: "The install did not complete.")
        }
        return true
    }

    private sealed interface CheckOutcome
    private object CheckFailure : CheckOutcome
    private object NoApkAsset : CheckOutcome
    private data class CheckRelease(val release: LatestRelease) : CheckOutcome

    private fun checkLatestRelease(): CheckOutcome {
        val feedJson = readText(UpdateSourceConfig.apiUrl) ?: return CheckFailure
        val release = parseLatestRelease(feedJson) ?: return CheckFailure
        return if (release.apkAsset == null) NoApkAsset else CheckRelease(release)
    }

    private fun availableState(): UpdateState {
        val release = currentRelease
        return if (release?.apkAsset != null) {
            UpdateState.Available(releaseVersionName(release.tagName), release.apkAsset.size)
        } else {
            UpdateState.Idle
        }
    }

    private suspend fun downloadAndVerify(release: LatestRelease, asset: ReleaseAsset): String? {
        updatesDirectory.mkdirs()
        val version = releaseVersionName(release.tagName)
        val finalFile = cachedApkFile(version)
        val partialFile = File(updatesDirectory, "${finalFile.name}.part")
        partialFile.delete()
        try {
            coroutineContext.ensureActive()
            downloadFile(asset.downloadUrl, partialFile) { progressPercent ->
                state = UpdateState.Downloading(version, progressPercent)
            }
            coroutineContext.ensureActive()
            state = UpdateState.Verifying(version)
            val expectedSha256 = expectedChecksum(release, asset)
            val installed = installedAppIdentity()
            val archive = archiveInfoWithFlags(partialFile.absolutePath, PackageManager.GET_SIGNATURES)
            val downloaded = DownloadedApk(
                packageName = archive?.packageName,
                versionCode = archive?.getLongVersionCode() ?: -1L,
                versionName = archive?.versionName,
                signerCertificateDigests = archive?.signerCertificateDigests().orEmpty(),
                size = partialFile.length(),
                sha256Hex = if (expectedSha256 != null) sha256Hex(partialFile) else null,
            )
            val rejection = verifyDownloadedUpdate(
                installed = installed,
                releaseVersion = parseVersionNumber(release.tagName) ?: return "Could not read the release version.",
                asset = asset,
                downloaded = downloaded,
                expectedSha256Hex = expectedSha256,
            )
            if (rejection != null) {
                finalFile.delete()
                return rejectionMessage(rejection)
            }
            if (!partialFile.renameTo(finalFile)) {
                return "The downloaded update could not be stored."
            }
            // One verified copy per release is all the cache needs; older downloads are stale.
            updatesDirectory.listFiles()?.forEach { file ->
                if (file.isFile && file != finalFile) file.delete()
            }
            return null
        } finally {
            partialFile.delete()
        }
    }

    private fun verifyCachedApk(release: LatestRelease, asset: ReleaseAsset): UpdateState? {
        val version = releaseVersionName(release.tagName)
        val cached = cachedApkFile(version)
        if (!cached.exists()) return null
        val expectedSha256 = expectedChecksum(release, asset)
        val installed = installedAppIdentity()
        val archive = archiveInfoWithFlags(cached.absolutePath, PackageManager.GET_SIGNATURES)
        val downloaded = DownloadedApk(
            packageName = archive?.packageName,
            versionCode = archive?.getLongVersionCode() ?: -1L,
            versionName = archive?.versionName,
            signerCertificateDigests = archive?.signerCertificateDigests().orEmpty(),
            size = cached.length(),
            sha256Hex = if (expectedSha256 != null) sha256Hex(cached) else null,
        )
        val rejection = verifyDownloadedUpdate(
            installed = installed,
            releaseVersion = parseVersionNumber(release.tagName) ?: return UpdateState.Failed("Could not read the release version."),
            asset = asset,
            downloaded = downloaded,
            expectedSha256Hex = expectedSha256,
        )
        if (rejection != null) {
            cached.delete()
            return UpdateState.Failed(rejectionMessage(rejection))
        }
        return UpdateState.Ready(version)
    }

    private fun expectedChecksum(release: LatestRelease, asset: ReleaseAsset): String? {
        parseSha256Hex(asset.digest)?.let { return it }
        val checksumAsset = release.checksumAsset ?: return null
        val sidecar = readText(checksumAsset.downloadUrl) ?: return null
        return parseSha256Hex(sidecar)
    }

    private fun handApkToPackageInstaller(apk: File): String? = runCatching {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(appContext.packageName)
        }
        val installer = appContext.packageManager.packageInstaller
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite(apk.name, 0L, apk.length()).use { output ->
                apk.inputStream().use { input -> input.copyTo(output) }
                session.fsync(output)
            }
            session.commit(installStatusPendingIntent().intentSender)
        }
        null
    }.getOrElse { "The install could not start." }

    private fun installStatusPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            appContext,
            INSTALL_STATUS_REQUEST_CODE,
            Intent(appContext, MainActivity::class.java),
            // Mutable, because the installer fills in the status extras of the intent it sends.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

    private fun rejectionMessage(rejection: UpdateRejection): String = when (rejection) {
        UpdateRejection.SizeMismatch -> "The downloaded file is incomplete."
        UpdateRejection.ChecksumMismatch -> "The downloaded update did not match its checksum."
        UpdateRejection.NotAnApk -> "The downloaded file is not a valid APK."
        UpdateRejection.PackageMismatch -> "The downloaded update is for a different app."
        UpdateRejection.NotNewer -> "The downloaded update is not newer than the installed version."
        UpdateRejection.VersionMismatch -> "The downloaded update does not match the release version."
        UpdateRejection.MissingSignature -> "The downloaded update has no signature."
        UpdateRejection.SignerMismatch -> "The downloaded update is not signed by this app."
    }

    private fun downloadFile(url: String, target: File, onProgress: (Int?) -> Unit) {
        val connection = openConnection(url)
        downloadConnection = connection
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("Download failed with HTTP ${connection.responseCode}")
            }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    copyWithProgress(input, output, if (total > 0) total else null, onProgress)
                }
            }
        } finally {
            downloadConnection = null
            connection.disconnect()
        }
    }

    private fun copyWithProgress(
        input: InputStream,
        output: OutputStream,
        total: Long?,
        onProgress: (Int?) -> Unit,
    ) {
        val buffer = ByteArray(DOWNLOAD_CHUNK_BYTES)
        var downloaded = 0L
        var lastProgressTime = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            downloaded += read
            val now = System.currentTimeMillis()
            if (total != null && now - lastProgressTime >= PROGRESS_MIN_INTERVAL_MS) {
                lastProgressTime = now
                val percent = ((downloaded * 100) / total).toInt()
                onProgress(percent.coerceIn(0, 100))
            }
        }
        onProgress(if (total != null) 100 else null)
    }

    private fun readText(url: String): String? = runCatching {
        val connection = openConnection(url)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader().use { reader -> reader.readText() }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
        }

    private fun cachedApkFile(version: String): File =
        File(updatesDirectory, "butter-player-$version.apk")

    private val installedVersionName: String? get() = installedPackageInfo.versionName

    private fun installedVersionNumbers(): List<Int> =
        parseVersionNumber(installedVersionName.orEmpty()) ?: listOf(0)

    private fun installedAppIdentity(): InstalledAppIdentity = InstalledAppIdentity(
        packageName = appContext.packageName,
        versionCode = installedPackageInfo.getLongVersionCode(),
        versionName = installedVersionName,
        signerCertificateDigests = installedPackageInfo.signerCertificateDigests(),
    )

    private fun PackageInfo.signerCertificateDigests(): Set<String> {
        signatures?.takeIf { it.isNotEmpty() }?.let { signatures ->
            return signatures.map { signature -> sha256Hex(signature.toByteArray()) }.toSet()
        }
        // A release signed without a v1 JAR signature exposes its certificates only through the
        // signing-information path.
        return signingInfo?.signingCertificateHistory.orEmpty()
            .map { signature -> sha256Hex(signature.toByteArray()) }.toSet()
    }

    private fun packageInfoWithFlags(packageName: String, flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") // The PackageInfoFlags overload is API 33+; this is the API 29–32 path.
            appContext.packageManager.getPackageInfo(packageName, flags)
        }

    private fun archiveInfoWithFlags(path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") // The PackageInfoFlags overload is API 33+; this is the API 29–32 path.
            appContext.packageManager.getPackageArchiveInfo(path, flags)
        }

    companion object {
        private var instance: AppUpdateController? = null

        internal fun get(context: Context): AppUpdateController =
            instance ?: synchronized(this) {
                instance ?: AppUpdateController(context.applicationContext).also { instance = it }
            }

        internal fun getOrNull(): AppUpdateController? = instance
    }
}

private fun releaseVersionName(tagName: String): String = tagName.trim().trimStart('v', 'V')

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString(separator = "") { byte -> String.format(InterfaceLocale, "%02x", byte) }

private fun sha256Hex(file: File): String = file.inputStream().use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DOWNLOAD_CHUNK_BYTES)
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
    }
    digest.digest().joinToString(separator = "") { byte -> String.format(InterfaceLocale, "%02x", byte) }
}
