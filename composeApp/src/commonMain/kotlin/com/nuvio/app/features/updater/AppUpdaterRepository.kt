package com.nuvio.app.features.updater

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.updates_github_api_error
import org.jetbrains.compose.resources.getString

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String? = null,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long? = null,
    @SerialName("content_type") val contentType: String? = null,
)

internal class NoChannelReleaseException : IllegalStateException()

internal const val GITHUB_API_BASE = "https://api.github.com"
internal const val GITHUB_OWNER = "ShontiMedia"
internal const val GITHUB_REPO = "ShontiNuvio"

// ShontiNuvio: the phone app shares the ShontiMedia/ShontiNuvio repo with the TV app. Phone releases are tagged
// "mobile-v<version>"; the TV app ignores them. CI publishes a release list at this fixed URL, so checking for an
// update doesn't use the GitHub API (60 calls an hour per IP).
internal const val SHONTI_MOBILE_TAG_PREFIX = "mobile-"
internal const val SHONTI_MOBILE_FEED_URL =
    "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/download/mobile-updates/releases.json"

internal object AppUpdaterRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getLatestChannelUpdate(channel: UpdateChannel): Result<AppUpdate> = runCatching {
        var response = httpRequestRaw(
            method = "GET",
            url = SHONTI_MOBILE_FEED_URL,
            headers = mapOf("User-Agent" to "ShontiNuvio-Mobile"),
            body = "",
        )
        currentCoroutineContext().ensureActive()
        if (response.status !in 200..299) {
            response = httpRequestRaw(
                method = "GET",
                url = "$GITHUB_API_BASE/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=100",
                headers = mapOf(
                    "Accept" to "application/vnd.github+json",
                    "User-Agent" to "ShontiNuvio-Mobile",
                ),
                body = "",
            )
            currentCoroutineContext().ensureActive()
        }
        if (response.status == 404) throw NoChannelReleaseException()
        if (response.status !in 200..299) {
            error(getString(Res.string.updates_github_api_error, response.status))
        }
        val update = selectShontiUpdate(response.body, channel, AppUpdaterPlatform.getSupportedAbis())
            ?: throw NoChannelReleaseException()
        // English mode (2026-12-13): the release body is Hebrew; outside Hebrew show the English notes file,
        // or no notes (older releases have none), never the Hebrew.
        if (com.nuvio.app.shonti.ShontiLang.isHebrew) update else update.copy(notes = englishNotes(update.notesEnUrl))
    }

    private suspend fun englishNotes(url: String?): String {
        if (url == null) return ""
        return runCatching {
            httpRequestRaw(method = "GET", url = url, headers = mapOf("User-Agent" to "ShontiNuvio-Mobile"), body = "")
                .takeIf { it.status in 200..299 }?.body
        }.getOrNull()?.trim().orEmpty()
    }

    /** Keeps only the phone releases (tag "mobile-v..."), strips the prefix, then picks as usual. */
    internal fun selectShontiUpdate(
        responseBody: String,
        channel: UpdateChannel,
        supportedAbis: List<String>,
    ): AppUpdate? {
        val releases = json.decodeFromString<List<GitHubReleaseDto>>(responseBody)
            .filter { it.tagName.orEmpty().startsWith(SHONTI_MOBILE_TAG_PREFIX) }
            .filter { channel == UpdateChannel.BETA || !it.prerelease }
            .map {
                it.copy(
                    tagName = it.tagName?.removePrefix(SHONTI_MOBILE_TAG_PREFIX),
                    name = it.tagName?.removePrefix(SHONTI_MOBILE_TAG_PREFIX),
                    prerelease = false,
                )
            }
        return pickUpdate(releases, UpdateChannel.BETA, supportedAbis)
    }

    internal fun releasePath(channel: UpdateChannel): String = when (channel) {
        UpdateChannel.STABLE -> "releases/latest"
        UpdateChannel.BETA -> "releases?per_page=100"
    }

    internal fun selectUpdate(
        responseBody: String,
        channel: UpdateChannel,
        supportedAbis: List<String>,
    ): AppUpdate? {
        val releases = when (channel) {
            UpdateChannel.STABLE -> listOf(json.decodeFromString<GitHubReleaseDto>(responseBody))
            UpdateChannel.BETA -> json.decodeFromString<List<GitHubReleaseDto>>(responseBody)
        }
        return pickUpdate(releases, channel, supportedAbis)
    }

    private fun pickUpdate(
        releases: List<GitHubReleaseDto>,
        channel: UpdateChannel,
        supportedAbis: List<String>,
    ): AppUpdate? {
        return ReleaseSelector.eligibleReleases(releases, channel).firstNotNullOfOrNull { release ->
            val asset = chooseBestApkAsset(release.assets, supportedAbis) ?: return@firstNotNullOfOrNull null
            val tag = release.tagName?.takeIf { VersionUtils.parse(it) != null }
                ?: release.name.orEmpty()
            AppUpdate(
                tag = tag,
                title = release.name?.takeIf { it.isNotBlank() } ?: tag,
                notes = release.body.orEmpty(),
                releaseUrl = release.htmlUrl,
                assetName = asset.name,
                assetUrl = asset.browserDownloadUrl,
                assetSizeBytes = asset.size,
                notesEnUrl = release.assets.firstOrNull { it.name == "notes-en.md" }?.browserDownloadUrl,
            )
        }
    }

    private fun chooseBestApkAsset(
        assets: List<GitHubAssetDto>,
        supportedAbis: List<String>,
    ): GitHubAssetDto? {
        val extension = AppUpdaterPlatform.packageExtension
        val apkAssets = assets.filter { asset ->
            asset.name.endsWith(".$extension", ignoreCase = true) ||
                (extension == "apk" && asset.contentType == "application/vnd.android.package-archive")
        }
        for (abi in supportedAbis) {
            apkAssets.firstOrNull { it.name.contains(abi, ignoreCase = true) }?.let { return it }
        }
        return apkAssets.firstOrNull { asset ->
            val name = asset.name.lowercase()
            name.contains("universal") || name.contains("all")
        } ?: apkAssets.firstOrNull()
    }
}
