package com.nuvio.tv.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import com.airbnb.lottie.LottieComposition

/**
 * Decodes the pictures embedded in the launch animation (the Shonti cat).
 * Lottie only does this itself for a drawable hosted by a View; the splash draws a bare
 * [com.airbnb.lottie.LottieDrawable], which would silently skip the pictures.
 */
internal fun LottieComposition.decodeEmbeddedImages(): LottieComposition = apply {
    images.values.forEach { asset ->
        val data = asset.fileName
        if (asset.bitmap != null || !data.startsWith("data:")) return@forEach
        val bytes = Base64.decode(data.substringAfter("base64,"), Base64.DEFAULT)
        asset.bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
