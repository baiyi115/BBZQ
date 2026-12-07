package io.github.bbzq.feats.hook.network

import android.content.SharedPreferences
import io.github.bbzq.ModuleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCdnProcessorTest {

    private class FakeEditor(private val storage: MutableMap<String, Any?>) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) storage[key] = value
        }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) storage[key] = value
        }
        override fun remove(key: String?): SharedPreferences.Editor = apply { storage.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { storage.clear() }
        override fun commit(): Boolean = true
        override fun apply() = Unit
    }

    private class FakeSharedPreferences(
        initial: Map<String, Any?> = emptyMap(),
    ) : SharedPreferences {
        private val storage = initial.toMutableMap()
        override fun getAll(): MutableMap<String, *> = storage.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = storage[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = storage[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = storage[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = storage[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = storage[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = storage.containsKey(key)
        override fun edit(): SharedPreferences.Editor = FakeEditor(storage)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    @Suppress("unused")
    private class FakeMediaItem(
        private var baseUrlValue: String,
        initialBackups: List<String>,
    ) {
        private val backupValues = initialBackups.toMutableList()

        fun getBaseUrl(): String = baseUrlValue
        fun setBaseUrl(value: String) {
            baseUrlValue = value
        }
        fun getBackupUrlList(): List<String> = backupValues.toList()
        fun clearBackupUrlList() {
            backupValues.clear()
        }
        fun addAllBackupUrlList(urls: List<String>) {
            backupValues.addAll(urls)
        }
    }

    @Suppress("unused")
    private class FakeDashVideo(private val items: List<FakeMediaItem>) {
        fun getDashVideosList(): List<FakeMediaItem> = items
    }

    @Suppress("unused")
    private class FakeStream(
        private val video: FakeDashVideo,
        private val audio: List<FakeMediaItem>,
    ) {
        fun getDashVideo(): FakeDashVideo = video
        fun getDashAudioList(): List<FakeMediaItem> = audio
    }

    @Suppress("unused")
    private class FakeVideoInfo(private val streams: List<FakeStream>) {
        fun getStreamListList(): List<FakeStream> = streams
    }

    @Suppress("unused")
    private class FakeResponse(private val videoInfo: FakeVideoInfo) {
        fun getVideoInfo(): FakeVideoInfo = videoInfo
    }

    @Test
    fun testIsPCdn() {
        // PCDN 網域名稱應被判定為 true
        assertTrue(CustomCdnProcessor.isPCdn("https://szbdyd.bilivideo.com/live-bvc/123.flv"))
        assertTrue(CustomCdnProcessor.isPCdn("http://mcdn.bilivideo.cn:8080/p2p/segment.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://p-node1.bilivideo.com/video.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://m-node2.bilivideo.com/video.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://p1-dx-bilivideo.szbdyd.com/video.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("http://sz-node1-bilivideo.com/video.m4s"))

        // 常規官方/雲廠商 CDN 網域名稱應判定為 false
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-sz-mirrorali.bilivideo.com/upgcxcode/123.mp4"))
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/123.mp4"))
        assertFalse(CustomCdnProcessor.isPCdn("https://cn-hk-eq-bcache-01.bilivideo.com/upgcxcode/123.mp4"))
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-hz-mirrorakam.akamaized.net/upgcxcode/123.mp4"))
    }

    @Test
    fun testIsPCdnMissedPcdnHosts() {
        // HTTP 302 型 PCDN：主機名符合 upos 鏡像形狀，但對不上 PC_DN_REGEX
        assertTrue(CustomCdnProcessor.isPCdn("https://upos-sz-302ppio.bilivideo.com/upgcxcode/1.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://upos-sz-302kodo.bilivideo.com/upgcxcode/1.m4s"))

        // 302 型 PCDN 的真實落點
        assertTrue(CustomCdnProcessor.isPCdn("https://edge.nexusedgeio.com/upgcxcode/1.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://edge.ahdohpiechei.com/upgcxcode/1.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://nexusedgeio.com/upgcxcode/1.m4s"))

        // 偽裝成 upos 鏡像的 PCDN（憑證簽的是 *.bilivideo.cn）
        assertTrue(CustomCdnProcessor.isPCdn("https://upos-sz-mirror14b.bilivideo.com/upgcxcode/1.m4s"))

        // 裸 IPv4 直出的 PCDN 節點
        assertTrue(CustomCdnProcessor.isPCdn("http://1.2.3.4:8080/v1/resource/1.m4s"))
        assertTrue(CustomCdnProcessor.isPCdn("https://10.0.0.1/upgcxcode/1.m4s"))
    }

    @Test
    fun testIsPCdnDoesNotOvermatch() {
        // 補漏規則不得誤傷正常鏡像主機
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-sz-mirroraliov.bilivideo.com/upgcxcode/1.m4s"))
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-sz-mirrorcoso1.bilivideo.com/upgcxcode/1.m4s"))
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-sz-mirror14.bilivideo.com/upgcxcode/1.m4s"))
        assertFalse(CustomCdnProcessor.isPCdn("https://upos-tf-all-hw.bilivideo.com/upgcxcode/1.m4s"))
        assertFalse(CustomCdnProcessor.isPCdn("https://cn-hk-eq-01-01.bilivideo.com/upgcxcode/1.m4s"))
        // 非 CDN 主機
        assertFalse(CustomCdnProcessor.isPCdn("https://www.bilibili.com/video/BV1xx"))
        assertFalse(CustomCdnProcessor.isPCdn(""))
    }

    @Test
    fun testHostOf() {
        assertEquals("upos-sz-mirrorali.bilivideo.com", CustomCdnProcessor.hostOf("https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1.m4s?e=1"))
        assertEquals("1.2.3.4", CustomCdnProcessor.hostOf("http://1.2.3.4:8080/v/1"))
        assertEquals("upos-sz-mirrorali.bilivideo.com", CustomCdnProcessor.hostOf("//upos-sz-mirrorali.bilivideo.com/upgcxcode/1.m4s"))
        assertEquals("", CustomCdnProcessor.hostOf(""))
    }

    @Test
    fun testReplaceHost() {
        val targetHost = "upos-sz-mirrorcos.bilivideo.com"

        val originalHttps = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/45/67/12345/12345.m4s?e=123&deadline=456"
        val expectedHttps = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/45/67/12345/12345.m4s?e=123&deadline=456"
        assertEquals(expectedHttps, CustomCdnProcessor.replaceHost(originalHttps, targetHost))

        val originalHttp = "http://upos-sz-mirrorhw.bilivideo.com:8080/upgcxcode/video.mp4"
        val expectedHttp = "http://upos-sz-mirrorcos.bilivideo.com/upgcxcode/video.mp4"
        assertEquals(expectedHttp, CustomCdnProcessor.replaceHost(originalHttp, targetHost))

        val rootUrl = "https://upos-sz-mirrorali.bilivideo.com"
        val expectedRoot = "https://upos-sz-mirrorcos.bilivideo.com"
        assertEquals(expectedRoot, CustomCdnProcessor.replaceHost(rootUrl, targetHost))
    }

    @Test
    fun rewriteResponsePrioritizesSelectedCdnFirstInBaseUrl() {
        val prefs = FakeSharedPreferences(
            mapOf(
                ModuleSettings.KEY_CDN_WIFI_ENABLED to true,
                ModuleSettings.KEY_CDN_WIFI_PRIORITY to "upos-sz-mirror08h.bilivideo.com,upos-sz-mirrorali.bilivideo.com",
            ),
        )
        val pcdnUrl = "https://mcdn.bilivideo.cn:8080/p2p/123.m4s?e=1"
        val origNonPcdn = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/123.m4s?e=1"
        val videoItem = FakeMediaItem(pcdnUrl, listOf(origNonPcdn))
        val audioItem = FakeMediaItem("https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/audio.m4s?e=1", emptyList())
        val response = FakeResponse(FakeVideoInfo(listOf(FakeStream(FakeDashVideo(listOf(videoItem)), listOf(audioItem)))))

        CustomCdnProcessor.rewriteResponse(response, prefs)

        assertEquals(
            "https://upos-sz-mirror08h.bilivideo.com/upgcxcode/123.m4s?e=1",
            videoItem.getBaseUrl(),
        )
        assertEquals(
            listOf(
                "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/123.m4s?e=1",
                origNonPcdn,
            ),
            videoItem.getBackupUrlList(),
        )
        assertEquals(
            "https://upos-sz-mirror08h.bilivideo.com/upgcxcode/audio.m4s?e=1",
            audioItem.getBaseUrl(),
        )
    }

    @Test
    fun rewriteResponseLeavesUrlsUntouchedWhenCdnDisabled() {
        val prefs = FakeSharedPreferences(
            mapOf(
                ModuleSettings.KEY_CDN_WIFI_ENABLED to false,
                ModuleSettings.KEY_CDN_WIFI_PRIORITY to "upos-sz-mirror08h.bilivideo.com",
            ),
        )
        val origBase = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/123.m4s"
        val origBackup = "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/123.m4s"
        val videoItem = FakeMediaItem(origBase, listOf(origBackup))
        val response = FakeResponse(FakeVideoInfo(listOf(FakeStream(FakeDashVideo(listOf(videoItem)), emptyList()))))

        CustomCdnProcessor.rewriteResponse(response, prefs)

        assertEquals(origBase, videoItem.getBaseUrl())
        assertEquals(listOf(origBackup), videoItem.getBackupUrlList())
    }

    @Test
    fun rewriteResponseKeepsOriginalAudioWhenAudioIndependentEnabled() {
        val prefs = FakeSharedPreferences(
            mapOf(
                ModuleSettings.KEY_CDN_WIFI_ENABLED to true,
                ModuleSettings.KEY_CDN_WIFI_PRIORITY to "upos-sz-mirror08h.bilivideo.com",
                ModuleSettings.KEY_CDN_AUDIO_INDEPENDENT to true,
            ),
        )
        val videoItem = FakeMediaItem("https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/v.m4s", emptyList())
        val origAudioBase = "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/a.m4s"
        val origAudioBackup = listOf("https://upos-sz-mirrorali.bilivideo.com/upgcxcode/a.m4s")
        val audioItem = FakeMediaItem(origAudioBase, origAudioBackup)
        val response = FakeResponse(FakeVideoInfo(listOf(FakeStream(FakeDashVideo(listOf(videoItem)), listOf(audioItem)))))

        CustomCdnProcessor.rewriteResponse(response, prefs)

        assertEquals("https://upos-sz-mirror08h.bilivideo.com/upgcxcode/v.m4s", videoItem.getBaseUrl())
        assertEquals(origAudioBase, audioItem.getBaseUrl())
        assertEquals(origAudioBackup, audioItem.getBackupUrlList())
    }
}
