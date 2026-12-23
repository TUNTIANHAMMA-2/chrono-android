package com.personal.cardvault.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val size: Long = 0L,
    val digest: String? = null,
)

@Serializable
internal data class MirrorVersionManifestDto(
    val versionName: String = "",
    val versionCode: Long? = null,
    val tagName: String = "",
    val releaseNotes: String = "",
    val apkUrl: String = "",
    val sha256: String? = null,
    val sizeBytes: Long? = null,
    val protoApkUrl: String? = null,
    val protoSha256: String? = null,
    val protoSizeBytes: Long? = null,
)

sealed interface AppUpdateDownloadResult {
    data class Verified(val apkFile: File) : AppUpdateDownloadResult
    data class Failed(val message: String) : AppUpdateDownloadResult
}

/**
 * 应用内更新管理器：
 * - 支持 GitHub Releases 与多条国内镜像通道自动回退；
 * - 后台静默执行 SHA-256 摘要、包名、版本号及签名一致性校验（不向用户展示技术细节）；
 * - 校验通过后通过 FileProvider 拉起系统安装器，确保同包名同签名无损保留数据升级。
 */
class AppUpdateManager(
    private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    fun currentVersionName(): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")

    fun currentVersionCode(): Long =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrDefault(0L)

    fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun createUnknownAppSourcesIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )

    fun createInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun clearCachedUpdates() {
        runCatching {
            updatesDir.listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun checkForUpdate(
        channel: UpdateMirrorChannel,
        customMirrorPrefix: String = "",
        includePreReleases: Boolean = false,
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        val localVersionName = currentVersionName()
        val localVersionCode = currentVersionCode()

        // 1. 开启「接收测试版更新」时，查询含 Pre-release 在内的近期发布列表并选取最高语义版本；
        //    关闭时（默认稳定通道），优先并发探测国内镜像静态清单与 GitHub /releases/latest。
        val outcome: FetchReleaseOutcome = if (includePreReleases) {
            val apiOutcome = fetchLatestIncludingPreReleasesFromGitHubApi()
            if (apiOutcome.release != null || apiOutcome.noReleasePublished) {
                apiOutcome
            } else {
                fetchLatestFromMirroredHtml(channel, customMirrorPrefix, includePreReleases = true)
            }
        } else if (channel == UpdateMirrorChannel.DIRECT) {
            val apiOutcome = fetchLatestFromGitHubApi()
            if (apiOutcome.release != null || apiOutcome.noReleasePublished) {
                apiOutcome
            } else {
                fetchLatestFromMirroredHtml(channel, customMirrorPrefix, includePreReleases = false)
            }
        } else {
            fetchReleaseConcurrently(channel, customMirrorPrefix)
        }
        val release = outcome.release
        val confirmedNoRelease = outcome.noReleasePublished

        if (confirmedNoRelease && release == null) {
            return@withContext AppUpdateCheckResult.UpToDate
        }
        if (release == null) {
            return@withContext AppUpdateCheckResult.Error("无法连接到 GitHub 或更新镜像，请稍后重试或切换下载源")
        }

        val isNewer = isRemoteReleaseNewer(
            remoteVersionName = release.versionName,
            localVersionName = localVersionName,
            remoteVersionCode = release.versionCode,
            localVersionCode = localVersionCode,
        )
        if (!isNewer) {
            return@withContext AppUpdateCheckResult.UpToDate
        }
        AppUpdateCheckResult.Available(release)
    }

    suspend fun downloadAndVerifyUpdate(
        info: AppUpdateReleaseInfo,
        channel: UpdateMirrorChannel,
        customMirrorPrefix: String = "",
        onProgress: (percent: Int?, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppUpdateDownloadResult = withContext(Dispatchers.IO) {
        clearCachedUpdates()
        val candidateUrls = resolveDownloadCandidateUrls(info.apkUrl, channel, customMirrorPrefix)
        if (candidateUrls.isEmpty()) {
            return@withContext AppUpdateDownloadResult.Failed("未找到可用的安装包下载地址")
        }

        var lastFailureMessage = "下载失败，请检查网络或切换更新源后重试"
        for (url in candidateUrls) {
            coroutineContext.ensureActive()
            val partFile = File(updatesDir, "chrono-update.apk.part")
            val finalFile = File(updatesDir, "chrono-update.apk")
            partFile.delete()
            finalFile.delete()

            val downloadedSha256 = try {
                streamDownloadWithSha256(
                    urlString = url,
                    destFile = partFile,
                    expectedTotalBytes = info.fileSizeBytes ?: -1L,
                    onProgress = onProgress,
                )
            } catch (e: CancellationException) {
                partFile.delete()
                throw e
            } catch (_: Exception) {
                partFile.delete()
                null
            } ?: continue

            // 静默校验 SHA-256 摘要（若远端提供）；失败则自动尝试下一个镜像源
            val expectedHash = extractSha256Hex(info.expectedSha256)
            if (expectedHash != null && !downloadedSha256.equals(expectedHash, ignoreCase = true)) {
                partFile.delete()
                lastFailureMessage = "安装包校验未通过，请重试或更换更新源"
                continue
            }

            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            // 静默校验包名、版本号及签名指纹，确保保留数据升级安全
            return@withContext when (val pkgCheck = verifyDownloadedApkSilently(finalFile)) {
                ApkPackageVerification.Valid -> AppUpdateDownloadResult.Verified(finalFile)
                is ApkPackageVerification.Invalid -> {
                    finalFile.delete()
                    AppUpdateDownloadResult.Failed(pkgCheck.userMessage)
                }
            }
        }

        AppUpdateDownloadResult.Failed(lastFailureMessage)
    }

    private data class FetchReleaseOutcome(
        val release: AppUpdateReleaseInfo? = null,
        val noReleasePublished: Boolean = false,
    )

    /**
     * 并发探测国内镜像静态清单与 GitHub API：任一侧返回有效版本或确认无已发布 Release 时立即结束，
     * 避免在缺失 version.json 或代理拒绝 HTML 页面时产生多轮串行超时等待。
     */
    private suspend fun fetchReleaseConcurrently(
        channel: UpdateMirrorChannel,
        customMirrorPrefix: String,
    ): FetchReleaseOutcome = coroutineScope {
        val results = Channel<FetchReleaseOutcome>(capacity = 2)
        val manifestJob = launch(Dispatchers.IO) {
            val manifest = fetchFromMirrorManifest(channel, customMirrorPrefix)
            results.trySend(FetchReleaseOutcome(release = manifest))
        }
        val apiJob = launch(Dispatchers.IO) {
            results.trySend(fetchLatestFromGitHubApi())
        }

        var chosen = FetchReleaseOutcome()
        repeat(2) {
            val item = results.receive()
            if (item.release != null || item.noReleasePublished) {
                chosen = item
                manifestJob.cancel()
                apiJob.cancel()
                return@coroutineScope chosen
            }
        }
        chosen.takeIf { it.release != null || it.noReleasePublished }
            ?: fetchLatestFromMirroredHtml(channel, customMirrorPrefix, includePreReleases = false)
    }

    private fun toReleaseInfoOrNull(dto: GitHubReleaseDto): AppUpdateReleaseInfo? {
        if (dto.draft) return null
        val candidates = dto.assets.map {
            ReleaseAssetCandidate(
                name = it.name,
                downloadUrl = it.browserDownloadUrl,
                sizeBytes = it.size.takeIf { s -> s > 0L },
                digest = it.digest,
            )
        }
        val picked = selectBestApkAsset(candidates, context.packageName) ?: return null
        val expectedSha = extractSha256Hex(picked.digest)
            ?: extractSha256Hex(dto.body)
            ?: fetchCompanionSha256(dto.assets, picked.name)
        val rawVer = dto.tagName.ifBlank { dto.name }.removePrefix("v").removePrefix("V")

        return AppUpdateReleaseInfo(
            versionName = rawVer,
            tagName = dto.tagName.ifBlank { dto.name },
            releaseNotes = dto.body.trim(),
            apkUrl = picked.downloadUrl,
            expectedSha256 = expectedSha,
            fileSizeBytes = picked.sizeBytes,
            isPreRelease = dto.prerelease || parseSemanticVersion(rawVer)?.isPreRelease == true,
        )
    }

    private fun fetchLatestIncludingPreReleasesFromGitHubApi(): FetchReleaseOutcome {
        val listUrl = "https://api.github.com/repos/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/releases?per_page=10"
        val response = httpGetText(listUrl, accept = "application/vnd.github+json", connectTimeoutMs = 3_500, readTimeoutMs = 5_000)
        if (response.code == 404) return FetchReleaseOutcome()
        val body = response.body ?: return FetchReleaseOutcome()
        if (body.trim() == "[]") return FetchReleaseOutcome(noReleasePublished = true)
        val dtos = runCatching { json.decodeFromString<List<GitHubReleaseDto>>(body) }.getOrNull()
            ?: return FetchReleaseOutcome()
        val nonDraft = dtos.filter { !it.draft }
        if (nonDraft.isEmpty()) return FetchReleaseOutcome(noReleasePublished = true)

        val bestDto = nonDraft
            .filter { dto ->
                val candidates = dto.assets.map { ReleaseAssetCandidate(it.name, it.browserDownloadUrl) }
                selectBestApkAsset(candidates, context.packageName) != null
            }
            .maxWithOrNull { a, b ->
                val verA = a.tagName.ifBlank { a.name }
                val verB = b.tagName.ifBlank { b.name }
                compareSemanticVersions(verA, verB) ?: 0
            } ?: return FetchReleaseOutcome()

        val info = toReleaseInfoOrNull(bestDto) ?: return FetchReleaseOutcome()
        return FetchReleaseOutcome(release = info)
    }

    private fun fetchLatestFromGitHubApi(): FetchReleaseOutcome {
        val latestUrl = "https://api.github.com/repos/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/releases/latest"
        val response = httpGetText(latestUrl, accept = "application/vnd.github+json", connectTimeoutMs = 3_500, readTimeoutMs = 5_000)
        if (response.code == 404) {
            // 仓库存在但尚未发布任何 Release（或仅有 Pre-release）
            val listResp = httpGetText(
                "https://api.github.com/repos/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/releases?per_page=1",
                accept = "application/vnd.github+json",
                connectTimeoutMs = 3_500,
                readTimeoutMs = 5_000,
            )
            if (listResp.code in 200..299) {
                return FetchReleaseOutcome(noReleasePublished = true)
            }
            return FetchReleaseOutcome()
        }
        val body = response.body ?: return FetchReleaseOutcome()
        val dto = runCatching { json.decodeFromString<GitHubReleaseDto>(body) }.getOrNull()
            ?: return FetchReleaseOutcome()
        val info = toReleaseInfoOrNull(dto) ?: return FetchReleaseOutcome()
        return FetchReleaseOutcome(release = info)
    }

    private fun fetchFromMirrorManifest(
        channel: UpdateMirrorChannel,
        customMirrorPrefix: String,
    ): AppUpdateReleaseInfo? {
        val rawManifestUrl = "https://raw.githubusercontent.com/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/main/version.json"
        val urls = resolveDownloadCandidateUrls(rawManifestUrl, channel, customMirrorPrefix)
        for (url in urls) {
            val resp = httpGetText(url, connectTimeoutMs = 2_500, readTimeoutMs = 3_000)
            if (resp.code == 404) {
                // 仓库未配置 version.json 时直接结束清单探测，立即转入 Releases 探测
                return null
            }
            val text = resp.body ?: continue
            val dto = runCatching { json.decodeFromString<MirrorVersionManifestDto>(text) }.getOrNull() ?: continue
            val isProto = context.packageName.endsWith(".proto")
            val apkUrl = if (isProto && !dto.protoApkUrl.isNullOrBlank()) dto.protoApkUrl else dto.apkUrl
            val sha = if (isProto && !dto.protoSha256.isNullOrBlank()) dto.protoSha256 else dto.sha256
            val size = if (isProto && dto.protoSizeBytes != null) dto.protoSizeBytes else dto.sizeBytes
            if (apkUrl.isBlank() || dto.versionName.isBlank()) continue
            return AppUpdateReleaseInfo(
                versionName = dto.versionName.removePrefix("v").removePrefix("V"),
                versionCode = dto.versionCode,
                tagName = dto.tagName.ifBlank { "v${dto.versionName}" },
                releaseNotes = dto.releaseNotes.trim(),
                apkUrl = apkUrl,
                expectedSha256 = extractSha256Hex(sha),
                fileSizeBytes = size,
            )
        }
        return null
    }

    private fun fetchLatestFromMirroredHtml(
        channel: UpdateMirrorChannel,
        customMirrorPrefix: String,
        includePreReleases: Boolean = false,
    ): FetchReleaseOutcome {
        val pagePath = if (includePreReleases) "releases" else "releases/latest"
        val latestPageUrl = "https://github.com/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/$pagePath"
        // 常规文件代理不保证透传 GitHub HTML 网页，因此仅尝试用户自定义反代前缀与 GitHub 直连页
        val urls = buildList {
            if (channel == UpdateMirrorChannel.CUSTOM && customMirrorPrefix.isNotBlank()) {
                add(applyMirrorPrefix(latestPageUrl, customMirrorPrefix))
            }
            add(latestPageUrl)
        }.distinct()
        val tagRegex = Regex("""/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/releases/tag/([^"/?#<>\s]+)""")
        for (url in urls) {
            val resp = httpGetText(url, connectTimeoutMs = 3_500, readTimeoutMs = 5_000)
            val html = resp.body ?: continue
            val tag: String? = if (includePreReleases) {
                tagRegex.findAll(html)
                    .map { it.groupValues[1] }
                    .distinct()
                    .maxWithOrNull { a, b -> compareSemanticVersions(a, b) ?: 0 }
            } else {
                (tagRegex.find(resp.finalUrl.orEmpty()) ?: tagRegex.find(html))?.groupValues?.get(1)
            }
            if (tag == null) {
                if (html.contains("There aren’t any releases here") ||
                    html.contains("There aren't any releases here")
                ) {
                    return FetchReleaseOutcome(noReleasePublished = true)
                }
                continue
            }
            val expandedUrl = applyMirrorPrefix(
                "https://github.com/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/releases/expanded_assets/$tag",
                url.substringBefore("https://github.com/", missingDelimiterValue = ""),
            )
            val expandedHtml = httpGetText(expandedUrl, connectTimeoutMs = 5_000, readTimeoutMs = 7_000).body
                ?: continue
            val hrefRegex = Regex("""href="(/${Regex.escape(UPDATE_GITHUB_OWNER)}/${Regex.escape(UPDATE_GITHUB_REPO)}/releases/download/[^"]+)"""")
            val assetCandidates = hrefRegex.findAll(expandedHtml)
                .map { m ->
                    val path = m.groupValues[1]
                    ReleaseAssetCandidate(
                        name = path.substringAfterLast('/'),
                        downloadUrl = "https://github.com$path",
                    )
                }
                .distinctBy { it.downloadUrl }
                .toList()
            val picked = selectBestApkAsset(assetCandidates, context.packageName) ?: continue
            val shaAsset = assetCandidates.firstOrNull {
                it.name.equals("${picked.name}.sha256", ignoreCase = true) ||
                    it.name.equals("sha256sums.txt", ignoreCase = true)
            }
            val expectedSha = shaAsset?.let { fetchShaFromUrl(it.downloadUrl, channel, customMirrorPrefix) }
            val cleanVer = tag.removePrefix("v").removePrefix("V")
            return FetchReleaseOutcome(
                release = AppUpdateReleaseInfo(
                    versionName = cleanVer,
                    tagName = tag,
                    releaseNotes = "",
                    apkUrl = picked.downloadUrl,
                    expectedSha256 = expectedSha,
                    isPreRelease = parseSemanticVersion(cleanVer)?.isPreRelease == true,
                ),
            )
        }
        return FetchReleaseOutcome()
    }

    private fun fetchCompanionSha256(
        assets: List<GitHubAssetDto>,
        apkName: String,
    ): String? {
        val shaAsset = assets.firstOrNull {
            it.name.equals("$apkName.sha256", ignoreCase = true) ||
                it.name.equals("sha256sums.txt", ignoreCase = true)
        } ?: return null
        val content = httpGetText(shaAsset.browserDownloadUrl, connectTimeoutMs = 4_000, readTimeoutMs = 5_000).body
            ?: return null
        val matchingLine = content.lineSequence().firstOrNull { it.contains(apkName) } ?: content
        return extractSha256Hex(matchingLine)
    }

    private fun fetchShaFromUrl(
        rawUrl: String,
        channel: UpdateMirrorChannel,
        customMirrorPrefix: String,
    ): String? {
        for (url in resolveDownloadCandidateUrls(rawUrl, channel, customMirrorPrefix)) {
            val body = httpGetText(url, connectTimeoutMs = 4_000, readTimeoutMs = 5_000).body ?: continue
            extractSha256Hex(body)?.let { return it }
        }
        return null
    }

    private suspend fun streamDownloadWithSha256(
        urlString: String,
        destFile: File,
        expectedTotalBytes: Long,
        onProgress: (percent: Int?, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 8_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "Chrono-Android/${currentVersionName()}")
        }
        try {
            if (conn.responseCode !in 200..299) {
                error("HTTP ${conn.responseCode}")
            }
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: expectedTotalBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReportedPct = -1
            var lastReportedBytes = 0L
            onProgress(if (contentLength > 0L) 0 else null, 0L, contentLength)

            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read

                        val pct = if (contentLength > 0L) {
                            ((downloaded * 100L) / contentLength).toInt().coerceIn(0, 100)
                        } else {
                            null
                        }
                        if ((pct != null && pct != lastReportedPct) ||
                            downloaded - lastReportedBytes >= 64 * 1024L
                        ) {
                            lastReportedPct = pct ?: -1
                            lastReportedBytes = downloaded
                            onProgress(pct, downloaded, contentLength)
                        }
                    }
                    output.fd.sync()
                }
            }
            onProgress(100, downloaded, contentLength.coerceAtLeast(downloaded))
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            conn.disconnect()
        }
    }

    private sealed interface ApkPackageVerification {
        data object Valid : ApkPackageVerification
        data class Invalid(val userMessage: String) : ApkPackageVerification
    }

    private fun verifyDownloadedApkSilently(apkFile: File): ApkPackageVerification {
        val pm = context.packageManager
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return ApkPackageVerification.Invalid("下载的安装包无效或已损坏")

        if (archiveInfo.packageName != context.packageName) {
            return ApkPackageVerification.Invalid("安装包与当前应用版本类型不匹配，已终止安装")
        }

        val installedInfo = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
            ?: return ApkPackageVerification.Invalid("无法校验当前应用签名信息")

        if (archiveInfo.longVersionCode < installedInfo.longVersionCode) {
            return ApkPackageVerification.Invalid("安装包版本号低于当前版本，已终止降级安装")
        }

        val installedCerts = signingCertificateDigests(installedInfo)
        val archiveCerts = signingCertificateDigests(archiveInfo)
        if (installedCerts.isEmpty() || archiveCerts.isEmpty() || installedCerts.intersect(archiveCerts).isEmpty()) {
            return ApkPackageVerification.Invalid("安装包签名与当前版本不一致，无法保留数据更新")
        }

        return ApkPackageVerification.Valid
    }

    private fun signingCertificateDigests(info: PackageInfo): Set<String> {
        val signingInfo = info.signingInfo ?: return emptySet()
        val signatures = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return signatures.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private data class HttpTextResponse(
        val code: Int,
        val body: String? = null,
        val finalUrl: String? = null,
    )

    private fun httpGetText(
        urlString: String,
        accept: String = "*/*",
        connectTimeoutMs: Int = 5_000,
        readTimeoutMs: Int = 7_000,
    ): HttpTextResponse {
        return runCatching {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "Chrono-Android/${currentVersionName()}")
            }
            try {
                val code = conn.responseCode
                val body = if (code in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    null
                }
                HttpTextResponse(code = code, body = body, finalUrl = conn.url?.toString())
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(HttpTextResponse(code = -1))
    }
}
