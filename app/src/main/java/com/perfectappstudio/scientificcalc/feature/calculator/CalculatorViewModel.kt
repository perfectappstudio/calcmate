package com.perfectappstudio.scientificcalc.feature.calculator

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.perfectappstudio.scientificcalc.core.data.AppDatabase
import com.perfectappstudio.scientificcalc.core.data.HistoryEntry
import com.perfectappstudio.scientificcalc.core.data.HistoryRepository
import com.perfectappstudio.scientificcalc.core.data.PreferencesManager
import com.perfectappstudio.scientificcalc.core.model.AngleUnit
import com.perfectappstudio.scientificcalc.core.model.CalculatorAction
import com.perfectappstudio.scientificcalc.core.model.CalculatorState
import com.perfectappstudio.scientificcalc.core.model.DisplaySettings
import com.perfectappstudio.scientificcalc.core.model.MemoryManager
import com.perfectappstudio.scientificcalc.core.parser.CalcResult
import com.perfectappstudio.scientificcalc.core.parser.Formatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CalculatorViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(CalculatorState())
    val state: StateFlow<CalculatorState> = _state.asStateFlow()

    private val preview = LivePreview(viewModelScope, _state)
    private val historyRepository by lazy {
        HistoryRepository(AppDatabase.getDatabase(application).historyDao())
    }
    val historyEntries = flow { emitAll(historyRepository.history) }.flowOn(Dispatchers.IO)

    private val functionSuffix by lazy { Regex("""(a?(?:sin|cos|tan)h?|ln|log|sqrt|cbrt|abs)\($""") }
    private var completedResult: CalcResult? = null
    private val preferences = PreferencesManager(application)

    init {
        viewModelScope.launch {
            preferences.angleUnit.distinctUntilChanged().collect { unit ->
                val angle = AngleUnit.entries.firstOrNull { it.name.equals(unit, ignoreCase = true) }
                    ?: AngleUnit.DEGREE
                applyAngleUnit(angle)
            }
        }
        viewModelScope.launch {
            preferences.displaySettings.distinctUntilChanged().collect { settings ->
                applyDisplaySettings(settings)
            }
        }
    }

    private fun edit(expression: String) {
        preview.update(_state.value.copy(expression = expression, hasEvaluated = false, showHistory = false))
    }

    fun onAction(action: CalculatorAction) {
        when (action) {
            is CalculatorAction.Digit -> onDigit(action.digit)
            is CalculatorAction.Decimal -> onDecimal()
            is CalculatorAction.Operator -> onOperator(action.symbol)
            is CalculatorAction.Function -> onFunction(action.name)
            is CalculatorAction.Constant -> onConstant(action.symbol)
            is CalculatorAction.OpenParen -> onOpenParen()
            is CalculatorAction.CloseParen -> onCloseParen()
            is CalculatorAction.Equals -> onEquals()
            is CalculatorAction.Clear -> onClear()
            is CalculatorAction.Backspace -> onBackspace()
            is CalculatorAction.ToggleSign -> onToggleSign()
            is CalculatorAction.ToggleDisplayFormat -> onToggleDisplayFormat()
            is CalculatorAction.ToggleFractionDisplay -> setDisplaySettings(
                _state.value.displaySettings.copy(showFractions = !_state.value.displaySettings.showFractions),
            )
            is CalculatorAction.ToggleAngleUnit -> onToggleAngleUnit()
            is CalculatorAction.ToggleScientific -> onToggleScientific()
            is CalculatorAction.ToggleInverse -> onToggleInverse()
            is CalculatorAction.ToggleHyperbolic -> onToggleHyperbolic()
            is CalculatorAction.ShowHistory -> onShowHistory()
            is CalculatorAction.HideHistory -> onHideHistory()
            is CalculatorAction.ReuseHistoryEntry -> onReuseHistoryEntry(action.entry)
            is CalculatorAction.DeleteHistoryEntry -> onDeleteHistoryEntry(action.entry)
            is CalculatorAction.ClearHistory -> onClearHistory()
            is CalculatorAction.StoreVariable -> onStoreVariable(action.name)
            is CalculatorAction.RecallVariable -> onRecallVariable(action.name)
            is CalculatorAction.AddToM -> onAddToM()
            is CalculatorAction.SubtractFromM -> onSubtractFromM()
            is CalculatorAction.RecallM -> onRecallM()
        }
    }

    private fun onDigit(digit: String) {
        val current = _state.value
        val newExpression = if (current.hasEvaluated) digit else current.expression + digit
        edit(newExpression)
    }

    private fun onDecimal() {
        val current = _state.value
        val currentNumber = current.expression.takeLastWhile { it.isDigit() || it == '.' }
        if (!current.hasEvaluated && '.' in currentNumber) return
        val newExpression = when {
            current.hasEvaluated -> "0."
            currentNumber.isEmpty() -> current.expression + "0."
            else -> current.expression + "."
        }
        edit(newExpression)
    }

    private fun onOperator(symbol: String) {
        val current = _state.value
        val base = if (current.hasEvaluated && current.result.isNotEmpty()) {
            "Ans"
        } else {
            current.expression
        }
        edit(base + symbol)
    }

    private fun onFunction(name: String) {
        val current = _state.value
        val resolvedName = resolveFunctionName(name)
        val append = "$resolvedName("
        val newExpression = if (current.hasEvaluated) append else current.expression + append
        edit(newExpression)
    }

    private fun resolveFunctionName(baseName: String): String {
        val current = _state.value
        val isInv = current.isInverse
        val isHyp = current.isHyperbolic

        return when {
            isInv && isHyp -> when (baseName) {
                "sin" -> "asinh"
                "cos" -> "acosh"
                "tan" -> "atanh"
                else -> baseName
            }
            isInv -> when (baseName) {
                "sin" -> "asin"
                "cos" -> "acos"
                "tan" -> "atan"
                else -> baseName
            }
            isHyp -> when (baseName) {
                "sin" -> "sinh"
                "cos" -> "cosh"
                "tan" -> "tanh"
                else -> baseName
            }
            else -> baseName
        }
    }

    private fun onConstant(symbol: String) {
        val current = _state.value
        val base = if (current.hasEvaluated) "" else current.expression
        val multiply = base.lastOrNull()?.let { it.isDigit() || it in ").!%πeABCDEFMXY" } == true || base.endsWith("Ans")
        val newExpression = base + (if (multiply) "×" else "") + symbol
        edit(newExpression)
    }

    private fun onOpenParen() {
        val current = _state.value
        val newExpression = if (current.hasEvaluated) "(" else current.expression + "("
        edit(newExpression)
    }

    private fun onCloseParen() {
        edit(_state.value.expression + ")")
    }

    private fun onEquals() {
        val current = _state.value
        if (current.expression.isBlank()) return

        try {
            val (displayStr, calcResult) = preview.commit(current)
            completedResult = calcResult
            MemoryManager.ans = calcResult
            _state.update {
                it.copy(
                    result = displayStr,
                    error = null,
                    hasEvaluated = true,
                )
            }
            // Save to history
            val formatName = if (current.displaySettings.showFractions) {
                "fraction_${current.displaySettings.fractionFormat.name.lowercase()}"
            } else current.displaySettings.mode.name.lowercase()
            viewModelScope.launch(Dispatchers.IO) {
                historyRepository.addEntry(current.expression, displayStr, formatName)
            }
        } catch (_: Exception) {
            _state.update {
                it.copy(
                    error = "Check the expression or the function's domain",
                    result = "",
                    hasEvaluated = false,
                )
            }
        }
    }

    private fun onClear() = edit("")

    private fun onBackspace() {
        val current = _state.value
        if (current.expression.isEmpty()) return

        // Check if the expression ends with a function name + "("
        val match = if (current.expression.endsWith('(')) functionSuffix.find(current.expression) else null

        val newExpression = if (match != null) {
            current.expression.removeRange(match.range)
        } else {
            current.expression.dropLast(1)
        }

        edit(newExpression)
    }

    private fun onToggleSign() {
        val current = _state.value
        if (current.expression.isEmpty()) return

        val newExpression = if (current.hasEvaluated) {
            "-(${completedResult?.toDouble() ?: return})"
        } else if (current.expression.startsWith("-(") && current.expression.endsWith(")")) {
            // Remove negation wrapper: -(expr) -> expr
            current.expression.removePrefix("-(").removeSuffix(")")
        } else {
            // Wrap entire expression in negation
            "-(${current.expression})"
        }

        edit(newExpression)
    }

    private fun onToggleDisplayFormat() {
        val currentMode = _state.value.displaySettings.mode
        val nextMode = com.perfectappstudio.scientificcalc.core.model.DisplayMode.entries.let { modes ->
            val idx = modes.indexOf(currentMode)
            modes[(idx + 1) % modes.size]
        }
        val digits = when (nextMode) {
            com.perfectappstudio.scientificcalc.core.model.DisplayMode.FIX -> _state.value.displaySettings.digits.coerceIn(0, 9)
            com.perfectappstudio.scientificcalc.core.model.DisplayMode.SCI -> _state.value.displaySettings.digits.coerceIn(1, 10)
            else -> _state.value.displaySettings.digits
        }
        val nextSettings = _state.value.displaySettings.copy(mode = nextMode, digits = digits)
        setDisplaySettings(nextSettings)
    }

    private fun onToggleAngleUnit() {
        val nextUnit = when (_state.value.angleUnit) {
            AngleUnit.DEGREE -> AngleUnit.RADIAN
            AngleUnit.RADIAN -> AngleUnit.GRADIAN
            AngleUnit.GRADIAN -> AngleUnit.DEGREE
        }
        setAngleUnit(nextUnit)
    }

    private fun applyAngleUnit(unit: AngleUnit) {
        val current = _state.value
        if (unit != current.angleUnit) preview.update(current.copy(angleUnit = unit))
    }

    fun setAngleUnit(unit: AngleUnit) {
        applyAngleUnit(unit)
        viewModelScope.launch { preferences.setAngleUnit(unit.name.lowercase()) }
    }

    fun setDisplaySettings(settings: DisplaySettings) {
        applyDisplaySettings(settings)
        viewModelScope.launch { preferences.setDisplaySettings(settings) }
    }

    fun useToolResult(value: Double) {
        require(value.isFinite())
        preview.cancel()
        val result = CalcResult.RealResult(value)
        completedResult = result
        MemoryManager.ans = result
        _state.update {
            it.copy(expression = value.toString(), result = Formatter().formatWithSettings(value, it.displaySettings),
                error = null, hasEvaluated = true)
        }
    }

    private fun applyDisplaySettings(settings: DisplaySettings) {
        val current = _state.value
        if (settings == current.displaySettings) return
        val next = current.copy(displaySettings = settings)
        val completed = completedResult
        if (current.hasEvaluated && completed != null) {
            _state.value = next.copy(result = Formatter().formatWithSettings(completed.toDouble(), settings))
        } else {
            preview.update(next)
        }
    }

    private fun onToggleScientific() {
        _state.update { it.copy(isScientificExpanded = !it.isScientificExpanded) }
    }

    private fun onToggleInverse() {
        _state.update { it.copy(isInverse = !it.isInverse) }
    }

    private fun onToggleHyperbolic() {
        _state.update { it.copy(isHyperbolic = !it.isHyperbolic) }
    }

    // -- History actions --

    private fun onShowHistory() {
        _state.update { it.copy(showHistory = true) }
    }

    private fun onHideHistory() {
        _state.update { it.copy(showHistory = false) }
    }

    private fun onReuseHistoryEntry(entry: HistoryEntry) = edit(entry.expression)

    private fun onDeleteHistoryEntry(entry: HistoryEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            historyRepository.deleteEntry(entry)
        }
    }

    private fun onClearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            historyRepository.clearAll()
        }
    }

    private fun onStoreVariable(name: Char) {
        val current = _state.value
        if (!current.hasEvaluated || current.result.isEmpty()) return
        try {
            MemoryManager.storeVariable(name, completedResult ?: return)
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun onRecallVariable(name: Char) {
        val recalled = MemoryManager.recallVariable(name)
        val current = _state.value
        val insertText = if (name == 'M' || name in 'A'..'F' || name == 'X' || name == 'Y') {
            name.toString()
        } else {
            recalled.toDouble().toString()
        }
        val newExpression = if (current.hasEvaluated) insertText else current.expression + insertText
        edit(newExpression)
    }

    private fun onAddToM() {
        val current = _state.value
        if (!current.hasEvaluated || current.result.isEmpty()) return
        try {
            MemoryManager.addToM(completedResult?.toDouble() ?: return)
            _state.update { it.copy(mIndicator = MemoryManager.independentM != 0.0) }
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun onSubtractFromM() {
        val current = _state.value
        if (!current.hasEvaluated || current.result.isEmpty()) return
        try {
            MemoryManager.subtractFromM(completedResult?.toDouble() ?: return)
            _state.update { it.copy(mIndicator = MemoryManager.independentM != 0.0) }
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun onRecallM() {
        onRecallVariable('M')
    }
}
