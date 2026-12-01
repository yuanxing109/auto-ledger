package com.eta.autoledger.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.eta.autoledger.data.LedgerDatabase
import com.eta.autoledger.data.RuleEngine
import com.eta.autoledger.data.RuleEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

sealed interface RuleMutationEvent {
    data class Saved(val ruleName: String, val editorSessionId: String) : RuleMutationEvent
    data class Deleted(val ruleName: String, val editorSessionId: String) : RuleMutationEvent
    data class Toggled(val ruleName: String, val enabled: Boolean) : RuleMutationEvent
    data class Failed(val message: String, val editorSessionId: String?) : RuleMutationEvent
}

/** 规则写操作放在 ViewModel，旋转屏幕或 Activity 重建不会取消已经开始的 Room 事务。 */
class RuleManageViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {

    private val dao = LedgerDatabase.get(application).ruleDao()
    private val restoredEvent = restorePendingEvent(savedStateHandle)
    private val mutationActive = AtomicBoolean(restoredEvent != null)
    private val busyState = MutableStateFlow(restoredEvent != null)
    private val eventState = MutableStateFlow(restoredEvent)

    val busy = busyState.asStateFlow()
    val event = eventState.asStateFlow()

    fun save(rule: RuleEntity, editorSessionId: String): Boolean =
        mutate(RuleMutationEvent.Saved(rule.name, editorSessionId)) {
            dao.upsert(rule)
        }

    fun delete(rule: RuleEntity, editorSessionId: String): Boolean =
        mutate(RuleMutationEvent.Deleted(rule.name, editorSessionId)) {
            check(dao.deleteUserRule(rule.id) > 0) { "系统规则不可删除" }
        }

    fun toggle(rule: RuleEntity, enabled: Boolean): Boolean {
        val updated = rule.copy(enabled = enabled, updatedAt = System.currentTimeMillis())
        return mutate(RuleMutationEvent.Toggled(rule.name, enabled)) {
            dao.upsert(updated)
        }
    }

    /** UI 完成对应事件处理后清除可重放状态并释放串行锁。 */
    fun acknowledge() {
        eventState.value = null
        clearPendingEvent(savedStateHandle)
        busyState.value = false
        mutationActive.set(false)
    }

    private fun mutate(successEvent: RuleMutationEvent, block: suspend () -> Unit): Boolean {
        if (!mutationActive.compareAndSet(false, true)) return false
        busyState.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                RuleEngine.invalidate()
                publish(successEvent)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                val sessionId = when (successEvent) {
                    is RuleMutationEvent.Saved -> successEvent.editorSessionId
                    is RuleMutationEvent.Deleted -> successEvent.editorSessionId
                    else -> null
                }
                publish(RuleMutationEvent.Failed(error.message ?: "规则保存失败", sessionId))
            }
        }
        return true
    }

    private fun publish(result: RuleMutationEvent) {
        persistPendingEvent(savedStateHandle, result)
        eventState.value = result
    }

    private companion object {
        private const val KEY_KIND = "rule_mutation_kind"
        private const val KEY_RULE_NAME = "rule_mutation_rule_name"
        private const val KEY_SESSION = "rule_mutation_session"
        private const val KEY_ENABLED = "rule_mutation_enabled"
        private const val KEY_MESSAGE = "rule_mutation_message"

        private const val KIND_SAVED = "saved"
        private const val KIND_DELETED = "deleted"
        private const val KIND_TOGGLED = "toggled"
        private const val KIND_FAILED = "failed"

        private fun persistPendingEvent(handle: SavedStateHandle, event: RuleMutationEvent) {
            when (event) {
                is RuleMutationEvent.Saved -> {
                    handle[KEY_KIND] = KIND_SAVED
                    handle[KEY_RULE_NAME] = event.ruleName
                    handle[KEY_SESSION] = event.editorSessionId
                }
                is RuleMutationEvent.Deleted -> {
                    handle[KEY_KIND] = KIND_DELETED
                    handle[KEY_RULE_NAME] = event.ruleName
                    handle[KEY_SESSION] = event.editorSessionId
                }
                is RuleMutationEvent.Toggled -> {
                    handle[KEY_KIND] = KIND_TOGGLED
                    handle[KEY_RULE_NAME] = event.ruleName
                    handle[KEY_ENABLED] = event.enabled
                }
                is RuleMutationEvent.Failed -> {
                    handle[KEY_KIND] = KIND_FAILED
                    handle[KEY_MESSAGE] = event.message
                    handle[KEY_SESSION] = event.editorSessionId
                }
            }
        }

        private fun restorePendingEvent(handle: SavedStateHandle): RuleMutationEvent? {
            val name = handle.get<String>(KEY_RULE_NAME).orEmpty()
            val session = handle.get<String>(KEY_SESSION)
            return when (handle.get<String>(KEY_KIND)) {
                KIND_SAVED -> session?.let { RuleMutationEvent.Saved(name, it) }
                KIND_DELETED -> session?.let { RuleMutationEvent.Deleted(name, it) }
                KIND_TOGGLED -> RuleMutationEvent.Toggled(
                    ruleName = name,
                    enabled = handle.get<Boolean>(KEY_ENABLED) == true,
                )
                KIND_FAILED -> RuleMutationEvent.Failed(
                    message = handle.get<String>(KEY_MESSAGE).orEmpty().ifBlank { "规则操作失败" },
                    editorSessionId = session,
                )
                else -> null
            }
        }

        private fun clearPendingEvent(handle: SavedStateHandle) {
            handle.remove<String>(KEY_KIND)
            handle.remove<String>(KEY_RULE_NAME)
            handle.remove<String>(KEY_SESSION)
            handle.remove<Boolean>(KEY_ENABLED)
            handle.remove<String>(KEY_MESSAGE)
        }
    }
}
