package com.perfectappstudio.scientificcalc.feature.calculator

import com.perfectappstudio.scientificcalc.core.model.AngleUnit
import com.perfectappstudio.scientificcalc.core.model.CalculatorState
import com.perfectappstudio.scientificcalc.core.model.DisplayMode
import com.perfectappstudio.scientificcalc.core.model.DisplaySettings
import com.perfectappstudio.scientificcalc.core.model.MemoryManager
import com.perfectappstudio.scientificcalc.core.parser.CalcResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LivePreviewTest {
    private val state = MutableStateFlow(CalculatorState())

    @After fun clearMemory() = MemoryManager.clearAll()

    @Test fun normalIntegersDisplayImmediatelyAndMatchEquals() = runTest {
        val preview = LivePreview(this, state, StandardTestDispatcher(testScheduler))
        for (text in listOf("0", "000", "0037", "1234567890", "9999999999")) {
            preview.update(CalculatorState(expression = text))
            val displayed = state.value.result
            assertEquals(text.toLong().toString(), displayed)
            assertEquals(displayed, preview.commit(state.value).first)
        }
    }

    @Test fun editsInvalidateOldResultsEvenIfAlreadyDispatched() = runTest(UnconfinedTestDispatcher()) {
        val preview = LivePreview(this, state, StandardTestDispatcher(testScheduler))
        preview.update(CalculatorState(expression = "7"))
        preview.update(state.value.copy(expression = "7+"))
        assertEquals("", state.value.result)
        preview.update(state.value.copy(expression = "7+8"))
        assertEquals("7+8", state.value.expression)
        assertEquals("", state.value.result)
        preview.update(state.value.copy(expression = "7+89"))
        state.value = state.value.copy(isInverse = true)
        advanceUntilIdle()
        assertEquals("96", state.value.result)
        assertEquals(true, state.value.isInverse)
    }

    @Test fun clearingAndCommittingCancelPendingPreviews() = runTest(UnconfinedTestDispatcher()) {
        val preview = LivePreview(this, state, StandardTestDispatcher(testScheduler))
        preview.update(CalculatorState(expression = "4×5"))
        preview.update(CalculatorState())
        advanceUntilIdle()
        assertEquals(CalculatorState(), state.value)

        preview.update(CalculatorState(expression = "1÷3"))
        val result = preview.commit(state.value)
        assertEquals(1.0 / 3.0, result.second.toDouble(), 0.0)
        val committed = state.value.copy(hasEvaluated = true, result = "1/3")
        state.value = committed
        advanceUntilIdle()
        assertEquals(committed, state.value)
    }

    @Test fun displayAndAngleSettingsAreRespected() = runTest {
        val preview = LivePreview(this, state, StandardTestDispatcher(testScheduler))
        preview.update(CalculatorState("5", displaySettings = DisplaySettings(DisplayMode.FIX, 2)))
        advanceUntilIdle()
        assertEquals("5.00", state.value.result)
        preview.update(CalculatorState("1÷2", displaySettings = DisplaySettings(showFractions = true)))
        advanceUntilIdle()
        assertEquals("1/2", state.value.result)
        preview.update(CalculatorState("sin(90)", angleUnit = AngleUnit.RADIAN))
        preview.update(state.value.copy(angleUnit = AngleUnit.DEGREE))
        advanceUntilIdle()
        assertEquals("1", state.value.result)
        for (text in listOf("sin(", "1÷0", "sqrt(−1)", "1.2.3", "9".repeat(1025))) {
            preview.update(CalculatorState(text))
            advanceUntilIdle()
            assertEquals("", state.value.result)
            assertNull(state.value.error)
        }
    }

    @Test fun previewUsesMemoryFromTheTimeOfTheEdit() = runTest {
        val preview = LivePreview(this, state, StandardTestDispatcher(testScheduler))
        MemoryManager.storeVariable('A', CalcResult.RealResult(4.0))
        MemoryManager.ans = CalcResult.RealResult(2.0)
        preview.update(CalculatorState("2A+Ans"))
        MemoryManager.clearAll()
        advanceUntilIdle()
        assertEquals("10", state.value.result)
        assertEquals("0", preview.commit(state.value).first)
    }

    @Test fun keypadDependsOnlyOnVisibleModes() {
        val current = CalculatorState()
        assertEquals(current.keypadState(), current.copy(expression = "5+3", result = "8").keypadState())
        assertNotEquals(current.keypadState(), current.copy(isInverse = true).keypadState())
        assertNotEquals(current.keypadState(), current.copy(mIndicator = true).keypadState())
    }

    @Test fun formattedInputPreservesScientificNotationAndKeypadSymbols() = runTest {
        val preview = LivePreview(this, state, StandardTestDispatcher(testScheduler))
        val expression = CalculatorState("3E−2×100+2π÷π−1")
        preview.update(expression)
        advanceUntilIdle()
        assertEquals("4", state.value.result)
        assertEquals(4.0, preview.commit(expression).second.toDouble(), 1e-12)
    }
}
