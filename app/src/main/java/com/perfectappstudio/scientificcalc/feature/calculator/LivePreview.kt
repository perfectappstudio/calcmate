package com.perfectappstudio.scientificcalc.feature.calculator

import com.perfectappstudio.scientificcalc.core.model.CalculatorState
import com.perfectappstudio.scientificcalc.core.model.DisplayMode
import com.perfectappstudio.scientificcalc.core.model.MemoryManager
import com.perfectappstudio.scientificcalc.core.parser.CalcResult
import com.perfectappstudio.scientificcalc.core.parser.Evaluator
import com.perfectappstudio.scientificcalc.core.parser.Formatter
import com.perfectappstudio.scientificcalc.core.parser.Lexer
import com.perfectappstudio.scientificcalc.core.parser.ParseException
import com.perfectappstudio.scientificcalc.core.parser.Parser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** All edits and commits are ordered on the main thread. Only the math runs on a worker. */
internal class LivePreview(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<CalculatorState>,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    private var pending: Job? = null
    private val formatter = Formatter()

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    fun update(input: CalculatorState) {
        cancel()
        if (input.hasEvaluated) {
            state.value = input
            return
        }

        // Publish the keystroke once. An old answer must never be copied with a new expression.
        val immediate = immediateResult(input)
        state.value = input.copy(result = immediate.orEmpty(), error = null)
        if (immediate != null) return

        val evaluator = Evaluator(input.angleUnit, MemoryManager.variables.toMap(), MemoryManager.ans)
        pending = scope.launch {
            // Cancellation prevents a worker that finishes after Clear, = or another edit
            // from resuming here, even when the expression text later becomes identical.
            val text = withContext(worker) {
                try {
                    evaluate(input, evaluator).first
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IllegalArgumentException) {
                    ""
                } catch (_: IllegalStateException) {
                    ""
                } catch (_: ParseException) {
                    ""
                } catch (_: ArithmeticException) {
                    ""
                }
            }
            state.update { it.copy(result = text) }
        }
    }

    // '=' must commit Ans before the next action (e.g. pressing '+' immediately).
    fun commit(input: CalculatorState): Pair<String, CalcResult> {
        cancel()
        return evaluate(input, Evaluator(input.angleUnit))
    }

    private fun evaluate(input: CalculatorState, evaluator: Evaluator): Pair<String, CalcResult> {
        val ast = Parser(Lexer(input.expression).tokenize()).parse()
        val result = evaluator.evaluate(ast)
        val value = result.toDouble()
        require(value.isFinite()) { "No finite real result" }
        return formatter.formatWithSettings(value, input.displaySettings) to result
    }

    private fun immediateResult(input: CalculatorState): String? {
        val text = input.expression
        if (text.isEmpty() || text.last() in "+-−*/×÷^(,") return ""
        val settings = input.displaySettings
        // Normal mode displays up to ten decimal digits exactly before switching notation.
        if (text.length <= 10 && text.all { it in '0'..'9' } &&
            !settings.showFractions && !settings.engineeringOn &&
            (settings.mode == DisplayMode.NORM_1 || settings.mode == DisplayMode.NORM_2)
        ) {
            return if (text[0] == '0') text.trimStart('0').ifEmpty { "0" } else text
        }
        return null
    }
}
