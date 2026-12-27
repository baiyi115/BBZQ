package io.github.bbzq.feats.hook.player

import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object QualityRangePolicy {
    fun matchesUpdate(method: Method): Boolean {
        val types = method.parameterTypes
        return Modifier.isStatic(method.modifiers) && method.returnType == Void.TYPE && types.size == 11 &&
            types[0] == Boolean::class.javaPrimitiveType &&
            types[1].name == "kotlinx.coroutines.flow.MutableStateFlow" && types[2] == types[1] &&
            types[3].name == "kotlin.jvm.internal.Ref\$BooleanRef" &&
            types[4].name == "kotlin.jvm.internal.Ref\$ObjectRef" &&
            types[5].name.isTheseusUnitedPackage("player.mediaplay.") &&
            types[6].name.isTheseusUnitedPackage("page.playingarea.") &&
            types[7].name.isTheseusUnitedPackage("page.screenstate.") &&
            types[8] == Float::class.javaPrimitiveType &&
            types[9] == Boolean::class.javaPrimitiveType && types[10] == types[9]
    }

    private fun String.isTheseusUnitedPackage(subpackagePrefix: String): Boolean =
        startsWith("com.bilibili.ship.theseus.united.$subpackagePrefix") ||
            startsWith("com.bilibili.ship.theseus2.united.$subpackagePrefix")

    const val QUALITY_DEFAULT = 0
    const val QUALITY_FOLLOW_FULLSCREEN = 1

    fun resolveEffectiveHalfQn(halfQn: Int, fullQn: Int): Int = when {
        halfQn == QUALITY_FOLLOW_FULLSCREEN -> if (fullQn > QUALITY_FOLLOW_FULLSCREEN) fullQn else QUALITY_DEFAULT
        halfQn > QUALITY_FOLLOW_FULLSCREEN -> halfQn
        else -> QUALITY_DEFAULT
    }

    fun resolveTargetQn(fullScreen: Boolean, halfQn: Int, fullQn: Int): Int =
        if (fullScreen) {
            if (fullQn > QUALITY_FOLLOW_FULLSCREEN) fullQn else QUALITY_DEFAULT
        } else {
            resolveEffectiveHalfQn(halfQn, fullQn)
        }

    fun resolveSettingMaxQnOverride(key: String?, halfQn: Int, fullQn: Int): Int = when (key) {
        MAX_QN_FULL_KEY -> if (fullQn > QUALITY_FOLLOW_FULLSCREEN) fullQn else QUALITY_DEFAULT
        MAX_QN_SMALL_KEY -> resolveEffectiveHalfQn(halfQn, fullQn)
        else -> QUALITY_DEFAULT
    }

    fun overrideRanges(halfFlow: Any, autoFlow: Any, fullScreen: Boolean, halfQn: Int, fullQn: Int): Int {
        val target = resolveTargetQn(fullScreen, halfQn, fullQn)
        if (target <= QUALITY_FOLLOW_FULLSCREEN) return 0
        val flows = if (fullScreen || halfFlow === autoFlow) listOf(autoFlow) else listOf(halfFlow, autoFlow)
        val updates = flows.map { flow ->
            val getter = flow.javaClass.getMethod("getValue").apply { isAccessible = true }
            val setter = flow.javaClass.getMethod("setValue", Any::class.java).apply { isAccessible = true }
            val original = getter.invoke(flow) ?: return 0
            val range = fixedRange(original, target) ?: return 0
            Triple(flow, setter, original to range)
        }
        return try {
            updates.count { (flow, setter, values) ->
                if (values.first == values.second) false else {
                    setter.invoke(flow, values.second)
                    true
                }
            }
        } catch (failure: Throwable) {
            updates.forEach { (flow, setter, values) -> val _ = runCatching { setter.invoke(flow, values.first) } }
            throw failure
        }
    }

    /**
     * theseus2 (9.20+) 的 QualityStrategyService 依「播放器尺寸 / 螢幕尺寸」計算自動畫質範圍，
     * 半屏時上限偏低，範圍為空時更直接退回 80 (1080P)，導致半屏無法使用 4K/60 幀 (#84)。
     * 在範圍更新後，把服務內所有存放 ClosedRange 的 MutableState 改寫為固定畫質。
     */
    fun overrideStrategyStates(service: Any, qn: Int): Int {
        if (qn <= QUALITY_FOLLOW_FULLSCREEN) return 0
        var updated = 0
        var type: Class<*>? = service.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (Modifier.isStatic(field.modifiers) || field.type.name != MUTABLE_STATE) continue
                field.isAccessible = true
                val state = field.get(service) ?: continue
                val getter = state.javaClass.getMethod("getValue").apply { isAccessible = true }
                val value = getter.invoke(state) ?: continue
                if (!CLOSED_RANGE.isAssignableFrom(value.javaClass)) continue
                val range = fixedRange(value, qn) ?: continue
                state.javaClass.getMethod("setValue", Any::class.java).apply { isAccessible = true }
                    .invoke(state, range)
                updated++
            }
            type = type.superclass
        }
        return updated
    }

    const val AUTO_SWITCH_PREF_KEY = "pref_player_mediaSource_quality_auto_switch"
    const val MAX_QN_FULL_KEY = "bp.video.default_quality_max_qn"
    const val MAX_QN_SMALL_KEY = "bp.video.default_quality_max_qn_small"
    private const val MUTABLE_STATE = "androidx.compose.runtime.MutableState"
    private val CLOSED_RANGE = kotlin.ranges.ClosedRange::class.java

    private fun fixedRange(original: Any, qn: Int): Any? {
        val start = original.javaClass.getMethod("getStart").apply { isAccessible = true }.invoke(original) ?: return null
        val end = original.javaClass.getMethod("getEndInclusive").apply { isAccessible = true }.invoke(original) ?: return null
        if (start.javaClass != end.javaClass) return null
        val quality = start.javaClass.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }
            .newInstance(qn)
        val constructor = original.javaClass.declaredConstructors.singleOrNull { ctor ->
            ctor.parameterCount == 2 && ctor.parameterTypes.all { it.isInstance(quality) }
        }?.apply { isAccessible = true } ?: return null
        return constructor.newInstance(quality, quality)
    }
}
