package dev.lumen.chat

import java.util.concurrent.CancellationException

/** Local, deliberately not an OS shell: exactly one allowlisted command and a
 * private Work workspace capability. No process/shell, glob, environment,
 * pipe, network, reflection, or access to a raw host path. */
internal object CodingTerminal {
    const val MAX_COMMAND_CHARS = 2048
    const val MAX_OUTPUT_CHARS = 8192
    private const val DEFAULT_LINES = 10
    private const val MAX_LINES = 200
    private const val MAX_ARGS = 12
    private const val MAX_LITERAL = 256
    private const val MAX_JSON_DEPTH = 32
    private const val MAX_DIFF_LINES = 8_192
    private const val MAX_DIFF_CELLS = 250_000

    data class Result(
        val stdout: String = "",
        val stderr: String = "",
        val exitCode: Int = 0,
        val truncated: Boolean = false
    )

    private class Usage(message: String) : Exception(message)
    private fun bad(message: String): Nothing = throw Usage(message)
    private val help = """
        Work terminal (workspace only; no OS shell or network)
        help                     Show supported commands
        pwd                      Show the workspace-relative directory
        ls [path]                List workspace files
        cat path                 Read a UTF-8 file
        head [-n N] path         First N lines (1–200)
        tail [-n N] path         Last N lines (1–200)
        wc [-lwc] path [path…]    Count newlines, words, UTF-8 bytes
        grep [-n] [-i] [-r] literal path   Find literal text (not regex); -r searches a folder
        lines start count path   Read numbered range (1–200 lines)
        stat path                Exact file size and SHA-256
        find literal [path]      Find workspace paths by literal substring
        diff oldPath newPath     Compare two workspace text files; exit 0 means compared
        json path                Validate and format JSON without changing the file
        check-web index.html     Check local CSS/JS bundling without execution
        js path.js               Run the local JavaScript subset
    """.trimIndent() + "\n"

    fun run(workspace: CodingWorkspace, command: String, check: () -> Unit = {}): Result =
        run(workspace, command, null, check)

    fun run(
        workspace: CodingWorkspace, command: String,
        quickJs: ((String) -> Result)?, check: () -> Unit = {}
    ): Result = runInternal(workspace,command,quickJs,check,null)

    data class ScriptExecution(val path:String,val sha256:String)
    /** Work receipts identify the actual immutable byte snapshot passed to JS.
     * The manual terminal continues to return its ordinary readable result. */
    fun runWithEvidence(workspace:CodingWorkspace,command:String,quickJs:((String)->Result)?,check:()->Unit):Pair<Result,ScriptExecution?>{
        var proof:ScriptExecution?=null
        val result=runInternal(workspace,command,quickJs,check){path,bytes->
            proof=ScriptExecution(path,CodingWorkspace.sha256(bytes))
        }
        return result to proof.takeIf{result.exitCode==0}
    }

    private fun runInternal(workspace:CodingWorkspace,command:String,quickJs:((String)->Result)?,check:()->Unit,
                            executed:((String,ByteArray)->Unit)?):Result {
        fun execute(file:String,engine:(String)->Result):Result {
            val bytes=workspace.readBytes(file,check)
            val result=engine(bytes.toString(Charsets.UTF_8))
            if(result.exitCode==0)executed?.invoke(file,bytes)
            return result
        }
        return try {
            check()
            val argv = tokenize(command)
            val args = argv.drop(1)
            val result = when (argv[0]) {
                "help" -> { if (args.isNotEmpty()) bad("Usage: help"); Result(stdout = help + if (quickJs == null) "" else "qjs path.js              Run local QuickJS (isolated; no modules or host access)\n") }
                "pwd" -> { if (args.isNotEmpty()) bad("Usage: pwd"); Result(stdout = ".\n") }
                "ls" -> {
                    if (args.size > 1) bad("Usage: ls [path]")
                    val prefix = args.singleOrNull()?.let { if (it == "." || it == "./") null else path(it) }
                    val out = Output()
                    for (file in workspace.listPaths(prefix,check)) {
                        check()
                        out.append(file)
                        out.append("\n")
                        if (out.truncated) break
                    }
                    out.result()
                }
                "cat" -> {
                    val file = args.singleOrNull() ?: bad("Usage: cat path")
                    Output().apply { append(workspace.readText(path(file),check)) }.result()
                }
                "head", "tail" -> {
                    val (count, file) = lineArgs(argv[0], args)
                    val input = workspace.readText(file,check)
                    val result = if (argv[0] == "head") head(input, count, check) else tail(input, count, check)
                    Output().apply { append(result) }.result()
                }
                "lines" -> {
                    if(args.size!=3) bad("Usage: lines start count path")
                    val start=args[0].toIntOrNull()?.takeIf{it in 1..CodingWorkspace.MAX_FILE_BYTES+1}
                        ?:bad("Invalid start line.")
                    val count=args[1].toIntOrNull()?.takeIf{it in 1..MAX_LINES}?:bad("Invalid line count.")
                    val input=workspace.readText(path(args[2]),check)
                    val out=Output();var line=1;var at=0;var any=false
                    while(at<input.length&&line-start<count&&!out.truncated){
                        if(line and 127==0)check()
                        val newline=input.indexOf('\n',at)
                        val end=if(newline<0)input.length else newline
                        if(line>=start){any=true;out.append("$line:");out.append(input,at,end);out.append("\n")}
                        at=if(newline<0)input.length else end+1;line++
                    }
                    out.result(exitCode=if(any)0 else 1)
                }
                "wc" -> count(workspace, args, check)
                "grep" -> find(workspace, args, check)
                "stat" -> {
                    val file = path(args.singleOrNull() ?: bad("Usage: stat path"))
                    val info = workspace.read(file, 1, 1, check).file
                    Result(stdout = "path: ${info.path}\nbytes: ${info.sizeBytes}\nsha256: ${info.sha256}\n")
                }
                "find" -> findFiles(workspace, args, check)
                "diff" -> diff(workspace, args, check)
                "check-web" -> {
                    val file=path(args.singleOrNull()?:bad("Usage: check-web index.html"))
                    val before=ProjectArchive.revision(workspace.list(check=check))
                    val page=CodingPreview.bundle(workspace,file,check=check)
                    if(before!=ProjectArchive.revision(workspace.list(check=check)))
                        Result(stderr="Project changed during the check.\n",exitCode=1)
                    else if(page.html.isBlank()||page.warnings.isNotEmpty())
                        Result(stderr=page.warnings.ifEmpty{listOf("Empty page.")}.joinToString("\n",postfix="\n"),exitCode=1)
                    else Result(stdout="Local preview bundle: ${page.html.toByteArray().size} bytes. Workspace SHA-256: $before. No JS or browser execution.\n")
                }
                "json" -> {
                    val file = path(args.singleOrNull() ?: bad("Usage: json path"))
                    JsonFormat(workspace.readText(file, check), check).run()
                }
                "js" -> {
                    val file = path(args.singleOrNull() ?: bad("Usage: js path.js"))
                    if (!file.endsWith(".js", ignoreCase = true)) bad("Only .js files are supported by this runtime.")
                    execute(file){source->CodingJavaScript.run(source,check)}
                }
                "qjs" -> {
                    val file = path(args.singleOrNull() ?: bad("Usage: qjs path.js"))
                    if (!file.endsWith(".js", ignoreCase = true)) bad("Only .js files are supported by this runtime.")
                    if (quickJs == null) Result(stderr = "QuickJS sandbox is unavailable. Try js for the local subset.\n", exitCode = 125)
                    else execute(file,quickJs)
                }
                else -> Result(stderr = "Command not supported. Type help.\n", exitCode = 127)
            }
            check()
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Usage) {
            Result(stderr = (e.message ?: "Invalid arguments.") + "\n", exitCode = 2)
        } catch (_: Exception) {
            check()
            // File errors never disclose a private Android/host path.
            Result(stderr = "Cannot read that workspace path.\n", exitCode = 1)
        }
    }

    /** Display/evidence-only projection of an allowed JS command. It never
     * runs the parser's result or grants a workspace capability by itself. */
    fun scriptPath(command:String):String?=runCatching{
        val argv=tokenize(command)
        if(argv.size!=2||argv[0] !in setOf("js", "qjs"))null
        else path(argv[1]).takeIf{it.endsWith(".js",ignoreCase=true)}
    }.getOrNull()

    /** Quotes only group inert arguments; they never enable expansion. */
    private fun tokenize(line: String): List<String> {
        if (line.length !in 1..MAX_COMMAND_CHARS || line.any { it.isISOControl() && it != '\t' })
            bad("Enter one command (up to $MAX_COMMAND_CHARS characters).")
        val values = ArrayList<String>()
        val word = StringBuilder()
        var quote: Char? = null
        var argOpen = false
        fun flush() {
            if (!argOpen) return
            if (values.size >= MAX_ARGS) bad("Too many arguments.")
            values += word.toString()
            word.setLength(0)
            argOpen = false
        }
        for (c in line) {
            if (quote != null) {
                if (c == quote) quote = null else word.append(c)
                continue
            }
            when (c) {
                ' ', '\t' -> flush()
                '\'', '"' -> { quote = c; argOpen = true }
                ';', '|', '&', '<', '>', '`', '$', '\\', '*', '?' ->
                    bad("Shell operators and expansion are not supported.")
                else -> { word.append(c); argOpen = true }
            }
        }
        if (quote != null) bad("Close the quoted argument.")
        flush()
        if (values.firstOrNull().isNullOrEmpty()) bad("Enter a command. Type help for available commands.")
        return values
    }

    private fun path(raw: String): String {
        // A single conventional ./ alias is not a host operation. The shared
        // workspace additionally checks components, secrets and symlink safety.
        val value = raw.removePrefix("./")
        if (value.isBlank() || value.startsWith('/') || value.startsWith('~') ||
            value.contains('\\') || ':' in value || value.split('/').any { it.isBlank() || it.startsWith('.') })
            bad("Use a relative, non-hidden workspace path.")
        return value
    }

    private fun lineArgs(command: String, args: List<String>): Pair<Int, String> {
        if (args.size == 1) return DEFAULT_LINES to path(args[0])
        if (args.size == 3 && args[0] == "-n") {
            val lines = args[1].toIntOrNull()?.takeIf { it in 1..MAX_LINES }
                ?: bad("Line count must be between 1 and $MAX_LINES.")
            return lines to path(args[2])
        }
        bad("Usage: $command [-n N] path")
    }

    private fun head(text: String, limit: Int, check: () -> Unit): String {
        var left = limit
        for (i in text.indices) {
            if (i and 2047 == 0) check()
            if (text[i] == '\n' && --left == 0) return text.substring(0, i + 1)
        }
        return text
    }

    private fun tail(text: String, limit: Int, check: () -> Unit): String {
        var left = limit
        // A trailing newline ends the last line; it isn't a new empty line.
        var i = text.lastIndex - if (text.endsWith('\n')) 1 else 0
        while (i >= 0) {
            if (i and 2047 == 0) check()
            if (text[i] == '\n' && --left == 0) return text.substring(i + 1)
            i--
        }
        return text
    }

    private fun count(workspace: CodingWorkspace, args: List<String>, check: () -> Unit): Result {
        // This is still one bounded local read-only command: options specify
        // counters, never a shell function, expansion or an input stream.
        val usage = "Usage: wc [-l] [-w] [-c] [--] path [path…]"
        val modes = linkedSetOf<Char>()
        val files = ArrayList<String>()
        var options = true
        for (arg in args) {
            if (options && arg == "--") { options = false; continue }
            if (options && arg.startsWith('-')) {
                if (arg.length < 2 || arg.drop(1).any { it !in "lwc" }) bad(usage)
                modes.addAll(arg.drop(1).toList())
            } else {
                if(arg=="-")bad(usage) // No stdin support; use an ordinary workspace path.
                files.add(path(arg))
            }
        }
        if (files.isEmpty()) bad(usage)
        val explicit = modes.isNotEmpty()
        if (!explicit) modes.addAll(listOf('l', 'w', 'c'))
        val counts = IntArray(3)
        val out = Output()
        fun render(values:IntArray) = "lwc".mapIndexedNotNull { i, mode->
            values[i].toString().takeIf { mode in modes }
        }.joinToString(" ")
        for (file in files) {
            check()
            val data = workspace.readBytes(file,check)
            val values = IntArray(3)
            values[2] = data.size
            if (modes.any { it != 'c' }) {
                val input = data.toString(Charsets.UTF_8)
                var inWord = false
                for ((i, c) in input.withIndex()) {
                    if (i and 2047 == 0) check()
                    if (c == '\n') values[0]++
                    val blank = c.isWhitespace()
                    if (!blank && !inWord) values[1]++
                    inWord = !blank
                }
            }
            for(i in counts.indices)counts[i]+=values[i]
            out.append(render(values))
            // Preserve the established bare-number result for a single
            // explicitly selected counter and a single file.
            if(!explicit||modes.size>1||files.size>1)out.append(" $file")
            out.append("\n")
        }
        if(files.size>1)out.append(render(counts)+" total\n")
        return out.result()
    }

    private fun find(workspace: CodingWorkspace, args: List<String>, check: () -> Unit): Result {
        var offset = 0
        var numbers = false
        var ignoreCase = false
        var recursive = false
        while (offset < args.size - 2) {
            val flag = args[offset++]
            if (flag == "--") break
            when (flag) {
                "-n" -> numbers = true
                "-i" -> ignoreCase = true
                "-r" -> recursive = true
                else -> bad("Usage: grep [-n] [-i] [-r] literal path")
            }
        }
        if (args.size - offset != 2) bad("Usage: grep [-n] [-i] [-r] literal path")
        val literal = args[offset]
        if (literal.length !in 1..MAX_LITERAL) bad("Literal length must be between 1 and $MAX_LITERAL characters.")
        val requested=args[offset+1]
        val targetPath=if(recursive&&(requested=="."||requested=="./"))null else path(requested)
        val files=if(recursive)workspace.listPaths(targetPath,check) else listOf(checkNotNull(targetPath))
        // Linear-time literal matcher, not a regular-expression engine.
        fun fold(c: Char) = if (ignoreCase) c.uppercaseChar().lowercaseChar() else c
        val target = CharArray(literal.length) { fold(literal[it]) }
        val prefix = IntArray(target.size)
        for (i in 1 until target.size) {
            var j = prefix[i - 1]
            while (j > 0 && target[i] != target[j]) j = prefix[j - 1]
            if (target[i] == target[j]) j++
            prefix[i] = j
        }
        val out = Output()
        var any = false
        for(file in files){
        check()
        val input=workspace.readText(file,check)
        var start = 0
        var line = 1
        var matched = false
        var state = 0
        for (i in 0..input.length) {
            if (i and 2047 == 0) check()
            if (i == input.length || input[i] == '\n') {
                if (matched) {
                    any = true
                    if(recursive)out.append("$file:")
                    if (numbers) out.append("$line:")
                    out.append(input, start, i)
                    out.append("\n")
                    if (out.truncated) break
                }
                start = i + 1
                line++
                matched = false
                state = 0
            } else if (!matched) {
                val c = fold(input[i])
                while (state > 0 && c != target[state]) state = prefix[state - 1]
                if (c == target[state]) state++
                if (state == target.size) matched = true
            }
        }
        if(out.truncated)break
        }
        return out.result(exitCode = if (any) 0 else 1)
    }

    private fun findFiles(workspace: CodingWorkspace, args: List<String>, check: () -> Unit): Result {
        if (args.size !in 1..2) bad("Usage: find literal [path]")
        val literal = args[0]
        if (literal.length !in 1..MAX_LITERAL) bad("Literal length must be between 1 and $MAX_LITERAL characters.")
        val prefix = args.getOrNull(1)?.let { if (it == "." || it == "./") null else path(it) }
        val out = Output()
        var matched = false
        for (file in workspace.listPaths(prefix, check)) {
            check()
            if (literal in file) {
                matched = true
                out.append(file)
                out.append("\n")
                if (out.truncated) break
            }
        }
        return out.result(exitCode = if (matched) 0 else 1)
    }

    /** A local diagnostic, not a patch application or a shell command.
     * Byte equality is exact; line projections have fixed computation and
     * display bounds. Common prefix and suffix do not consume the LCS budget. */
    private fun diff(workspace: CodingWorkspace, args: List<String>, check: () -> Unit): Result {
        if(args.size != 2 || "-" in args) bad("Usage: diff oldPath newPath")
        val oldPath = path(args[0])
        val newPath = path(args[1])
        val oldBytes = workspace.readBytes(oldPath, check)
        val newBytes = workspace.readBytes(newPath, check)
        check()
        if(oldBytes.contentEquals(newBytes)) return Result(stdout = "Files are identical (UTF-8 bytes).\n")
        fun lines(bytes: ByteArray): List<String>? {
            // readBytes already validated strict UTF-8. Keep the line ending
            // in the token so CRLF vs LF and missing final LF are observable.
            val text = bytes.toString(Charsets.UTF_8)
            val result = ArrayList<String>()
            var at = 0
            while(at < text.length) {
                if(result.size == MAX_DIFF_LINES) return null
                if(result.size and 127 == 0) check()
                val lf = text.indexOf('\n', at)
                val end = if(lf < 0) text.length else lf + 1
                result += text.substring(at, end)
                at = end
            }
            return result
        }
        val out = Output()
        out.append("Files differ.\n--- $oldPath\n+++ $newPath\n")
        val old = lines(oldBytes)
        val new = lines(newBytes)
        if(old == null || new == null) {
            out.append("Line details omitted: a file exceeds the $MAX_DIFF_LINES-line comparison limit.\n")
            return out.result().copy(truncated = true)
        }

        // Intern only the lines in the changed middle before the bounded DP,
        // so repeated long equal lines are never compared per matrix cell.
        var prefix = 0
        while(prefix < minOf(old.size, new.size) && old[prefix] == new[prefix]) {
            if(prefix and 127 == 0) check()
            prefix++
        }
        var aEnd = old.size
        var bEnd = new.size
        while(aEnd > prefix && bEnd > prefix && old[aEnd-1] == new[bEnd-1]) {
            if(aEnd and 127 == 0) check()
            aEnd--; bEnd--
        }
        val n = aEnd - prefix
        val m = bEnd - prefix
        val stride = m + 1
        val hasMatrix = n > 0 && m > 0 && (n + 1) * stride <= MAX_DIFF_CELLS
        val matrix = if(hasMatrix) IntArray((n + 1) * stride) else null
        val aKeys: IntArray
        val bKeys: IntArray
        if(matrix != null) {
            val ids = HashMap<String, Int>()
            fun keys(input: List<String>, size: Int) = IntArray(size) { i ->
                if(i and 127 == 0) check()
                ids.getOrPut(input[prefix + i]) { ids.size }
            }
            aKeys = keys(old, n)
            bKeys = keys(new, m)
            for(i in n - 1 downTo 0) {
                check()
                val row = i * stride
                for(j in m - 1 downTo 0) {
                    matrix[row+j] = if(aKeys[i] == bKeys[j]) 1 + matrix[row+stride+j+1]
                        else maxOf(matrix[row+stride+j], matrix[row+j+1])
                }
            }
        } else {
            aKeys = IntArray(0)
            bKeys = IntArray(0)
            if(n > 0 && m > 0) out.append("Large changed region; showing it as one replacement block.\n")
        }

        fun line(mark: String, text: String) {
            out.append(mark)
            val lf = text.endsWith('\n')
            val end = text.length - if(lf) 1 else 0
            var start = 0
            var pos = 0
            while(pos < end && !out.truncated) {
                if(pos and 1023 == 0) check()
                val c = text[pos]
                // Do not emit active terminal formatting or bidi overrides
                // from source content; still distinguish line-ending changes.
                if(c == '\r' || c.isISOControl() && c != '\t' ||
                    Character.getType(c) == Character.FORMAT.toInt() || c in "\u2028\u2029") {
                    out.append(text, start, pos)
                    out.append(if(c == '\r') "\\r" else "\\u" + c.code.toString(16).padStart(4, '0'))
                    start = pos + 1
                }
                pos++
                // Flush printable spans periodically, including giant lines,
                // to stop scanning once the bounded projection fills.
                if(pos - start >= 1024 && !text[pos-1].isHighSurrogate()) {
                    out.append(text, start, pos)
                    start = pos
                }
            }
            out.append(text, start, end)
            out.append("\n")
            if(!lf) out.append("\\ No newline at end of file\n")
        }

        var i = 0
        var j = 0
        var inChange = false
        while((i < n || j < m) && !out.truncated) {
            check()
            if(matrix != null && i < n && j < m && aKeys[i] == bKeys[j]) {
                i++; j++; inChange = false
                continue
            }
            if(!inChange) {
                out.append("@@ old line ${prefix+i+1}, new line ${prefix+j+1} @@\n")
                inChange = true
            }
            if(i < n && (j == m || matrix == null || matrix[(i+1)*stride+j] >= matrix[i*stride+j+1])) {
                line("-", old[prefix + i++])
            } else {
                line("+", new[prefix + j++])
            }
        }
        return out.result()
    }

    /** Strict, limited JSON grammar, not Android's permissive JSONTokener.
     * Preserves all tokens/ordering (including repeated keys) and only changes
     * insignificant whitespace. Validates the complete source even if the
     * formatted projection reaches its display cap; no partial success on bad JSON. */
    private class JsonFormat(private val input: String, private val check: () -> Unit) {
        private class Invalid(message: String) : Exception(message)
        private var position = 0
        private val out = Output()
        private fun peek(): Char? = input.getOrNull(position)
        private fun take(): Char {
            if (position and 1023 == 0) check()
            if (position >= input.length) fail("Unexpected end of input")
            return input[position++]
        }
        private fun fail(message: String): Nothing = throw Invalid("$message at character ${position + 1}.")
        private fun whitespace() {
            while (peek() == ' ' || peek() == '\t' || peek() == '\r' || peek() == '\n') take()
        }
        private fun expect(c: Char) {
            if (peek() != c) fail("Expected '$c'")
            take()
        }
        private fun newline(depth: Int) {
            out.append("\n")
            out.append("  ".repeat(depth))
        }
        private fun string() {
            val start = position
            expect('"')
            while (true) {
                val c = take()
                if (c == '"') break
                if (c < ' ') fail("Unescaped control character in string")
                if (c == '\\') {
                    when (take()) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                        'u' -> repeat(4) {
                            val h = take()
                            if (h !in '0'..'9' && h !in 'a'..'f' && h !in 'A'..'F') fail("Invalid Unicode escape")
                        }
                        else -> fail("Invalid string escape")
                    }
                }
            }
            out.append(input, start, position)
        }
        private fun digit() = peek()?.let { it in '0'..'9' } == true
        private fun digits() {
            if (!digit()) fail("Expected a digit")
            while (digit()) take()
        }
        private fun number() {
            val start = position
            if (peek() == '-') take()
            if (peek() == '0') take() else digits()
            if (peek() == '.') { take(); digits() }
            if (peek() == 'e' || peek() == 'E') {
                take()
                if (peek() == '+' || peek() == '-') take()
                digits()
            }
            out.append(input, start, position)
        }
        private fun keyword(word: String) {
            for (c in word) expect(c)
            out.append(word)
        }
        private fun value(depth: Int) {
            whitespace()
            when (peek()) {
                '{' -> container(depth, true)
                '[' -> container(depth, false)
                '"' -> string()
                't' -> keyword("true")
                'f' -> keyword("false")
                'n' -> keyword("null")
                '-', in '0'..'9' -> number()
                else -> fail("Expected a JSON value")
            }
        }
        private fun container(depth: Int, objectValue: Boolean) {
            if (depth >= MAX_JSON_DEPTH) fail("JSON nesting exceeds $MAX_JSON_DEPTH")
            val open = if (objectValue) '{' else '['
            val close = if (objectValue) '}' else ']'
            expect(open)
            out.append(open.toString())
            whitespace()
            if (peek() != close) {
                while (true) {
                    newline(depth + 1)
                    whitespace()
                    if (objectValue) {
                        string()
                        whitespace()
                        expect(':')
                        out.append(": ")
                    }
                    value(depth + 1)
                    whitespace()
                    if (peek() == close) break
                    expect(',')
                    out.append(",")
                }
                newline(depth)
            }
            expect(close)
            out.append(close.toString())
        }
        fun run(): Result = try {
            check()
            value(0)
            whitespace()
            if (position != input.length) fail("Unexpected trailing content")
            check()
            out.append("\n")
            out.result()
        } catch (e: Invalid) {
            Result(stderr = "Invalid JSON: ${e.message}\n", exitCode = 1)
        }
    }

    /** Shared bounded text projection; never splits a surrogate pair. */
    internal class Output {
        private val data = StringBuilder()
        var truncated = false
            private set
        fun append(value: String, from: Int = 0, to: Int = value.length) {
            // Preserve a contiguous prefix even when clipping a surrogate pair.
            if (truncated || from >= to) return
            val size = MAX_OUTPUT_CHARS - data.length
            var end = minOf(to, from + size)
            if (end < to) {
                truncated = true
                if (end > from && value[end - 1].isHighSurrogate()) end--
            }
            data.append(value, from, end)
        }
        fun result(exitCode: Int = 0, stderr: String = "") = Result(data.toString(), stderr, exitCode, truncated)
    }
}
