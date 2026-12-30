package com.perfectappstudio.scientificcalc.feature.graphing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.perfectappstudio.scientificcalc.core.model.GraphFunction
import com.perfectappstudio.scientificcalc.core.model.GraphState
import com.perfectappstudio.scientificcalc.core.model.TracePoint
import com.perfectappstudio.scientificcalc.core.model.Viewport
import com.perfectappstudio.scientificcalc.core.parser.ASTNode
import com.perfectappstudio.scientificcalc.core.parser.Evaluator
import com.perfectappstudio.scientificcalc.core.parser.Lexer
import com.perfectappstudio.scientificcalc.core.parser.ParseException
import com.perfectappstudio.scientificcalc.core.parser.Parser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class GraphViewModel(private val worker: CoroutineDispatcher = Dispatchers.Default) : ViewModel() {

    companion object {
        private const val MAX_FUNCTIONS = 8
        private const val SAMPLE_COUNT = 500

        val FUNCTION_COLORS = listOf(
            0xFFD0BCFF,
            0xFFEFB8C8,
            0xFF80CBC4,
            0xFFFFCC80,
            0xFF90CAF9,
            0xFFA5D6A7,
            0xFFEF9A9A,
            0xFFCE93D8,
        )
    }

    private val _state = MutableStateFlow(GraphState())
    val state: StateFlow<GraphState> = _state.asStateFlow()

    private var nextId = 0
    private val validations = mutableMapOf<Int, Job>()
    private var tracing: Job? = null

    // One entry per formula, shared by validation, sampling and tracing. Edits
    // cannot accumulate an unbounded history of trees, including invalid text.
    private val parsed = object : LinkedHashMap<String, ASTNode?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ASTNode?>) =
            size > MAX_FUNCTIONS * 2
    }

    private fun compile(expression: String): ASTNode? = synchronized(parsed) {
        if (parsed.containsKey(expression)) return@synchronized parsed[expression]
        val ast = try {
            Parser(Lexer(expression).tokenize()).parse()
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: ParseException) {
            null
        }
        parsed[expression] = ast
        ast
    }

    fun addFunction() {
        val current = _state.value.functions
        if (current.size >= MAX_FUNCTIONS) return

        val colorIndex = current.size % FUNCTION_COLORS.size
        val newFunction = GraphFunction(
            id = nextId++,
            expression = "",
            color = FUNCTION_COLORS[colorIndex],
        )
        _state.update { it.copy(functions = it.functions + newFunction) }
    }

    fun removeFunction(id: Int) {
        validations.remove(id)?.cancel()
        tracing?.cancel()
        _state.update { state ->
            val updated = state.functions.filter { it.id != id }
            val tracePoint = if (state.tracePoint?.functionId == id) null else state.tracePoint
            state.copy(functions = updated, tracePoint = tracePoint, isTracing = tracePoint != null)
        }
    }

    fun updateFunction(id: Int, expression: String) {
        val current = _state.value.functions.firstOrNull { it.id == id } ?: return
        if (current.expression == expression) return
        validations.remove(id)?.cancel()
        tracing?.cancel()
        // Reflect each keystroke immediately. A slow validation must never
        // replace the input with an older expression.
        _state.update { state ->
            val trace = state.tracePoint?.takeUnless { it.functionId == id }
            state.copy(
                functions = state.functions.map {
                    if (it.id == id) it.copy(expression = expression, isValid = true) else it
                },
                tracePoint = trace,
                isTracing = trace != null,
            )
        }
        if (expression.isBlank()) return
        validations[id] = viewModelScope.launch {
            if (withContext(worker) { compile(expression) } == null) {
                _state.update { state ->
                    state.copy(functions = state.functions.map {
                        if (it.id == id && it.expression == expression) it.copy(isValid = false) else it
                    })
                }
            }
        }
    }

    fun setViewport(viewport: Viewport) {
        val width = viewport.xMax - viewport.xMin
        val height = viewport.yMax - viewport.yMin
        if (!width.isFinite() || !height.isFinite() || width <= 0 || height <= 0) return
        tracing?.cancel()
        _state.update { it.copy(viewport = viewport) }
    }

    fun resetZoom() {
        tracing?.cancel()
        _state.update { it.copy(viewport = Viewport(), tracePoint = null, isTracing = false) }
    }

    fun trace(screenX: Float, screenY: Float, canvasWidth: Float, canvasHeight: Float) {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return
        tracing?.cancel()
        val snapshot = _state.value
        tracing = viewModelScope.launch {
            val viewport = snapshot.viewport
            val mathX = viewport.xMin + (screenX / canvasWidth) * (viewport.xMax - viewport.xMin)
            val mathY = viewport.yMax - (screenY / canvasHeight) * (viewport.yMax - viewport.yMin)

            val trace = withContext(worker) {
                var closest: TracePoint? = null
                var bestDistance = Double.POSITIVE_INFINITY
                for (func in snapshot.functions) {
                    if (!func.isValid || func.expression.isBlank()) continue
                    val y = evaluateAt(func.expression, mathX)
                    val distance = abs(y - mathY)
                    if (y.isFinite() && distance < bestDistance) {
                        bestDistance = distance
                        closest = TracePoint(func.id, mathX, y)
                    }
                }
                closest
            }
            _state.update { it.copy(tracePoint = trace, isTracing = trace != null) }
        }
    }

    fun dismissTrace() {
        tracing?.cancel()
        _state.update { it.copy(tracePoint = null, isTracing = false) }
    }

    fun evaluateAt(expression: String, x: Double): Double {
        val ast = compile(expression) ?: return Double.NaN
        return evaluatePoint(Evaluator(), ast, x)
    }

    fun sampleFunction(
        expression: String,
        count: Int = SAMPLE_COUNT,
        viewport: Viewport = _state.value.viewport,
        job: Job? = null,
    ): GraphSamples {
        require(count > 0)
        val ast = compile(expression)
        val evaluator = Evaluator()
        val dx = (viewport.xMax - viewport.xMin) / count
        val ys = DoubleArray(count + 1) { i ->
            if (i % 32 == 0) job?.ensureActive()
            if (ast == null) Double.NaN else evaluatePoint(evaluator, ast, viewport.xMin + i * dx)
        }
        return GraphSamples(viewport.xMin, viewport.xMax, ys)
    }

    private fun evaluatePoint(evaluator: Evaluator, ast: ASTNode, x: Double): Double =
        try {
            evaluator.evaluateAt(ast, x)
        } catch (_: ArithmeticException) {
            Double.NaN
        } catch (_: IllegalStateException) {
            Double.NaN
        }
}

/** The canvas reads y directly. The regular x grid only needs an origin and a stride. */
class GraphSamples(
    val xMin: Double,
    val xMax: Double,
    val ys: DoubleArray,
) {
    val dx = (xMax - xMin) / ys.lastIndex
}
