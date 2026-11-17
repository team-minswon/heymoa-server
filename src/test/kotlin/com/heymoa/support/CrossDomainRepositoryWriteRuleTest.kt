package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class CrossDomainRepositoryWriteRuleTest :
    DescribeSpec({
        describe("규칙 자체는") {
            val source = """
                import com.heymoa.note.application.NoteRepository
                import com.heymoa.outbox.application.OutboxEventRepository
                import com.heymoa.a.application.OwnRepository

                class H(
                    private val notes: NoteRepository,
                    private val outbox: OutboxEventRepository,
                    private val own: OwnRepository,
                ) {
                    fun run(lock: NoteRepository) {
                        notes.findByIdForUpdate("n")
                        notes
                            .save(note)
                        lock.lockAllForShare(ids)
                        outbox.save(event)
                        own.delete(row)
                    }
                }
            """.trimIndent()

            it("다른 도메인 application 저장소의 쓰기만 찾는다 — 읽기·같은 도메인·아웃박스는 안 센다") {
                crossDomainWrites(listOf(WSrc("com/heymoa/a/application/H.kt", source))).map { it.key } shouldBe listOf(
                    "com/heymoa/a/application/H.kt NoteRepository lockAllForShare",
                    "com/heymoa/a/application/H.kt NoteRepository save",
                )
            }

            it("application 밖의 계층은 안 본다") {
                crossDomainWrites(listOf(WSrc("com/heymoa/a/infra/persistence/H.kt", source))) shouldBe emptyList()
            }
        }

        val sources = RepoLayout.current.moduleSources().map {
            WSrc(it.file.invariantSeparatorsPath.substringAfter("/kotlin/"), it.file.readText())
        }
        val allowed = readAllowed("boundary/cross-domain-repository-writes.txt")
        val actual = crossDomainWrites(sources).associateBy { it.key }

        describe("다른 도메인 저장소 쓰기") {
            it("허용 목록 밖에 새 쓰기가 없다 — 규칙: 다른 도메인 저장소 쓰기") {
                val fresh = actual.filterKeys { it !in allowed }.values.map {
                    "[다른 도메인 저장소 쓰기] ${it.path}: ${it.repository}.${it.method}"
                }

                withClue(
                    "다른 도메인의 저장소에 직접 씁니다. 소유 도메인 application 의 Handler 를 부르거나 이벤트로 바꾸세요" +
                        "(목록을 늘리지 않습니다):\n${fresh.joinToString("\n")}",
                ) { fresh.shouldBeEmpty() }
            }

            it("허용 목록의 항목이 모두 실제로 있다 — 해소했으면 줄을 지운다") {
                val gone = allowed.filter { it !in actual }

                withClue(
                    "[허용 목록 낡은 항목] 소스에 없는 쓰기입니다. boundary/cross-domain-repository-writes.txt 에서 지우세요:\n" +
                        gone.joinToString("\n"),
                ) { gone.shouldBeEmpty() }
            }
        }
    })

private val REPOSITORY_IMPORT =
    Regex(
        "^import\\s+com\\.heymoa\\.(\\w+)\\.application\\.(?:[\\w.]+\\.)?(\\w+Repository)\\s*$",
        RegexOption.MULTILINE,
    )
private val READ = Regex("^(find|exists|count|has|is|get)")
private val SHARED_REPOSITORY_DOMAINS = setOf("outbox")

private data class WSrc(val path: String, val text: String) {
    private val parts = path.split('/')
    val domain: String? get() = parts.getOrNull(2)
    val isApplication: Boolean get() = parts.size >= 5 && parts[0] == "com" && parts[1] == "heymoa" &&
        parts[3] == "application"
}

private data class Write(val path: String, val repository: String, val method: String) {
    val key get() = "$path $repository $method"
}

private fun crossDomainWrites(sources: List<WSrc>): List<Write> = sources.filter { it.isApplication }.flatMap { src ->
    REPOSITORY_IMPORT.findAll(src.text)
        .filter { it.groupValues[1] != src.domain && it.groupValues[1] !in SHARED_REPOSITORY_DOMAINS }
        .flatMap { match ->
            val repository = match.groupValues[2]
            Regex("\\b(\\w+)\\s*:\\s*$repository\\b").findAll(src.text).map { it.groupValues[1] }.toSet()
                .flatMap { name ->
                    Regex("(?<![\\w.?])$name\\s*\\??\\.\\s*(\\w+)\\s*\\(").findAll(src.text).map {
                        it.groupValues[1]
                    }.toList()
                }
                .filterNot { READ.containsMatchIn(it) }
                .map { Write(src.path, repository, it) }
        }.toList()
}.distinct().sortedBy { it.key }

private fun readAllowed(resource: String): Set<String> {
    val stream = checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(resource)) {
        "테스트 리소스 $resource 를 못 찾았습니다."
    }
    return stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.split(' ').take(3).joinToString(" ") }.toSet()
}
