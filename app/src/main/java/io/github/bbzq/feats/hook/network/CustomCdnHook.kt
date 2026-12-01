package io.github.bbzq.feats.hook.network

import io.github.bbzq.feats.BaseRoamingHook
import io.github.bbzq.feats.RoamingEnv
import io.github.bbzq.feats.allMethodsList
import io.github.bbzq.feats.hookAfter
import io.github.bbzq.feats.hookBefore
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap

/** 只在播放地址响应边界改写；媒体正文仍由宿主播放器直连。 */
class CustomCdnHook(env: RoamingEnv) : BaseRoamingHook(env) {
    private val hookedHandlers = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())

    override fun startHook() {
        val methods = env.symbols?.tryFreeQuality?.restore(classLoader)?.playViewMethods.orEmpty()
        var installed = 0
        methods.forEach { method ->
            runCatching {
                val continuationIndex = method.parameterTypes.indexOfLast { it.name == CONTINUATION }
                env.hookBefore(method) { param ->
                    if (continuationIndex >= 0) {
                        // KMP Moss（9.20+ KPlayerMoss.playViewUnite）是 suspend 函式：回應經 Continuation 送回，
                        // 方法本身通常只回傳 COROUTINE_SUSPENDED，必須在 resumeWith 時改寫。
                        val original = param.args.getOrNull(continuationIndex)
                        if (original != null) param.args[continuationIndex] = wrapContinuation(original)
                    }
                    // 异步 PlayView 通过 onNext 交付，不能依赖画质增强开关顺带处理 CDN。
                    param.args.getOrNull(1)?.let { hookHandler(it.javaClass) }
                }
                env.hookAfter(method) { param ->
                    val result = param.result ?: return@hookAfter
                    if (result.javaClass.name == COROUTINE_SINGLETONS) return@hookAfter
                    rewrite(result)
                }
                installed++
            }.onFailure { log("CustomCdn: failed to hook ${method.declaringClass.name}.${method.name}", it) }
        }
        if (installed == 0) log("CustomCdn: no compatible PlayView method found")
        else log("CustomCdn: hooked $installed response method(s)")
    }

    private fun hookHandler(clazz: Class<*>) = synchronized(hookedHandlers) {
        if (clazz in hookedHandlers) return@synchronized
        val methods = clazz.allMethodsList().filter { it.name == "onNext" && it.parameterCount == 1 }
        if (methods.isEmpty()) return@synchronized
        var complete = true
        methods.forEach { method ->
            val installed = env.hookBefore(method) { param -> rewrite(param.args.firstOrNull()) }
            complete = installed && complete
        }
        if (complete) hookedHandlers.add(clazz)
    }

    private fun rewrite(response: Any?) {
        if (response == null) return
        val isCellular = env.hostContext?.let { NetworkTypeDetector.isCellular(it) } ?: false
        CustomCdnProcessor.rewriteResponse(response, prefs, isCellular, ::log)
    }

    private fun wrapContinuation(original: Any): Any {
        val type = original.javaClass.interfaces.firstOrNull { it.name == CONTINUATION }
            ?: generateSequence(original.javaClass as Class<*>?) { it.superclass }
                .flatMap { it.interfaces.asSequence() }
                .firstOrNull { it.name == CONTINUATION }
            ?: return original
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "resumeWith" -> {
                    val outcome = args?.getOrNull(0)
                    if (outcome != null && outcome.javaClass.name != RESULT_FAILURE) {
                        runCatching { rewrite(outcome) }.onFailure { log("CustomCdn: continuation rewrite failed", it) }
                    }
                    method.invoke(original, *(args ?: emptyArray()))
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "toString" -> "CustomCdnContinuation($original)"
                else -> method.invoke(original, *(args ?: emptyArray()))
            }
        }
    }

    private companion object {
        const val CONTINUATION = "kotlin.coroutines.Continuation"
        const val COROUTINE_SINGLETONS = "kotlin.coroutines.intrinsics.CoroutineSingletons"
        const val RESULT_FAILURE = "kotlin.Result\$Failure"
    }
}
