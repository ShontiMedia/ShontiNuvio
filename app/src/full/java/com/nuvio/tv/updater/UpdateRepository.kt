package com.nuvio.tv.updater

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.updater.model.AppUpdate
import javax.inject.Inject
import javax.inject.Singleton

internal class NoEligibleUpdateException(channel: UpdateChannel) :
    IllegalStateException("No compatible APK release found for ${channel.storedValue} channel")

@Singleton
class UpdateRepository @Inject constructor(
    private val gitHubReleaseApi: GitHubReleaseApi
) {

    suspend fun getLatestUpdate(channel: UpdateChannel): Result<AppUpdate> {
        return runCatching {
            val owner = BuildConfig.GITHUB_OWNER
            val repo = BuildConfig.GITHUB_REPO

            // ShontiNuvio: read the release list CI publishes as a download (no API rate limit, which
            // answers 403 after 60 requests an hour per home IP), and use the API only as a fallback.
            // releases-app.json is the list for this app (com.shontinuvio.app). releases.json is the list the old
            // com.nuviodebug.com installs read too; it will stop moving, so that they stop downloading every
            // release. It stays the second choice here for as long as it is still written.
            val feedBase = "https://github.com/$owner/$repo/releases/download/updates"
            val feed = listOf("$feedBase/releases-app.json", "$feedBase/releases.json").firstNotNullOfOrNull { url ->
                runCatching { gitHubReleaseApi.getReleaseFeed(url) }.getOrNull()
                    ?.takeIf { it.isSuccessful }?.body()?.takeIf { it.isNotEmpty() }
            }
            val releases = feed?.takeIf { it.isNotEmpty() } ?: run {
                val response = gitHubReleaseApi.getReleases(owner = owner, repo = repo)
                if (!response.isSuccessful) {
                    error("GitHub API error: ${response.code()}")
                }
                response.body() ?: error("Empty GitHub release response")
            }

            val releaseWithAsset = ReleaseSelector
                .eligibleReleases(
                    releases = releases,
                    channel = channel,
                    canonicalAutoSyncOnly = BuildConfig.AUTOSYNC_FORK
                )
                .firstNotNullOfOrNull { release ->
                    AbiSelector.chooseBestApkAsset(release.assets)?.let { asset ->
                        release to asset
                    }
                }
                ?: throw NoEligibleUpdateException(channel)
            val (dto, asset) = releaseWithAsset

            val tag = dto.tagName?.takeIf { it.isNotBlank() }
                ?: dto.name?.takeIf { it.isNotBlank() }
                ?: error("Release has no tag/name")

            AppUpdate(
                tag = tag,
                title = dto.name?.takeIf { it.isNotBlank() } ?: tag,
                notes = if (com.nuvio.tv.shonti.ShontiLang.isHebrew) dto.body.orEmpty() else englishNotes(owner, repo, tag),
                releaseUrl = dto.htmlUrl,
                assetName = asset.name,
                assetUrl = asset.browserDownloadUrl,
                assetSizeBytes = asset.size,
                publishedAt = dto.publishedAt,
                prerelease = dto.prerelease
            )
        }
    }

    /**
     * ShontiNuvio: the release body is the Hebrew notes (updates/notes-he.md). When the app is not in Hebrew, the
     * English notes come from the release's notes-en.md file (folded with updates/pending/ at promote, 2026-12-19),
     * else updates/notes-en.md at the release's tag; none (older tags) = no notes, never Hebrew.
     */
    private suspend fun englishNotes(owner: String, repo: String, tag: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            listOf(
                "https://github.com/$owner/$repo/releases/download/$tag/notes-en.md",
                "https://raw.githubusercontent.com/$owner/$repo/$tag/updates/notes-en.md",
            ).firstNotNullOfOrNull { url ->
                runCatching {
                    gitHubReleaseApi.getText(url).takeIf { it.isSuccessful }?.body()?.use { it.string() }
                }.getOrNull()?.takeIf { it.isNotBlank() }
            }
                ?.lineSequence()?.filterNot { it.trimStart().startsWith("<!--") }?.joinToString("\n")?.trim()
                .orEmpty()
        }
}
