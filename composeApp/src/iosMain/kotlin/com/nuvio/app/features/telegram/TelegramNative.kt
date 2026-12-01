package com.nuvio.app.features.telegram

/**
 * ShontiNuvio: TDLib's JSON interface (td_create_client_id / td_send / td_receive / td_execute), implemented in
 * Swift on top of the TDLibFramework xcframework (iosApp/iosApp/Telegram/TelegramTdBridge.swift).
 */
interface TdJsonBridge {
    fun createClientId(): Int
    fun sendRequest(clientId: Int, request: String)
    /** Blocks up to [timeoutSeconds]; null when nothing arrived. Called from one thread only. */
    fun receiveResponse(timeoutSeconds: Double): String?
    fun executeRequest(request: String): String?
}

object TelegramNativeRegistry {
    internal var bridge: TdJsonBridge? = null
        private set

    fun register(bridge: TdJsonBridge) {
        if (this.bridge != null) return
        this.bridge = bridge
        TelegramRepository.initialize()
    }
}
