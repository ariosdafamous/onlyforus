package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.data.updates.GithubRelease
import com.example.data.updates.GithubUpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.CoupleRepository
import com.example.data.local.OnlyForUsDatabase
import com.example.data.yandex.YandexSessionStore
import com.example.ui.CoupleApp
import com.example.ui.CoupleViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.theme.CoupleTheme
import com.example.ui.theme.ThemePreferences
import com.example.ui.theme.ThemeStyle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val context = LocalContext.current
            val themePrefs = remember(context) { ThemePreferences(context.applicationContext) }
            var themeStyle by remember { mutableStateOf(themePrefs.getThemeStyle()) }

            CoupleTheme(themeStyle = themeStyle) {
                AppContent(
                    themeStyle = themeStyle,
                    onThemeStyleChange = { newStyle ->
                        themeStyle = newStyle
                        themePrefs.setThemeStyle(newStyle)
                    },
                )
            }
        }
    }
}

@Composable
private fun AppContent(
    themeStyle: ThemeStyle,
    onThemeStyleChange: (ThemeStyle) -> Unit,
) {
    val context = LocalContext.current
    val updateScope = rememberCoroutineScope()
    var availableUpdate by remember { mutableStateOf<GithubRelease?>(null) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    var isCheckingUpdates by remember { mutableStateOf(false) }
    var isInstallingUpdate by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableStateOf(0L) }
    var totalDownloadBytes by remember { mutableStateOf(-1L) }

    fun checkForUpdates(showStatus: Boolean) {
        if (isCheckingUpdates) return
        isCheckingUpdates = true
        updateScope.launch {
            try {
                val found = withContext(Dispatchers.IO) { GithubUpdateManager.checkForUpdate() }
                availableUpdate = found
                if (found == null && showStatus) {
                    updateMessage = "У вас установлена последняя версия."
                }
            } catch (error: Exception) {
                if (showStatus) {
                    updateMessage = "Не удалось проверить обновления: ${error.message ?: "ошибка сети"}"
                }
            } finally {
                isCheckingUpdates = false
            }
        }
    }

    fun installAvailableUpdate() {
        val release = availableUpdate ?: return
        if (isInstallingUpdate) return
        isInstallingUpdate = true
        downloadedBytes = 0L
        totalDownloadBytes = -1L
        updateScope.launch {
            try {
                val installerStarted = withContext(Dispatchers.IO) {
                    GithubUpdateManager.downloadAndInstall(context.applicationContext, release) { downloaded, total ->
                        updateScope.launch(Dispatchers.Main.immediate) {
                            downloadedBytes = downloaded
                            totalDownloadBytes = total
                        }
                    }
                }
                availableUpdate = null
                if (!installerStarted) {
                    updateMessage = "Разреши OnlyForUs устанавливать приложения в настройках Android, затем снова нажми «Проверить обновления»."
                }
            } catch (error: Exception) {
                updateMessage = "Не удалось установить обновление: ${error.message ?: "ошибка"}"
            } finally {
                isInstallingUpdate = false
            }
        }
    }

    LaunchedEffect(Unit) {
        checkForUpdates(showStatus = false)
    }

    val sessionStore = remember(context) { YandexSessionStore(context.applicationContext) }
    var session by remember { mutableStateOf(sessionStore.getSession()) }

    val activeSession = session
    if (activeSession == null) {
        AuthScreen(
            sessionStore = sessionStore,
            onAuthSuccess = { newSession -> session = newSession },
        )
    } else {
        val uid = activeSession.userId
        key(uid) {
            val viewModel: CoupleViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val database = OnlyForUsDatabase.getInstance(app)
                        CoupleViewModel(
                            appContext = app.applicationContext,
                            repository = CoupleRepository(
                                appContext = app,
                                dao = database.dao(),
                                sessionStore = sessionStore,
                                currentUserId = uid,
                            ),
                            currentUserId = uid,
                        )
                    }
                },
            )
            CoupleApp(
                viewModel = viewModel,
                sessionStore = sessionStore,
                themeStyle = themeStyle,
                onThemeStyleChange = onThemeStyleChange,
                onSignOut = {
                    sessionStore.clearSession()
                    session = null
                },
                onCheckUpdates = { checkForUpdates(showStatus = true) },
            )
        }
    }

    availableUpdate?.let { release ->
        AlertDialog(
            onDismissRequest = { if (!isInstallingUpdate) availableUpdate = null },
            title = { Text("Что нового") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "OnlyForUs · версия ${release.versionName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = release.notes,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (isInstallingUpdate) {
                        Text(
                            text = "Скачиваем обновление…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (totalDownloadBytes > 0L) {
                            LinearProgressIndicator(
                                progress = {
                                    (downloadedBytes.toFloat() / totalDownloadBytes.toFloat()).coerceIn(0f, 1f)
                                },
                                modifier = Modifier,
                            )
                            Text(
                                text = "${formatBytes(downloadedBytes)} из ${formatBytes(totalDownloadBytes)} · ${(downloadedBytes * 100 / totalDownloadBytes).coerceIn(0L, 100L)}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator()
                            Text(
                                text = "${formatBytes(downloadedBytes)} скачано",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { installAvailableUpdate() },
                    enabled = !isInstallingUpdate,
                ) {
                    Text(if (isInstallingUpdate) "Скачиваем…" else "Обновить")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { availableUpdate = null },
                    enabled = !isInstallingUpdate,
                ) {
                    Text("Позже")
                }
            },
        )
    }

    updateMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { updateMessage = null },
            title = { Text("Обновления OnlyForUs") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { updateMessage = null }) { Text("Закрыть") }
            },
        )
    }
}

private fun formatBytes(bytes: Long): String {
    val megabytes = bytes / (1024f * 1024f)
    return if (megabytes < 1f) {
        "${(bytes / 1024f).toInt()} КБ"
    } else {
        String.format(java.util.Locale.getDefault(), "%.1f МБ", megabytes)
    }
}
