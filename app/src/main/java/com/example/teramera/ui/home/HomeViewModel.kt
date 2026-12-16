package com.example.teramera.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.teramera.BuildConfig
import com.example.teramera.core.auth.AuthRepository
import com.example.teramera.core.network.TokenStore
import com.example.teramera.core.stats.MonthSpend
import com.example.teramera.core.stats.SpendStore
import com.example.teramera.core.update.AppUpdateManager
import com.example.teramera.core.update.UpdateInfo
import com.example.teramera.data.repository.BalanceEntry
import com.example.teramera.data.repository.HomeData
import com.example.teramera.data.repository.HomeRepository
import com.example.teramera.data.sync.SyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val friends: List<BalanceEntry> = emptyList(),
    val groups: List<BalanceEntry> = emptyList(),
    val selfName: String = "",
    val selfUpiId: String = "",
    val selfPhotoUrl: String? = null,
    val selfSpentMinor: Long = 0,
    val selfExpenseCount: Int = 0,
    val thisMonthSpentMinor: Long = 0,
    val thisMonthExpenseCount: Int = 0,
    val lastMonthSpentMinor: Long = 0,
    val spendMonths: List<MonthSpend> = emptyList(),
    val profileSaved: Boolean = false,
    val lastSyncAt: Long? = null,
) {
    val owedToYouMinor: Long = friends.filter { it.amountMinor > 0 }.sumOf { it.amountMinor }
    val youOweMinor: Long = -friends.filter { it.amountMinor < 0 }.sumOf { it.amountMinor }
    val netMinor: Long = friends.sumOf { it.amountMinor }
}

/** Result of the "check for updates" button in the version dialog. */
data class UpdateCheck(
    val status: Status = Status.Idle,
    val available: UpdateInfo? = null,
) {
    enum class Status { Idle, Checking, UpToDate, Available }
}

/** State of the in-app "delete my account" request. */
data class AccountDeletionState(
    val busy: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: HomeRepository,
    private val syncRepository: SyncRepository,
    private val updateManager: AppUpdateManager,
    private val tokenStore: TokenStore,
    private val spendStore: SpendStore,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val profileStatus = MutableStateFlow(false)

    private val _updateCheck = MutableStateFlow(UpdateCheck())
    val updateCheck: StateFlow<UpdateCheck> = _updateCheck

    /** Version shown in the dialog; the slug comes from the build itself, not the server. */
    val versionName: String = BuildConfig.VERSION_NAME
    val versionCode: Int = BuildConfig.VERSION_CODE

    /** Manual check — the app also checks silently on launch (see SessionViewModel). */
    fun checkForUpdates() {
        if (_updateCheck.value.status == UpdateCheck.Status.Checking) return
        viewModelScope.launch {
            _updateCheck.value = UpdateCheck(UpdateCheck.Status.Checking)
            val info = updateManager.checkForUpdate(BuildConfig.VERSION_CODE)
            _updateCheck.value = if (info == null) {
                UpdateCheck(UpdateCheck.Status.UpToDate)
            } else {
                UpdateCheck(UpdateCheck.Status.Available, info)
            }
        }
    }

    /**
     * Opens the APK download in the browser. teramera no longer installs updates
     * itself — that needed REQUEST_INSTALL_PACKAGES, which store review rejects.
     */
    fun installUpdate(info: UpdateInfo) = updateManager.openDownloadPage(info.apkUrl)

    // ---- delete account (store requirement: an in-app path to erase your data) ----

    private val _accountDeletion = MutableStateFlow(AccountDeletionState())
    val accountDeletion: StateFlow<AccountDeletionState> = _accountDeletion

    /**
     * Deletes the account server-side (anonymises the profile, revokes every
     * session, drops the device token) and wipes the local caches. Clearing the
     * token store flips [AuthRepository.session] to SignedOut, so the app returns
     * to the login screen on its own.
     */
    fun deleteAccount() {
        if (_accountDeletion.value.busy) return
        viewModelScope.launch {
            _accountDeletion.value = AccountDeletionState(busy = true)
            authRepository.deleteAccount().fold(
                onSuccess = { _accountDeletion.value = AccountDeletionState() },
                onFailure = { error ->
                    _accountDeletion.value = AccountDeletionState(
                        error = error.message ?: "Couldn't delete your account. Try again.",
                    )
                },
            )
        }
    }

    /** The user backed out of the confirmation. */
    fun clearAccountDeletionError() {
        _accountDeletion.value = _accountDeletion.value.copy(error = null)
    }

    fun resetUpdateCheck() {
        _updateCheck.value = UpdateCheck()
    }

    val uiState: StateFlow<HomeUiState> =
        combine(
            combine(
                repository.homeData(),
                repository.syncedHomeData(),
                repository.selfUser(),
                profileStatus,
                syncRepository.lastSyncAt,
            ) { local, synced, self, _, syncedAt ->
                from(synced ?: local).copy(
                    selfName = self?.name?.ifEmpty { "You" } ?: "You",
                    selfUpiId = self?.upiId.orEmpty(),
                    lastSyncAt = syncedAt,
                )
            },
            tokenStore.avatarUrl,
            tokenStore.stats,
            spendStore.snapshot,
        ) { state, avatarUrl, stats, spend ->
            state.copy(
                selfPhotoUrl = avatarUrl,
                selfSpentMinor = spend?.totalSpentMinor ?: stats?.totalSpentMinor ?: 0L,
                selfExpenseCount = spend?.totalExpenseCount ?: stats?.expenseCount ?: 0,
                thisMonthSpentMinor = spend?.thisMonthSpentMinor ?: 0L,
                thisMonthExpenseCount = spend?.thisMonthExpenseCount ?: 0,
                lastMonthSpentMinor = spend?.lastMonthSpentMinor ?: 0L,
                spendMonths = spend?.months ?: emptyList(),
            )
        }
            .flowOn(kotlinx.coroutines.Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun saveProfile(name: String, upiId: String) {
        viewModelScope.launch {
            when (syncRepository.updateProfile(name = name.trim().ifEmpty { null }, upiId = upiId.trim().ifEmpty { null })) {
                is SyncRepository.Result.Success -> {
                    profileStatus.value = !profileStatus.value
                }
                else -> Unit
            }
        }
    }

    private fun from(data: HomeData) = HomeUiState(friends = data.friends, groups = data.groups)
}
