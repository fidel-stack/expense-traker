package com.xyrospace.expensetracker.ui.settings

import android.app.Activity
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.preferences.SmsPreferencesRepository
import com.xyrospace.expensetracker.data.preferences.SmsPreferencesState
import com.xyrospace.expensetracker.data.preferences.SmsSenderAddResult
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordRepository
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordResult
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.data.repository.RecipientRuleRepository
import com.xyrospace.expensetracker.data.repository.RecipientRuleResult
import com.xyrospace.expensetracker.notifications.CategoryNotifier
import com.xyrospace.expensetracker.sms.AllowedSender
import com.xyrospace.expensetracker.sms.SmsPermissionManager
import com.xyrospace.expensetracker.sms.SmsPermissionStatus
import com.xyrospace.expensetracker.sms.SmsSenderId
import com.xyrospace.expensetracker.sms.SmsSenderValidationError
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddSenderDialogState(
    val input: String = "",
    val errorMessage: String? = null,
)

data class AddKeywordDialogState(
    val input: String = "",
    val errorMessage: String? = null,
)

/** Adds a rule when [ruleId] is null, otherwise edits that rule. */
data class RuleDialogState(
    val ruleId: Long? = null,
    val recipientName: String = "",
    val category: String? = null,
    /** Its transactions are transfers, filed under `Self transfer` unless another is chosen. */
    val isOwnAccount: Boolean = false,
    val errorMessage: String? = null,
)

data class SettingsUiState(
    val isLoading: Boolean = true,
    val monitoringPreferenceEnabled: Boolean = false,
    val permissionStatus: SmsPermissionStatus = SmsPermissionStatus.NOT_GRANTED,
    val permissionRequested: Boolean = false,
    val allowedSenders: List<AllowedSender> = emptyList(),
    val showPrivacyDisclosure: Boolean = false,
    val showPermissionBlockedDialog: Boolean = false,
    val showRemovalPendingDialog: Boolean = false,
    /** Whether this Android version lets the app give the SMS permission back by itself. */
    val appCanRemoveAccess: Boolean = false,
    val addSenderDialog: AddSenderDialogState? = null,
    val senderPendingRemoval: AllowedSender? = null,
    /** Merchant keywords that categorise a payment as `Subscriptions`. */
    val subscriptionKeywords: List<String> = emptyList(),
    val addKeywordDialog: AddKeywordDialogState? = null,
    val keywordPendingRemoval: String? = null,
    val recipientRules: List<RecipientRuleEntity> = emptyList(),
    /** Categories a rule can assign. `Uncategorized` is left out because it decides nothing. */
    val ruleCategories: List<CategoryEntity> = emptyList(),
    val ruleDialog: RuleDialogState? = null,
    val rulePendingRemoval: RecipientRuleEntity? = null,
    /** Whether Android lets the app ask for a category with a notification. */
    val remindersEnabled: Boolean = false,
    val errorMessage: String? = null,
) {
    /**
     * Effective tracking state: the persisted opt-in never substitutes for the live Android
     * permission, so a revoked permission turns tracking off in the UI and in the receiver.
     */
    val isMonitoringActive: Boolean
        get() = monitoringPreferenceEnabled && permissionStatus == SmsPermissionStatus.GRANTED

    val permissionStatusLabel: String
        get() = when (permissionStatus) {
            SmsPermissionStatus.GRANTED -> "Granted"
            SmsPermissionStatus.REMOVAL_PENDING -> "Being removed"
            SmsPermissionStatus.NOT_GRANTED -> "Not granted"
            SmsPermissionStatus.DENIED_PERMANENTLY -> "Blocked by Android"
            SmsPermissionStatus.RESTRICTED -> "Restricted"
        }

    /** The permission is still held although tracking, its only use, is off. */
    private val holdsUnusedAccess: Boolean
        get() = permissionStatus == SmsPermissionStatus.GRANTED && !monitoringPreferenceEnabled

    val canRemoveSmsAccess: Boolean
        get() = holdsUnusedAccess && appCanRemoveAccess

    val canOpenAppSettings: Boolean
        get() = permissionStatus == SmsPermissionStatus.NOT_GRANTED ||
            permissionStatus == SmsPermissionStatus.DENIED_PERMANENTLY ||
            permissionStatus == SmsPermissionStatus.RESTRICTED ||
            (holdsUnusedAccess && !appCanRemoveAccess)
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesRepository: SmsPreferencesRepository,
    private val permissionManager: SmsPermissionManager,
    private val subscriptionKeywords: SubscriptionKeywordRepository,
    private val recipientRules: RecipientRuleRepository,
    categoryRepository: CategoryRepository,
    private val categoryNotifier: CategoryNotifier,
) : ViewModel() {

    private data class DialogState(
        val showPrivacyDisclosure: Boolean = false,
        val showPermissionBlocked: Boolean = false,
        val showRemovalPending: Boolean = false,
        val addSender: AddSenderDialogState? = null,
        val pendingRemoval: AllowedSender? = null,
        val addKeyword: AddKeywordDialogState? = null,
        val pendingKeywordRemoval: String? = null,
        val rule: RuleDialogState? = null,
        val pendingRuleRemoval: RecipientRuleEntity? = null,
    )

    private data class Categorization(
        val keywords: List<String>,
        val rules: List<RecipientRuleEntity>,
        val categories: List<CategoryEntity>,
    )

    private val permissionStatus = MutableStateFlow(SmsPermissionStatus.NOT_GRANTED)

    /** The last status read from Android; null until it has been read once. */
    private var lastReadStatus: SmsPermissionStatus? = null
    private val remindersEnabled = MutableStateFlow(categoryNotifier.isEnabled())
    private val dialogs = MutableStateFlow(DialogState())
    private val errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesRepository.state,
        combine(permissionStatus, remindersEnabled, ::Pair),
        combine(
            subscriptionKeywords.keywords,
            recipientRules.observeAll(),
            categoryRepository.observeAll(),
            ::Categorization,
        ),
        dialogs,
        errorMessage,
    ) { preferences, (status, reminders), categorization, dialog, error ->
        SettingsUiState(
            isLoading = false,
            monitoringPreferenceEnabled = preferences.monitoringEnabled,
            permissionStatus = status,
            permissionRequested = preferences.permissionRequested,
            allowedSenders = preferences.allowedSenders,
            showPrivacyDisclosure = dialog.showPrivacyDisclosure,
            showPermissionBlockedDialog = dialog.showPermissionBlocked,
            showRemovalPendingDialog = dialog.showRemovalPending,
            appCanRemoveAccess = permissionManager.canRemoveAccess,
            addSenderDialog = dialog.addSender,
            senderPendingRemoval = dialog.pendingRemoval,
            subscriptionKeywords = categorization.keywords,
            addKeywordDialog = dialog.addKeyword,
            keywordPendingRemoval = dialog.pendingKeywordRemoval,
            recipientRules = categorization.rules,
            ruleCategories = categorization.categories
                .filterNot { it.name == MerchantCategoryResolver.UNCATEGORIZED },
            ruleDialog = dialog.rule,
            rulePendingRemoval = dialog.pendingRuleRemoval,
            remindersEnabled = reminders,
            errorMessage = error,
        )
    }.catch { error ->
        if (error is CancellationException) throw error
        emit(SettingsUiState(isLoading = false, errorMessage = "Couldn't load SMS settings."))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    init {
        refreshPermissionStatus(activity = null)
    }

    /** Re-reads Android's permission state; called on resume so Settings changes are reflected. */
    fun refreshPermissionStatus(activity: Activity?) {
        viewModelScope.launch {
            val preferences = try {
                preferencesRepository.state.first()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                SmsPreferencesState()
            }
            val status = permissionManager.status(activity, preferences.permissionRequested)
            val justGranted = status == SmsPermissionStatus.GRANTED &&
                lastReadStatus.let { it != null && it != SmsPermissionStatus.GRANTED }
            lastReadStatus = status
            permissionStatus.value = status
            // Allowed in Android's settings without ever choosing tracking here: ask, because a
            // granted permission alone records nothing.
            if (justGranted && !preferences.monitoringEnabled) {
                dialogs.update { it.copy(showPrivacyDisclosure = true) }
            }
        }
    }

    /** Android owns this setting, so it is re-read whenever the user could have changed it. */
    fun refreshReminders() {
        remindersEnabled.value = categoryNotifier.isEnabled()
    }

    fun needsNotificationPermission(): Boolean = categoryNotifier.needsPermission()

    fun notificationSettingsIntent(): Intent = categoryNotifier.settingsIntent()

    fun onMonitoringToggled(requested: Boolean) {
        if (!requested) {
            turnOffMonitoring()
            return
        }
        when (uiState.value.permissionStatus) {
            SmsPermissionStatus.GRANTED -> setMonitoringPreference(true)
            SmsPermissionStatus.NOT_GRANTED -> dialogs.update { it.copy(showPrivacyDisclosure = true) }
            SmsPermissionStatus.REMOVAL_PENDING -> dialogs.update { it.copy(showRemovalPending = true) }
            // The system will not show a dialog again; point the user at app settings instead.
            SmsPermissionStatus.DENIED_PERMANENTLY,
            SmsPermissionStatus.RESTRICTED,
            -> {
                setMonitoringPreference(true)
                dialogs.update { it.copy(showPermissionBlocked = true) }
            }
        }
    }

    /**
     * Tracking is switched on here rather than when Android's dialog says yes. Android 15 refuses
     * that dialog for an app installed from a file, and the permission is then given in Android's
     * settings, which reports nothing back. Until it is granted, no message is received or read.
     */
    fun onPrivacyDisclosureAccepted() {
        dialogs.update { it.copy(showPrivacyDisclosure = false) }
        viewModelScope.launch {
            try {
                preferencesRepository.markPermissionRequested()
                preferencesRepository.setMonitoringEnabled(true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                errorMessage.value = "Couldn't update SMS settings. Please try again."
            }
        }
    }

    fun dismissPrivacyDisclosure() {
        dialogs.update { it.copy(showPrivacyDisclosure = false) }
    }

    fun onPermissionResult(granted: Boolean, activity: Activity?) {
        viewModelScope.launch {
            try {
                preferencesRepository.markPermissionRequested()
                if (granted) preferencesRepository.setMonitoringEnabled(true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                errorMessage.value = "Couldn't update SMS tracking. Please try again."
            }
            val status = permissionManager.status(activity, requestAttempted = true)
            permissionStatus.value = status
            // Android only says no. This explains where the permission can still be given.
            if (status == SmsPermissionStatus.DENIED_PERMANENTLY) {
                dialogs.update { it.copy(showPermissionBlocked = true) }
            }
        }
    }

    fun dismissPermissionBlockedDialog() {
        dialogs.update { it.copy(showPermissionBlocked = false) }
    }

    fun dismissRemovalPendingDialog() {
        dialogs.update { it.copy(showRemovalPending = false) }
    }

    fun appSettingsIntent(): Intent = permissionManager.appSettingsIntent()

    fun onAddSenderClick() {
        dialogs.update { it.copy(addSender = AddSenderDialogState()) }
    }

    fun onAddSenderInputChange(input: String) {
        dialogs.update { current ->
            val dialog = current.addSender ?: return@update current
            current.copy(addSender = dialog.copy(input = input, errorMessage = null))
        }
    }

    fun dismissAddSenderDialog() {
        dialogs.update { it.copy(addSender = null) }
    }

    fun confirmAddSender() {
        val input = dialogs.value.addSender?.input ?: return
        viewModelScope.launch {
            try {
                when (val result = preferencesRepository.addSender(input)) {
                    SmsSenderAddResult.Added -> dialogs.update { it.copy(addSender = null) }
                    SmsSenderAddResult.Duplicate -> dialogs.update { current ->
                        current.copy(
                            addSender = current.addSender?.copy(
                                errorMessage = "This sender is already allowed.",
                            ),
                        )
                    }
                    is SmsSenderAddResult.Rejected -> dialogs.update { current ->
                        current.copy(
                            addSender = current.addSender?.copy(
                                errorMessage = result.reason.userMessage(),
                            ),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                dialogs.update { current ->
                    current.copy(
                        addSender = current.addSender?.copy(
                            errorMessage = "Couldn't save this sender. Please try again.",
                        ),
                    )
                }
            }
        }
    }

    fun onRemoveSenderClick(sender: AllowedSender) {
        dialogs.update { it.copy(pendingRemoval = sender) }
    }

    fun dismissRemoveSenderDialog() {
        dialogs.update { it.copy(pendingRemoval = null) }
    }

    fun confirmRemoveSender() {
        val sender = dialogs.value.pendingRemoval ?: return
        viewModelScope.launch {
            try {
                preferencesRepository.removeSender(sender.senderId)
                dialogs.update { it.copy(pendingRemoval = null) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                dialogs.update { it.copy(pendingRemoval = null) }
                errorMessage.value = "Couldn't remove this sender. Please try again."
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Subscription keywords
    // ---------------------------------------------------------------------------------------------

    fun onAddKeywordClick() {
        dialogs.update { it.copy(addKeyword = AddKeywordDialogState()) }
    }

    fun onAddKeywordInputChange(input: String) {
        dialogs.update { current ->
            val dialog = current.addKeyword ?: return@update current
            current.copy(addKeyword = dialog.copy(input = input, errorMessage = null))
        }
    }

    fun dismissAddKeywordDialog() {
        dialogs.update { it.copy(addKeyword = null) }
    }

    fun confirmAddKeyword() {
        val input = dialogs.value.addKeyword?.input ?: return
        viewModelScope.launch {
            try {
                when (subscriptionKeywords.addKeyword(input)) {
                    SubscriptionKeywordResult.Added ->
                        dialogs.update { it.copy(addKeyword = null) }
                    SubscriptionKeywordResult.Duplicate -> dialogs.update { current ->
                        current.copy(
                            addKeyword = current.addKeyword?.copy(
                                errorMessage = "This keyword is already in the list.",
                            ),
                        )
                    }
                    SubscriptionKeywordResult.Rejected -> dialogs.update { current ->
                        current.copy(
                            addKeyword = current.addKeyword?.copy(
                                errorMessage = "Enter a keyword of 1–40 letters or numbers.",
                            ),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                dialogs.update { current ->
                    current.copy(
                        addKeyword = current.addKeyword?.copy(
                            errorMessage = "Couldn't save this keyword. Please try again.",
                        ),
                    )
                }
            }
        }
    }

    fun onRemoveKeywordClick(keyword: String) {
        dialogs.update { it.copy(pendingKeywordRemoval = keyword) }
    }

    fun dismissRemoveKeywordDialog() {
        dialogs.update { it.copy(pendingKeywordRemoval = null) }
    }

    fun confirmRemoveKeyword() {
        val keyword = dialogs.value.pendingKeywordRemoval ?: return
        viewModelScope.launch {
            try {
                subscriptionKeywords.removeKeyword(keyword)
                dialogs.update { it.copy(pendingKeywordRemoval = null) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                dialogs.update { it.copy(pendingKeywordRemoval = null) }
                errorMessage.value = "Couldn't remove this keyword. Please try again."
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Recipient rules
    // ---------------------------------------------------------------------------------------------

    fun onAddRuleClick() {
        dialogs.update { it.copy(rule = RuleDialogState()) }
    }

    fun onEditRuleClick(rule: RecipientRuleEntity) {
        dialogs.update {
            it.copy(
                rule = RuleDialogState(
                    ruleId = rule.id,
                    recipientName = rule.recipientName,
                    category = rule.category
                        .takeUnless { name -> name == MerchantCategoryResolver.UNCATEGORIZED },
                    isOwnAccount = rule.isOwnAccount,
                ),
            )
        }
    }

    fun onRuleNameChange(name: String) {
        dialogs.update { it.copy(rule = it.rule?.copy(recipientName = name, errorMessage = null)) }
    }

    fun onRuleCategoryChange(category: String) {
        dialogs.update {
            it.copy(
                rule = it.rule?.copy(
                    category = category,
                    isOwnAccount = it.rule.isOwnAccount ||
                        category == MerchantCategoryResolver.SELF_TRANSFER,
                    errorMessage = null,
                ),
            )
        }
    }

    fun onRuleOwnAccountChange(isOwnAccount: Boolean) {
        dialogs.update {
            val selfTransfer = MerchantCategoryResolver.SELF_TRANSFER
            val category = it.rule?.category
            it.copy(
                rule = it.rule?.copy(
                    isOwnAccount = isOwnAccount,
                    category = if (isOwnAccount) {
                        category ?: selfTransfer
                    } else {
                        category.takeUnless { name -> name == selfTransfer }
                    },
                    errorMessage = null,
                ),
            )
        }
    }

    fun dismissRuleDialog() {
        dialogs.update { it.copy(rule = null) }
    }

    fun confirmRule() {
        val dialog = dialogs.value.rule ?: return
        val category = dialog.category
        if (category == null) {
            showRuleError("Choose a category.")
            return
        }
        viewModelScope.launch {
            try {
                val result = recipientRules.save(
                    id = dialog.ruleId,
                    recipientName = dialog.recipientName,
                    category = category,
                    isOwnAccount = dialog.isOwnAccount,
                )
                when (result) {
                    RecipientRuleResult.SAVED -> dismissRuleDialog()
                    RecipientRuleResult.DUPLICATE ->
                        showRuleError("Another rule already covers this name. Edit that one instead.")
                    RecipientRuleResult.INVALID_NAME -> showRuleError(
                        "Enter a name of 1–${RecipientRuleRepository.MAX_NAME_LENGTH} characters.",
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showRuleError("Couldn't save this rule. Please try again.")
            }
        }
    }

    private fun showRuleError(message: String) {
        dialogs.update { it.copy(rule = it.rule?.copy(errorMessage = message)) }
    }

    fun onRemoveRuleClick(rule: RecipientRuleEntity) {
        dialogs.update { it.copy(pendingRuleRemoval = rule) }
    }

    fun dismissRemoveRuleDialog() {
        dialogs.update { it.copy(pendingRuleRemoval = null) }
    }

    fun confirmRemoveRule() {
        val rule = dialogs.value.pendingRuleRemoval ?: return
        viewModelScope.launch {
            try {
                recipientRules.delete(rule.id)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                errorMessage.value = "Couldn't remove this rule. Please try again."
            }
            dismissRemoveRuleDialog()
        }
    }

    /** Stops tracking at once, then gives the permission back, because nothing else needs it. */
    private fun turnOffMonitoring() {
        viewModelScope.launch {
            try {
                preferencesRepository.setMonitoringEnabled(false)
                if (permissionManager.removeAccess()) {
                    permissionStatus.value = SmsPermissionStatus.REMOVAL_PENDING
                    preferencesRepository.forgetPermissionRequest()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                errorMessage.value = "Couldn't update SMS tracking. Please try again."
            }
        }
    }

    private fun setMonitoringPreference(enabled: Boolean) {
        viewModelScope.launch {
            try {
                preferencesRepository.setMonitoringEnabled(enabled)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                errorMessage.value = "Couldn't update SMS tracking. Please try again."
            }
        }
    }
}

private fun SmsSenderValidationError.userMessage(): String = when (this) {
    SmsSenderValidationError.EMPTY -> "Enter a sender ID."
    SmsSenderValidationError.TOO_LONG ->
        "Sender IDs can be at most ${SmsSenderId.MAX_LENGTH} characters."
    SmsSenderValidationError.WILDCARD_PATTERN ->
        "Wildcards aren't allowed. Enter the exact sender ID."
    SmsSenderValidationError.INVALID_CHARACTERS ->
        "Use letters, numbers, spaces, or - _ . & + ' / only."
}
