package io.github.bbzq.feats.hook.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultPlaybackSpeedApplierTest {

    private class FakeStateFlow(private var current: Any?) {
        fun getValue(): Any? = current
        fun setValue(value: Any?) {
            current = value
        }
    }

    private class FakeManagerOwner(
        @JvmField val unrelatedFloat: Float = 1.0f,
        @JvmField val tempSpeed: FakeStateFlow = FakeStateFlow(null),
        @JvmField val baseSpeed: FakeStateFlow = FakeStateFlow(1.0f),
    )

    private class FakeFloatState(private var current: Float) {
        fun getFloatValue(): Float = current
        fun setFloatValue(value: Float) {
            current = value
        }
    }

    private class FakeControllerOwner(
        @JvmField val baseSpeed: FakeFloatState = FakeFloatState(1.0f),
        @JvmField val tempSpeed: FakeStateFlow = FakeStateFlow(null),
    )

    @Test
    fun shouldApplyRejectsDefaultAndInvalidSpeeds() {
        assertFalse(DefaultPlaybackSpeedApplier.shouldApply(1.0f))
        assertFalse(DefaultPlaybackSpeedApplier.shouldApply(1.0005f))
        assertFalse(DefaultPlaybackSpeedApplier.shouldApply(0f))
        assertFalse(DefaultPlaybackSpeedApplier.shouldApply(-1.5f))
        assertFalse(DefaultPlaybackSpeedApplier.shouldApply(Float.NaN))
        assertFalse(DefaultPlaybackSpeedApplier.shouldApply(Float.POSITIVE_INFINITY))

        assertTrue(DefaultPlaybackSpeedApplier.shouldApply(0.5f))
        assertTrue(DefaultPlaybackSpeedApplier.shouldApply(1.2f))
        assertTrue(DefaultPlaybackSpeedApplier.shouldApply(2.0f))
        assertTrue(DefaultPlaybackSpeedApplier.shouldApply(4.0f))
    }

    @Test
    fun appliesToStateFlowBaseFieldAndLeavesTempFieldUntouched() {
        val owner = FakeManagerOwner()
        val slot = DefaultPlaybackSpeedApplier.findSpeedSlot(
            ownerClass = FakeManagerOwner::class.java,
            targetTypeName = FakeStateFlow::class.java.name,
            getterName = "getValue",
            setterName = "setValue",
            setterParamType = Any::class.java,
        )
        assertNotNull(slot)

        assertTrue(DefaultPlaybackSpeedApplier.applyIfDefault(owner, slot!!, 1.5f))
        assertEquals(1.5f, owner.baseSpeed.getValue())
        assertNull(owner.tempSpeed.getValue())
        assertEquals(1.0f, owner.unrelatedFloat, 0.0001f)
    }

    @Test
    fun appliesToPrimitiveFloatStateAndSkipsNonDefaultValue() {
        val owner = FakeControllerOwner()
        val slot = DefaultPlaybackSpeedApplier.findSpeedSlot(
            ownerClass = FakeControllerOwner::class.java,
            targetTypeName = FakeFloatState::class.java.name,
            getterName = "getFloatValue",
            setterName = "setFloatValue",
            setterParamType = Float::class.javaPrimitiveType!!,
        )
        assertNotNull(slot)

        assertTrue(DefaultPlaybackSpeedApplier.applyIfDefault(owner, slot!!, 2.0f))
        assertEquals(2.0f, owner.baseSpeed.getFloatValue(), 0.0001f)
        assertNull(owner.tempSpeed.getValue())

        // Once already changed from 1.0f, do not overwrite it.
        assertFalse(DefaultPlaybackSpeedApplier.applyIfDefault(owner, slot, 3.0f))
        assertEquals(2.0f, owner.baseSpeed.getFloatValue(), 0.0001f)
    }

    @Test
    fun ignoresDefaultTargetSpeed() {
        val owner = FakeControllerOwner()
        val slot = DefaultPlaybackSpeedApplier.findSpeedSlot(
            ownerClass = FakeControllerOwner::class.java,
            targetTypeName = FakeFloatState::class.java.name,
            getterName = "getFloatValue",
            setterName = "setFloatValue",
            setterParamType = Float::class.javaPrimitiveType!!,
        )!!

        assertFalse(DefaultPlaybackSpeedApplier.applyIfDefault(owner, slot, 1.0f))
        assertEquals(1.0f, owner.baseSpeed.getFloatValue(), 0.0001f)
    }
}
