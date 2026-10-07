package com.heymoa.support

import java.io.File

/**
 * 소스에서 이벤트 처리 시점을 읽는다 (APP-969). 키는 **클래스·이벤트의 단순 이름**이라 패키지나 경로에 의존하지 않는다 —
 * 이벤트 타입이나 파일이 모듈로 옮겨가도 같은 목록이 나와야 하기 때문이다.
 *
 * 읽는 것은 줄 맨 앞의 애너테이션과 `fun` 선언, `publishEvent`·`afterCommit {`·`registerSynchronization` 호출이다.
 * KDoc·주석 줄은 건너뛴다. 어노테이션 종류만 보지 않는다 — 트랜잭션 없는 발행에서 `AFTER_COMMIT` 리스너가 안 도는 것은
 * 발행 쪽의 문제라 발행 위치와 그 트랜잭션 선언도 함께 읽는다.
 */
object EventTimingScanner {
    data class Listener(
        val owner: String,
        val function: String,
        val event: String,
        val timing: String,
        val order: Int?,
    ) {
        /** 기준 파일의 키. 같은 클래스가 같은 이벤트를 두 번 받으면 키가 겹쳐 [scan] 이 실패한다. */
        val key: String get() = "$owner | $event"

        /** 실행 단계. 동기는 발행 시점, 커밋 뒤는 커밋 시점이라 같은 이벤트 안에서도 단계가 다르다. */
        val stage: Int
            get() = when {
                timing.startsWith("SYNC") -> 0
                timing.contains("BEFORE_COMMIT") -> 1
                timing.contains("AFTER_COMMIT") -> 2
                else -> 3
            }
    }

    class Scan(
        val listeners: List<Listener>,
        /** `publish`·`afterCommit`·`sync-register`·`async-enable` 줄. 같은 줄이 여러 번 나올 수 있다. */
        val sites: List<String>,
        /** 이벤트 → 직접 선언한 상위 타입 이름. */
        val supertypes: Map<String, Set<String>>,
    ) {
        fun ancestors(type: String): Set<String> {
            val seen = linkedSetOf<String>()
            val queue = ArrayDeque(supertypes[type].orEmpty())
            while (queue.isNotEmpty()) {
                val next = queue.removeFirst()
                if (seen.add(next)) queue.addAll(supertypes[next].orEmpty())
            }
            return seen
        }

        /** [event] 가 발행되면 받는 리스너 전부. 상위 타입(`NoteTopicEvent`)을 받는 리스너도 포함한다. */
        fun listenersOf(event: String): List<Listener> {
            val heard = ancestors(event) + event
            return listeners.filter { it.event in heard }
        }

        /** 리스너가 하나라도 있는 이벤트와 그 하위 타입 이름 전부. */
        fun events(): Set<String> = (listeners.map { it.event } + supertypes.keys).toSortedSet()
    }

    private val classLine = Regex("^(?:\\w+\\s+)*(?:class|object|interface)\\s+(\\w+)")
    private val annotationLine = Regex("^@(EventListener|TransactionalEventListener|Async|Order|Transactional)\\b")
    private val funDecl = Regex("\\bfun\\s+(?:<[^>]*>\\s*)?(?:\\w+\\.)?(\\w+)\\s*\\(")
    private val firstParam = Regex("\\(\\s*\\w+\\s*:\\s*([\\w.]+)")
    private val classRef = Regex("([\\w.]+)::class")
    private val phase = Regex("phase\\s*=\\s*TransactionPhase\\.(\\w+)")
    private val publishArg = Regex("publishEvent\\(\\s*([\\w.]+)")
    private val declaration = Regex("^(?:[a-z]+\\s+)*(?:class|interface|object)\\s+(\\w+)", RegexOption.MULTILINE)

    fun scan(files: List<File>): Scan {
        val listeners = mutableListOf<Listener>()
        val sites = mutableListOf<String>()
        val supertypes = linkedMapOf<String, Set<String>>()
        files.sortedBy { it.path }.forEach { file ->
            val lines = file.readLines()
            scanSites(file.nameWithoutExtension, lines, listeners, sites)
            supertypes.putAll(supertypesOf(file.readText()))
        }
        val duplicated = listeners.groupBy { it.key }.filterValues { it.size > 1 }.keys
        check(duplicated.isEmpty()) {
            "같은 클래스가 같은 이벤트를 두 리스너로 받습니다. 기준 파일의 키가 겹칩니다: $duplicated"
        }
        return Scan(listeners, sites, supertypes)
    }

    private fun scanSites(
        base: String,
        lines: List<String>,
        listeners: MutableList<Listener>,
        sites: MutableList<String>,
    ) {
        var owner = base
        var classTx = false
        var function = "-"
        var functionTx = false
        var signature = ""
        val pending = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")) {
                i++
                continue
            }
            if (annotationLine.containsMatchIn(trimmed)) {
                var text = trimmed
                var j = i
                while (text.count { it == '(' } > text.count { it == ')' } && j + 1 < lines.size) {
                    j++
                    text += " " + lines[j].trim()
                }
                pending += text.replace(Regex("\\s+"), " ").replace(Regex(",\\s*\\)"), ")")
                i = j + 1
                continue
            }
            val classMatch = classLine.find(line)
            if (classMatch != null && !line.contains("companion")) {
                owner = classMatch.groupValues[1]
                classTx = pending.any { it.startsWith("@Transactional") }
                pending.clear()
                function = "-"
                functionTx = false
                i++
                continue
            }
            val funMatch = funDecl.find(line)
            if (funMatch != null) {
                function = funMatch.groupValues[1]
                var j = i
                var sig = line
                while (!sig.contains(')') && j + 1 < lines.size) sig += " " + lines[++j].trim()
                signature = sig
                functionTx = pending.any { it.startsWith("@Transactional") }
                listenerOf(owner, function, signature, pending)?.let(listeners::add)
                pending.clear()
            }
            scanCalls(owner, function, signature, functionTx || classTx, lines, i, sites)
            i++
        }
    }

    /** `@Order(1)` 의 숫자, 또는 `@Order(Ordered.LOWEST_PRECEDENCE - 1)` 의 `Int.MAX_VALUE - 1`. */
    private fun orderValue(annotation: String): Int? {
        val number = Regex("\\d+").find(annotation)?.value?.toInt()
        return if (annotation.contains("LOWEST_PRECEDENCE")) Int.MAX_VALUE - (number ?: 0) else number
    }

    private fun listenerOf(owner: String, function: String, signature: String, pending: List<String>): Listener? {
        val declaration =
            pending.firstOrNull { it.startsWith("@EventListener") || it.startsWith("@TransactionalEventListener") }
                ?: return null
        val paramType = firstParam.find(signature)?.groupValues?.get(1)?.substringAfterLast('.')
        val event = classRef.find(declaration)?.groupValues?.get(1)?.substringAfterLast('.') ?: paramType ?: "-"
        val async = pending.firstOrNull { it.startsWith("@Async") }
        val tx = pending.firstOrNull { it.startsWith("@Transactional(") || it == "@Transactional" }
        val order = pending.firstOrNull { it.startsWith("@Order") }?.let(::orderValue)
        val base = if (declaration.startsWith("@TransactionalEventListener")) {
            val name = phase.find(declaration)?.groupValues?.get(1) ?: "AFTER_COMMIT"
            if (Regex("fallbackExecution\\s*=\\s*true").containsMatchIn(declaration)) "$name+FALLBACK" else name
        } else {
            "SYNC"
        }
        val pool = async?.let { Regex("\\(\\s*\"?([\\w.${'$'}]+)\"?").find(it)?.groupValues?.get(1) ?: "default" }
        val timing = buildString {
            if (pool != null) append("ASYNC($pool)+")
            append(base)
            if (tx != null) append("+TX").append(tx.removePrefix("@Transactional"))
        }
        return Listener(owner, function, event, timing, order)
    }

    private fun scanCalls(
        owner: String,
        function: String,
        signature: String,
        transactional: Boolean,
        lines: List<String>,
        index: Int,
        sites: MutableList<String>,
    ) {
        val line = lines[index]
        val where = "$owner#$function"
        val tx = if (transactional) "ANNOT" else "UNDECLARED"
        if (Regex("\\bpublishEvent\\b").containsMatchIn(line)) {
            val text = (index until minOf(index + 3, lines.size)).joinToString(" ") { lines[it].trim() }
            val arg = publishArg.find(text)?.groupValues?.get(1)
            val event = when {
                arg == null && text.contains("::publishEvent") -> "(메서드 참조)"

                arg == null -> "(알 수 없음)"

                arg[0].isLowerCase() ->
                    Regex("\\b${Regex.escape(arg)}\\s*:\\s*(\\w+)").find(signature)?.groupValues?.get(1) ?: "(변수)"

                else -> arg.substringAfterLast('.')
            }
            sites += "publish | $where | $event | tx=$tx"
        }
        if (Regex("\\bafterCommit\\s*\\{").containsMatchIn(line)) sites += "afterCommit | $where | tx=$tx"
        if (line.contains("registerSynchronization(")) sites += "sync-register | $where"
        if (line.trim().startsWith("@EnableAsync")) sites += "async-enable | $owner"
    }

    /** `class A(...) : B, C(...) {` 의 `B`, `C`. 본 생성자의 괄호는 균형을 맞춰 건너뛴다. */
    private fun supertypesOf(text: String): Map<String, Set<String>> = declaration.findAll(text).associate { match ->
        var p = match.range.last + 1
        if (p < text.length && text[p] == '<') p = text.indexOf('>', p).let { if (it < 0) p else it + 1 }
        while (p < text.length && text[p].isWhitespace()) p++
        if (p < text.length && text[p] == '(') {
            var depth = 0
            while (p < text.length) {
                if (text[p] == '(') depth++
                if (text[p] == ')' && --depth == 0) break
                p++
            }
            p++
        }
        while (p < text.length && text[p].isWhitespace()) p++
        val names = if (p < text.length && text[p] == ':') {
            val end = listOf(text.indexOf('{', p), text.indexOf("\n\n", p), text.indexOf('=', p))
                .filter { it >= 0 }.minOrNull() ?: minOf(text.length, p + 300)
            splitTopLevel(text.substring(p + 1, end)).mapNotNull {
                Regex("^\\s*([\\w.]+)").find(it)?.groupValues?.get(1)
            }
                .map { it.substringAfterLast('.') }.toSet()
        } else {
            emptySet()
        }
        match.groupValues[1] to names
    }

    private fun splitTopLevel(text: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        val current = StringBuilder()
        text.forEach { c ->
            when {
                c == ',' && depth == 0 -> {
                    parts += current.toString()
                    current.clear()
                }

                else -> {
                    if (c == '(' || c == '<') depth++
                    if (c == ')' || c == '>') depth--
                    current.append(c)
                }
            }
        }
        parts += current.toString()
        return parts
    }
}
