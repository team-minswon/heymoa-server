package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * 도메인 사이 경계를 **소스의 import 줄**로 지킨다. 컴파일로는 도메인 사이 후방 import 와 순환을 못 막고,
 * 모듈이 생기기 전에는 엔티티를 둘 「공용 계층 쪽 위치」도 없다. Spring 컨텍스트 없이 소스 텍스트만 읽는다.
 *
 * 규칙은 넷이다. 도메인 사이를 보되 [UNITS] 의 한 단위 안에서 오가는 import 는 도메인 사이로 안 센다.
 * - `도메인 후방 import` — [LAYER_ORDER] 에서 아래 도메인이 위 도메인을 import 한다
 * - `도메인 순환` — 허용 목록에 없는 import 만으로 도메인 사이에 순환이 생긴다
 * - `층 순서에 없는 도메인` — 새 도메인 폴더가 [LAYER_ORDER] 에 분류되지 않았다
 * - `새 엔티티 선언` — `@Entity`·`@MappedSuperclass`·`@Embeddable` 이 **영속 모듈 밖**의 허용 파일 목록 밖에 있다. 영속 모듈에 두는
 *   것은 막지 않는다. 엔티티를 영속 모듈로 옮기면 허용 목록의 그 줄을 지운다
 *
 * ## 판정 범위
 * - **보는 것**: 모든 모듈(`RepoLayout`)의 `src/main` 의 `com.heymoa.<도메인>/…` 파일의 `import com.heymoa.<다른 도메인>.…` 줄. 줄을 그대로
 *   읽으므로 **본문에서 안 쓰는 import(KDoc 에서만 쓰는 것 포함)도 위반으로 센다.** 그런 import 는 목록에 넣지
 *   않고 지운다 — 컴파일은 안 쓰는 import 도 해석하므로 공용 계층만 따로 컴파일하면 같은 위반이 오류가 된다
 * - **안 보는 것**:
 *   - 같은 도메인 안의 import, 테스트 소스
 *   - 영속 구현(`infra/persistence`)의 다른 도메인 Querydsl `Q*` import(아래 「Q 클래스 교차 조인」)
 *   - `common/presentation/` 이 import 하는 것 — 예외 핸들러·보안 필터는 모든 도메인을 아는 HTTP 가장자리 조립이다.
 *     `common` 의 소속 분류(I20)가 정한다. 그 밖의 `presentation`(`api`·`ws`)은 **본다** — `note` 의 소켓 계층이
 *     `analysis`·`proposal` 의 응답 DTO 를 import 하는 것, `integration` 의 컨트롤러가 `auth` 를 import 하는 것이
 *     끊을 후방 간선 표에 올라 있다
 *   - import 없이 타입 추론이나 전체 이름 표기로만 생기는 의존. 공용 계층 컷의 단독 컴파일이 잡는다
 *   - `presentation → infra`, `application → infra` 같은 계층 규칙. `ModuleBoundaryRuleTest` 가 정한다
 * - **Q 클래스 교차 조인**: `infra/persistence` 가 다른 도메인의 Querydsl `Q*` 를 import 한 것은 센 대상이 아니다. 영속 구현은
 *   모두 영속 모듈에 있고 그 모듈은 `core` 의 엔티티를 도메인 순서와 무관하게 조인한다(I27, APP-989). 허용 목록에도 없다
 *
 * ## 한 단위 — 노트·전사
 * `note` 와 `transcription` 은 한 유스케이스 트랜잭션에서 두 쪽을 함께 바꾸고 잠금 순서(노트 → 세션)가 도메인 계약이라
 * 포트나 이벤트로 가르지 않는다. 애그리거트가 아니라 **한 유스케이스 트랜잭션 경계**다. 그래서 둘을 [UNITS] 로 묶어 둘 사이
 * import(노트 → 전사의 세션 집계 조인·회의 축·소켓 레지스트리)는 후방 간선도 순환도 아니고 같은 경계 안 의존이다.
 * 단위 **밖**으로 나가는 import 는 그대로 센다. 두 도메인을 함께 바꾸는 진입점은 [MEETING_LIFECYCLE_ENTRYPOINTS] 에 선언하고,
 * 잠금 순서는 `NoteSessionLock.kt` 가 적는다. 회의 종료 유스케이스는 `analysis` 에 둔다 — 로거를 선언한 클래스라
 * 패키지를 옮기지 않는 것이 기본이고(rule `logging`), 옮겨 얻는 것이 없다. 선언이 곧 위치의 정본이다.
 *
 * 회의 검토본 확정은 [UNITS] 가 아니다. 한 REPEATABLE_READ 트랜잭션이 분석의 검토본을 읽고 프로젝트 지식을 쓰고 승인을 기록하고
 * 이벤트를 발행하지만(`ApproveMeetingReviewHandler`) 프로젝트 → 분석이라 허용 방향이고, 소속은 프로젝트다(APP-952).
 * 분석 → 프로젝트의 읽기 두 곳(콜백 검증·대체 대상 조회)은 분석이 소유한 포트로 푼다(`ProjectKnowledgeReader`, 구현은 프로젝트
 * application).
 *
 * ## 층 순서
 * 아래가 낮은 층이고 낮은 층은 높은 층을 import 하지 않는다. 도메인 import 그래프에서 후방 간선이 가장 적은
 * 순서이고, 문서의 「끊을 후방 간선」 표와 같은 방향이다(표에 없는 도메인 사이는 이 순서로 정했다). 순서가
 * 필요하면 여기를 고친다 — 목록의 단 하나뿐인 정본이다.
 *
 * ## 허용 목록
 * `boundary/backward-imports.txt`(후방 import)와 `boundary/entity-declarations.txt`(엔티티 선언 파일)다. **줄이기만
 * 하고 늘리지 않는다.** 목록에 있는데 실제로 없는 줄은 실패한다 — 해소한 사람이 그 줄을 지워야 통과한다.
 */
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

/** 층 순서. 앞이 낮은 층이다. 낮은 층은 높은 층을 import 하지 않는다. */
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
    // 결제(PRO-75). workspace 가 billing 을 import 하지 않게 위에 두고, 이탈 반응은 workspace 가 내는 이벤트를 billing 이 구독한다
    "billing",
    "note",
    // 첫 가입 안내 메일(PRO-73). 평일 계산(note.domain.BusinessDays)을 import 하므로 노트 위에 둔다
    "onboardingmail",
    "proposal",
    "transcription",
    "diarization",
    "analysis",
    "project",
    "agentchat",
    "agentcontext",
    "agentdelegation",
    // 이벤트 스트림(APP-1331). 노트·화자 분리·분석·프로젝트의 사실을 힌트로 바꾸므로 그 위에 둔다. 힌트 포트·타입은 shared 다
    "eventstream",
)

/** 한 유스케이스 트랜잭션 경계로 묶는 도메인 단위. 단위 안의 import 는 도메인 사이로 세지 않는다. */
private val UNITS = listOf(setOf("note", "transcription"))

/**
 * 노트와 전사 세션을 함께 바꾸는 진입점. 모두 노트 → 세션 순서로 잠근다(`NoteSessionLock.kt`). 시작·종료·워치독은 S3 정합을
 * 트랜잭션 밖에서 먼저 하고 짧은 잠금 구간을 연다. 회의 종료는 `analysis` 에 남는다.
 */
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

/** 소스 루트(`…/kotlin/`) 기준 경로. 모듈로 나뉘어도 같다. */
private fun relativeSourcePath(path: String) = path.substringAfter("/kotlin/")

private fun domainOf(path: String): String? =
    path.removePrefix(ROOT_PACKAGE).takeIf { it.contains('/') }?.substringBefore('/')

/** 영속 구현이 다른 도메인의 Querydsl `Q*` 를 import 한 교차 조인. 도메인 순서 규칙의 대상이 아니다. */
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

/** 허용 목록에 없는 도메인 import 만으로 도메인 사이 순환을 찾는다. 없으면 null. */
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

/** 영속 모듈 밖(공용 계층·조립 모듈·api·realtime)에서 엔티티를 선언한 파일. 영속 모듈의 선언은 막지 않는다. */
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
