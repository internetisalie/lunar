package net.internetisalie.lunar.lang.lexer

import com.intellij.lexer.*
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import net.internetisalie.lunar.lang.psi.LuaElementTypes
import net.internetisalie.lunar.lang.psi.LuaLazyElementTypes

class LuaLexer :
    MergingLexerAdapter(
        LongStringMergingLexerAdapter(
            LongCommentMergingLexerAdapter(
                MultiLineMergingLexerAdapter(
                    FlexAdapter(
                        _LuaLexer(null),
                    ),
                    LuaTokenTypes.SHORTCOMMENT,
                ),
            ),
        ),
        TokenSet.create(
            LuaTokenTypes.LONGCOMMENT,
            LuaTokenTypes.LONGSTRING,
            LuaTokenTypes.STRING,
            LuaTokenTypes.SHORTCOMMENT,
        ),
    ) {
    private val tokenTypes: Map<IElementType, IElementType> =
        mapOf(
            LuaTokenTypes.AMP to LuaElementTypes.AMP,
            LuaTokenTypes.AND to LuaElementTypes.AND,
            LuaTokenTypes.ASSIGN to LuaElementTypes.ASSIGN,
            LuaTokenTypes.BREAK to LuaElementTypes.BREAK,
            LuaTokenTypes.BSL to LuaElementTypes.BSL,
            LuaTokenTypes.BSR to LuaElementTypes.BSR,
            LuaTokenTypes.COLON to LuaElementTypes.COLON,
            LuaTokenTypes.COMMA to LuaElementTypes.COMMA,
            LuaTokenTypes.CONCAT to LuaElementTypes.CONCAT,
            LuaTokenTypes.DIV to LuaElementTypes.DIV,
            LuaTokenTypes.DO to LuaElementTypes.DO,
            LuaTokenTypes.DOT to LuaElementTypes.DOT,
            LuaTokenTypes.ELLIPSIS to LuaElementTypes.ELLIPSIS,
            LuaTokenTypes.ELSE to LuaElementTypes.ELSE,
            LuaTokenTypes.ELSEIF to LuaElementTypes.ELSEIF,
            LuaTokenTypes.END to LuaElementTypes.END,
            LuaTokenTypes.EQ to LuaElementTypes.EQ,
            LuaTokenTypes.EXP to LuaElementTypes.EXP,
            LuaTokenTypes.FALSE to LuaElementTypes.FALSE,
            LuaTokenTypes.FOR to LuaElementTypes.FOR,
            LuaTokenTypes.FUNCTION to LuaElementTypes.FUNCTION,
            LuaTokenTypes.GE to LuaElementTypes.GE,
            LuaTokenTypes.GETN to LuaElementTypes.GETN,
            LuaTokenTypes.GLOBAL to LuaElementTypes.GLOBAL,
            LuaTokenTypes.GOTO to LuaElementTypes.GOTO,
            LuaTokenTypes.GT to LuaElementTypes.GT,
            LuaTokenTypes.IDENTIFIER to LuaElementTypes.IDENTIFIER,
            LuaTokenTypes.IF to LuaElementTypes.IF,
            LuaTokenTypes.IN to LuaElementTypes.IN,
            LuaTokenTypes.INTDIV to LuaElementTypes.INTDIV,
            LuaTokenTypes.LBRACK to LuaElementTypes.LBRACK,
            LuaTokenTypes.LCURLY to LuaElementTypes.LCURLY,
            LuaTokenTypes.LE to LuaElementTypes.LE,
            LuaTokenTypes.LOCAL to LuaElementTypes.LOCAL,
            LuaTokenTypes.LPAREN to LuaElementTypes.LPAREN,
            LuaTokenTypes.LT to LuaElementTypes.LT,
            LuaTokenTypes.MARKER to LuaElementTypes.MARKER,
            LuaTokenTypes.MINUS to LuaElementTypes.MINUS,
            LuaTokenTypes.MOD to LuaElementTypes.MOD,
            LuaTokenTypes.MULT to LuaElementTypes.MULT,
            LuaTokenTypes.NE to LuaElementTypes.NE,
            LuaTokenTypes.NEG to LuaElementTypes.NEG,
            LuaTokenTypes.NIL to LuaElementTypes.NIL,
            LuaTokenTypes.NOT to LuaElementTypes.NOT,
            LuaTokenTypes.NUMBER to LuaElementTypes.NUMBER,
            LuaTokenTypes.OR to LuaElementTypes.OR,
            LuaTokenTypes.PIPE to LuaElementTypes.PIPE,
            LuaTokenTypes.PLUS to LuaElementTypes.PLUS,
            LuaTokenTypes.RBRACK to LuaElementTypes.RBRACK,
            LuaTokenTypes.RCURLY to LuaElementTypes.RCURLY,
            LuaTokenTypes.REPEAT to LuaElementTypes.REPEAT,
            LuaTokenTypes.RETURN to LuaElementTypes.RETURN,
            LuaTokenTypes.RPAREN to LuaElementTypes.RPAREN,
            LuaTokenTypes.SEMI to LuaElementTypes.SEMI,
            LuaTokenTypes.SHEBANG to LuaElementTypes.SHEBANG,
            LuaTokenTypes.SHORTCOMMENT to LuaElementTypes.SHORTCOMMENT,
            LuaTokenTypes.STRING to LuaElementTypes.STRING,
            LuaTokenTypes.THEN to LuaElementTypes.THEN,
            LuaTokenTypes.TRUE to LuaElementTypes.TRUE,
            LuaTokenTypes.UNTIL to LuaElementTypes.UNTIL,
            LuaTokenTypes.WHILE to LuaElementTypes.WHILE,
        )

    override fun getTokenType(): IElementType? {
        val sourceType = super.getTokenType()
        if (sourceType != null) {
            // Convert --- comments to lazy-parsed LuaCats comments
            if (sourceType == LuaTokenTypes.SHORTCOMMENT) {
                val text = super.tokenText
                if (text.startsWith("---")) {
                    val isLuaCats =
                        text.lineSequence().all { line ->
                            line.startsWith("---") || line.isBlank()
                        }
                    if (isLuaCats) {
                        return LuaLazyElementTypes.LUACATS_COMMENT
                    }
                }
            }

            val targetType = tokenTypes[sourceType]
            if (targetType != null) {
                return targetType
            }
        }
        return super.getTokenType()
    }
}

class LongStringMergingLexerAdapter(
    original: Lexer,
) : MergingLexerAdapterBase(original) {
    override fun getMergeFunction(): MergeFunction {
        return MergeFunction { type, delegate ->
            if (type != LuaTokenTypes.LONGSTRING_BEGIN) {
                return@MergeFunction type
            }

            delegate.advance()

            // Consume the leading newlines. `lua.flex`'s XLONGSTRING_BEGIN state returns
            // NL_BEFORE_LONGSTRING *without leaving the state*, so `[[` followed by a blank line
            // yields one such token per newline, not one in total. Stopping after the first ends
            // the merged STRING at `[[\n` and leaks the body as raw LONGSTRING / LONGSTRING_END
            // tokens the grammar has no rule for (BUG-392).
            while (delegate.tokenType == LuaTokenTypes.NL_BEFORE_LONGSTRING) {
                delegate.advance()
            }

            // Consume any string content
            while (delegate.tokenType == LuaTokenTypes.LONGSTRING) {
                delegate.advance()
            }

            // Consume the trailing bracket
            if (delegate.tokenType == LuaTokenTypes.LONGSTRING_END) {
                delegate.advance()
            }

            return@MergeFunction LuaElementTypes.STRING
        }
    }
}

class LongCommentMergingLexerAdapter(
    original: Lexer,
) : MergingLexerAdapterBase(original) {
    override fun getMergeFunction(): MergeFunction {
        return MergeFunction { type, delegate ->
            if (type != LuaTokenTypes.LONGCOMMENT_BEGIN) {
                return@MergeFunction type
            }

            delegate.advance()

            // Consume any comment content
            while (delegate.tokenType == LuaTokenTypes.LONGCOMMENT) {
                delegate.advance()
            }

            // Consume the trailing bracket
            if (delegate.tokenType == LuaTokenTypes.LONGCOMMENT_END) {
                delegate.advance()
            }

            return@MergeFunction LuaElementTypes.LONGCOMMENT
        }
    }
}

class MultiLineMergingLexerAdapter(
    original: Lexer,
    private val elementType: IElementType,
) : MergingLexerAdapterBase(original) {
    override fun getMergeFunction(): MergeFunction {
        return MergeFunction { type, delegate ->
            if (type != elementType) {
                return@MergeFunction type
            }

            // Consume any comment content and trailing newlines (except for the last one)
            while (delegate.tokenType == elementType) {
                delegate.advance()
                if (delegate.tokenType == TokenType.WHITE_SPACE && delegate.tokenText == "\n") {
                    val lexerPosition = delegate.currentPosition
                    delegate.advance()
                    if (delegate.tokenType != elementType || startsCatsLine(delegate)) {
                        delegate.restore(lexerPosition)
                        break
                    }
                }
            }

            return@MergeFunction elementType
        }
    }

    /** A `---` line opens a LuaCATS block, so a run of plain `--` lines must not swallow it (BUG-138). */
    private fun startsCatsLine(delegate: Lexer): Boolean =
        delegate.bufferSequence.startsWith("---", delegate.tokenStart)
}
