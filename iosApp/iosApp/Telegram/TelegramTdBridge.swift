import ComposeApp
import Foundation
import TDLibFramework

/// ShontiNuvio: TDLib JSON interface for the Kotlin Telegram client (composeApp iosMain TelegramNative.kt).
enum TelegramTdRegistration {
    static func register() {
        TelegramNativeRegistry.shared.register(bridge: TelegramTdBridgeImpl())
    }
}

final class TelegramTdBridgeImpl: NSObject, TdJsonBridge {
    func createClientId() -> Int32 {
        td_create_client_id()
    }

    func sendRequest(clientId: Int32, request: String) {
        td_send(clientId, request)
    }

    func receiveResponse(timeoutSeconds: Double) -> String? {
        guard let raw = td_receive(timeoutSeconds) else { return nil }
        return String(cString: raw)
    }

    func executeRequest(request: String) -> String? {
        guard let raw = td_execute(request) else { return nil }
        return String(cString: raw)
    }
}
