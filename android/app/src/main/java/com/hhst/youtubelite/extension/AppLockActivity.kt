package com.hhst.youtubelite.extension

import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import com.hhst.youtubelite.ui.theme.AppTheme
import com.hhst.youtubelite.ui.theme.NeutralControls
import kotlinx.coroutines.delay

/**
 * mod.65 suggestion 46: the lock screen. PIN pad first; the phone's
 * own lock (fingerprint / face / device PIN, through the system
 * confirm-credential prompt) as an alternative when Ahmad enabled
 * it; and the recovery code he was shown once at setup if he forgot
 * the PIN. Back sends the whole app to the background instead of
 * revealing what is underneath. Background playback/downloads are
 * services and keep running.
 */
class AppLockActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.hhst.youtubelite.core.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val manager = org.koin.core.context.GlobalContext.getOrNull()
            ?.getOrNull<ExtensionManager>()
        if (manager == null || manager.appLockPinHash().isEmpty() ||
            !manager.isEnabled(PreferenceKeys.APP_LOCK_ENABLED)) {
            AppLockState.markUnlocked()
            finish()
            return
        }
        setContent {
            AppTheme {
                NeutralControls {
                    AppLockScreen(
                        manager = manager,
                        onUnlocked = {
                            AppLockState.markUnlocked()
                            finish()
                        },
                        onBack = { moveTaskToBack(true) },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        // If the system kills the lock screen, the gate may show it
        // again on the next resume instead of leaving the app open.
        if (!AppLockState.unlockedThisRun) AppLockState.lockShowing = false
        super.onDestroy()
    }
}

@Composable
private fun AppLockScreen(
    manager: ExtensionManager,
    onUnlocked: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var wrongCount by remember { mutableIntStateOf(0) }
    var waitSeconds by remember { mutableIntStateOf(0) }
    var recoveryMode by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf("") }

    BackHandler { onBack() }

    LaunchedEffect(waitSeconds) {
        if (waitSeconds > 0) {
            delay(1_000)
            waitSeconds--
        }
    }

    val keyguard = remember {
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    }
    val deviceUnlock = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) onUnlocked()
    }
    val biometricAllowed =
        manager.isEnabled(PreferenceKeys.APP_LOCK_BIOMETRIC) &&
            keyguard?.isDeviceSecure == true

    fun tryPin() {
        if (waitSeconds > 0 || pin.isEmpty()) return
        if (AppLockCrypto.verify(pin, manager.appLockPinHash())) {
            onUnlocked()
        } else {
            pin = ""
            error = true
            wrongCount++
            // Slow down guessing: after 5 wrong PINs, wait 30 seconds.
            if (wrongCount >= 5) {
                waitSeconds = 30
                wrongCount = 0
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(DesignTokens.Background)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppText(
            stringResource(R.string.app_lock_title),
            size = 22, line = 30, weight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        AppText(
            stringResource(
                if (recoveryMode) R.string.app_lock_recovery_hint
                else R.string.app_lock_hint),
            size = 14, line = 20, color = DesignTokens.Secondary,
        )
        Spacer(Modifier.height(24.dp))

        if (recoveryMode) {
            BasicTextField(
                value = recovery,
                onValueChange = { recovery = it.take(12); error = false },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(DesignTokens.Surface)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                textStyle = DesignTokens.text(18, 24, FontWeight.Medium, DesignTokens.Ink),
            )
            Spacer(Modifier.height(16.dp))
            LockButton(stringResource(R.string.app_lock_unlock)) {
                val code = AppLockCrypto.normalizeRecovery(recovery)
                if (code.isNotEmpty() &&
                    AppLockCrypto.verify(code, manager.appLockRecoveryHash())) {
                    Toast.makeText(
                        context, R.string.app_lock_recovery_done,
                        Toast.LENGTH_LONG).show()
                    onUnlocked()
                } else {
                    error = true
                }
            }
            Spacer(Modifier.height(12.dp))
            LockTextButton(stringResource(R.string.app_lock_back_to_pin)) {
                recoveryMode = false
                error = false
            }
        } else {
            // PIN dots
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(8) { index ->
                    Box(
                        Modifier.size(14.dp).clip(CircleShape)
                            .background(
                                if (index < pin.length) DesignTokens.Link
                                else DesignTokens.Surface),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("", "0", "⌫"),
            )
            for (row in rows) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (key in row) {
                        Box(
                            Modifier.size(72.dp).clip(CircleShape)
                                .background(
                                    if (key.isEmpty()) DesignTokens.Background
                                    else DesignTokens.Surface)
                                .clickable(enabled = key.isNotEmpty() && waitSeconds == 0) {
                                    error = false
                                    when (key) {
                                        "⌫" -> pin = pin.dropLast(1)
                                        else -> if (pin.length < 8) pin += key
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (key.isNotEmpty()) {
                                AppText(key, size = 24, line = 30,
                                    weight = FontWeight.Medium)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            LockButton(
                stringResource(R.string.app_lock_unlock),
                enabled = pin.length >= 4 && waitSeconds == 0,
            ) { tryPin() }
            if (biometricAllowed) {
                Spacer(Modifier.height(12.dp))
                LockTextButton(stringResource(R.string.app_lock_device)) {
                    @Suppress("DEPRECATION")
                    val intent = keyguard?.createConfirmDeviceCredentialIntent(
                        context.getString(R.string.app_lock_title),
                        context.getString(R.string.app_lock_hint),
                    )
                    if (intent != null) deviceUnlock.launch(intent)
                }
            }
            Spacer(Modifier.height(4.dp))
            LockTextButton(stringResource(R.string.app_lock_forgot)) {
                recoveryMode = true
                error = false
            }
        }

        if (waitSeconds > 0) {
            Spacer(Modifier.height(12.dp))
            AppText(
                stringResource(R.string.app_lock_wait, waitSeconds),
                size = 14, line = 20, color = DesignTokens.Red,
            )
        } else if (error) {
            Spacer(Modifier.height(12.dp))
            AppText(
                stringResource(R.string.app_lock_wrong),
                size = 14, line = 20, color = DesignTokens.Red,
            )
        }
    }
}

@Composable
private fun LockButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (enabled) DesignTokens.Link else DesignTokens.Surface)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        AppText(
            label, size = 16, line = 22, weight = FontWeight.Medium,
            color = if (enabled) androidx.compose.ui.graphics.Color.White
                else DesignTokens.Secondary,
        )
    }
}

@Composable
private fun LockTextButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        AppText(label, size = 14, line = 20, color = DesignTokens.Link)
    }
}
