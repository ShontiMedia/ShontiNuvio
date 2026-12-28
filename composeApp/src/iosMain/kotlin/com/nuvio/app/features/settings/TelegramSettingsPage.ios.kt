package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.telegram.TelegramAuthState
import com.nuvio.app.features.telegram.TelegramRepository
import com.nuvio.app.features.telegram.telegramRefusalText
import com.nuvio.app.shonti.heEn

@Composable
internal actual fun TelegramSettingsPage(
    isTablet: Boolean,
    onBack: () -> Unit,
) {
    val authState by TelegramRepository.authState.collectAsState()
    var phoneInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var cacheSize by remember { mutableStateOf(TelegramRepository.getCacheSize()) }

    val refusal by TelegramRepository.signInError.collectAsState()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        TelegramRepository.startAuth()
    }
    // No answer for long (no internet, or a network that blocks Telegram): say so and offer another try.
    val connecting = authState is TelegramAuthState.Initializing
    var attempt by remember { mutableStateOf(0) }
    var slow by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(connecting, attempt) {
        slow = false
        if (!connecting) return@LaunchedEffect
        kotlinx.coroutines.delay(15_000)
        slow = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = heEn("טלגרם", "Telegram"),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        Text(
            text = heEn("חברו את חשבון הטלגרם שלכם, והסרטים והסדרות מהערוצים והקבוצות שלכם יופיעו כמקור צפייה נוסף.", "Connect your Telegram account, and films and shows from your channels and groups show up as one more source."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        when (val state = authState) {
            is TelegramAuthState.Idle, is TelegramAuthState.WaitPhone -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = heEn("התחברות עם מספר טלפון", "Sign in with a phone number"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = heEn("הזינו מספר טלפון עם קידומת מדינה (לדוגמה +972501234567):", "Enter a phone number with country code (e.g. +972501234567):"),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = phoneInput,
                            onValueChange = { phoneInput = it },
                            label = { Text(heEn("מספר טלפון", "Phone number")) },
                            placeholder = { Text("+972501234567") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = {
                                if (phoneInput.isNotBlank()) TelegramRepository.submitPhone(phoneInput)
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        refusal?.let { TelegramRefusalLine(it) }
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = {
                                if (phoneInput.isNotBlank()) {
                                    TelegramRepository.startAuth()
                                    TelegramRepository.submitPhone(phoneInput)
                                }
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(heEn("שליחת קוד אימות", "Send verification code"))
                        }
                    }
                }
            }

            is TelegramAuthState.Initializing -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 16.dp))
                        Text(heEn("מתחבר לטלגרם...", "Connecting to Telegram..."))
                    }
                    if (slow) {
                        Text(
                            text = heEn(
                                "אין תשובה מטלגרם. בדקו את החיבור לאינטרנט ונסו שוב",
                                "Telegram is not answering. Check the internet connection and try again"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = {
                            attempt++
                            TelegramRepository.retryAuth()
                        }) { Text(heEn("נסו שוב", "Try again")) }
                    }
                }
            }

            is TelegramAuthState.WaitCode -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = heEn("הזינו את קוד האימות", "Enter the verification code"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = heEn("הזינו את הקוד בן ${state.codeLength} הספרות שנשלח לאפליקציית הטלגרם:", "Enter the ${state.codeLength}-digit code sent to your Telegram app:"),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { codeInput = it },
                            label = { Text(heEn("קוד", "Code")) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = {
                                if (codeInput.isNotBlank()) TelegramRepository.submitCode(codeInput)
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        refusal?.let { TelegramRefusalLine(it) }
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = {
                                if (codeInput.isNotBlank()) TelegramRepository.submitCode(codeInput)
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(heEn("אימות", "Verify"))
                        }
                    }
                }
            }

            is TelegramAuthState.WaitPassword -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = heEn("אימות דו-שלבי", "Two-step verification"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = heEn("הזינו את סיסמת האימות הדו-שלבי של טלגרם:", "Enter your Telegram two-step verification password:"),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text(heEn("סיסמה", "Password")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = {
                                if (passwordInput.isNotBlank()) TelegramRepository.submitPassword(passwordInput)
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        refusal?.let { TelegramRefusalLine(it) }
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = {
                                if (passwordInput.isNotBlank()) TelegramRepository.submitPassword(passwordInput)
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(heEn("אישור", "Confirm"))
                        }
                    }
                }
            }

            is TelegramAuthState.Ready -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = heEn("חשבון מחובר", "Account connected"),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = heEn("מחובר בתור ${state.firstName}", "Signed in as ${state.firstName}"),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = heEn("מטמון וידאו: ${formatBytes(cacheSize)}", "Video cache: ${formatBytes(cacheSize)}"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = {
                                    TelegramRepository.clearCache()
                                    cacheSize = TelegramRepository.getCacheSize()
                                }
                            ) {
                                Text(heEn("ניקוי מטמון", "Clear cache"))
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = {
                                TelegramRepository.disconnect()
                                cacheSize = 0L
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text(heEn("ניתוק החשבון", "Disconnect account"))
                        }
                    }
                }
            }

            is TelegramAuthState.WaitQr -> {
                Text(heEn("סרקו את הקוד כדי להתחבר: ${state.link}", "Scan the code to sign in: ${state.link}"))
            }

            is TelegramAuthState.Error -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = heEn("שגיאת התחברות", "Sign-in error"),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = telegramRefusalText(state.message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { TelegramRepository.retryAuth() },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text(heEn("נסו שוב", "Try again"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelegramRefusalLine(message: String) {
    Text(
        text = telegramRefusalText(message),
        modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "0 KB"
    bytes >= 1_000_000_000 -> "${com.nuvio.app.features.telegram.fixed(bytes / 1_000_000_000.0, 2)} GB"
    bytes >= 1_000_000 -> "${com.nuvio.app.features.telegram.fixed(bytes / 1_000_000.0, 1)} MB"
    else -> "${com.nuvio.app.features.telegram.fixed(bytes / 1_000.0, 0)} KB"
}
