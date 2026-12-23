package com.personal.cardvault.update

import androidx.compose.runtime.Immutable
import java.io.File

internal const val UPDATE_GITHUB_OWNER = "TUNTIANHAMMA-2"
internal const val UPDATE_GITHUB_REPO = "chrono-android"
internal const val UPDATE_GITHUB_RELEASES_URL =
    "https://github.com/$UPDATE_GITHUB_OWNER/$UPDATE_GITHUB_REPO/releases"

enum class UpdateMirrorChannel(
    val label: String,
    val description: String,
    val mirrorPrefix: String?,
) {
    AUTO(
        label = "自动（国内镜像优先）",
        description = "优先使用国内镜像加速下载，失败时自动回退 GitHub 直连",
        mirrorPrefix = null,
    ),
    GHFAST(
        label = "ghfast.top 镜像",
        description = "通过 ghfast.top 国内加速节点拉取更新",
        mirrorPrefix = "https://ghfast.top/",
    ),
    GH_PROXY(
        label = "gh-proxy.com 镜像",
        description = "通过 gh-proxy.com 国内加速节点拉取更新",
        mirrorPrefix = "https://gh-proxy.com/",
    ),
    GHPROXY_NET(
        label = "ghproxy.net 镜像",
        description = "通过 ghproxy.net 国内加速节点拉取更新",
        mirrorPrefix = "https://ghproxy.net/",
    ),
    DIRECT(
        label = "GitHub 官方直连",
        description = "直接连接 GitHub Releases，不经过第三方代理",
        mirrorPrefix = "",
    ),
    CUSTOM(
        label = "自定义镜像源",
        description = "使用自定义的 GitHub 加速前缀地址",
        mirrorPrefix = null,
    );

    companion object {
        fun fromNameOrDefault(name: String?): UpdateMirrorChannel =
            entries.firstOrNull { it.name == name } ?: AUTO

        val builtInMirrorPrefixes: List<String> = listOf(
            "https://ghfast.top/",
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
        )
    }
}

@Immutable
data class AppUpdateReleaseInfo(
    val versionName: String,
    val versionCode: Long? = null,
    val tagName: String,
    val releaseNotes: String = "",
    val apkUrl: String,
    val expectedSha256: String? = null,
    val fileSizeBytes: Long? = null,
    val isPreRelease: Boolean = false,
)

sealed interface AppUpdateCheckResult {
    data object UpToDate : AppUpdateCheckResult
    data class Available(val info: AppUpdateReleaseInfo) : AppUpdateCheckResult
    data class Error(val message: String) : AppUpdateCheckResult
}

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data class UpToDate(val currentVersion: String) : AppUpdateUiState
    data class Available(val info: AppUpdateReleaseInfo) : AppUpdateUiState
    data class Downloading(
        val info: AppUpdateReleaseInfo,
        val progressPercent: Int?,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AppUpdateUiState
    data class ReadyToInstall(
        val info: AppUpdateReleaseInfo,
        val apkFile: File,
    ) : AppUpdateUiState
    data class Error(val message: String) : AppUpdateUiState
}

internal fun normalizeMirrorPrefix(prefix: String): String {
    val trimmed = prefix.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.endsWith('/')) trimmed else "$trimmed/"
}

internal fun applyMirrorPrefix(rawUrl: String, mirrorPrefix: String): String {
    val normalized = normalizeMirrorPrefix(mirrorPrefix)
    if (normalized.isEmpty()) return rawUrl
    if (rawUrl.startsWith(normalized, ignoreCase = true)) return rawUrl
    return normalized + rawUrl
}

internal fun resolveDownloadCandidateUrls(
    rawUrl: String,
    channel: UpdateMirrorChannel,
    customMirrorPrefix: String = "",
): List<String> {
    val cleanRaw = rawUrl.trim()
    if (cleanRaw.isEmpty()) return emptyList()
    val candidates = linkedSetOf<String>()
    when (channel) {
        UpdateMirrorChannel.AUTO -> {
            UpdateMirrorChannel.builtInMirrorPrefixes.forEach { prefix ->
                candidates += applyMirrorPrefix(cleanRaw, prefix)
            }
            candidates += cleanRaw
        }
        UpdateMirrorChannel.GHFAST,
        UpdateMirrorChannel.GH_PROXY,
        UpdateMirrorChannel.GHPROXY_NET,
        -> {
            channel.mirrorPrefix?.let { candidates += applyMirrorPrefix(cleanRaw, it) }
            UpdateMirrorChannel.builtInMirrorPrefixes.forEach { prefix ->
                candidates += applyMirrorPrefix(cleanRaw, prefix)
            }
            candidates += cleanRaw
        }
        UpdateMirrorChannel.DIRECT -> {
            candidates += cleanRaw
        }
        UpdateMirrorChannel.CUSTOM -> {
            val custom = normalizeMirrorPrefix(customMirrorPrefix)
            if (custom.startsWith("http://", ignoreCase = true) ||
                custom.startsWith("https://", ignoreCase = true)
            ) {
                candidates += applyMirrorPrefix(cleanRaw, custom)
            }
            candidates += cleanRaw
        }
    }
    return candidates.toList()
}

internal data class ParsedSemanticVersion(
    val numbers: List<Int>,
    val preReleaseTokens: List<String>,
) {
    val isPreRelease: Boolean
        get() = preReleaseTokens.isNotEmpty()
}

internal fun parseSemanticVersion(raw: String): ParsedSemanticVersion? {
    val cleaned = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('+')
        .trim()
    if (cleaned.isEmpty()) return null
    val dashIdx = cleaned.indexOf('-')
    val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
    val preTokens = if (dashIdx >= 0) {
        cleaned.substring(dashIdx + 1)
            .split('.', '-')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("pre") }
    } else {
        emptyList()
    }
    val parts = core.split('.').mapNotNull { segment ->
        segment.takeWhile { it.isDigit() }.toIntOrNull()
    }
    if (parts.isEmpty()) return null
    return ParsedSemanticVersion(numbers = parts, preReleaseTokens = preTokens)
}

internal fun compareSemanticVersions(remoteRaw: String, localRaw: String): Int? {
    val remote = parseSemanticVersion(remoteRaw) ?: return null
    val local = parseSemanticVersion(localRaw) ?: return null
    val maxLen = maxOf(remote.numbers.size, local.numbers.size)
    for (i in 0 until maxLen) {
        val r = remote.numbers.getOrElse(i) { 0 }
        val l = local.numbers.getOrElse(i) { 0 }
        if (r != l) return r.compareTo(l)
    }
    return when {
        !remote.isPreRelease && !local.isPreRelease -> 0
        !remote.isPreRelease && local.isPreRelease -> 1
        remote.isPreRelease && !local.isPreRelease -> -1
        else -> comparePreReleaseTokens(remote.preReleaseTokens, local.preReleaseTokens)
    }
}

private fun comparePreReleaseTokens(remoteTokens: List<String>, localTokens: List<String>): Int {
    val minLen = minOf(remoteTokens.size, localTokens.size)
    for (i in 0 until minLen) {
        val r = remoteTokens[i]
        val l = localTokens[i]
        val rNum = r.toLongOrNull()
        val lNum = l.toLongOrNull()
        val cmp = when {
            rNum != null && lNum != null -> rNum.compareTo(lNum)
            rNum != null && lNum == null -> -1
            rNum == null && lNum != null -> 1
            else -> r.lowercase().compareTo(l.lowercase())
        }
        if (cmp != 0) return cmp
    }
    return remoteTokens.size.compareTo(localTokens.size)
}

internal fun isRemoteReleaseNewer(
    remoteVersionName: String,
    localVersionName: String,
    remoteVersionCode: Long? = null,
    localVersionCode: Long = 0L,
): Boolean {
    if (remoteVersionCode != null && localVersionCode > 0L) {
        if (remoteVersionCode != localVersionCode) {
            return remoteVersionCode > localVersionCode
        }
    }
    val cmp = compareSemanticVersions(remoteVersionName, localVersionName)
    return cmp != null && cmp > 0
}

internal data class ReleaseAssetCandidate(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long? = null,
    val digest: String? = null,
)

internal fun selectBestApkAsset(
    assets: List<ReleaseAssetCandidate>,
    currentPackageName: String,
): ReleaseAssetCandidate? {
    val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (apkAssets.isEmpty()) return null
    val isProtoBuild = currentPackageName.endsWith(".proto")
    val isVerifyBuild = currentPackageName.endsWith(".verify")

    return when {
        isProtoBuild -> {
            apkAssets.firstOrNull {
                val lower = it.name.lowercase()
                lower.contains("proto") || lower.contains("debug")
            } ?: apkAssets.firstOrNull()
        }
        isVerifyBuild -> {
            apkAssets.firstOrNull {
                val lower = it.name.lowercase()
                lower.contains("verify")
            } ?: apkAssets.firstOrNull {
                val lower = it.name.lowercase()
                !lower.contains("proto") && !lower.contains("debug")
            } ?: apkAssets.firstOrNull()
        }
        else -> {
            val releaseAssets = apkAssets.filter {
                val lower = it.name.lowercase()
                !lower.contains("proto") && !lower.contains("debug")
            }
            releaseAssets.firstOrNull { it.name.lowercase().contains("release") }
                ?: releaseAssets.firstOrNull()
        }
    }
}

internal fun extractSha256Hex(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val trimmed = raw.trim().removePrefix("sha256:").removePrefix("SHA256:").trim()
    val match = Regex("""\b([0-9a-fA-F]{64})\b""").find(trimmed) ?: return null
    return match.groupValues[1].lowercase()
}
