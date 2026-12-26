package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.CoupleRepository
import com.example.data.local.OnlyForUsDatabase
import com.example.data.updates.GithubRelease
import com.example.data.updates.GithubUpdateManager
import com.example.data.updates.UpdateDownloadCancelledException
import com.example.data.updates.UpdateDownloadHandle
import com.example.data.updates.UpdateDownloadProgress
import com.example.data.updates.UpdateInstallLaunchResult
import com.example.data.updates.UpdateUiState
import com.example.data.yandex.YandexSessionStore
import com.example.ui.CoupleApp
import com.example.ui.CoupleViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.theme.CoupleTheme
import com.example.ui.theme.ThemePreferences
import com.example.ui.theme.ThemeStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val updateStateFlow = remember { MutableStateFlow<UpdateUiState>(UpdateUiState.Idle) }
    val updateState by updateStateFlow.collectAsStateWithLifecycle()
    var updateMessage by remember { mutableStateOf<String?>(null) }
    var showCheckingDialog by remember { mutableStateOf(false) }
    var isCheckingUpdates by remember { mutableStateOf(false) }
    var activeDownloadHandle by remember { mutableStateOf<UpdateDownloadHandle?>(null) }

    fun startUpdateDownload(release: GithubRelease) {
        if (activeDownloadHandle != null) return
        val current = updateStateFlow.value
        if (current is UpdateUiState.Downloading || current is UpdateUiState.Verifying) return
        val handle = UpdateDownloadHandle()
        activeDownloadHandle = handle
        updateStateFlow.value = UpdateUiState.Downloading(
            release = release,
            progress = UpdateDownloadProgress(downloadedBytes = 0L),
        )
        updateScope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    GithubUpdateManager.downloadUpdateApk(
                        context = context.applicationContext,
                        release = release,
                        handle = handle,
                        onProgress = { progress ->
                            if (activeDownloadHandle === handle && !handle.isCancelled) {
                                updateStateFlow.value = UpdateUiState.Downloading(release, progress)
                            }
                        },
                        onVerifying = {
                            if (activeDownloadHandle === handle && !handle.isCancelled) {
                                updateStateFlow.value = UpdateUiState.Verifying(release)
                            }
                        },
                    )
                }
                if (activeDownloadHandle === handle && !handle.isCancelled) {
                    activeDownloadHandle = null
                    updateStateFlow.value = UpdateUiState.ReadyToInstall(release, apkFile)
                }
            } catch (error: CancellationException) {
                if (activeDownloadHandle === handle) {
                    activeDownloadHandle = null
                    updateStateFlow.value = UpdateUiState.UpdateAvailable(release)
                }
                throw error
            } catch (error: UpdateDownloadCancelledException) {
                if (activeDownloadHandle === handle) {
                    activeDownloadHandle = null
                    updateStateFlow.value = UpdateUiState.UpdateAvailable(release)
                }
            } catch (error: Exception) {
                if (activeDownloadHandle === handle) {
                    activeDownloadHandle = null
                    if (handle.isCancelled) {
                        updateStateFlow.value = UpdateUiState.UpdateAvailable(release)
                    } else {
                        updateStateFlow.value = UpdateUiState.DownloadError(
                            release = release,
                            message = error.message ?: "Не удалось загрузить обновление.",
                        )
                    }
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        val handle = activeDownloadHandle ?: return
        val release = when (val current = updateStateFlow.value) {
            is UpdateUiState.Downloading -> current.release
            is UpdateUiState.Verifying -> current.release
            else -> null
        }
        activeDownloadHandle = null
        handle.cancel()
        if (release != null) {
            updateStateFlow.value = UpdateUiState.UpdateAvailable(release)
        }
    }

    fun dismissUpdateDialog() {
        val current = updateStateFlow.value
        if (current is UpdateUiState.Downloading || current is UpdateUiState.Verifying) return
        updateStateFlow.value = UpdateUiState.Idle
    }

    fun installReadyUpdate() {
        val ready = updateStateFlow.value as? UpdateUiState.ReadyToInstall ?: return
        when (
            val result = GithubUpdateManager.installDownloadedApk(
                context = context.applicationContext,
                release = ready.release,
                apkFile = ready.apkFile,
            )
        ) {
            UpdateInstallLaunchResult.Started -> {
                updateStateFlow.value = UpdateUiState.Idle
            }
            UpdateInstallLaunchResult.PermissionRequired -> {
                updateMessage =
                    "Разреши OnlyForUs устанавливать приложения в настройках Android, затем вернись и нажми «Установить»."
            }
            is UpdateInstallLaunchResult.Failed -> {
                updateStateFlow.value = UpdateUiState.DownloadError(
                    release = ready.release,
                    message = result.message,
                )
            }
        }
    }

    fun checkForUpdates(showStatus: Boolean) {
        if (isCheckingUpdates) return
        val current = updateStateFlow.value
        if (current is UpdateUiState.Downloading || current is UpdateUiState.Verifying) return
        isCheckingUpdates = true
        if (showStatus) showCheckingDialog = true
        updateStateFlow.value = UpdateUiState.Checking
        updateScope.launch {
            try {
                val found = withContext(Dispatchers.IO) { GithubUpdateManager.checkForUpdate() }
                updateStateFlow.value = if (found != null) {
                    UpdateUiState.UpdateAvailable(found)
                } else {
                    UpdateUiState.Idle
                }
                if (found == null && showStatus) {
                    updateMessage = "У вас установлена последняя версия."
                }
            } catch (error: CancellationException) {
                updateStateFlow.value = UpdateUiState.Idle
                throw error
            } catch (error: Exception) {
                updateStateFlow.value = UpdateUiState.Idle
                if (showStatus) {
                    updateMessage = "Не удалось проверить обновления: ${error.message ?: "ошибка сети"}"
                }
            } finally {
                isCheckingUpdates = false
                showCheckingDialog = false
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

    UpdateStateDialogs(
        state = updateState,
        showCheckingDialog = showCheckingDialog,
        onStartDownload = { release -> startUpdateDownload(release) },
        onCancelDownload = { cancelUpdateDownload() },
        onInstall = { installReadyUpdate() },
        onDismiss = { dismissUpdateDialog() },
    )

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

@Composable
private fun UpdateStateDialogs(
    state: UpdateUiState,
    showCheckingDialog: Boolean,
    onStartDownload: (GithubRelease) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (showCheckingDialog && state is UpdateUiState.Checking) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Обновления OnlyForUs") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Проверка обновления…")
                }
            },
            confirmButton = {},
        )
    }

    when (state) {
        is UpdateUiState.UpdateAvailable -> {
            val release = state.release
            AlertDialog(
                onDismissRequest = onDismiss,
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
                    }
                },
                confirmButton = {
                    Button(onClick = { onStartDownload(release) }) {
                        Text("Обновить")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Позже")
                    }
                },
            )
        }

        is UpdateUiState.Downloading -> {
            val progress = state.progress
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Скачивание обновления") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "OnlyForUs · версия ${state.release.versionName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (progress.isIndeterminate) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress"),
                            )
                            Text(
                                text = "Скачано ${formatUpdateBytes(progress.downloadedBytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            val totalBytes = progress.totalBytes ?: 0L
                            LinearProgressIndicator(
                                progress = { progress.progressFraction ?: 0f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress"),
                            )
                            Text(
                                text = "${progress.percent ?: 0}% · " +
                                    "${formatUpdateBytes(progress.downloadedBytes)} из " +
                                    formatUpdateBytes(totalBytes),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Text(
                            text = "Скорость: ${formatUpdateSpeed(progress.speedBytesPerSecond)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.testTag("update_cancel_button"),
                    ) {
                        Text("Отменить загрузку")
                    }
                },
            )
        }

        is UpdateUiState.Verifying -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Проверка обновления") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "OnlyForUs · версия ${state.release.versionName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_verify_progress"),
                        )
                        Text(
                            text = "Проверка загруженного APK…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onCancelDownload) {
                        Text("Отменить")
                    }
                },
            )
        }

        is UpdateUiState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Готово к установке") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "OnlyForUs · версия ${state.release.versionName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "APK загружен и проверен. Нажмите «Установить», чтобы открыть системную установку.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = onInstall,
                        modifier = Modifier.testTag("update_install_button"),
                    ) {
                        Text("Установить")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Позже")
                    }
                },
            )
        }

        is UpdateUiState.DownloadError -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Ошибка загрузки") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "OnlyForUs · версия ${state.release.versionName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onStartDownload(state.release) },
                        modifier = Modifier.testTag("update_retry_button"),
                    ) {
                        Text("Повторить")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Позже")
                    }
                },
            )
        }

        UpdateUiState.Idle,
        UpdateUiState.Checking,
        -> Unit
    }
}

private fun formatUpdateBytes(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L)
    val megabytes = safeBytes / (1024.0 * 1024.0)
    if (safeBytes >= 1024L * 1024L) {
        return String.format(Locale.getDefault(), "%.1f МБ", megabytes)
    }
    val kilobytes = safeBytes / 1024.0
    if (safeBytes >= 1024L) {
        return String.format(Locale.getDefault(), "%.0f КБ", kilobytes)
    }
    return "$safeBytes Б"
}

private fun formatUpdateSpeed(bytesPerSecond: Double): String =
    String.format(
        Locale.getDefault(),
        "%.2f МБ/с",
        (bytesPerSecond.coerceAtLeast(0.0) / (1024.0 * 1024.0)),
    )
