package com.nuvio.app.shonti

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.util.Locale

internal actual object YouTubeEmbedPlayer {
    private var appContext: Context? = null

    /** Called from MainActivity. */
    fun initialize(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    actual fun open(videoId: String): Boolean {
        val context = appContext ?: return false
        if (youTubeVideoIdFrom(videoId) != videoId) return false
        return runCatching {
            context.startActivity(
                Intent(context, YouTubeEmbedActivity::class.java)
                    .putExtra(YouTubeEmbedActivity.EXTRA_VIDEO_ID, videoId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
    }
}

/**
 * Full-screen YouTube IFrame player in a WebView. Videos that can't be embedded (errors
 * 100/101/150/152/153) or a device without WebView hand over to the YouTube app.
 */
class YouTubeEmbedActivity : Activity() {
    private var webView: WebView? = null
    private var videoId: String = ""
    private var handedOver = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        videoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
        if (youTubeVideoIdFrom(videoId) != videoId) {
            finish()
            return
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val view = try {
            WebView(this)
        } catch (t: Throwable) {
            Log.w(TAG, "WebView unavailable, opening YouTube app", t)
            handOverToYouTubeApp()
            return
        }
        view.setBackgroundColor(Color.BLACK)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            // A tap on the YouTube logo or a suggestion would leave the player: stay put.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame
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
        view.loadDataWithBaseURL(EMBED_ORIGIN, playerHtml(videoId), "text/html", "utf-8", null)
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
        super.onDestroy()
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
            runOnUiThread { if (code in NOT_EMBEDDABLE_CODES) handOverToYouTubeApp() else finish() }
        }

        @JavascriptInterface
        fun onEnded() {
            runOnUiThread { finish() }
        }
    }

    companion object {
        private const val TAG = "YouTubeEmbed"
        const val EXTRA_VIDEO_ID = "video_id"
        private const val EMBED_ORIGIN = "https://shonti-nuvio.dev/"
        private val NOT_EMBEDDABLE_CODES = setOf(100, 101, 150, 152, 153)

        private fun playerHtml(videoId: String): String {
            val lang = Locale.getDefault().language.ifBlank { "en" }.let { if (it == "iw") "he" else it }
            return """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;inset:0;width:100%;height:100%}</style>
</head><body><div id="p"></div>
<script>
var player=null;
function onYouTubeIframeAPIReady(){
 player=new YT.Player('p',{videoId:'$videoId',host:'https://www.youtube-nocookie.com',
  playerVars:{autoplay:1,controls:1,rel:0,modestbranding:1,playsinline:1,fs:0,iv_load_policy:3,hl:'$lang',cc_lang_pref:'$lang',origin:'${EMBED_ORIGIN.trimEnd('/')}'},
  events:{onReady:function(e){e.target.playVideo()},
   onStateChange:function(e){if(e.data===0)ShontiBridge.onEnded()},
   onError:function(e){ShontiBridge.onError(e.data)}}});
}
</script><script src="https://www.youtube.com/iframe_api"></script></body></html>
""".trimIndent()
        }
    }
}
