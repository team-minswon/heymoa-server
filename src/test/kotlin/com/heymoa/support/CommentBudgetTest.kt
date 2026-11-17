package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class CommentBudgetTest :
    DescribeSpec({
        describe("주석 줄 세기는") {
            it("줄 주석·블록 주석·줄 끝 주석을 한 줄씩 세고 문자열 안의 // 는 세지 않는다") {
                val text = """
                    |/**
                    | * 설명
                    | */
                    |val a = 1 // 끝
                    |val url = "https://example.com"
                    |val raw = ${"\"\"\""}/* 아님 *${"\"\"\""}
                    |// 줄
                    |val b = 2
                """.trimMargin()

                commentLines(text) shouldBe setOf(0, 1, 2, 3, 6)
            }

            it("중첩 블록 주석이 닫힐 때까지 센다") {
                commentLines("/* a /* b */ c */\nval x = 1") shouldBe setOf(0)
            }
        }

        val counts = RepoLayout.current.moduleSources("main").map { source ->
            val path = source.file.invariantSeparatorsPath.substringAfter("/src/main/kotlin/")
            val text = source.file.readText()
            val marked = commentLines(text)
            val lines = text.lines()
            FileCount(path, marked.size, marked.count { ISSUE_REF.containsMatchIn(lines[it]) })
        }.filter { it.comments > 0 }
        val budget = readBudget()

        describe("정리한 도메인") {
            val actual = counts.filter { it.domain in CLEANED }.associate { it.path to it.comments }

            it("예산 밖의 주석이 없다") {
                val over = actual.filter { (path, n) -> n > (budget.files[path] ?: 0) }.map { (path, n) ->
                    "[주석 예산 초과] $path: 주석 ${n}줄 (예산 ${budget.files[path] ?: 0}).\n" +
                        "  주석 대신 이름·타입·테스트로 옮기세요(AGENTS.md 「주석」). 바깥이 강제한 동작이나 공개 계약이라 남겨야 하면\n" +
                        "  boundary/comment-budget.txt 에 `$path $n <외부|계약|라이선스>` 를 더하고 PR 에 근거를 적으세요."
                }
                withClue(over.joinToString("\n")) { over.shouldBeEmpty() }
            }

            it("예산이 실제 주석보다 크지 않다") {
                val stale = budget.files.filter { (path, n) -> (actual[path] ?: 0) < n }.map { (path, n) ->
                    val now = actual[path] ?: 0
                    "[주석 예산 낡음] $path: 주석 ${now}줄인데 예산이 ${n}입니다.\n" +
                        "  boundary/comment-budget.txt 의 줄을 `… $now <사유>` 로 낮추세요(0이면 줄을 지우세요)."
                }
                withClue(stale.joinToString("\n")) { stale.shouldBeEmpty() }
            }

            it("도메인 상한 줄을 두지 않는다") {
                budget.domains.keys.filter { it in CLEANED }.shouldBeEmpty()
            }
        }

        describe("정리 전 도메인") {
            it("도메인 합계가 상한을 넘지 않는다") {
                val over = counts.filter { it.domain !in CLEANED }.groupBy { it.domain }
                    .mapValues { (_, files) -> files.sumOf { it.comments } }
                    .filter { (domain, n) -> n > (budget.domains[domain] ?: 0) }
                    .map { (domain, n) ->
                        "[주석 예산 초과] domain:$domain: 주석 ${n}줄 (상한 ${budget.domains[domain] ?: 0}). " +
                            "늘린 만큼 이 도메인의 기존 주석을 지우거나, 새 주석을 이름·타입·테스트로 옮기세요."
                    }
                withClue(over.joinToString("\n")) { over.shouldBeEmpty() }
            }
        }

        describe("이슈 번호") {
            it("APP-·PRO- 번호가 든 주석 줄이 상한을 넘지 않는다") {
                val total = counts.sumOf { it.issueRefs }
                val where = counts.filter { it.issueRefs > 0 && it.domain in CLEANED }.map { "  ${it.path}" }
                withClue(
                    "[이슈 번호 주석] APP-/PRO- 번호가 든 주석이 ${total}줄입니다(상한 ${budget.issueRefs}). " +
                        "번호는 밖에서 열 수 없습니다. 커밋·PR 에 적고 주석에서는 지우세요:\n${where.joinToString("\n")}",
                ) { (total <= budget.issueRefs) shouldBe true }
            }
        }
    })

private val CLEANED =
    setOf(
        "diarization",
        "agentchat",
        "agentcontext",
        "agentdelegation",
        "analysis",
        "auth",
        "billing",
        "common",
        "eventstream",
        "feedback",
        "integration",
        "note",
        "notification",
        "onboardingmail",
        "outbox",
        "project",
        "proposal",
        "shared",
        "transcription",
        "user",
        "workspace",
    )
private val ISSUE_REF = Regex("(APP|PRO)-\\d+")

private data class FileCount(val path: String, val comments: Int, val issueRefs: Int) {
    val domain: String get() = path.split('/').let { if (it.size > 3) it[2] else "_" }
}

private class Budget(val files: Map<String, Int>, val domains: Map<String, Int>, val issueRefs: Int)

private fun readBudget(): Budget {
    val resource = "boundary/comment-budget.txt"
    val stream = checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(resource)) {
        "테스트 리소스 $resource 를 못 찾았습니다."
    }
    val rows = stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.split(Regex("\\s+")) }
    val issueRefs = rows.single { it[0] == "issue-refs" }[1].toInt()
    val domains = rows.filter {
        it[0].startsWith("domain:")
    }.associate { it[0].removePrefix("domain:") to it[1].toInt() }
    val files = rows.filter { it[0] != "issue-refs" && !it[0].startsWith("domain:") }.associate {
        require(it.size == 3 && it[2] in REASONS) { "예산 줄은 `<파일> <줄 수> <외부|계약|라이선스>` 입니다: ${it.joinToString(" ")}" }
        it[0] to it[1].toInt()
    }
    return Budget(files, domains, issueRefs)
}

private val REASONS = setOf("외부", "계약", "라이선스")

private fun commentLines(text: String): Set<Int> {
    val marked = mutableSetOf<Int>()
    var line = 0
    var i = 0
    var state = State.CODE
    var depth = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\n') {
            line++
            if (state == State.LINE) state = State.CODE
            i++
            continue
        }
        when (state) {
            State.CODE -> when {
                text.startsWith("//", i) -> {
                    state = State.LINE
                    marked += line
                    i += 2
                }

                text.startsWith("/*", i) -> {
                    state = State.BLOCK
                    depth = 1
                    marked += line
                    i += 2
                }

                text.startsWith("\"\"\"", i) -> {
                    state = State.RAW
                    i += 3
                }

                c == '"' -> {
                    state = State.STRING
                    i++
                }

                c == '\'' -> {
                    state = State.CHAR
                    i++
                }

                else -> i++
            }

            State.LINE -> i++

            State.BLOCK -> {
                marked += line
                when {
                    text.startsWith("/*", i) -> {
                        depth++
                        i += 2
                    }

                    text.startsWith("*/", i) -> {
                        depth--
                        i += 2
                        if (depth == 0) state = State.CODE
                    }

                    else -> i++
                }
            }

            State.RAW -> if (text.startsWith("\"\"\"", i)) {
                i += 3
                while (i < text.length && text[i] == '"') i++
                state = State.CODE
            } else {
                i++
            }

            State.STRING, State.CHAR -> {
                val quote = if (state == State.STRING) '"' else '\''
                when (c) {
                    '\\' -> i += 2

                    quote -> {
                        state = State.CODE
                        i++
                    }

                    else -> i++
                }
            }
        }
    }
    return marked
}

private enum class State { CODE, LINE, BLOCK, RAW, STRING, CHAR }
