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
                notes = dto.body.orEmpty(),
                releaseUrl = dto.htmlUrl,
                assetName = asset.name,
                assetUrl = asset.browserDownloadUrl,
                assetSizeBytes = asset.size,
                publishedAt = dto.publishedAt,
                prerelease = dto.prerelease
            )
        }
    }
}
