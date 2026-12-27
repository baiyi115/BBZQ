package io.github.bbzq.feats.hook.player

import io.github.bbzq.ModuleSettings
import io.github.bbzq.feats.BaseRoamingHook
import io.github.bbzq.feats.RoamingEnv
import io.github.bbzq.feats.findClassOrNull
import io.github.bbzq.feats.hookAfter
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import kotlin.math.abs

class DefaultPlaybackSpeedHook(env: RoamingEnv) : BaseRoamingHook(env) {
    override fun startHook() {
        if (env.processName != env.packageName) return

        var installedCount = 0
        installedCount += hookSpeedClass(
            className = PLAY_SPEED_MANAGER_CLASS,
            targetTypeName = MUTABLE_STATE_FLOW_CLASS,
            getterName = "getValue",
            setterName = "setValue",
            setterParamType = Any::class.java,
        )
        installedCount += hookSpeedClass(
            className = PLAY_SPEED_CONTROLLER_CLASS,
            targetTypeName = MUTABLE_FLOAT_STATE_CLASS,
            getterName = "getFloatValue",
            setterName = "setFloatValue",
            setterParamType = Float::class.javaPrimitiveType!!,
        )

        if (installedCount > 0) {
            isInstalled = true
            log("startHook: DefaultPlaybackSpeed installed (points=$installedCount, dynamic switch enabled)")
        } else {
            log("startHook: DefaultPlaybackSpeed skipped because no speed manager class was found")
        }
    }

    private fun hookSpeedClass(
        className: String,
        targetTypeName: String,
        getterName: String,
        setterName: String,
        setterParamType: Class<*>,
    ): Int {
        val targetClass = classLoader.findClassOrNull(className) ?: return 0
        val constructors = targetClass.declaredConstructors
        if (constructors.isEmpty()) return 0

        val slot = DefaultPlaybackSpeedApplier.findSpeedSlot(
            ownerClass = targetClass,
            targetTypeName = targetTypeName,
            getterName = getterName,
            setterName = setterName,
            setterParamType = setterParamType,
        )
        if (slot == null) {
            log("DefaultPlaybackSpeed: speed slot not found on $className")
            return 0
        }

        var count = 0
        constructors.forEach { ctor ->
            if (env.hookAfter(ctor) { param ->
                    if (!ModuleSettings.isPlayerDefaultSpeedEnabled(prefs)) return@hookAfter
                    val targetSpeed = ModuleSettings.getPlayerDefaultSpeedValue(prefs)
                    if (!DefaultPlaybackSpeedApplier.shouldApply(targetSpeed)) return@hookAfter
                    val instance = param.thisObject ?: return@hookAfter
                    DefaultPlaybackSpeedApplier.applyIfDefault(instance, slot, targetSpeed)
                }
            ) {
                count++
            }
        }
        return count
    }

    internal companion object {
        internal const val PLAY_SPEED_MANAGER_CLASS = "com.bilibili.player.tangram.basic.PlaySpeedManagerImpl"
        internal const val PLAY_SPEED_CONTROLLER_CLASS = "kntr.common.dionysus.basic.provider.PlaySpeedControllerImpl"
        internal const val MUTABLE_STATE_FLOW_CLASS = "kotlinx.coroutines.flow.MutableStateFlow"
        internal const val MUTABLE_FLOAT_STATE_CLASS = "androidx.compose.runtime.MutableFloatState"
    }
}

internal data class SpeedFieldSlot(
    val candidates: List<Field>,
    val getter: Method,
    val setter: Method,
)

internal object DefaultPlaybackSpeedApplier {
    private const val NORMAL_SPEED = 1.0f
    private const val EPSILON = 0.001f

    fun shouldApply(targetSpeed: Float): Boolean =
        targetSpeed.isFinite() && targetSpeed > 0f && abs(targetSpeed - NORMAL_SPEED) >= EPSILON

    fun findSpeedSlot(
        ownerClass: Class<*>,
        targetTypeName: String,
        getterName: String,
        setterName: String,
        setterParamType: Class<*>,
    ): SpeedFieldSlot? {
        val candidates = ownerClass.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) && it.type.name == targetTypeName }
            .onEach { val _ = runCatching { it.isAccessible = true } }
        if (candidates.isEmpty()) return null

        val fieldType = candidates.first().type
        val getter = findMethodInHierarchy(fieldType, getterName, emptyArray()) ?: return null
        val setter = findMethodInHierarchy(fieldType, setterName, arrayOf(setterParamType)) ?: return null
        return SpeedFieldSlot(candidates, getter, setter)
    }

    fun applyIfDefault(owner: Any, slot: SpeedFieldSlot, targetSpeed: Float): Boolean {
        if (!shouldApply(targetSpeed)) return false
        for (field in slot.candidates) {
            val holder = runCatching { field.get(owner) }.getOrNull() ?: continue
            val current = (runCatching { slot.getter.invoke(holder) }.getOrNull() as? Number)?.toFloat() ?: continue
            if (abs(current - NORMAL_SPEED) >= EPSILON) continue
            val applied = runCatching {
                slot.setter.invoke(holder, targetSpeed)
                true
            }.getOrDefault(false)
            if (applied) return true
        }
        return false
    }

    private fun findMethodInHierarchy(
        type: Class<*>,
        name: String,
        paramTypes: Array<Class<*>>,
    ): Method? {
        runCatching { type.getMethod(name, *paramTypes) }.getOrNull()?.let { return it }
        val queue = ArrayDeque<Class<*>>()
        val visited = HashSet<Class<*>>()
        queue.add(type)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            runCatching {
                current.getDeclaredMethod(name, *paramTypes).apply { isAccessible = true }
            }.getOrNull()?.let { return it }
            current.superclass?.let(queue::add)
            current.interfaces.forEach(queue::add)
        }
        return null
    }
}
