package com.nuvio.tv.reshaped.livetv

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * ShontiNuvio (idea from Myko): a "Recent channels" row on the Android TV home screen with the last
 * live channels watched; picking one opens the app straight on that channel. The row is its own
 * launcher channel beside "Continue Watching". Kept per device, newest first.
 */
object LiveTvLauncherRecents {
    private const val TAG = "LiveTvLauncherRecents"
    private const val PREFS = "live_tv_launcher_recents"
    private const val KEY_HISTORY = "history"
    private const val KEY_CHANNEL_ID = "launcher_channel_id"
    private const val MAX = 10
    /** The intent extra that names the channel (its list link) to open. */
    const val EXTRA_CHANNEL_URL = "shonti_live_channel_url"
    private const val PUBLISH_DELAY_MS = 3_000L

    /** A channel picked on the launcher, waiting for Live TV to play it once the list is loaded. */
    val pendingPlayUrl = MutableStateFlow<String?>(null)

    /** Whether [pendingPlayUrl] was picked on the app's own Home: Back from the player goes there, not to the guide. */
    @Volatile
    var pendingFromHome = false
        private set

    /** Plays the channel at [streamUrl], picked on the app's Home. */
    fun playFromHome(streamUrl: String) {
        pendingFromHome = true
        pendingPlayUrl.value = streamUrl
    }

    /** The waiting channel was played, or can't be. True when it had been picked on the app's Home. */
    fun takePending(): Boolean {
        val fromHome = pendingFromHome
        pendingFromHome = false
        pendingPlayUrl.value = null
        return fromHome
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var publishJob: Job? = null

    private fun providerId(context: Context) = "${context.packageName}:live_recent"

    /** Adds [recent] to the top of the history and refreshes the launcher row shortly after. */
    fun record(context: Context, recent: LiveTvRecentChannel) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val list = read(prefs.getString(KEY_HISTORY, null))
                    .filterNot { it.streamUrl == recent.streamUrl }
                val updated = (listOf(recent) + list).take(MAX)
                prefs.edit().putString(KEY_HISTORY, write(updated)).apply()
            }.onFailure { Log.w(TAG, "record failed", it) }
        }
        // Quick zapping writes once, after it settles.
        publishJob?.cancel()
        publishJob = scope.launch {
            delay(PUBLISH_DELAY_MS)
            publish(app)
        }
    }

    private fun isLeanback(context: Context) = runCatching {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }.getOrDefault(false)

    private fun publish(context: Context) {
        if (!isLeanback(context)) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val history = read(prefs.getString(KEY_HISTORY, null))
            val channelId = ensureChannel(context, prefs) ?: return
            // Fire OS refuses a selection on preview programs: list ours and filter in memory.
            context.contentResolver.query(
                TvContractCompat.PreviewPrograms.CONTENT_URI,
                arrayOf(TvContractCompat.PreviewPrograms._ID, TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID),
                null, null, null,
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(TvContractCompat.PreviewPrograms._ID)
                val chIdx = c.getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID)
                val ids = buildList { while (c.moveToNext()) if (c.getLong(chIdx) == channelId) add(c.getLong(idIdx)) }
                ids.forEach { context.contentResolver.delete(TvContractCompat.buildPreviewProgramUri(it), null, null) }
            }
            history.forEachIndexed { index, recent ->
                val intentUri = Uri.parse(
                    Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        putExtra(EXTRA_CHANNEL_URL, recent.streamUrl)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }.toUri(Intent.URI_INTENT_SCHEME)
                )
                val builder = PreviewProgram.Builder()
                    .setChannelId(channelId)
                    .setType(TvContractCompat.PreviewPrograms.TYPE_CHANNEL)
                    .setTitle(recent.name)
                    .setIntentUri(intentUri)
                    .setInternalProviderId(recent.streamUrl)
                    .setWeight(MAX - index)
                    .setLive(true)
                recent.logoUrl?.takeIf { it.startsWith("http") }?.let {
                    builder.setPosterArtUri(Uri.parse(it))
                        .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9)
                        .setLogoUri(Uri.parse(it))
                }
                val values = builder.build().toContentValues().apply {
                    put("last_engagement_time_utc_millis", System.currentTimeMillis() - index)
                }
                context.contentResolver.insert(TvContractCompat.PreviewPrograms.CONTENT_URI, values)
            }
        }.onFailure { Log.w(TAG, "publish failed", it) }
    }

    private fun ensureChannel(context: Context, prefs: android.content.SharedPreferences): Long? {
        val stored = prefs.getLong(KEY_CHANNEL_ID, -1L).takeIf { it > 0 }
        if (stored != null) {
            val exists = context.contentResolver.query(
                TvContractCompat.buildChannelUri(stored), arrayOf(TvContractCompat.Channels._ID), null, null, null,
            )?.use { it.moveToFirst() } == true
            if (exists) return stored
        }
        // Reuse ours after a reinstall of the data (same provider id), never the Continue Watching row.
        context.contentResolver.query(
            TvContractCompat.Channels.CONTENT_URI,
            arrayOf(TvContractCompat.Channels._ID, TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID),
            null, null, null,
        )?.use { c ->
            val idIdx = c.getColumnIndex(TvContractCompat.Channels._ID)
            val pIdx = c.getColumnIndex(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
            if (idIdx >= 0 && pIdx >= 0) while (c.moveToNext()) {
                if (c.getString(pIdx) == providerId(context)) {
                    val id = c.getLong(idIdx)
                    prefs.edit().putLong(KEY_CHANNEL_ID, id).apply()
                    return id
                }
            }
        }
        val appLink = Uri.parse(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).toUri(Intent.URI_INTENT_SCHEME)
        )
        val channel = Channel.Builder()
            .setType(TvContractCompat.Channels.TYPE_PREVIEW)
            .setDisplayName(context.getString(R.string.tv_channel_recent_live))
            .setAppLinkIntentUri(appLink)
            .setInternalProviderId(providerId(context))
            .build()
        val uri = context.contentResolver.insert(TvContractCompat.Channels.CONTENT_URI, channel.toContentValues()) ?: return null
        val id = ContentUris.parseId(uri)
        prefs.edit().putLong(KEY_CHANNEL_ID, id).apply()
        runCatching {
            BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)?.let { bitmap ->
                context.contentResolver.openOutputStream(TvContractCompat.buildChannelLogoUri(id))
                    ?.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        // The first time the launcher asks whether to show it; later Android TV lets the viewer pick.
        TvContractCompat.requestChannelBrowsable(context, id)
        return id
    }

    private fun read(json: String?): List<LiveTvRecentChannel> = runCatching {
        val array = JSONArray(json ?: return emptyList())
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("u").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LiveTvRecentChannel(
                streamUrl = url,
                name = o.optString("n"),
                logoUrl = o.optString("l").takeIf { it.isNotBlank() },
                group = o.optString("g"),
                tvgId = o.optString("t").takeIf { it.isNotBlank() },
            )
        }
    }.getOrDefault(emptyList())

    private fun write(list: List<LiveTvRecentChannel>): String = JSONArray().apply {
        list.forEach { r ->
            put(JSONObject().apply {
                put("u", r.streamUrl); put("n", r.name); put("l", r.logoUrl.orEmpty()); put("g", r.group); put("t", r.tvgId.orEmpty())
            })
        }
    }.toString()

    /** The last channels watched on this device, newest first. */
    fun list(context: Context): List<LiveTvRecentChannel> =
        read(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, null))

    /** The history entry for [url], to stand in for a channel the list no longer has. */
    fun find(context: Context, url: String): LiveTvRecentChannel? =
        read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, null))
            .firstOrNull { it.streamUrl == url }
}
