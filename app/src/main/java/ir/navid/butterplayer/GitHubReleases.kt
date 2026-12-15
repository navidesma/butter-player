package ir.navid.butterplayer

/**
 * A releases feed asset: the APK the updater downloads, or the checksum sidecar some releases
 * attach next to it.
 */
internal data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val size: Long,
    /** The digest GitHub publishes with the asset, in its `sha256:<hex>` form, when present. */
    val digest: String?,
)

/**
 * The part of a GitHub "latest release" the updater uses: the tag that names the version, the
 * human page the manual fallback opens, the APK asset to download, and the checksum sidecar
 * when the release attaches one.
 */
internal data class LatestRelease(
    val tagName: String,
    val pageUrl: String,
    val apkAsset: ReleaseAsset?,
    val checksumAsset: ReleaseAsset?,
)

/**
 * Reads a `GET /repos/{owner}/{repo}/releases/latest` response. GitHub's latest-release
 * endpoint returns the most recent published full release — drafts and prereleases are
 * excluded — so the updater never has to filter them itself. The APK asset is the first one
 * whose name ends in `.apk` and is not the `.apk.sha256` sidecar; the checksum is that sidecar,
 * matched to the APK by name. Anything the document does not carry reads as null.
 */
internal fun parseLatestRelease(feedJson: String): LatestRelease? = runCatching {
    val root = Json.parse(feedJson)
    val assets = root.objectArray("assets").map { asset ->
        ReleaseAsset(
            name = asset.string("name") ?: return@map null,
            downloadUrl = asset.string("browser_download_url") ?: return@map null,
            size = asset.long("size") ?: 0L,
            digest = asset.string("digest"),
        )
    }
    val apk = assets.firstOrNull { asset -> asset != null && asset.isApkAsset() }
    LatestRelease(
        tagName = root.string("tag_name") ?: return null,
        pageUrl = root.string("html_url") ?: "",
        // A published release may carry no APK at all, which reads as a release the updater
        // reports specifically rather than a feed it failed to read.
        apkAsset = apk,
        checksumAsset = assets.firstOrNull { asset -> asset?.name == "${apk?.name}.sha256" },
    )
}.getOrNull()

private fun ReleaseAsset.isApkAsset(): Boolean =
    name.endsWith(".apk", ignoreCase = true) && !name.endsWith(".apk.sha256", ignoreCase = true)

/**
 * The version numbers in a release tag or a version name: `v0.0.1` becomes `[0, 0, 1]`.
 * Releases number themselves with fewer digits than builds (`1.0` against a `1.0.0` build), so
 * comparisons treat a missing trailing segment as zero. Anything that is not dot-separated
 * non-negative integers — a pre-release suffix, an empty tag — is not a usable stable version
 * and reads as null, so a tag the updater cannot interpret fails the check honestly instead of
 * being guessed at.
 */
internal fun parseVersionNumber(text: String): List<Int>? {
    val trimmed = text.trim().trimStart('v', 'V')
    if (trimmed.isEmpty()) return null
    return trimmed.split('.').mapNotNull { segment ->
        val number = segment.toIntOrNull() ?: return null
        if (number < 0) return null
        number
    }.takeIf { segments -> segments.isNotEmpty() }
}

internal fun isVersionNewer(candidate: List<Int>, current: List<Int>): Boolean {
    val count = maxOf(candidate.size, current.size)
    for (index in 0 until count) {
        val candidateSegment = candidate.getOrElse(index) { 0 }
        val currentSegment = current.getOrElse(index) { 0 }
        if (candidateSegment != currentSegment) return candidateSegment > currentSegment
    }
    return false
}

internal fun versionsEqual(first: List<Int>, second: List<Int>): Boolean =
    !isVersionNewer(first, second) && !isVersionNewer(second, first)

/**
 * The hex SHA-256 carried by an asset digest (`sha256:<hex>`) or the first token of a
 * sha256sum-format sidecar file (`<hex>  filename`), or null when the text is neither: the
 * updater only trusts a checksum it can actually read, so an unreadable digest turns into "no
 * checksum available" rather than a guess.
 */
internal fun parseSha256Hex(text: String?): String? {
    if (text == null) return null
    val token = text.trim().split(Regex("\\s"), limit = 2).firstOrNull().orEmpty()
    val hex = token.lowercase().removePrefix("sha256:")
    return if (hex.length == 64 && hex.all { it.isHexDigit() }) hex else null
}

private fun Char.isHexDigit(): Boolean =
    this in '0'..'9' || this in 'a'..'f'

/** The identity of the app as it is installed: the bars a downloaded update must clear. */
internal data class InstalledAppIdentity(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    val signerCertificateDigests: Set<String>,
)

/** What a downloaded APK turned out to be, as read from the file itself. */
internal data class DownloadedApk(
    val packageName: String?,
    val versionCode: Long,
    val versionName: String?,
    val signerCertificateDigests: Set<String>,
    val size: Long,
    val sha256Hex: String?,
)

internal enum class UpdateRejection {
    SizeMismatch,
    ChecksumMismatch,
    NotAnApk,
    PackageMismatch,
    NotNewer,
    VersionMismatch,
    MissingSignature,
    SignerMismatch,
}

/**
 * The bars a downloaded update must clear before Android's package installer ever sees it, in
 * the order the app checks them: the asset integrity the release actually published (the
 * declared size, always, and the checksum when one is available), then what the APK file
 * itself declares — its package, a version code that is genuinely newer, a version name that
 * matches the release tag, and the same signing certificates as the installed app.
 *
 * Returns null when the download is accepted, or the first reason it is rejected. Every
 * rejection deletes the file, so a rejected update can never be handed to the installer.
 */
internal fun verifyDownloadedUpdate(
    installed: InstalledAppIdentity,
    releaseVersion: List<Int>,
    asset: ReleaseAsset,
    downloaded: DownloadedApk,
    expectedSha256Hex: String?,
): UpdateRejection? {
    if (asset.size > 0L && downloaded.size != asset.size) {
        return UpdateRejection.SizeMismatch
    }
    if (expectedSha256Hex != null && !expectedSha256Hex.equals(downloaded.sha256Hex, ignoreCase = true)) {
        return UpdateRejection.ChecksumMismatch
    }
    if (downloaded.packageName == null) {
        return UpdateRejection.NotAnApk
    }
    if (downloaded.packageName != installed.packageName) {
        return UpdateRejection.PackageMismatch
    }
    if (downloaded.versionCode <= installed.versionCode) {
        return UpdateRejection.NotNewer
    }
    val apkVersion = downloaded.versionName?.let(::parseVersionNumber)
    if (apkVersion == null || !versionsEqual(apkVersion, releaseVersion)) {
        return UpdateRejection.VersionMismatch
    }
    if (installed.signerCertificateDigests.isEmpty() || downloaded.signerCertificateDigests.isEmpty()) {
        return UpdateRejection.MissingSignature
    }
    if (installed.signerCertificateDigests != downloaded.signerCertificateDigests) {
        return UpdateRejection.SignerMismatch
    }
    return null
}

/**
 * A minimal JSON reader for the fixed documents the updater reads — a GitHub release feed and
 * the objects and arrays inside it. Android ships `org.json`, but the app's local JVM tests run
 * against the stubbed `android.jar`, where those classes are not usable, and the updater adds
 * no dependency for this one document, so this reader covers the objects, arrays, strings,
 * numbers, and literals those documents use. A malformed document throws and [parseLatestRelease]
 * turns that into a failed check.
 */
internal object Json {

    fun parse(text: String): Map<String, Any?> = Parser(text).parseDocument()
}

private fun Map<String, Any?>.string(key: String): String? = this[key] as? String

private fun Map<String, Any?>.long(key: String): Long? = (this[key] as? Long) ?: (this[key] as? Int)?.toLong()

private fun Map<String, Any?>.objectArray(key: String): List<Map<String, Any?>> {
    val items = this[key] as? List<*> ?: return emptyList()
    return items.mapNotNull { item -> item as? Map<String, Any?> }
}

private class Parser(private val text: String) {
    private var index = 0

    fun parseDocument(): Map<String, Any?> {
        skipWhitespace()
        val value = parseValue() as? Map<String, Any?>
            ?: throw IllegalArgumentException("JSON document root is not an object")
        skipWhitespace()
        if (index != text.length) throw IllegalArgumentException("Unexpected trailing content")
        return value
    }

    private fun parseValue(): Any? = when (peek()) {
        '{' -> parseObject()
        '[' -> parseArray()
        '"' -> parseString()
        't' -> parseLiteral("true", true)
        'f' -> parseLiteral("false", false)
        'n' -> parseLiteral("null", null)
        else -> parseNumber()
    }

    private fun parseObject(): Map<String, Any?> {
        expect('{')
        val members = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            advance()
            return members
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            members[key] = parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> advance()
                '}' -> { advance(); return members }
                else -> throw IllegalArgumentException("Expected , or } in object")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        val items = ArrayList<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            advance()
            return items
        }
        while (true) {
            skipWhitespace()
            items.add(parseValue())
            skipWhitespace()
            when (peek()) {
                ',' -> advance()
                ']' -> { advance(); return items }
                else -> throw IllegalArgumentException("Expected , or ] in array")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val builder = StringBuilder()
        while (peek() != '"') {
            if (index >= text.length) throw IllegalArgumentException("Unterminated string")
            val character = advance()
            if (character != '\\') {
                builder.append(character)
                continue
            }
            when (val escape = advance()) {
                '"' -> builder.append('"')
                '\\' -> builder.append('\\')
                '/' -> builder.append('/')
                'b' -> builder.append('\b')
                'f' -> builder.append('\u000C')
                'n' -> builder.append('\n')
                'r' -> builder.append('\r')
                't' -> builder.append('\t')
                'u' -> builder.append(parseUnicodeEscape())
                else -> throw IllegalArgumentException("Unknown escape \\$escape")
            }
        }
        advance() // Closing quote.
        return builder.toString()
    }

    private fun parseUnicodeEscape(): Char {
        val escape = text.substring(index, index + 4)
        index += 4
        return escape.toInt(16).toChar()
    }

    private fun parseLiteral(expected: String, value: Any?): Any? {
        repeat(expected.length) { position ->
            if (advance() != expected[position]) throw IllegalArgumentException("Invalid literal")
        }
        return value
    }

    private fun parseNumber(): Long {
        val start = index
        while (index < text.length && !peek().isWhitespace() && peek() !in ",]}") advance()
        val token = text.substring(start, index)
        return token.toLongOrNull()
            ?: token.toDoubleOrNull()?.toLong()
            ?: throw IllegalArgumentException("Invalid number")
    }

    private fun peek(): Char = if (index < text.length) text[index] else throw IllegalArgumentException("Unexpected end of document")

    private fun advance(): Char = text[index++]

    private fun expect(character: Char) {
        if (advance() != character) throw IllegalArgumentException("Expected $character")
    }

    private fun skipWhitespace() {
        while (index < text.length && text[index].isWhitespace()) index++
    }
}
