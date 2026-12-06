package io.github.bbzq.feats.hook.player

import io.github.bbzq.ModuleSettings
import io.github.bbzq.feats.BaseRoamingHook
import io.github.bbzq.feats.allMethods
import io.github.bbzq.feats.symbol.restoreAvailable
import io.github.bbzq.feats.callMethod
import io.github.bbzq.feats.getObjectField
import io.github.bbzq.feats.hook.ad.SkipVideoAdState
import io.github.bbzq.feats.hook.story.StorySceneDetector
import io.github.bbzq.feats.hookAfter
import io.github.bbzq.feats.hookBefore
import java.lang.reflect.Method

class TryFreeQualityHook(env: io.github.bbzq.feats.RoamingEnv) : BaseRoamingHook(env) {
    private var trialQualityEnabled = false
    private var highestBitrateEnabled = false
    private val highestBitrate = HighestBitrateProcessor { message, throwable ->
        log("HighestBitrate $message", throwable)
    }
    private val hookedHandlerClasses = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Class<*>, Boolean>())

    private fun isTrialEnabled() = ModuleSettings.isUnlockVideoFeaturesEnabled(prefs)
    private fun isHighestBitrateEnabled() = ModuleSettings.isUnlockHighestBitrateEnabled(prefs)

    override fun startHook() {
        if (env.processName != env.packageName) return
        trialQualityEnabled = isTrialEnabled()
        highestBitrateEnabled = isHighestBitrateEnabled()

        // Install response/diagnostic entry points independently of current switches. The per-response
        // snapshot below controls behavior, including changes made after process start.
        StorySceneDetector.register(env.hostContext)
        VideoStatsOverlayController.getOrCreate(env.hostContext)

        // Hook TextView to append download / SponsorBlock submit links to the description. Installed
        // unconditionally so runtime switch changes take effect; the callback gates on a cheap
        // per-call snapshot instead.
        run {
            runCatching {
                val setTextMethod = android.widget.TextView::class.java.getMethod("setText", CharSequence::class.java, android.widget.TextView.BufferType::class.java)
                env.hookBefore(setTextMethod) { param ->
                    // 全应用所有 TextView 的每次 setText 都会进入本回调（列表滚动时每帧多次），
                    // 先做最廉价的判断并把常见开销挡在前面：无 id 直接返回，避免
                    // ContextWrapper 链遍历与资源名解析这些较贵的操作。
                    val tv = param.thisObject as? android.widget.TextView ?: return@hookBefore
                    if (tv.id == android.view.View.NO_ID) return@hookBefore

                    val text = param.args[0] as? CharSequence ?: return@hookBefore
                    // 绝大多数 set 目标是普通文本；短文本不可能是带简介的详情页描述，
                    // 提前返回同时避免对高频小文本分配字符串或继续查找视图。
                    if (text.length < MIN_DESC_TEXT_LENGTH) return@hookBefore

                    val ctx = tv.context ?: return@hookBefore
                    var activity: android.app.Activity? = null
                    var current = ctx
                    while (current is android.content.ContextWrapper) {
                        if (current is android.app.Activity) {
                            activity = current
                            break
                        }
                        current = current.baseContext
                    }
                    if (activity == null || !isVideoDetailActivity(activity)) return@hookBefore

                    val resName = runCatching { tv.resources.getResourceEntryName(tv.id) }.getOrNull()?.lowercase() ?: return@hookBefore
                    if (!isTargetDescResName(resName)) return@hookBefore
                    val download = ModuleSettings.isVideoDownloadEnabled(prefs)
                    val sponsorSubmit = ModuleSettings.isSkipVideoAdEnabled(prefs)
                    val highest = isHighestBitrateEnabled()
                    val preferHardware = ModuleSettings.isPreferHardwareDecoderEnabled(prefs)
                    if (!download && !highest && !preferHardware && !sponsorSubmit) return@hookBefore

                    val textStr = text.toString()
                    if (textStr.isNotBlank() && DESCRIPTION_LINK_LABELS.none { textStr.contains(it) }) {
                        tv.isFocusable = true
                        tv.isClickable = true
                        tv.isEnabled = true
                        tv.setTextIsSelectable(true)
                        tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()

                        val spannable = android.text.SpannableStringBuilder(text)
                        spannable.append("\n\n")
                        
                        // Stats Span
                        val statsText = "视频数据"
                        val statsSpan = android.text.SpannableString(statsText)
                        statsSpan.setSpan(object : android.text.style.ClickableSpan() {
                            override fun onClick(widget: android.view.View) {
                                val targetActivity = findActivity(widget.context) ?: activity
                                VideoStatsOverlayController.getOrCreate(targetActivity)
                                    .showStats(targetActivity, ModuleSettings.isAiVideoSummaryEnabled(prefs))
                            }
                            override fun updateDrawState(ds: android.text.TextPaint) {
                                super.updateDrawState(ds)
                                ds.color = android.graphics.Color.parseColor("#FB7299")
                                ds.isUnderlineText = false
                            }
                        }, 0, statsSpan.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        
                        // Download Span
                        val dlText = "下载视频"
                        val dlSpan = android.text.SpannableString(dlText)
                        dlSpan.setSpan(object : android.text.style.ClickableSpan() {
                            override fun onClick(widget: android.view.View) {
                                val targetActivity = findActivity(widget.context) ?: activity
                                VideoStatsOverlayController.getOrCreate(targetActivity).showDownload(targetActivity)
                            }
                            override fun updateDrawState(ds: android.text.TextPaint) {
                                super.updateDrawState(ds)
                                ds.color = android.graphics.Color.parseColor("#FB7299")
                                ds.isUnderlineText = false
                            }
                        }, 0, dlSpan.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                        // SponsorBlock submit Span
                        val submitSpan = android.text.SpannableString(SPONSOR_SUBMIT_LABEL)
                        submitSpan.setSpan(object : android.text.style.ClickableSpan() {
                            override fun onClick(widget: android.view.View) {
                                val targetActivity = findActivity(widget.context) ?: activity
                                val moduleRes = env.moduleContext
                                if (moduleRes == null) {
                                    log("SponsorBlock panel unavailable: module context missing")
                                    return
                                }
                                io.github.bbzq.feats.hook.ad.SponsorBlockSegmentListDialog.show(targetActivity, moduleRes, prefs, ::log)
                            }
                            override fun updateDrawState(ds: android.text.TextPaint) {
                                super.updateDrawState(ds)
                                ds.color = android.graphics.Color.parseColor("#FB7299")
                                ds.isUnderlineText = false
                            }
                        }, 0, submitSpan.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                        val links = buildList {
                            if (download || highest || preferHardware) add(statsSpan)
                            if (download) add(dlSpan)
                            if (sponsorSubmit) add(submitSpan)
                        }
                        spannable.append(" ")
                        links.forEachIndexed { index, link ->
                            if (index > 0) spannable.append(" | ")
                            spannable.append(link)
                        }
                        spannable.append(" ")
                        param.args[0] = spannable
                    }
                }
            }.onFailure { log("Failed to hook TextView.setText for download link", it) }
        }

        val descriptor = env.symbols?.tryFreeQuality ?: run {
            log("startHook: PlayView descriptors unavailable")
            return
        }
        // UI/trial recovery must not invalidate independent playback policy entries.
        val symbols = io.github.bbzq.feats.symbol.RestoredTryFreeQualitySymbols(
            playViewMethods = descriptor.playViewMethods.restoreAvailable(classLoader),
            getIsNeedTrialMethods = descriptor.getIsNeedTrialMethods.restoreAvailable(classLoader),
            setIsNeedTrialMethods = descriptor.setIsNeedTrialMethods.restoreAvailable(classLoader),
            getVipFreeMethods = descriptor.getVipFreeMethods.restoreAvailable(classLoader),
            getNeedVipMethods = descriptor.getNeedVipMethods.restoreAvailable(classLoader),
        )

        var requestHooks = 0
        var responseHooks = 0
        var uiHooks = 0

        if (trialQualityEnabled) requestHooks += hookRequestMethods(symbols)
        responseHooks += hookResponseMethods(symbols)
        if (trialQualityEnabled && ModuleSettings.isUnlockVideoFeaturesUiEnabled(prefs)) {
            uiHooks += hookUiMethods(symbols)
        }

        log("startHook: TryFreeQuality, request=$requestHooks,response=$responseHooks,ui=$uiHooks")
    }

    private fun hookRequestMethods(symbols: io.github.bbzq.feats.symbol.RestoredTryFreeQualitySymbols): Int {
        var count = 0
        symbols.getIsNeedTrialMethods.forEach { method ->
            count += hookSafely(method, "request/getIsNeedTrial") {
                env.hookBefore(method) { param ->
                    param.result = true
                }
            }
        }
        symbols.setIsNeedTrialMethods.forEach { method ->
            count += hookSafely(method, "request/setIsNeedTrial") {
                env.hookBefore(method) { param ->
                    if (param.args.isNotEmpty()) {
                        param.args[0] = true
                    }
                }
            }
        }
        return count
    }

    private fun hookResponseMethods(symbols: io.github.bbzq.feats.symbol.RestoredTryFreeQualitySymbols): Int {
        var count = 0
        symbols.playViewMethods.forEach { method ->
            count += hookSafely(method, "response/playView") {
                env.hookBefore(method) { param ->
                    runCatching {
                        val req = param.args.getOrNull(0)
                        if (StorySceneDetector.isStoryForeground() || StorySceneDetector.isStoryRequest(req)) {
                            return@runCatching
                        }
                        preparePlayViewRequest(req)
                        val handler = param.args.getOrNull(1) ?: return@runCatching
                        hookHandlerClass(handler.javaClass)
                    }.onFailure {
                        log("TryFreeQuality response before hook failed at ${method.declaringClass.name}.${method.name}", it)
                    }
                }
                env.hookAfter(method) { param ->
                    runCatching {
                        if (StorySceneDetector.isStoryForeground() || StorySceneDetector.isStoryResponse(param.result)) {
                            return@runCatching
                        }
                        processPlayViewResponse(param.result)
                    }.onFailure {
                        log("TryFreeQuality response after hook failed at ${method.declaringClass.name}.${method.name}", it)
                    }
                }
            }
        }
        return count
    }

    private fun hookHandlerClass(handlerClass: Class<*>): Boolean = synchronized(hookedHandlerClasses) {
        if (handlerClass in hookedHandlerClasses) return@synchronized true
        val methods = handlerClass.allMethods().filter { it.name == "onNext" && it.parameterCount == 1 }.toList()
        if (methods.isEmpty()) return@synchronized false
        var complete = true
        methods.forEach { onNextMethod ->
            val installed = env.hookBefore(onNextMethod) { p ->
                runCatching {
                    val resp = p.args.firstOrNull()
                    if (StorySceneDetector.isStoryForeground() || StorySceneDetector.isStoryResponse(resp)) {
                        return@runCatching
                    }
                    processPlayViewResponse(resp)
                }.onFailure {
                    log("TryFreeQuality handler onNext hook failed", it)
                }
            }
            complete = installed && complete
        }
        // 注册失败可在下一次响应重试；成功的方法由中央注册表去重。
        if (complete) hookedHandlerClasses.add(handlerClass)
        complete
    }

    private fun hookUiMethods(symbols: io.github.bbzq.feats.symbol.RestoredTryFreeQualitySymbols): Int {
        var count = 0
        symbols.getVipFreeMethods.forEach { method ->
            count += hookSafely(method, "ui/getVipFree") {
                env.hookAfter(method) { param ->
                    if (!isTrialEnabled() || !ModuleSettings.isUnlockVideoFeaturesUiEnabled(prefs)) return@hookAfter
                    if (StorySceneDetector.isStoryForeground()) return@hookAfter
                    val needVip = (param.thisObject?.getObjectField("needVip_") as? Boolean) ?: return@hookAfter
                    param.result = needVip
                }
            }
        }
        symbols.getNeedVipMethods.forEach { method ->
            count += hookSafely(method, "ui/getNeedVip") {
                env.hookBefore(method) { param ->
                    if (!isTrialEnabled() || !ModuleSettings.isUnlockVideoFeaturesUiEnabled(prefs)) return@hookBefore
                    if (StorySceneDetector.isStoryForeground()) return@hookBefore
                    param.result = false
                }
            }
        }
        return count
    }

    private fun hookSafely(method: Method, group: String, register: () -> Unit): Int {
        return runCatching {
            register()
            1
        }.getOrElse {
            log("TryFreeQuality failed to hook $group at ${method.declaringClass.name}.${method.name}", it)
            0
        }
    }

    private fun processPlayViewResponse(target: Any?) {
        if (target == null) return
        if (StorySceneDetector.isStoryForeground() || StorySceneDetector.isStoryResponse(target)) return
        val trial = isTrialEnabled()
        val highest = isHighestBitrateEnabled()
        val preferHardware = ModuleSettings.isPreferHardwareDecoderEnabled(prefs)
        if (!trial && !highest && !preferHardware && !ModuleSettings.isVideoDownloadEnabled(prefs)) return

        runCatching {
            val videoInfo = target.callMethod("getVideoInfo") ?: target.callMethod("getVodInfo")
            val bvid = (videoInfo?.callMethod("getBvid") as? String)?.takeIf { it.isNotBlank() }
                ?: (target.callMethod("getBvid") as? String)?.takeIf { it.isNotBlank() }
            if (bvid != null && (bvid.startsWith("BV1") || bvid.startsWith("bv1"))) {
                VideoStatsOverlayController.recordPlayback(bvid, null)
            }

            if (trial) {
                clearTrialMarkers(target)
                clearStreamVipMarkers(target.callMethod("getVideoInfo"))
                clearStreamVipMarkers(target.callMethod("getVodInfo"))
                clearStreamVipMarkers(target.callMethod("getViewInfo"))
            }
            // Stateless response policy: disabling hardware preference leaves no stale allowed set.
            if (preferHardware) highestBitrate.preferHardware(target)
            val stats = if (highest) {
                highestBitrate.preferHighestBitrate(target, ModuleSettings.isAvoidHdrDolbyEnabled(prefs))
            } else {
                highestBitrate.readStats(target)
            }
            if (stats != null) {
                VideoStatsOverlayController.instance?.update(stats)
            }
        }.onFailure {
            log("PlayView quality response processing failed at ${target.javaClass.name}", it)
        }
    }

    private fun clearTrialMarkers(target: Any) {
        if (target.callMethod("hasQnTrialInfo") as? Boolean == true) {
            target.callMethod("clearQnTrialInfo")
        }
        if (target.callMethod("hasHighDefinitionTrialInfo") as? Boolean == true) {
            target.callMethod("clearHighDefinitionTrialInfo")
        }
        val viewInfo = target.callMethod("getViewInfo") ?: return
        if (viewInfo.callMethod("hasHighDefinitionTrialInfo") as? Boolean == true) {
            viewInfo.callMethod("clearHighDefinitionTrialInfo")
        }
    }

    private fun clearStreamVipMarkers(container: Any?) {
        if (container == null) return
        runCatching {
            val streamList = container.callMethod("getStreamListList")
            val streams = streamList as? Iterable<*> ?: return@runCatching
            streams.forEach { stream ->
                val streamItem = stream ?: return@forEach
                clearStreamInfo(streamItem.callMethod("getStreamInfo"))
                clearStreamInfo(streamItem)
                clearStreamInfo(streamItem.callMethod("getDashVideo"))
            }
        }.onFailure {
            log("TryFreeQuality stream cleanup failed at ${container.javaClass.name}", it)
        }
    }

    private fun clearStreamInfo(target: Any?) {
        if (target == null) return
        runCatching {
            target.callMethod("setNeedVip", false)
            target.callMethod("setVipFree", true)
        }.onFailure {
            log("TryFreeQuality streamInfo cleanup failed at ${target.javaClass.name}", it)
        }
    }

    private fun preparePlayViewRequest(request: Any?) {
        if (request == null) return
        if (StorySceneDetector.isStoryForeground() || StorySceneDetector.isStoryRequest(request)) return
        val trial = isTrialEnabled()
        val highest = isHighestBitrateEnabled()
        if (!trial && !highest && !ModuleSettings.isPreferHardwareDecoderEnabled(prefs) && !ModuleSettings.isVideoDownloadEnabled(prefs)) return

        runCatching {
            val bvid = (request.callMethod("getBvid") as? String)?.takeIf { it.isNotBlank() }
            val aid = (request.callMethod("getAid") as? Number)?.toLong()?.takeIf { it > 0 }
            val cid = (request.callMethod("getCid") as? Number)?.toLong()?.takeIf { it > 0 }
            val requestBvid = if (bvid != null && (bvid.startsWith("BV1") || bvid.startsWith("bv1"))) {
                bvid
            } else {
                aid?.let { SkipVideoAdState.bvidFromAid(it) }
            }
            VideoStatsOverlayController.recordPlayback(requestBvid, cid)

            if (trial) {
                request.callMethod("setIsNeedTrial", true)
                request.callMethod("setIsNeedViewInfo", true)
                request.callMethod("getVod")?.let { vod ->
                    vod.callMethod("setIsNeedTrial", true)
                    vod.callMethod("setIsNeedViewInfo", true)
                }
                request.callMethod("getViewInfo")?.let { viewInfo ->
                    viewInfo.callMethod("setIsNeedViewInfo", true)
                }
            }
            if (highest) {
                highestBitrate.prepareRequest(request)
            }
        }.onFailure {
            log("TryFreeQuality request prep failed at ${request.javaClass.name}", it)
        }
    }

    private fun findActivity(context: android.content.Context?): android.app.Activity? {
        var current = context
        while (current is android.content.ContextWrapper) {
            if (current is android.app.Activity) return current
            current = current.baseContext
        }
        return null
    }

    private fun isVideoDetailActivity(activity: android.app.Activity): Boolean {
        val name = activity.javaClass.name
        return name.contains("VideoDetail", ignoreCase = true) ||
            name.contains("UnitedBizDetailsActivity", ignoreCase = true)
    }

    private fun isTargetDescResName(resName: String): Boolean {
        if (resName in ALLOWED_DESC_RES_NAMES) return true
        if (BLOCKED_DESC_KEYWORDS.any { resName.contains(it) }) return false
        return resName == "desc" || resName == "tv_desc" || resName == "video_desc" ||
            resName.endsWith("_desc") || resName.endsWith("_description") || resName.startsWith("desc_")
    }

    private companion object {
        /** 简介正文必然超过这个长度；更短的 setText 直接 bypass，降低全局 hook 的常驻开销。 */
        private const val MIN_DESC_TEXT_LENGTH = 24

        const val SPONSOR_SUBMIT_LABEL = "空降助手"
        val DESCRIPTION_LINK_LABELS = listOf("视频数据", "下载视频", SPONSOR_SUBMIT_LABEL, "提交空降")
        private val ALLOWED_DESC_RES_NAMES = setOf(
            "desc",
            "tv_desc",
            "expandable_desc",
            "video_desc",
            "tv_description",
            "intro_desc",
            "ugc_desc",
            "archive_desc",
            "detail_desc",
            "desc_text",
            "desc_content",
            "video_detail_desc",
        )
        private val BLOCKED_DESC_KEYWORDS = listOf(
            "vote",
            "poll",
            "dialog",
            "reply",
            "comment",
            "goods",
            "mall",
            "shop",
            "item",
            "badge",
            "honor",
            "award",
            "card",
            "banner",
            "author",
            "user",
            "header",
            "footer",
            "notice",
            "guide",
            "toast",
        )
    }
}
