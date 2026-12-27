package io.github.bbzq.feats.hook.player

import android.content.res.Configuration
import io.github.bbzq.ModuleSettings
import io.github.bbzq.feats.BaseRoamingHook
import io.github.bbzq.feats.RoamingEnv
import io.github.bbzq.feats.findClassOrNull
import io.github.bbzq.feats.hook.story.StorySceneDetector
import io.github.bbzq.feats.hookAfter
import io.github.bbzq.feats.hookBefore
import java.lang.reflect.Modifier

class VideoQualityHook(env: RoamingEnv) : BaseRoamingHook(env) {
    override fun startHook() {
        if (env.processName != env.packageName) return
        val halfScreenQuality = ModuleSettings.getHalfScreenQuality(prefs)
        val fullScreenQuality = ModuleSettings.getFullScreenQuality(prefs)
        val effectiveHalfQuality = QualityRangePolicy.resolveEffectiveHalfQn(halfScreenQuality, fullScreenQuality)
        val fakeWifi = ModuleSettings.isFakeWifiEnabled(prefs)
        val unlockHighestBitrate = ModuleSettings.isUnlockHighestBitrateEnabled(prefs)
        val unlockVideoFeatures = ModuleSettings.isUnlockVideoFeaturesEnabled(prefs)
        val hasQualityOverride = fullScreenQuality > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN ||
            effectiveHalfQuality > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN

        val anyQualityModActive = hasQualityOverride ||
            fakeWifi ||
            unlockHighestBitrate ||
            unlockVideoFeatures

        if (!anyQualityModActive) {
            log("startHook: VideoQualityHook disabled (no quality modification features enabled)")
            return
        }

        val symbols = env.symbols?.videoQuality?.restore(classLoader)
        if (symbols == null) {
            log("startHook: VideoQualityHook DexKit symbols unavailable; continuing with direct hooks")
        }

        var installedHooks = 0

        if (hasQualityOverride) {
            symbols?.rangeQualityUpdateMethod?.let { method ->
                if (env.hookAfter(method) { param ->
                        if (param.args[0] == true && param.args[9] == true) return@hookAfter
                        val state = param.args.getOrNull(3) ?: return@hookAfter
                        val fullScreen = state.javaClass.getField("element").getBoolean(state)
                        val halfFlow = param.args.getOrNull(1) ?: return@hookAfter
                        val autoFlow = param.args.getOrNull(2) ?: return@hookAfter
                        QualityRangePolicy.overrideRanges(
                            halfFlow, autoFlow, fullScreen,
                            ModuleSettings.getHalfScreenQuality(prefs),
                            ModuleSettings.getFullScreenQuality(prefs),
                        )
                    }
                ) {
                    installedHooks++
                }
            }
            installedHooks += hookTheseus2QualityStrategy()
            installedHooks += hookPlayerSettingHelper()
            installedHooks += hookPlayerSettingService()
            installedHooks += hookAbrUserQn()
        }

        StorySceneDetector.register(env.hostContext)

        // 1. VIP privilege spoofing for quality management classes:
        if (unlockHighestBitrate || unlockVideoFeatures) {
            runCatching {
                val vipClass = classLoader.findClassOrNull(VIP_USER_INFO_CLASS)
                val isEffectiveVip = vipClass?.declaredMethods?.firstOrNull { method ->
                    method.name == "isEffectiveVip" && method.parameterCount == 0
                }
                if (isEffectiveVip != null && env.hookBefore(isEffectiveVip) { param ->
                        val _ = runCatching {
                            if (StorySceneDetector.isStoryForeground()) return@hookBefore
                            val trace = Thread.currentThread().stackTrace
                            val limit = minOf(trace.size, 15)
                            var isQualityCaller = false
                            for (i in 0 until limit) {
                                val cls = trace[i].className
                                if (cls.startsWith("io.github.bbzq.")) continue
                                if (cls.contains("story", ignoreCase = true)) {
                                    return@hookBefore
                                }
                                if (cls.contains(".quality.") || cls.contains(".player.")) {
                                    isQualityCaller = true
                                }
                            }
                            if (isQualityCaller) {
                                param.result = true
                            }
                        }
                    }
                ) {
                    installedHooks++
                }
            }.onFailure { log("Failed to hook VipUserInfo.isEffectiveVip", it) }
        }

        // 2. Prevent half-screen preloading low quality streams
        if (effectiveHalfQuality > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
            symbols?.playerPreloadGetMethods?.forEach { method ->
                runCatching {
                    if (env.hookAfter(method) { param ->
                            val currentHalf = QualityRangePolicy.resolveEffectiveHalfQn(
                                ModuleSettings.getHalfScreenQuality(prefs),
                                ModuleSettings.getFullScreenQuality(prefs),
                            )
                            if (currentHalf > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                                param.result = null
                            }
                        }
                    ) {
                        installedHooks++
                    }
                }.onFailure { log("Failed to hook preload method ${method.name}", it) }
            }
        }

        // 3. Fallback setting helper symbol from DexKit when direct PlayerSettingHelper wasn't hooked
        if (fullScreenQuality > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
            symbols?.playerSettingHelperGetDefaultQnMethod?.let { method ->
                runCatching {
                    if (env.hookBefore(method) { param ->
                            val target = currentTargetQn()
                            if (target > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                                param.result = target
                            }
                        }
                    ) {
                        installedHooks++
                    }
                }.onFailure { log("Failed to hook setting helper getDefaultQn", it) }
            }
        }

        isInstalled = installedHooks > 0
        log(
            "startHook: VideoQualityHook active halfQn=$halfScreenQuality effectiveHalfQn=$effectiveHalfQuality " +
                "fullQn=$fullScreenQuality fakeWifi=$fakeWifi highestBitrate=$unlockHighestBitrate hooks=$installedHooks",
        )
    }

    private fun isLandscape(): Boolean =
        env.hostContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun currentTargetQn(): Int = QualityRangePolicy.resolveTargetQn(
        fullScreen = isLandscape(),
        halfQn = ModuleSettings.getHalfScreenQuality(prefs),
        fullQn = ModuleSettings.getFullScreenQuality(prefs),
    )

    /**
     * 9.24+/9.25+: TheseusKeelPlayer checks PlayerSettingHelper.isQualityAutoSwitch()
     * before reading getDefaultQuality(). Override both dynamically without persisting
     * changes to the host app's own preferences.
     */
    private fun hookPlayerSettingHelper(): Int {
        val helper = classLoader.findClassOrNull(PLAYER_SETTING_HELPER_CLASS) ?: return 0
        var count = 0
        helper.declaredMethods.firstOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.name == "isQualityAutoSwitch" &&
                it.parameterCount == 0 &&
                it.returnType == Boolean::class.javaPrimitiveType
        }?.let { method ->
            if (env.hookBefore(method) { param ->
                    if (StorySceneDetector.isStoryForeground()) return@hookBefore
                    if (currentTargetQn() > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        param.result = false
                    }
                }
            ) {
                count++
            }
        }
        helper.declaredMethods.firstOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.name == "getDefaultQuality" &&
                it.parameterCount == 0 &&
                it.returnType == Int::class.javaPrimitiveType
        }?.let { method ->
            if (env.hookBefore(method) { param ->
                    if (StorySceneDetector.isStoryForeground()) return@hookBefore
                    val target = currentTargetQn()
                    if (target > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        param.result = target
                    }
                }
            ) {
                count++
            }
        }
        return count
    }

    /**
     * Read-only override for IPlayerSettingService$Companion. We intentionally avoid
     * hooking putBoolean so turning the module feature off restores the host's real value.
     */
    private fun hookPlayerSettingService(): Int {
        val companion = classLoader.findClassOrNull(PLAYER_SETTING_SERVICE_COMPANION_CLASS) ?: return 0
        var count = 0

        companion.declaredMethods.firstOrNull {
            it.name == "getBoolean" &&
                it.parameterTypes.contentEquals(arrayOf(String::class.java, Boolean::class.javaPrimitiveType))
        }?.let { method ->
            if (env.hookAfter(method) { param ->
                    if (param.args.firstOrNull() != QualityRangePolicy.AUTO_SWITCH_PREF_KEY) return@hookAfter
                    if (StorySceneDetector.isStoryForeground()) return@hookAfter
                    if (currentTargetQn() > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        param.result = false
                    }
                }
            ) {
                count++
            }
        }

        companion.declaredMethods.firstOrNull {
            it.name == "getInt" &&
                it.parameterTypes.contentEquals(arrayOf(String::class.java, Int::class.javaPrimitiveType))
        }?.let { method ->
            if (env.hookAfter(method) { param ->
                    val qn = QualityRangePolicy.resolveSettingMaxQnOverride(
                        param.args.firstOrNull() as? String,
                        ModuleSettings.getHalfScreenQuality(prefs),
                        ModuleSettings.getFullScreenQuality(prefs),
                    )
                    if (qn > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        param.result = qn
                    }
                }
            ) {
                count++
            }
        }

        companion.declaredMethods.firstOrNull {
            it.name == "getLong" &&
                it.parameterTypes.contentEquals(arrayOf(String::class.java, Long::class.javaPrimitiveType))
        }?.let { method ->
            if (env.hookAfter(method) { param ->
                    val qn = QualityRangePolicy.resolveSettingMaxQnOverride(
                        param.args.firstOrNull() as? String,
                        ModuleSettings.getHalfScreenQuality(prefs),
                        ModuleSettings.getFullScreenQuality(prefs),
                    )
                    if (qn > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        param.result = qn.toLong()
                    }
                }
            ) {
                count++
            }
        }

        companion.declaredMethods.firstOrNull {
            it.name == "getString" &&
                it.parameterTypes.contentEquals(arrayOf(String::class.java, String::class.java))
        }?.let { method ->
            if (env.hookAfter(method) { param ->
                    val qn = QualityRangePolicy.resolveSettingMaxQnOverride(
                        param.args.firstOrNull() as? String,
                        ModuleSettings.getHalfScreenQuality(prefs),
                        ModuleSettings.getFullScreenQuality(prefs),
                    )
                    if (qn > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        param.result = qn.toString()
                    }
                }
            ) {
                count++
            }
        }

        return count
    }

    /** Prevent auto-mode from resetting ABR user quality back to 0. */
    private fun hookAbrUserQn(): Int {
        val abrClass = classLoader.findClassOrNull(ABR_MANAGER_CLASS) ?: return 0
        val setUserQn = abrClass.declaredMethods.firstOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.name == "setUserQn" &&
                it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType))
        } ?: return 0
        return if (env.hookBefore(setUserQn) { param ->
                if (StorySceneDetector.isStoryForeground()) return@hookBefore
                if (param.args.firstOrNull() != 0) return@hookBefore
                val target = currentTargetQn()
                if (target > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                    param.args[0] = target
                }
            }
        ) 1 else 0
    }

    /** theseus2 (9.20+) 的自動畫質範圍更新點：QualityStrategyService.m(PlayViewUniteReply, size, Z, Z) (#84)。 */
    private fun hookTheseus2QualityStrategy(): Int {
        val service = classLoader.findClassOrNull(THESEUS2_QUALITY_STRATEGY) ?: return 0
        val update = service.declaredMethods.singleOrNull { method ->
            val types = method.parameterTypes
            !Modifier.isStatic(method.modifiers) && method.returnType == Void.TYPE &&
                types.size == 4 && types[0].name.endsWith("PlayViewUniteReply") &&
                types[2] == Boolean::class.javaPrimitiveType && types[3] == Boolean::class.javaPrimitiveType
        } ?: run {
            log("VideoQualityHook: theseus2 QualityStrategyService update method not found")
            return 0
        }
        return if (env.hookAfter(update) { param ->
                runCatching {
                    val owner = param.thisObject ?: return@runCatching
                    val qn = currentTargetQn()
                    if (qn > QualityRangePolicy.QUALITY_FOLLOW_FULLSCREEN) {
                        QualityRangePolicy.overrideStrategyStates(owner, qn)
                    }
                }.onFailure { log("VideoQualityHook: theseus2 range override failed", it) }
            }
        ) 1 else 0
    }

    private companion object {
        const val VIP_USER_INFO_CLASS = "com.bilibili.lib.accountinfo.model.VipUserInfo"
        const val PLAYER_SETTING_HELPER_CLASS = "com.bilibili.playerbizcommon.utils.PlayerSettingHelper"
        const val PLAYER_SETTING_SERVICE_COMPANION_CLASS =
            "tv.danmaku.biliplayerv2.service.setting.IPlayerSettingService\$Companion"
        const val ABR_MANAGER_CLASS = "tv.danmaku.videoplayer.coreV2.ABRManagerKt"
        const val THESEUS2_QUALITY_STRATEGY = "com.bilibili.ship.theseus2.united.page.videoquality.QualityStrategyService"
    }
}
