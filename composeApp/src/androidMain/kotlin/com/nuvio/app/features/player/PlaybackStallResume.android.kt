package com.nuvio.app.features.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.PlaybackException
import java.io.EOFException

internal fun PlaybackException.toPlaybackSourceFailure(): PlaybackSourceFailure {
    if (errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
        return PlaybackSourceFailure.ReadPositionOutOfRange
    }
    if (errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
    ) {
        return PlaybackSourceFailure.ConnectionLost
    }
    val closed = errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
        generateSequence<Throwable>(this) { it.cause }.any { it is EOFException }
    return if (closed) PlaybackSourceFailure.ClosedStream else PlaybackSourceFailure.None
}

/** The phone itself has no network now. False when that can't be told. */
internal fun Context.isDeviceOffline(): Boolean {
    val connectivity = getSystemService(ConnectivityManager::class.java) ?: return false
    return runCatching {
        val network = connectivity.activeNetwork ?: return@runCatching true
        connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
    }.getOrDefault(false)
}
