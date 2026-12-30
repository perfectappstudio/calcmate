package com.perfectappstudio.scientificcalc.core.parser

import com.perfectappstudio.scientificcalc.core.math.Combinatorics
import com.perfectappstudio.scientificcalc.core.math.RandomUtil
import com.perfectappstudio.scientificcalc.core.model.AngleUnit
import com.perfectappstudio.scientificcalc.core.model.MemoryManager
import kotlin.math.*

class Evaluator(
    private val angleUnit: AngleUnit = AngleUnit.RADIAN,
    private val variables: Map<Char, CalcResult> = emptyMap(),
    private val answer: CalcResult? = null,
) {

    // A bare variable or Ans may carry a non-real result. Arithmetic is scalar.
    fun evaluate(node: ASTNode): CalcResult = when (node) {
        is ASTNode.VariableNode -> evaluateVariable(node)
        is ASTNode.AnsNode -> evaluateAns()
        else -> CalcResult.RealResult(value(node, 0.0, bindX = false))
    }

    /** Bind x for this traversal only, without replacing text or modifying calculator memory. */
    fun evaluateAt(node: ASTNode, x: Double): Double = value(node, x, bindX = true)

    private fun value(node: ASTNode, x: Double, bindX: Boolean): Double = when (node) {
        is ASTNode.NumberNode -> node.value
        is ASTNode.ConstantNode -> evaluateConstant(node)
        is ASTNode.NegationNode -> -value(node.operand, x, bindX)
        is ASTNode.BinaryOpNode -> evaluateBinaryOp(
            node.op, value(node.left, x, bindX), value(node.right, x, bindX),
        )
        is ASTNode.UnaryFuncNode -> evaluateUnaryFunc(node.func, value(node.argument, x, bindX))
        is ASTNode.LogBaseNode -> {
            val base = value(node.base, x, bindX)
            log(value(node.argument, x, bindX), base)
        }
        is ASTNode.PermCombNode -> evaluatePermComb(
            node.type, value(node.n, x, bindX), value(node.r, x, bindX),
        )
        is ASTNode.FactorialNode -> evaluateFactorial(value(node.operand, x, bindX))
        is ASTNode.VariableNode -> if (bindX && node.name == 'X') x else evaluateVariable(node).toDouble()
        is ASTNode.AnsNode -> evaluateAns().toDouble()
        is ASTNode.PercentNode -> value(node.operand, x, bindX) / 100.0
        is ASTNode.RandomNode -> RandomUtil.randomNumber()
    }

    private fun evaluateConstant(node: ASTNode.ConstantNode): Double = when (node.type) {
        TokenType.PI -> PI
        TokenType.E -> E
        else -> Double.NaN
    }

    private fun evaluateBinaryOp(op: TokenType, left: Double, right: Double): Double {
        return when (op) {
            TokenType.PLUS -> left + right
            TokenType.MINUS -> left - right
            TokenType.MULTIPLY -> left * right
            TokenType.DIVIDE -> left / right
            TokenType.MOD -> left % right
            TokenType.POWER -> left.pow(right)
            else -> Double.NaN
        }
    }

    private fun evaluateUnaryFunc(func: TokenType, arg: Double): Double {
        return when (func) {
            TokenType.SIN -> sin(toRadians(arg))
            TokenType.COS -> cos(toRadians(arg))
            TokenType.TAN -> {
                val radians = toRadians(arg)
                if (abs(cos(radians)) < 1e-15) Double.NaN else tan(radians)
            }

            TokenType.ASIN -> fromRadians(asin(arg))
            TokenType.ACOS -> fromRadians(acos(arg))
            TokenType.ATAN -> fromRadians(atan(arg))

            TokenType.SINH -> sinh(arg)
            TokenType.COSH -> cosh(arg)
            TokenType.TANH -> tanh(arg)

            TokenType.ASINH -> asinh(arg)
            TokenType.ACOSH -> acosh(arg)
            TokenType.ATANH -> atanh(arg)

            TokenType.LN -> ln(arg)
            TokenType.LOG -> log10(arg)
            TokenType.SQRT -> sqrt(arg)
            TokenType.CBRT -> cbrt(arg)
            TokenType.ABS -> abs(arg)

            else -> Double.NaN
        }
    }

    private fun evaluatePermComb(type: TokenType, n: Double, r: Double): Double {
        if (!n.isFinite() || !r.isFinite() || n != floor(n) || r != floor(r) ||
            n < 0 || r < 0 || n > 9_007_199_254_740_991.0 || r > 9_007_199_254_740_991.0) return Double.NaN
        return when (type) {
            TokenType.NPR -> Combinatorics.nPr(n.toLong(), r.toLong())
            TokenType.NCR -> Combinatorics.nCr(n.toLong(), r.toLong())
            else -> Double.NaN
        }
    }

    private fun evaluateFactorial(value: Double): Double {
        if (value < 0 || value != floor(value)) return Double.NaN
        return Combinatorics.factorial(value.toLong())
    }

    private fun evaluateVariable(node: ASTNode.VariableNode): CalcResult {
        return variables[node.name] ?: MemoryManager.recallVariable(node.name)
    }

    private fun evaluateAns(): CalcResult {
        return answer ?: MemoryManager.ans
    }

    private fun toRadians(value: Double): Double = when (angleUnit) {
        AngleUnit.DEGREE -> Math.toRadians(value)
        AngleUnit.RADIAN -> value
        AngleUnit.GRADIAN -> value * PI / 200.0
    }

    private fun fromRadians(value: Double): Double = when (angleUnit) {
        AngleUnit.DEGREE -> Math.toDegrees(value)
        AngleUnit.RADIAN -> value
        AngleUnit.GRADIAN -> value * 200.0 / PI
    }
}
