// app/src/main/java/com/dailyscore/app/data/Tutorial.kt
// 使用导引：状态机 + 导引项目判定 + tutorialDone 持久化。
package com.dailyscore.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 导引项目：itemId 以 guide: 开头，权重固定 0（不计分、不提醒、锁定后也能删）。 */
object Tutorial {
    const val PREFIX = "guide:"
    const val DONE_KEY = "ds.tutorialDone"

    val suggestedDraft = DSItemDraft(title = "背单词", kind = com.dailyscore.app.model.ItemKind.WordsTask, weight = 1.0)

    fun isTutorial(item: PlannedItemEntity): Boolean = item.itemId.startsWith(PREFIX)
}

enum class TutorialStep {
    Welcome, TapAdd, EditForm, Card, Delete, Rules, Calendar, AiPlan, Ielts
}

interface TutorialStore {
    fun isDone(): Boolean
    fun setDone(done: Boolean)
}

class PrefsTutorialStore(context: Context) : TutorialStore {
    private val prefs = context.applicationContext.getSharedPreferences("ds_prefs", Context.MODE_PRIVATE)

    override fun isDone(): Boolean = prefs.getBoolean(Tutorial.DONE_KEY, false)

    override fun setDone(done: Boolean) {
        prefs.edit().putBoolean(Tutorial.DONE_KEY, done).apply()
    }
}

/** 纯状态机，可在 JVM 测试里用内存 TutorialStore 跑。 */
class TutorialController(private val store: TutorialStore) {
    private val _step = MutableStateFlow(TutorialStep.Welcome)
    val step: StateFlow<TutorialStep> = _step

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active

    val isDone: Boolean get() = store.isDone()

    /** 首次启动 / 旧用户：完成过就不再出现。 */
    fun startIfNeeded(): Boolean {
        if (isDone || _active.value) return false
        _step.value = TutorialStep.Welcome
        _active.value = true
        return true
    }

    fun restart() {
        store.setDone(false)
        _step.value = TutorialStep.Welcome
        _active.value = true
    }

    fun welcomeAcknowledged() {
        if (_active.value && _step.value == TutorialStep.Welcome) _step.value = TutorialStep.TapAdd
    }

    fun tapAdd() {
        if (_active.value && _step.value == TutorialStep.TapAdd) _step.value = TutorialStep.EditForm
    }

    fun formSaved() {
        if (_active.value && _step.value == TutorialStep.EditForm) _step.value = TutorialStep.Card
    }

    fun formCancelled() {
        if (_active.value && _step.value == TutorialStep.EditForm) _step.value = TutorialStep.TapAdd
    }

    fun cardAcknowledged() {
        if (_active.value && _step.value == TutorialStep.Card) _step.value = TutorialStep.Delete
    }

    fun didDeleteGuideItem() {
        if (_active.value && _step.value == TutorialStep.Delete) _step.value = TutorialStep.Rules
    }

    /** 各「下一步」说明页推进：Card → Delete，Rules → Calendar → AiPlan → (Ielts?) → 完成。 */
    fun next(hasIelts: Boolean = false) {
        if (!_active.value) return
        when (_step.value) {
            TutorialStep.Card -> _step.value = TutorialStep.Delete
            TutorialStep.Rules -> _step.value = TutorialStep.Calendar
            TutorialStep.Calendar -> _step.value = TutorialStep.AiPlan
            TutorialStep.AiPlan -> if (hasIelts) _step.value = TutorialStep.Ielts else finish()
            TutorialStep.Ielts -> finish()
            else -> Unit
        }
    }

    fun finish() {
        store.setDone(true)
        _active.value = false
    }

    fun skip(cleanup: () -> Int = { 0 }) {
        cleanup()
        store.setDone(true)
        _active.value = false
    }

    /** App 启动时调用：导引没在进行就清掉残留。 */
    fun cleanupOnLaunch(cleanup: () -> Int = { 0 }) {
        if (!_active.value) cleanup()
    }
}
