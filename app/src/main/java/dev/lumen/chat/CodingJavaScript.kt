package dev.lumen.chat

import java.util.concurrent.CancellationException

/** Small interpretable ECMAScript subset, not Node or a WebView. The source
 * language has no objects, functions, host references, network, imports or
 * filesystem instructions. Every token, parse level, value and execution
 * step is bounded; there is no delegated engine with unmetered native calls. */
internal object CodingJavaScript {
    private const val MAX_SOURCE = 24 * 1024
    private const val MAX_TOKENS = 4096
    private const val MAX_DEPTH = 32
    private const val MAX_STRING = 4096
    private const val MAX_VARIABLES = 96
    private const val MAX_STEPS = 25_000
    private const val DEADLINE_NS = 1_000_000_000L
    private const val MAX_LOG_ARGS = 12
    private val mathConstants=mapOf("PI" to Math.PI,"E" to Math.E)
    private val mathUnary=setOf("abs","sqrt","floor","ceil","sin","cos","tan","exp","log")
    private val mathVariadic=setOf("min","max")

    private enum class Kind { NUMBER, STRING, NAME, SYMBOL, END }
    private data class Token(val kind: Kind, val text: String, val line: Int)
    private class Syntax(val line: Int, message: String) : Exception(message)
    private class Runtime(val line: Int, message: String) : Exception(message)
    private class Budget : Exception()
    private class OutputLimit : Exception()

    fun run(source: String, check: () -> Unit): CodingTerminal.Result {
        if (source.length > MAX_SOURCE || source.toByteArray(Charsets.UTF_8).size > MAX_SOURCE)
            return CodingTerminal.Result(stderr = "JavaScript source exceeds 24 KiB.\n", exitCode = 2)
        val out = CodingTerminal.Output()
        val err = CodingTerminal.Output()
        fun result(exit: Int): CodingTerminal.Result {
            val a = out.result()
            val b = err.result()
            return CodingTerminal.Result(a.stdout, b.stdout, exit, a.truncated || b.truncated)
        }
        return try {
            check()
            val tokens = Lexer(source, check).read()
            val tree = Parser(tokens, check).program()
            Engine(out, err, check).run(tree)
            check()
            result(0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Syntax) {
            err.append("JavaScript syntax at line ${e.line}: ${e.message}\n")
            result(2)
        } catch (e: Runtime) {
            err.append("JavaScript error at line ${e.line}: ${e.message}\n")
            result(1)
        } catch (_: Budget) {
            err.append("JavaScript stopped: execution limit exceeded.\n")
            result(124)
        } catch (_: OutputLimit) {
            val limited=result(125)
            limited.copy(stderr=(if(limited.stderr.length<MAX_STRING)limited.stderr else "")+"JavaScript stopped: output limit exceeded.\n",truncated=true)
        }
    }

    private class Lexer(private val source: String, private val check: () -> Unit) {
        private var at = 0
        private var line = 1
        private val tokens = ArrayList<Token>()
        private val multi = listOf("===", "!==", "&&", "||", "<=", ">=", "++", "--", "+=", "-=", "*=", "/=", "%=")
        private fun peek(shift: Int = 0) = source.getOrNull(at + shift)
        private fun syntax(message: String): Nothing = throw Syntax(line, message)
        private fun take(): Char = source[at++].also {
            if (it == '\n' || (it == '\r' && peek() != '\n')) line++
            if (at and 255 == 0) check()
        }
        fun read(): List<Token> {
            if (peek() == '\uFEFF') take()
            while (at < source.length) {
                val c = source[at]
                when {
                    c.isWhitespace() -> take()
                    c == '/' && peek(1) == '/' -> {
                        take(); take(); while (peek() != null && peek() !in listOf('\r', '\n')) take()
                    }
                    c == '/' && peek(1) == '*' -> {
                        take(); take()
                        while (peek() != '*' || peek(1) != '/') {
                            if (peek() == null) syntax("Unterminated block comment.")
                            take()
                        }
                        take(); take()
                    }
                    c == '\'' || c == '"' -> add(Kind.STRING, string(), line)
                    c in '0'..'9' || c == '.' && peek(1)?.let { it in '0'..'9' } == true -> number()
                    identifierStart(c) -> name()
                    else -> {
                        val symbol = multi.firstOrNull { source.startsWith(it, at) }
                        if (symbol != null) { add(Kind.SYMBOL, symbol, line); repeat(symbol.length) { take() } }
                        else if (c in "{}();,.=+-*/%<>!") { add(Kind.SYMBOL, c.toString(), line); take() }
                        else syntax("Unsupported token in the Work JavaScript subset.")
                    }
                }
            }
            add(Kind.END, "", line)
            return tokens
        }
        private fun add(kind: Kind, text: String, row: Int) {
            if (tokens.size >= MAX_TOKENS) syntax("Program has too many tokens.")
            tokens += Token(kind, text, row)
        }
        private fun identifierStart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == '$'
        private fun identifierPart(c: Char) = identifierStart(c) || c in '0'..'9'
        private fun name() {
            val start = at
            while (peek()?.let(::identifierPart) == true) take()
            if (at - start > 64) syntax("Identifier is too long.")
            add(Kind.NAME, source.substring(start, at), line)
        }
        private fun digits() { while (peek()?.let { it in '0'..'9' } == true) take() }
        private fun number() {
            val start = at
            if (peek() != '.') {
                if (peek() == '0') {
                    take()
                    if (peek()?.let { it in '0'..'9' } == true) syntax("Leading-zero number is unsupported.")
                } else digits()
            }
            if (peek() == '.') { take(); digits() }
            if (peek() == 'e' || peek() == 'E') {
                take(); if (peek() == '+' || peek() == '-') take()
                if (peek()?.let { it in '0'..'9' } != true) syntax("Invalid exponent.")
                digits()
            }
            if (at - start > 80 || peek()?.let(::identifierStart) == true) syntax("Invalid numeric literal.")
            add(Kind.NUMBER, source.substring(start, at), line)
        }
        private fun string(): String {
            val quote = take()
            val value = StringBuilder()
            while (at < source.length) {
                val c = take()
                if (c == quote) return value.toString()
                if (c == '\n' || c == '\r') syntax("Unterminated string.")
                if (c == '\\') {
                    val e = peek() ?: syntax("Unterminated string escape.")
                    take()
                    value.append(when (e) {
                        '\\', '\'', '"', '/' -> e
                        'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; 'b' -> '\b'; 'f' -> '\u000c'; 'v' -> '\u000b'
                        '0' -> { if (peek()?.let { it in '0'..'9' } == true) syntax("Octal escapes are unsupported."); '\u0000' }
                        'u', 'x' -> {
                            var code = 0
                            repeat(if (e == 'u') 4 else 2) {
                                if (peek() == null) syntax("Incomplete hexadecimal escape.")
                                val d = Character.digit(take(), 16)
                                if (d < 0) syntax("Invalid hexadecimal escape.")
                                code = code * 16 + d
                            }
                            code.toChar()
                        }
                        else -> syntax("Unsupported string escape.")
                    })
                } else value.append(c)
                if (value.length > MAX_STRING) syntax("String literal is too long.")
            }
            syntax("Unterminated string.")
        }
    }

    private sealed interface Value {
        data class Num(val value: Double) : Value
        data class Str(val value: String) : Value
        data class Bool(val value: Boolean) : Value
        data object Null : Value
        data object Undefined : Value
    }
    private sealed interface Expr {
        val line: Int
        val depth: Int
        data class Literal(val value: Value, override val line: Int) : Expr { override val depth = 1 }
        data class Var(val name: String, override val line: Int) : Expr { override val depth = 1 }
        data class MathMember(val name:String,val args:List<Expr>?,override val line:Int):Expr {
            override val depth=1+(args?.maxOfOrNull{it.depth}?:0)
        }
        data class Unary(val op: String, val expression: Expr, override val line: Int) : Expr { override val depth = 1 + expression.depth }
        data class Bin(val left: Expr, val op: String, val right: Expr, override val line: Int) : Expr { override val depth = 1 + maxOf(left.depth, right.depth) }
    }
    private sealed interface Stmt {
        val line: Int
        data class Block(val items: List<Stmt>, override val line: Int) : Stmt
        data class Decl(val name: String, val immutable: Boolean, val init: Expr?, override val line: Int) : Stmt
        data class Assign(val name: String, val op: String, val expression: Expr?, override val line: Int) : Stmt
        data class Log(val error: Boolean, val values: List<Expr>, override val line: Int) : Stmt
        data class Branch(val condition: Expr, val yes: Block, val no: Stmt?, override val line: Int) : Stmt
        data class While(val condition: Expr, val body: Block, override val line: Int) : Stmt
        data class For(val init: Stmt?, val condition: Expr?, val step: Assign?, val body: Block, override val line: Int) : Stmt
        data class Empty(override val line: Int) : Stmt
    }

    private class Parser(private val tokens: List<Token>, private val check: () -> Unit) {
        private var at = 0
        private var nesting = 0
        private val reserved = setOf("let", "const", "if", "else", "for", "while", "true", "false", "null", "undefined", "console",
            "return", "function", "new", "class", "throw", "try", "catch", "var", "import", "export", "break", "continue",
            "typeof", "void", "delete", "in", "instanceof", "this", "with", "switch", "case", "default", "do", "super",
            "yield", "await", "debugger", "enum", "implements", "interface", "package", "private", "protected", "public", "static")
        private val levels = listOf(setOf("||"), setOf("&&"), setOf("===", "!=="), setOf("<", "<=", ">", ">="),
            setOf("+", "-"), setOf("*", "/", "%"))
        private fun current() = tokens[minOf(at, tokens.lastIndex)]
        private fun bad(message: String): Nothing = throw Syntax(current().line, message)
        private fun take(): Token = current().also { if (at < tokens.lastIndex) at++; if (at and 127 == 0) check() }
        private fun isText(text: String): Boolean = current().kind in setOf(Kind.NAME, Kind.SYMBOL) && current().text == text
        private fun accept(text: String): Boolean = isText(text).also { if (it) take() }
        private fun need(text: String): Token = if (isText(text)) take() else bad("Expected '$text'.")
        private fun name(): Token {
            if (current().kind != Kind.NAME || current().text in reserved) bad("Expected a variable name.")
            return take()
        }
        private fun <T> nested(block: () -> T): T {
            if (++nesting > MAX_DEPTH) bad("Syntax nesting is too deep.")
            return try { block() } finally { nesting-- }
        }
        private fun end() { if (!accept(";") && !isText("}") && current().kind != Kind.END) bad("Expected ';'.") }
        fun program(): List<Stmt> = checkedStatements(buildList { while (current().kind != Kind.END) add(statement()) })
        private fun checkedStatements(items:List<Stmt>):List<Stmt>{
            val names=HashSet<String>()
            for(item in items)if(item is Stmt.Decl&&!names.add(item.name))throw Syntax(item.line,"Variable already declared: ${item.name}.")
            return items
        }
        private fun block(): Stmt.Block = nested {
            val open = need("{")
            val body = ArrayList<Stmt>()
            while (!accept("}")) {
                if (current().kind == Kind.END) bad("Expected '}'.")
                body += statement()
            }
            Stmt.Block(checkedStatements(body), open.line)
        }
        private fun statement(): Stmt = when {
            isText("{") -> block()
            isText(";") -> Stmt.Empty(take().line)
            isText("let") || isText("const") -> declare().also { end() }
            isText("console") -> log().also { end() }
            isText("if") -> branch()
            isText("while") -> {
                val start = take(); need("("); val condition = expression(); need(")")
                Stmt.While(condition, block(), start.line)
            }
            isText("for") -> loop()
            else -> assignment().also { end() }
        }
        private fun declare(): Stmt.Decl {
            val start = take()
            val name = name()
            val init = if (accept("=")) expression() else null
            if (start.text == "const" && init == null) bad("const needs an initializer.")
            return Stmt.Decl(name.text, start.text == "const", init, start.line)
        }
        private fun assignment(): Stmt.Assign {
            val name = name()
            val op = current().text
            if (current().kind != Kind.SYMBOL || op !in setOf("=", "+=", "-=", "*=", "/=", "%=", "++", "--"))
                bad("Only assignment or a supported JavaScript statement is allowed here.")
            take()
            return Stmt.Assign(name.text, op, if (op == "++" || op == "--") null else expression(), name.line)
        }
        private fun log(): Stmt.Log {
            val start = need("console"); need(".")
            val method = current().text
            if (current().kind != Kind.NAME || method !in setOf("log", "error")) bad("Only console.log and console.error are supported.")
            take(); need("(")
            val args = ArrayList<Expr>()
            if (!isText(")")) do {
                if (args.size >= MAX_LOG_ARGS) bad("Too many console arguments.")
                args += expression()
            } while (accept(","))
            need(")")
            return Stmt.Log(method == "error", args, start.line)
        }
        private fun branch(): Stmt.Branch = nested {
            val start = need("if"); need("("); val condition = expression(); need(")")
            val yes = block()
            val no = if (accept("else")) { if (isText("if")) branch() else block() } else null
            Stmt.Branch(condition, yes, no, start.line)
        }
        private fun loop(): Stmt.For {
            val start = need("for"); need("(")
            val init = if (isText(";")) null else if (isText("let") || isText("const")) declare() else assignment()
            need(";")
            val condition = if (isText(";")) null else expression()
            need(";")
            val step = if (isText(")")) null else assignment()
            need(")")
            return Stmt.For(init, condition, step, block(), start.line)
        }
        private fun expression(): Expr = nested { binary(0) }
        private fun binary(level: Int): Expr {
            if (level == levels.size) return unary()
            var left = binary(level + 1)
            while (current().kind == Kind.SYMBOL && current().text in levels[level]) {
                val op = take()
                left = Expr.Bin(left, op.text, binary(level + 1), op.line)
                if (left.depth > MAX_DEPTH) bad("Expression is too complex.")
            }
            return left
        }
        private fun unary(): Expr {
            if (current().kind == Kind.SYMBOL && current().text in setOf("!", "+", "-")) {
                val op = take()
                return Expr.Unary(op.text, nested { unary() }, op.line).also {
                    if (it.depth > MAX_DEPTH) bad("Expression is too complex.")
                }
            }
            if (accept("(")) return expression().also { need(")") }
            val start = current()
            // Explicit math allowlist. No arbitrary property lookup, objects or host calls.
            if(start.kind==Kind.NAME&&start.text=="Math"&&tokens.getOrNull(at+1)?.text=="."){
                take();need(".")
                val member=current()
                if(member.kind!=Kind.NAME)bad("Expected a supported Math member.")
                take()
                if(member.text in mathConstants)return Expr.MathMember(member.text,null,start.line)
                if(member.text !in mathUnary && member.text !in mathVariadic)bad("Math method is not supported.")
                need("(")
                val args=ArrayList<Expr>()
                if(!isText(")"))do{if(args.size>=MAX_LOG_ARGS)bad("Too many Math arguments.");args+=expression()}while(accept(","))
                need(")")
                if(member.text in mathUnary&&args.size!=1)bad("This Math method takes exactly one argument.")
                return Expr.MathMember(member.text,args,start.line).also{if(it.depth>MAX_DEPTH)bad("Expression is too complex.")}
            }
            return when (start.kind) {
                Kind.NUMBER -> { take(); Expr.Literal(Value.Num(start.text.toDoubleOrNull() ?: bad("Invalid number.")), start.line) }
                Kind.STRING -> { take(); Expr.Literal(Value.Str(start.text), start.line) }
                Kind.NAME -> {
                    val simple = when (start.text) {
                        "true" -> Value.Bool(true); "false" -> Value.Bool(false); "null" -> Value.Null; "undefined" -> Value.Undefined
                        else -> null
                    }
                    if (simple != null) { take(); Expr.Literal(simple, start.line) } else Expr.Var(name().text, start.line)
                }
                else -> bad("Expected a supported JavaScript expression.")
            }
        }
    }

    private data class Binding(var value: Value? = null, val immutable: Boolean)
    private class Scope(private val parent: Scope? = null) {
        private val bindings = HashMap<String, Binding>()
        fun contains(name:String):Boolean=bindings.containsKey(name)||parent?.contains(name)==true
        fun local(name:String)=checkNotNull(bindings[name])
        fun get(name: String, line:Int): Binding {
            val found=bindings[name]?:parent?.get(name,line)?:throw Runtime(line,"Unknown variable: $name.")
            if(found.value==null)throw Runtime(line,"Variable accessed before initialization: $name.")
            return found
        }
        fun reserve(decl:Stmt.Decl) {
            if (bindings.size >= MAX_VARIABLES) throw Runtime(decl.line, "Too many variables in scope.")
            bindings[decl.name]=Binding(immutable=decl.immutable)
        }
    }
    private class Engine(private val stdout: CodingTerminal.Output, private val stderr: CodingTerminal.Output, private val check: () -> Unit) {
        private var steps = 0
        private val started = System.nanoTime()
        private fun step() {
            if (++steps > MAX_STEPS) throw Budget()
            if (steps and 63 == 0) { check(); if (System.nanoTime() - started > DEADLINE_NS) throw Budget() }
        }
        fun run(program: List<Stmt>) { executeBlock(program,Scope()) }
        private fun executeBlock(program:List<Stmt>,scope:Scope){
            program.forEach { if(it is Stmt.Decl)scope.reserve(it) }
            program.forEach { exec(it,scope) }
        }
        private fun exec(s: Stmt, scope: Scope) {
            step()
            when (s) {
                is Stmt.Empty -> Unit
                is Stmt.Block -> executeBlock(s.items,Scope(scope))
                is Stmt.Decl -> { scope.local(s.name).value=s.init?.let { eval(it,scope) }?:Value.Undefined }
                is Stmt.Assign -> {
                    val v=scope.get(s.name,s.line)
                    if (v.immutable) throw Runtime(s.line, "Cannot change const: ${s.name}.")
                    val previous=checkNotNull(v.value)
                    v.value = when (s.op) {
                        "++" -> Value.Num(number(previous) + 1); "--" -> Value.Num(number(previous) - 1)
                        "=" -> eval(checkNotNull(s.expression), scope)
                        else -> binary(previous, s.op.substring(0, 1), eval(checkNotNull(s.expression), scope), s.line)
                    }
                }
                is Stmt.Log -> {
                    val values = s.values.map { printable(eval(it, scope)) }
                    val out = if (s.error) stderr else stdout
                    values.forEachIndexed { index, text -> if (index > 0) out.append(" "); out.append(text) }
                    out.append("\n")
                    if(out.truncated)throw OutputLimit()
                }
                is Stmt.Branch -> if (truth(eval(s.condition, scope))) exec(s.yes, scope) else s.no?.let { exec(it, scope) }
                is Stmt.While -> while (truth(eval(s.condition, scope))) { step(); exec(s.body, scope) }
                is Stmt.For -> {
                    val child = Scope(scope)
                    s.init?.let { if(it is Stmt.Decl)child.reserve(it);exec(it,child) }
                    while (s.condition?.let { truth(eval(it, child)) } != false) {
                        step(); exec(s.body, child); s.step?.let { exec(it, child) }
                    }
                }
            }
        }
        private fun eval(e: Expr, scope: Scope): Value {
            step()
            return when (e) {
                is Expr.Literal -> e.value
                is Expr.Var -> checkNotNull(scope.get(e.name,e.line).value)
                is Expr.MathMember -> {
                    if(scope.contains("Math"))throw Runtime(e.line,"A local variable shadows the built-in Math.")
                    val args=e.args?.map{number(eval(it,scope))}
                    val value=if(args==null)mathConstants.getValue(e.name) else when(e.name){
                        "abs"->kotlin.math.abs(args.single())
                        "sqrt"->kotlin.math.sqrt(args.single())
                        "floor"->kotlin.math.floor(args.single())
                        "ceil"->kotlin.math.ceil(args.single())
                        "sin"->kotlin.math.sin(args.single())
                        "cos"->kotlin.math.cos(args.single())
                        "tan"->kotlin.math.tan(args.single())
                        "exp"->kotlin.math.exp(args.single())
                        "log"->kotlin.math.ln(args.single())
                        "min"->args.fold(Double.POSITIVE_INFINITY){a,b->kotlin.math.min(a,b)}
                        "max"->args.fold(Double.NEGATIVE_INFINITY){a,b->kotlin.math.max(a,b)}
                        else->throw Runtime(e.line,"Math method is not supported.")
                    }
                    Value.Num(value)
                }
                is Expr.Unary -> eval(e.expression, scope).let {
                    when (e.op) { "!" -> Value.Bool(!truth(it)); "+" -> Value.Num(number(it)); else -> Value.Num(-number(it)) }
                }
                is Expr.Bin -> {
                    val left = eval(e.left, scope)
                    when (e.op) {
                        "&&" -> if (truth(left)) eval(e.right, scope) else left
                        "||" -> if (truth(left)) left else eval(e.right, scope)
                        else -> binary(left, e.op, eval(e.right, scope), e.line)
                    }
                }
            }
        }
        private fun truth(v: Value): Boolean = when (v) {
            is Value.Num -> v.value != 0.0 && !v.value.isNaN(); is Value.Bool -> v.value; is Value.Str -> v.value.isNotEmpty()
            else -> false
        }
        private fun number(v: Value): Double = when (v) {
            is Value.Num -> v.value; is Value.Bool -> if (v.value) 1.0 else 0.0
            Value.Null -> 0.0; Value.Undefined -> Double.NaN
            is Value.Str -> {
                val t = v.value.trim()
                when {
                    t.isEmpty() -> 0.0
                    t == "Infinity" || t == "+Infinity" -> Double.POSITIVE_INFINITY
                    t == "-Infinity" -> Double.NEGATIVE_INFINITY
                    !DECIMAL.matches(t) -> Double.NaN
                    else -> t.toDoubleOrNull() ?: Double.NaN
                }
            }
        }
        private fun jsText(v: Value): String = when (v) {
            is Value.Str -> v.value; is Value.Bool -> v.value.toString(); Value.Null -> "null"; Value.Undefined -> "undefined"
            is Value.Num -> v.value.let { n ->
                if (n == 0.0) "0" else if (n.isFinite() && kotlin.math.abs(n) < 1e21)
                    java.math.BigDecimal.valueOf(n).stripTrailingZeros().toPlainString()
                else n.toString().replace(".0E", "e").replace('E', 'e')
            }
        }
        private fun printable(v: Value): String = buildString {
            val text = jsText(v)
            for (i in text.indices) {
                val c = text[i]
                val malformed = (c.isHighSurrogate() && text.getOrNull(i + 1)?.isLowSurrogate() != true) ||
                    (c.isLowSurrogate() && text.getOrNull(i - 1)?.isHighSurrogate() != true)
                if (malformed || (c.isISOControl() && c !in "\t\n\r")) append("\\u" + c.code.toString(16).padStart(4, '0')) else append(c)
            }
        }
        private fun binary(l: Value, op: String, r: Value, line: Int): Value {
            if (op == "+" && (l is Value.Str || r is Value.Str)) {
                val a = jsText(l); val b = jsText(r)
                if (a.length + b.length > MAX_STRING) throw Runtime(line, "String length limit exceeded.")
                return Value.Str(a + b)
            }
            if (op == "===" || op == "!==") {
                val equal = if (l is Value.Num && r is Value.Num) l.value == r.value else l == r
                return Value.Bool(if (op == "===") equal else !equal)
            }
            if (l is Value.Str && r is Value.Str && op in setOf("<", "<=", ">", ">=")) {
                val cmp = l.value.compareTo(r.value)
                return Value.Bool(when (op) { "<" -> cmp < 0; "<=" -> cmp <= 0; ">" -> cmp > 0; else -> cmp >= 0 })
            }
            val a = number(l); val b = number(r)
            return when (op) {
                "+" -> Value.Num(a + b); "-" -> Value.Num(a - b); "*" -> Value.Num(a * b); "/" -> Value.Num(a / b); "%" -> Value.Num(a % b)
                "<" -> Value.Bool(a < b); "<=" -> Value.Bool(a <= b); ">" -> Value.Bool(a > b); ">=" -> Value.Bool(a >= b)
                else -> throw Runtime(line, "Unsupported operation.")
            }
        }
    }
    private val DECIMAL = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")
}
