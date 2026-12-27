package io.github.bbzq.feats.hook.player

import org.junit.Assert.assertEquals
import org.junit.Test

class QualityRangePolicyTest {

    @Test
    fun resolveEffectiveHalfQnHandlesDefaultAndFollowFullscreen() {
        assertEquals(0, QualityRangePolicy.resolveEffectiveHalfQn(halfQn = 0, fullQn = 0))
        assertEquals(0, QualityRangePolicy.resolveEffectiveHalfQn(halfQn = 0, fullQn = 80))
        assertEquals(0, QualityRangePolicy.resolveEffectiveHalfQn(halfQn = 1, fullQn = 0))
        assertEquals(0, QualityRangePolicy.resolveEffectiveHalfQn(halfQn = 1, fullQn = 1))
        assertEquals(112, QualityRangePolicy.resolveEffectiveHalfQn(halfQn = 1, fullQn = 112))
        assertEquals(64, QualityRangePolicy.resolveEffectiveHalfQn(halfQn = 64, fullQn = 112))
    }

    @Test
    fun resolveTargetQnUsesOrientationAndRejectsSentinel() {
        assertEquals(120, QualityRangePolicy.resolveTargetQn(fullScreen = true, halfQn = 64, fullQn = 120))
        assertEquals(64, QualityRangePolicy.resolveTargetQn(fullScreen = false, halfQn = 64, fullQn = 120))
        assertEquals(120, QualityRangePolicy.resolveTargetQn(fullScreen = false, halfQn = 1, fullQn = 120))
        assertEquals(0, QualityRangePolicy.resolveTargetQn(fullScreen = true, halfQn = 64, fullQn = 1))
        assertEquals(0, QualityRangePolicy.resolveTargetQn(fullScreen = false, halfQn = 0, fullQn = 120))
    }

    @Test
    fun resolveSettingMaxQnOverrideMapsExpectedKeysOnly() {
        assertEquals(112, QualityRangePolicy.resolveSettingMaxQnOverride(QualityRangePolicy.MAX_QN_FULL_KEY, 64, 112))
        assertEquals(64, QualityRangePolicy.resolveSettingMaxQnOverride(QualityRangePolicy.MAX_QN_SMALL_KEY, 64, 112))
        assertEquals(112, QualityRangePolicy.resolveSettingMaxQnOverride(QualityRangePolicy.MAX_QN_SMALL_KEY, 1, 112))
        assertEquals(0, QualityRangePolicy.resolveSettingMaxQnOverride(QualityRangePolicy.MAX_QN_SMALL_KEY, 0, 112))
        assertEquals(0, QualityRangePolicy.resolveSettingMaxQnOverride("other.key", 64, 112))
        assertEquals(0, QualityRangePolicy.resolveSettingMaxQnOverride(null, 64, 112))
    }
}
