package com.perfectappstudio.scientificcalc.feature.graphing

import com.perfectappstudio.scientificcalc.core.math.NewtonResult
import com.perfectappstudio.scientificcalc.core.math.NewtonSolver
import com.perfectappstudio.scientificcalc.core.model.MemoryManager
import com.perfectappstudio.scientificcalc.core.model.Viewport
import com.perfectappstudio.scientificcalc.core.parser.CalcResult
import com.perfectappstudio.scientificcalc.core.parser.Evaluator
import com.perfectappstudio.scientificcalc.core.parser.Lexer
import com.perfectappstudio.scientificcalc.core.parser.Parser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(ExperimentalCoroutinesApi::class)
class GraphViewModelTest {
    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() {
        Dispatchers.resetMain()
        MemoryManager.clearAll()
    }

    @Test fun bindsXWithoutStringSubstitutionOrOverwritingStoredX() {
        MemoryManager.storeVariable('X', CalcResult.RealResult(91.0))
        val model = GraphViewModel()
        for (x in listOf(3.0, -3.0, 0.0, 1e-12, -1.25)) {
            assertEquals(2 * x, model.evaluateAt("2x", x), 1e-15)
            assertEquals(x * x, model.evaluateAt("X^2", x), 1e-15)
            assertEquals(-x * x, model.evaluateAt("−x^2", x), 1e-15)
            assertEquals(2 * x * sin(x), model.evaluateAt("2x*sin(x)", x), 1e-15)
        }
        val solved = NewtonSolver.solve("2X−6", initialGuess = 2.0)
        assertEquals(3.0, (solved as NewtonResult.Solution).x, 1e-9)
        assertEquals(91.0, MemoryManager.recallVariable('X').toDouble(), 0.0)
    }

    @Test fun samplesTheCapturedRangeAndKeepsDomainGaps() {
        val model = GraphViewModel()
        val vp = Viewport(xMin = -2.0, xMax = 2.0)
        model.setViewport(Viewport(xMin = 1.0, xMax = 2.0))
        val points = model.sampleFunction("sqrt(x)", viewport = vp)
        assertEquals(501, points.ys.size)
        assertEquals(-2.0, points.xMin, 0.0)
        for (i in points.ys.indices) {
            val x = points.xMin + i * points.dx
            if (x < 0) assertTrue(points.ys[i].isNaN())
            else assertEquals(sqrt(x), points.ys[i], 1e-14)
        }
        assertTrue(model.evaluateAt("sin(", 1.0).isNaN())
        assertFalse(model.evaluateAt("1/x", 0.0).isFinite())
        assertTrue(model.sampleFunction("x+", 10).ys.all(Double::isNaN))
    }

    @Test fun cachedSyntaxDoesNotCacheAnswersOrVariableValues() {
        val model = GraphViewModel()
        for (k in 1..3) {
            MemoryManager.ans = CalcResult.RealResult(k.toDouble())
            MemoryManager.storeVariable('A', CalcResult.RealResult(2.0 * k))
            assertEquals(3.0 * k + 1, model.evaluateAt("A+Ans+x", 1.0), 0.0)
        }
        val complex = CalcResult.ComplexResult(1.0, 2.0)
        val ast = Parser(Lexer("A").tokenize()).parse()
        assertSame(complex, Evaluator(variables = mapOf('A' to complex)).evaluate(ast))
    }

    @Test fun editsAndTraceUseOnlyTheLatestFunction() = runTest {
        val model = GraphViewModel(StandardTestDispatcher(testScheduler))
        model.addFunction()
        model.updateFunction(0, "x+")
        model.updateFunction(0, "2x")
        assertEquals("2x", model.state.value.functions.single().expression)
        advanceUntilIdle()
        assertTrue(model.state.value.functions.single().isValid)
        model.trace(60f, 10f, 100f, 100f)
        advanceUntilIdle()
        assertEquals(4.0, model.state.value.tracePoint!!.y, 1e-5)
        model.updateFunction(0, "sin(")
        advanceUntilIdle()
        assertNull(model.state.value.tracePoint)
        assertFalse(model.state.value.functions.single().isValid)
        model.updateFunction(0, "x")
        model.trace(0f, 50f, 100f, 100f)
        model.removeFunction(0)
        advanceUntilIdle()
        assertFalse(model.state.value.isTracing)
        assertTrue(model.state.value.functions.isEmpty())
    }

    @Test fun invalidRangesCannotStallDrawing() {
        val model = GraphViewModel()
        model.setViewport(Viewport(xMin = 2.0, xMax = 2.0))
        model.setViewport(Viewport(yMin = Double.NEGATIVE_INFINITY))
        assertEquals(Viewport(), model.state.value.viewport)
    }

    @Test(expected = CancellationException::class)
    fun cancelledViewportStopsSampling() {
        GraphViewModel().sampleFunction("sin(x)", job = Job().also { it.cancel() })
    }
}
