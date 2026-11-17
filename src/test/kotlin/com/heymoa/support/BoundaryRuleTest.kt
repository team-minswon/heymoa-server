package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class BoundaryRuleTest :
    DescribeSpec({
        describe("규칙 자체는") {
            val sources = listOf(
                Src(
                    "com/heymoa/note/domain/N.kt",
                    "import com.heymoa.analysis.domain.A\nimport com.heymoa.workspace.domain.W",
                ),
                Src("com/heymoa/analysis/domain/A.kt", "import com.heymoa.note.domain.N"),
                Src("com/heymoa/workspace/domain/W.kt", "@Entity\nclass W"),
                Src("com/heymoa/mystery/domain/M.kt", "import com.heymoa.note.domain.N"),
                Src("com/heymoa/common/presentation/api/H.kt", "import com.heymoa.analysis.domain.A"),
                Src("com/heymoa/proposal/infra/persistence/R.kt", "import com.heymoa.transcription.domain.QSession"),
                Src("com/heymoa/note/infra/persistence/Q.kt", "import com.heymoa.transcription.domain.MeetingAxis"),
                Src("com/heymoa/transcription/application/T.kt", "import com.heymoa.note.domain.N"),
            )

            it("낮은 층이 높은 층을 import 하면 후방으로 센다 — common/presentation 은 뺀다") {
                backwardImports(sources).map { it.kind to it.path } shouldBe listOf(
                    "import" to "com/heymoa/note/domain/N.kt",
                )
            }

            it("노트·전사는 한 단위라 둘 사이 import 는 후방도 순환도 아니다") {
                val unit = listOf(sources[6], sources[7])

                backwardImports(unit) shouldBe emptyList()
                findCycle(unit, allowed = emptySet()) shouldBe null
            }

            it("허용 목록 밖의 import 가 순환을 만들면 찾는다") {
                findCycle(sources, allowed = emptySet()) shouldNotBe null
                findCycle(sources, allowed = backwardImports(sources).map { it.key }.toSet()) shouldBe null
            }

            it("층 순서에 없는 도메인 폴더를 찾는다") {
                unknownDomains(sources) shouldBe setOf("mystery")
            }

            it("엔티티 선언 줄만 센다 — KDoc 속 애너테이션은 안 센다") {
                entityFiles(sources + Src("com/heymoa/note/domain/K.kt", " * `@Entity` 를 설명한다")) shouldBe
                    setOf("com/heymoa/workspace/domain/W.kt")
            }

            it("공용 계층에 엔티티를 선언하면 찾고 영속 모듈의 선언은 안 센다") {
                val entity = "@Entity\nclass E"

                entityFiles(listOf(Src("com/heymoa/a/domain/E.kt", entity, "core"))) shouldBe
                    setOf("com/heymoa/a/domain/E.kt")
                entityFiles(listOf(Src("com/heymoa/a/domain/E.kt", entity, "persistence"))) shouldBe emptySet()
            }
        }

        val sources = RepoLayout.current.moduleSources().map {
            Src(relativeSourcePath(it.file.invariantSeparatorsPath), it.file.readText(), it.module)
        }

        describe("도메인 후방 import") {
            val allowed = readList("boundary/backward-imports.txt")
            val actual = backwardImports(sources).associateBy { it.key }

            it("허용 목록 밖에 새 후방 import 가 없다 — 규칙: 도메인 후방 import") {
                val fresh = actual.filterKeys { it !in allowed }.values.map {
                    "[도메인 후방 import] ${it.path}: ${it.import} (${it.from} 은 ${it.to} 보다 아래 층)"
                }

                withClue("낮은 층이 높은 층을 import 합니다. 의존을 뒤집거나 지우세요(목록을 늘리지 않습니다):\n${fresh.joinToString("\n")}") {
                    fresh.shouldBeEmpty()
                }
            }

            it("허용 목록의 항목이 모두 실제로 있다 — 해소했으면 줄을 지운다") {
                val gone = allowed.filter { it !in actual }

                withClue(
                    "[허용 목록 낡은 항목] 소스에 없는 import 입니다. boundary/backward-imports.txt 에서 지우세요:\n${gone.joinToString(
                        "\n",
                    )}",
                ) {
                    gone.shouldBeEmpty()
                }
            }

            it("층 순서에 없는 도메인이 없다 — 규칙: 층 순서에 없는 도메인") {
                withClue("[층 순서에 없는 도메인] LAYER_ORDER 에 분류하세요: ${unknownDomains(sources)}") {
                    unknownDomains(sources).shouldBeEmpty()
                }
            }
        }

        describe("도메인 순환") {
            it("허용 목록 밖의 import 로 도메인 사이 순환이 생기지 않는다 — 규칙: 도메인 순환") {
                val cycle = findCycle(sources, allowed = readList("boundary/backward-imports.txt"))

                withClue("[도메인 순환] 허용 목록에 없는 import 로 순환이 생겼습니다: $cycle") { cycle shouldBe null }
            }
        }

        describe("회의 생애주기 경계") {
            it("노트와 전사 세션을 함께 바꾸는 진입점이 선언한 자리에 있다 — 옮기면 선언을 같이 고친다") {
                val declared = sources.map { it.path }.toSet()
                val missing = MEETING_LIFECYCLE_ENTRYPOINTS.filter { it !in declared }

                withClue(
                    "[회의 생애주기 경계] 선언한 진입점 파일이 없습니다. 옮겼으면 MEETING_LIFECYCLE_ENTRYPOINTS 와 NoteSessionLock.kt 를 고치세요: $missing",
                ) {
                    missing.shouldBeEmpty()
                }
            }

            it("진입점은 단위 밖 도메인이 아니라 노트·전사나 그 위 층(analysis)에 있다") {
                MEETING_LIFECYCLE_ENTRYPOINTS.map { domainOf(it) }.toSet() shouldBe setOf("transcription", "analysis")
            }
        }

        describe("엔티티 선언") {
            val allowed = readList("boundary/entity-declarations.txt")
            val actual = entityFiles(sources)

            it("허용 목록 밖에 새 엔티티 파일이 없다 — 규칙: 새 엔티티 선언") {
                val fresh = (actual - allowed).sorted()

                withClue(
                    "[새 엔티티 선언] @Entity·@MappedSuperclass·@Embeddable 은 영속 모듈 밖(공용 계층·조립 모듈 등)의 " +
                        "허용 목록 밖에 둘 수 없습니다. 영속 모듈에 두세요: $fresh",
                ) { fresh.shouldBeEmpty() }
            }

            it("허용 목록의 파일이 모두 실제로 엔티티를 선언한다 — 옮겼거나 지웠으면 줄을 지운다") {
                val gone = (allowed - actual).sorted()

                withClue("[허용 목록 낡은 항목] 엔티티 선언이 없는 파일입니다. boundary/entity-declarations.txt 에서 지우세요: $gone") {
                    gone.shouldBeEmpty()
                }
            }
        }
    })

/** 층 순서입니다. 앞이 낮은 층이고 낮은 층은 높은 층을 import 하지 않습니다. 목록의 단 하나뿐인 정본입니다. */
private val LAYER_ORDER = listOf(
    "shared",
    "common",
    "user",
    "outbox",
    "workspace",
    "integration",
    "auth",
    "notification",
    "feedback",
    // 결제. workspace 가 billing 을 import 하지 않게 위에 두고, 이탈 반응은 workspace 가 내는 이벤트를 billing 이 구독합니다
    "billing",
    "note",
    // 첫 가입 안내 메일. 평일 계산(note.domain.BusinessDays)을 import 하므로 노트 위에 둡니다
    "onboardingmail",
    "proposal",
    "transcription",
    "diarization",
    "analysis",
    "project",
    "agentchat",
    "agentcontext",
    "agentdelegation",
    // 이벤트 스트림. 노트·화자 분리·분석·프로젝트의 사실을 힌트로 바꾸므로 그 위에 둡니다. 힌트 포트·타입은 shared 입니다
    "eventstream",
)

/** 한 유스케이스 트랜잭션 경계로 묶는 도메인 단위입니다. 단위 안의 import 는 도메인 사이로 세지 않습니다. */
private val UNITS = listOf(setOf("note", "transcription"))

/** 노트와 전사 세션을 함께 바꾸는 진입점입니다. 모두 노트 → 세션 순서로 잠급니다(`NoteSessionLock.kt`). */
private val MEETING_LIFECYCLE_ENTRYPOINTS = listOf(
    "com/heymoa/transcription/application/StartTranscriptionSessionService.kt",
    "com/heymoa/analysis/application/EndMeetingService.kt",
    "com/heymoa/analysis/application/AutoEndPausedMeetingService.kt",
    "com/heymoa/transcription/application/TranscriptionSessionLifecycleHandler.kt",
    "com/heymoa/transcription/application/SettleTimedOutMeetingAudioHandler.kt",
    "com/heymoa/transcription/application/CloseStaleTranscriptionSessionsService.kt",
)

private fun unitOf(domain: String?) = UNITS.firstOrNull { domain in it }?.joinToString("+") ?: domain

private const val ROOT_PACKAGE = "com/heymoa/"
private val IMPORT = Regex("^import\\s+(com\\.heymoa\\.(\\w+)\\.[\\w.*]+)", RegexOption.MULTILINE)
private val ENTITY = Regex("^[ \\t]*@(Entity|MappedSuperclass|Embeddable)\\b", RegexOption.MULTILINE)
private val Q_CLASS = Regex("\\.Q[A-Z]\\w*(\\.|$)")

private data class Src(val path: String, val text: String, val module: String = RepoLayout.ROOT_MODULE)

private data class Back(val kind: String, val path: String, val import: String) {
    val from get() = domainOf(path)
    val to get() = import.removePrefix("com.heymoa.").substringBefore('.')
    val key get() = "$kind $path $import"
}

private fun relativeSourcePath(path: String) = path.substringAfter("/kotlin/")

private fun domainOf(path: String): String? =
    path.removePrefix(ROOT_PACKAGE).takeIf { it.contains('/') }?.substringBefore('/')

private fun isQJoin(path: String, import: String) = "/infra/persistence/" in path && Q_CLASS.containsMatchIn(import)

private fun judged(src: Src) = domainOf(src.path) != null && !src.path.startsWith("${ROOT_PACKAGE}common/presentation/")

private fun imports(src: Src) = IMPORT.findAll(src.text).map { it.groupValues[1] to it.groupValues[2] }

private fun backwardImports(sources: List<Src>): List<Back> = sources.filter(::judged).flatMap { src ->
    val from = LAYER_ORDER.indexOf(domainOf(src.path))
    imports(src)
        .filter { (import, _) -> !isQJoin(src.path, import) }
        .filter { (_, to) ->
            unitOf(to) != unitOf(domainOf(src.path)) && LAYER_ORDER.indexOf(to).let { from >= 0 && it > from }
        }
        .map { (import, _) ->
            Back("import", src.path, import)
        }.toList()
}.sortedBy { it.key }

private fun unknownDomains(sources: List<Src>): Set<String> = sources.filter(::judged).flatMap { src ->
    listOfNotNull(domainOf(src.path)) + imports(src).map { it.second }.toList()
}.filter { it !in LAYER_ORDER }.toSet()

private fun findCycle(sources: List<Src>, allowed: Set<String>): String? {
    val edges = mutableMapOf<String, MutableMap<String, String>>()
    sources.filter(::judged).forEach { src ->
        val from = unitOf(domainOf(src.path))!!
        imports(src).filter { unitOf(it.second) != from && !isQJoin(src.path, it.first) }.forEach { (import, domain) ->
            val to = unitOf(domain)!!
            val key = Back("import", src.path, import).key
            if (key !in allowed) edges.getOrPut(from) { mutableMapOf() }.putIfAbsent(to, "${src.path}: $import")
        }
    }
    val state = mutableMapOf<String, Int>()
    val stack = ArrayDeque<String>()

    fun visit(node: String): String? {
        state[node] = 1
        stack.addLast(node)
        for ((next, evidence) in edges[node].orEmpty()) {
            if (state[next] == 1) {
                val loop = stack.dropWhile { it != next } + next
                return "${loop.joinToString(" → ")} (예: $evidence)"
            }
            if (state[next] == null) visit(next)?.let { return it }
        }
        stack.removeLast()
        state[node] = 2
        return null
    }
    return edges.keys.sorted().firstNotNullOfOrNull { if (state[it] == null) visit(it) else null }
}

private fun entityFiles(sources: List<Src>): Set<String> = sources.filter {
    it.module != PERSISTENCE_MODULE && ENTITY.containsMatchIn(it.text)
}.map { it.path }.toSet()

private const val PERSISTENCE_MODULE = "persistence"

private fun readList(resource: String): Set<String> {
    val stream = checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(resource)) {
        "테스트 리소스 $resource 를 못 찾았습니다."
    }
    return stream.bufferedReader().readLines().map {
        it.trim()
    }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
}
