package com.nuvio.tv.shonti.trailer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.util.Locale

/**
 * ShontiNuvio: plays a YouTube trailer in YouTube's own embedded player (IFrame API in a WebView).
 *
 * The in-app trailer player needs our own YouTube extraction, which YouTube blocks for a while
 * after 429s or bot checks. Official Nuvio covers that with a private trailer server; we have none,
 * so the trailer button used to open the YouTube app (when there is one). The embedded player is
 * YouTube's own, so it keeps working while extraction is paused, and the viewer stays in our app.
 *
 * Remote: OK / play-pause toggles, left / right seek 10 s, Back closes. When the video can't be
 * embedded (owner disabled it, error 101/150/152/153) or WebView is missing, it hands over to the
 * YouTube app as before.
 *
 * Autoplay mode ([openAutoplay]): the details page's idle trailer while extraction is paused. No
 * controls, any key closes it and returns to the page, and a video that can't be embedded just
 * closes (it never jumps to the YouTube app on its own). The WebView exists only while it plays.
 */
class YouTubeEmbedActivity : Activity() {

    private var webView: WebView? = null
    private var videoId: String = ""
    private var handedOver = false
    private var autoplay = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        videoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
        autoplay = intent.getBooleanExtra(EXTRA_AUTOPLAY, false)
        if (!VIDEO_ID_REGEX.matches(videoId)) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        val view = try {
            WebView(this)
        } catch (t: Throwable) {
            // No (or a broken) WebView on this device.
            Log.w(TAG, "WebView unavailable, opening YouTube app", t)
            if (autoplay) finish() else handOverToYouTubeApp()
            return
        }
        // Creating the first WebView resets the JVM default locale to the device's, so dates and
        // runtimes on the details page turned English (device in English, app in Hebrew) until a
        // restart. Put the app's language back right away.
        restoreAppDefaultLocale()
        view.setBackgroundColor(Color.BLACK)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // A tap on the YouTube logo or a suggestion would leave the player: stay put.
                return request.isForMainFrame
            }

            override fun onPageFinished(view: WebView, url: String?) {
                restoreAppDefaultLocale()
            }
        }
        view.addJavascriptInterface(Bridge(), "ShontiBridge")
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        )
        webView = view
        // YouTube refuses embeds without a referrer (error 153), so the page gets an https origin.
        view.loadDataWithBaseURL(EMBED_ORIGIN, playerHtml(videoId, autoplay), "text/html", "utf-8", null)
        view.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val web = webView ?: return super.dispatchKeyEvent(event)
        if (autoplay) {
            // Like the in-app autoplay trailer: any key stops it and gives the page back.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) finish()
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> super.dispatchKeyEvent(event)
                in HANDLED_KEYS -> true
                else -> super.dispatchKeyEvent(event)
            }
        }
        val js = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> "shontiToggle()"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "player&&player.playVideo()"
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "player&&player.pauseVideo()"
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> "shontiSeek(-10)"
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "shontiSeek(10)"
            KeyEvent.KEYCODE_MEDIA_STOP -> { finish(); return true }
            else -> null
        }
        if (js != null) {
            web.evaluateJavascript(js, null)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        webView?.evaluateJavascript("player&&player.pauseVideo()", null)
        webView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onDestroy() {
        webView?.let { web ->
            web.loadUrl("about:blank")
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        webView = null
        restoreAppDefaultLocale()
        super.onDestroy()
    }

    private fun restoreAppDefaultLocale() {
        val tag = com.nuvio.tv.LocaleCache.localeTag
            .takeIf { it != com.nuvio.tv.LocaleCache.UNSET && it.isNotEmpty() } ?: return
        val locale = Locale.forLanguageTag(tag)
        if (locale.language.isNotEmpty() && Locale.getDefault() != locale) Locale.setDefault(locale)
    }

    private fun handOverToYouTubeApp() {
        if (handedOver) return
        handedOver = true
        runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        finish()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onError(code: Int) {
            Log.w(TAG, "YouTube embed error $code for $videoId")
            runOnUiThread {
                if (code in NOT_EMBEDDABLE_CODES && !autoplay) handOverToYouTubeApp() else finish()
            }
        }

        @JavascriptInterface
        fun onEnded() {
            runOnUiThread { finish() }
        }
    }

    companion object {
        private const val TAG = "YouTubeEmbed"
        private const val EXTRA_VIDEO_ID = "video_id"
        private const val EXTRA_AUTOPLAY = "autoplay"
        private const val EMBED_ORIGIN = "https://shonti-nuvio.dev/"
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val NOT_EMBEDDABLE_CODES = setOf(100, 101, 150, 152, 153)
        private val HANDLED_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_STOP
        )

        /** The YouTube video id in a watch / youtu.be / embed / shorts link, or null. */
        fun videoIdFrom(url: String): String? {
            val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
            val id = when {
                host == "youtu.be" -> uri.pathSegments.firstOrNull()
                host == "youtube.com" || host == "youtube-nocookie.com" || host == "music.youtube.com" -> {
                    val segments = uri.pathSegments
                    when {
                        segments.firstOrNull() == "watch" -> uri.getQueryParameter("v")
                        segments.size >= 2 && segments[0] in setOf("embed", "shorts", "live", "v") -> segments[1]
                        else -> null
                    }
                }
                else -> null
            }
            return id?.takeIf { VIDEO_ID_REGEX.matches(it) }
        }

        /** Opens [url] in the embedded player when it is a YouTube link; false when it isn't one. */
        fun open(context: Context, url: String): Boolean {
            val id = videoIdFrom(url) ?: return false
            return runCatching {
                context.startActivity(
                    Intent(context, YouTubeEmbedActivity::class.java)
                        .putExtra(EXTRA_VIDEO_ID, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
        }

        /** Plays [url] as the details page's idle autoplay trailer; false when it isn't a YouTube link. */
        fun openAutoplay(context: Context, url: String): Boolean {
            val id = videoIdFrom(url) ?: return false
            return runCatching {
                context.startActivity(
                    Intent(context, YouTubeEmbedActivity::class.java)
                        .putExtra(EXTRA_VIDEO_ID, id)
                        .putExtra(EXTRA_AUTOPLAY, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
        }

        private fun playerHtml(videoId: String, autoplay: Boolean): String {
            val controls = if (autoplay) 0 else 1
            val lang = Locale.getDefault().language.ifBlank { "en" }.let { if (it == "iw") "he" else it }
            return """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;inset:0;width:100%;height:100%}</style>
</head><body><div id="p"></div>
<script>
var player=null;
function shontiToggle(){if(!player||!player.getPlayerState)return;var s=player.getPlayerState();if(s===1||s===3){player.pauseVideo()}else{player.playVideo()}}
function shontiSeek(d){if(!player||!player.getCurrentTime)return;player.seekTo(Math.max(0,player.getCurrentTime()+d),true)}
function onYouTubeIframeAPIReady(){
 player=new YT.Player('p',{videoId:'$videoId',host:'https://www.youtube-nocookie.com',
  playerVars:{autoplay:1,controls:$controls,rel:0,modestbranding:1,playsinline:1,fs:0,iv_load_policy:3,hl:'$lang',cc_lang_pref:'$lang',origin:'${EMBED_ORIGIN.trimEnd('/')}'},
  events:{onReady:function(e){e.target.playVideo()},
   onStateChange:function(e){if(e.data===0)ShontiBridge.onEnded()},
   onError:function(e){ShontiBridge.onError(e.data)}}});
}
</script><script src="https://www.youtube.com/iframe_api"></script></body></html>
""".trimIndent()
        }
    }
}
