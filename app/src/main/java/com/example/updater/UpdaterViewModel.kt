package com.example.updater

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

@Immutable
sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data class UpToDate(val checkedAtMs: Long = System.currentTimeMillis()) : UpdateStatus
    data class UpdateAvailable(val update: AvailableUpdate) : UpdateStatus
    data class Downloading(val update: AvailableUpdate, val progress: Float) : UpdateStatus
    data class NeedsInstallPermission(val update: AvailableUpdate, val apkPath: String) : UpdateStatus
    data class ReadyToInstall(val update: AvailableUpdate, val apkPath: String) : UpdateStatus
    data class InstallPrompted(val update: AvailableUpdate) : UpdateStatus
    data class Error(val message: String) : UpdateStatus
}

@Immutable
data class UpdaterUiState(
    val config: UpdateSourceConfig = UpdateSourceConfig(),
    val status: UpdateStatus = UpdateStatus.Idle,
    val installedVersionName: String = BuildConfig.VERSION_NAME,
    val installedVersionCode: Int = BuildConfig.VERSION_CODE,
    val bannerDismissedForVersion: String? = null,
) {
    val hasUpdateBadge: Boolean
        get() = status is UpdateStatus.UpdateAvailable ||
            status is UpdateStatus.Downloading ||
            status is UpdateStatus.NeedsInstallPermission ||
            status is UpdateStatus.ReadyToInstall
}

class UpdaterViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val store = UpdaterStore(appContext)
    private val updater = AppUpdater()

    private val _uiState = MutableStateFlow(UpdaterUiState(config = store.load()))
    val uiState: StateFlow<UpdaterUiState> = _uiState.asStateFlow()

    private var didAutoCheck = false
    private var activeJob: Job? = null
    private var pendingInstallUpdate: AvailableUpdate? = null
    private var pendingInstallApkPath: String? = null

    fun autoCheckOnceIfConfigured() {
        if (didAutoCheck) return
        didAutoCheck = true
        if (_uiState.value.config.isConfigured) {
            checkForUpdates(silentIfUpToDate = true)
        }
    }

    fun saveSourceAndCheck(repoInput: String, tokenInput: String) {
        val cleanRepo = repoInput.trim()
        val cleanToken = tokenInput.trim()
        if (!UpdateSourceConfig.REPO_REGEX.matches(cleanRepo)) {
            _uiState.update { it.copy(status = UpdateStatus.Error("Enter the GitHub repository as owner/repo.")) }
            return
        }
        val nextConfig = UpdateSourceConfig(repo = cleanRepo, token = cleanToken)
        store.save(nextConfig)
        _uiState.update {
            it.copy(
                config = nextConfig,
                bannerDismissedForVersion = null,
                status = UpdateStatus.Idle,
            )
        }
        checkForUpdates(silentIfUpToDate = false)
    }

    fun clearSource() {
        activeJob?.cancel()
        store.clear()
        pendingInstallUpdate = null
        pendingInstallApkPath = null
        _uiState.update {
            it.copy(
                config = UpdateSourceConfig(),
                status = UpdateStatus.Idle,
                bannerDismissedForVersion = null,
            )
        }
    }

    fun dismissBanner() {
        val currentVer = when (val s = _uiState.value.status) {
            is UpdateStatus.UpdateAvailable -> s.update.versionName
            is UpdateStatus.ReadyToInstall -> s.update.versionName
            is UpdateStatus.NeedsInstallPermission -> s.update.versionName
            else -> return
        }
        _uiState.update { it.copy(bannerDismissedForVersion = currentVer) }
    }

    fun checkForUpdates(silentIfUpToDate: Boolean = false) {
        val config = _uiState.value.config
        if (!config.isConfigured) {
            if (!silentIfUpToDate) {
                _uiState.update { it.copy(status = UpdateStatus.Error("Set your GitHub repository first.")) }
            }
            return
        }

        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            if (!silentIfUpToDate) {
                _uiState.update { it.copy(status = UpdateStatus.Checking) }
            }
            val result = updater.checkLatestUpdate(config)
            result.onSuccess { checkResult ->
                when (checkResult) {
                    is UpdateCheckResult.NoRelease -> {
                        _uiState.update {
                            it.copy(
                                status = if (silentIfUpToDate) UpdateStatus.Idle else UpdateStatus.Error(checkResult.reason)
                            )
                        }
                    }
                    is UpdateCheckResult.Found -> {
                        val candidate = checkResult.update
                        val isNewer = AppUpdater.isNewerVersion(
                            installedCode = BuildConfig.VERSION_CODE,
                            installedName = BuildConfig.VERSION_NAME,
                            candidate = candidate,
                        )
                        _uiState.update {
                            it.copy(
                                status = if (isNewer) {
                                    UpdateStatus.UpdateAvailable(candidate)
                                } else {
                                    UpdateStatus.UpToDate()
                                },
                                bannerDismissedForVersion = if (isNewer && it.bannerDismissedForVersion != candidate.versionName) null else it.bannerDismissedForVersion,
                            )
                        }
                    }
                }
            }.onFailure { err ->
                if (!silentIfUpToDate) {
                    _uiState.update {
                        it.copy(status = UpdateStatus.Error(err.message ?: "Could not check for updates."))
                    }
                }
            }
        }
    }

    fun downloadAndInstall(update: AvailableUpdate) {
        val config = _uiState.value.config
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update { it.copy(status = UpdateStatus.Downloading(update, 0f)) }
            val result = updater.downloadAndVerifyApk(
                context = appContext,
                config = config,
                update = update,
                onProgress = { progress ->
                    _uiState.update { it.copy(status = UpdateStatus.Downloading(update, progress)) }
                },
            )
            result.onSuccess { apkFile ->
                launchInstall(update, apkFile.absolutePath)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(status = UpdateStatus.Error(err.message ?: "Download failed."))
                }
            }
        }
    }

    fun launchInstall(update: AvailableUpdate, apkPath: String) {
        if (!AppUpdater.canInstallPackages(appContext)) {
            pendingInstallUpdate = update
            pendingInstallApkPath = apkPath
            _uiState.update { it.copy(status = UpdateStatus.NeedsInstallPermission(update, apkPath)) }
            AppUpdater.openInstallPermissionSettings(appContext)
            return
        }
        val file = File(apkPath)
        val launched = AppUpdater.launchInstallerPrompt(appContext, file)
        if (launched.isSuccess) {
            _uiState.update { it.copy(status = UpdateStatus.InstallPrompted(update)) }
        } else {
            _uiState.update {
                it.copy(status = UpdateStatus.Error(launched.exceptionOrNull()?.message ?: "Could not open installer."))
            }
        }
    }

    fun onHostResumed() {
        val update = pendingInstallUpdate ?: return
        val path = pendingInstallApkPath ?: return
        if (AppUpdater.canInstallPackages(appContext)) {
            pendingInstallUpdate = null
            pendingInstallApkPath = null
            launchInstall(update, path)
        }
    }

    override fun onCleared() {
        activeJob?.cancel()
        super.onCleared()
    }
}
