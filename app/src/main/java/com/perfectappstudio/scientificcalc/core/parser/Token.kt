package com.perfectappstudio.scientificcalc.core.parser

enum class TokenType {
    NUMBER,
    PLUS, MINUS, MULTIPLY, DIVIDE, POWER,
    LPAREN, RPAREN,
    MOD, FACTORIAL,
    SIN, COS, TAN,
    ASIN, ACOS, ATAN,
    SINH, COSH, TANH,
    ASINH, ACOSH, ATANH,
    LN, LOG, LOG_BASE,
    SQRT, CBRT, ABS,
    PI, E,
    NPR, NCR,
    COMMA,
    VARIABLE, ANS,
    PERCENT, RANDOM,
    EOF
}

data class Token(
    val type: TokenType,
    val value: String = ""
)

internal val TokenType.isFunction: Boolean
    get() = when (this) {
        TokenType.SIN, TokenType.COS, TokenType.TAN,
        TokenType.ASIN, TokenType.ACOS, TokenType.ATAN,
        TokenType.SINH, TokenType.COSH, TokenType.TANH,
        TokenType.ASINH, TokenType.ACOSH, TokenType.ATANH,
        TokenType.LN, TokenType.LOG, TokenType.SQRT, TokenType.CBRT, TokenType.ABS,
        TokenType.NPR, TokenType.NCR -> true
        else -> false
    }
