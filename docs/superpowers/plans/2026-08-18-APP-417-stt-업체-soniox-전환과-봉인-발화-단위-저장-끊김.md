# APP-417 Soniox 전환과 봉인 구현 계획

**목표:** 받아쓰기 업체를 ElevenLabs → Soniox 로 갈고, 저장 단위를 토큰이 아니라 **발화**로
바꾸고, 회의가 끝나면 봉인 도장을 찍는다.

**설계:** 좌표의 출처가 바뀐다. 지금은 **받은 바이트 수**로 시각을 계산하는데(`totalAudioBytes /
PCM_BYTES_PER_MILLISECOND`), Soniox 는 토큰마다 `start_ms`·`end_ms` 를 준다. 그 값에 **스트림
원점**만 더하면 회의 축이다. 바이트 세기가 통째로 사라진다.

**기술:** Kotlin · `java.net.http.WebSocket` (기존 클라이언트와 같은 방식) · Jackson · Kotest/JUnit

**Spec:** `../docs` repo `projects/PRO-31-실시간-전사/spec/APP-417/spec.md` +
[architecture.md](../../../../docs/projects/PRO-31-실시간-전사/spec/APP-417/architecture.md)

## 전역 제약

- **PCM S16LE · 16 kHz · mono.** `sample_rate`·`num_channels` 는 **세션 열에서 읽는다** — 상수로 박지 않는다
- **`is_final`(내구성)과 `<end>`(묶는 단위)는 다른 질문이다.** 같은 것으로 보면 저장 구조가 틀어진다
- **비확정은 저장 안 한다.** 메모리에서 교체하고 화면으로만 나간다
- **되밀기·중복 폐기·선제 회전을 안 한다** (2026-08-18 철회). 300분 상한은 기존 재연결이 받는다
- **봉인 조건은 둘이다** — `stop` 을 받았나 · `finalChunkSeq` 까지 받았나
- **공급자 추상화를 안 만든다.** 구현이 하나뿐인 인터페이스가 된다
- 게이트는 로컬 `./gradlew spotlessCheck build` 하나뿐이다 (CI 중단 중)

---

### Task 0: Soniox 프로토콜을 문서로 확인한다

**이 작업의 유일한 미지수다.** 아래 넷을 문서에서 확인하고 나서 Task 1 을 짠다.
추측으로 짜면 어댑터 전체를 다시 쓰게 된다.

- [ ] **Step 1: context7 로 Soniox 실시간 API 문서를 읽는다**

확인할 것:

| 무엇 | 왜 |
|---|---|
| 연결 뒤 첫 메시지(설정 JSON)의 정확한 키 | 틀리면 연결이 안 열린다 |
| 토큰 응답의 필드명 (`tokens[]` · `text` · `start_ms` · `end_ms` · `is_final`) | 좌표가 여기서 온다 |
| `<end>` 가 **토큰 텍스트**인가 별도 필드인가 | 발화 경계 판정 |
| 종료 신호 (`""` 를 보내나 `{"type":"finalize"}` 인가) 와 그 응답 | stop 경로가 여기 매달린다 |

- [ ] **Step 2: 확인한 것을 spec 에 적는다**

`spec/APP-417/spec.md` 의 「Soniox 설정」 표에 실제 키를 박고, 〔버전 미정〕 을 닫는다.
**문서와 다른 것을 발견하면 그것부터 spec 에 반영한다** — 코드가 spec 을 앞서면 안 된다.

---

### Task 1: Soniox 어댑터

**Files:**
- Create: `infra/soniox/SonioxRealtimeMessageCodec.kt` · `SonioxRealtimeTranscriptionClient.kt` ·
  `SonioxRealtimeTranscriptionConnection.kt` · `SonioxRealtimeTranscriptionEvent.kt` ·
  `SonioxRealtimeTranscriptionException.kt`
- Delete: `infra/elevenlabs/` 전체 (5개)
- Modify: `infra/TranscriptionProperties.kt` · `application.yml` · `deploy/app/compose.yml` · `.env.example`
- Test: `infra/soniox/SonioxRealtimeMessageCodecTest.kt` · `SonioxRealtimeTranscriptionClientTest.kt`
- Test: `support/soniox/MockSonioxRealtimeServer.kt` (기존 `support/elevenlabs/` 를 대체)

**Interfaces:**
- Produces: `SonioxRealtimeTranscriptionClient.connect(onEvent: (SonioxRealtimeTranscriptionEvent) -> Unit): SonioxRealtimeTranscriptionConnection` ·
  `Connection.sendAudio(ByteArray)` · `Connection.finish()` · `Connection.close()`
- Produces: `sealed interface SonioxRealtimeTranscriptionEvent` —
  `Ready` · `Tokens(tokens: List<Token>)` · `Finished` · `Error(code, message)` · `Closed(statusCode, reason)`
- Produces: `data class Token(val text: String, val startMs: Long, val endMs: Long, val isFinal: Boolean, val confidence: Double?)`

- [ ] **Step 1: codec 테스트를 먼저 쓴다**

```kotlin
it("확정 토큰과 비확정 토큰을 갈라 읽는다") {
    val event = codec.decode(
        """{"tokens":[
             {"text":"오늘","start_ms":0,"end_ms":400,"is_final":true},
             {"text":" 배포","start_ms":400,"end_ms":900,"is_final":false}
           ]}""",
    )

    val tokens = (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens
    tokens.map { it.isFinal } shouldBe listOf(true, false)
    tokens[0].endMs shouldBe 400
}
```

- [ ] **Step 2: 돌려서 실패를 본다**

`./gradlew test --tests '*SonioxRealtimeMessageCodecTest*'` → 컴파일 실패(클래스 없음)

- [ ] **Step 3: codec 과 event 를 만든다**

`decode` 는 알 수 없는 메시지에 `null` 을 돌려주고 로그만 남긴다 — 기존 codec 과 같은 방식이다.
**모르는 필드에 예외를 던지지 않는다.** 업체가 필드를 늘리면 그때마다 죽는다.

- [ ] **Step 4: 통과 확인 후 client·connection 을 옮겨 짠다**

`ElevenLabsRealtimeTranscriptionClient` 를 그대로 베낀다 — `java.net.http.WebSocket`,
`CompletableFuture` 로 준비 대기, 프래그먼트 합치기, `AtomicBoolean` terminal 가드가 전부 그대로
쓸모 있다. **다른 것은 URL 쿼리 대신 첫 메시지로 설정을 보내는 것 하나다.**

- [ ] **Step 5: `MockSonioxRealtimeServer` 로 클라이언트 테스트**

`support/elevenlabs/MockElevenLabsRealtimeServer` 를 옮겨 짠다. **`emitCommitted()` 자리에
`emitTokens(...)` 를 둔다** — 업체가 스스로 내보내는 것을 밖에서 미는 자리다.

- [ ] **Step 6: 설정 키**

```yaml
transcription:
  soniox:
    api-key: ${SONIOX_API_KEY:}
    endpoint: wss://stt-rt.soniox.com/transcribe-websocket
    model: stt-rt-v5
    connect-timeout: 5s
    final-drain-timeout: 10s
    language-hints: [ko, en]
```

`compose.yml` 에 `SONIOX_API_KEY: ${SONIOX_API_KEY:?...}` 를 넣고 `ELEVENLABS_API_KEY` 를 뺀다.
**둘은 짝이다** — Secret 에 값이 있어도 compose 에 줄이 없으면 컨테이너에 안 들어간다.

- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/transcription/infra src/test/kotlin/com/heymoa/support src/main/resources/application.yml deploy/app/compose.yml .env.example
git commit -m "feat: 받아쓰기 업체를 Soniox 로 간다"
```

---

### Task 2: 발화 누적기

**Files:**
- Create: `domain/UtteranceAccumulator.kt`
- Test: `domain/UtteranceAccumulatorTest.kt`

**Interfaces:**
- Produces: `UtteranceAccumulator()` · `accept(tokens: List<Token>, streamOriginMs: Long): AcceptResult` ·
  `drain(): Utterance?`
- Produces: `data class Utterance(val text: String, val startedAtMs: Long, val endedAtMs: Long, val tokens: List<Token>)`
- Produces: `data class AcceptResult(val partialText: String, val completed: Utterance?)`

**순수 클래스다.** DB 도 소켓도 시계도 모른다. 이 이슈의 판단이 전부 여기 있다.

- [ ] **Step 1: 테스트를 먼저 쓴다**

```kotlin
it("<end> 가 오기 전에는 발화를 안 낸다") {
    val acc = UtteranceAccumulator()

    val result = acc.accept(listOf(token("오늘", 0, 400, isFinal = true)), streamOriginMs = 0)

    result.completed.shouldBeNull()
    result.partialText shouldBe "오늘"
}

it("<end> 에서 확정 토큰을 발화 하나로 낸다") {
    val acc = UtteranceAccumulator()
    acc.accept(listOf(token("오늘", 0, 400, isFinal = true)), 0)

    val result = acc.accept(listOf(token(END_TOKEN, 400, 400, isFinal = true)), 0)

    val utterance = checkNotNull(result.completed)
    utterance.text shouldBe "오늘"
    utterance.startedAtMs shouldBe 0
    utterance.endedAtMs shouldBe 400
}

it("비확정은 통째로 교체되고 저장에 안 들어간다") {
    val acc = UtteranceAccumulator()
    acc.accept(listOf(token("오늘", 0, 400, isFinal = true)), 0)
    acc.accept(listOf(token(" 배포를", 400, 900, isFinal = false)), 0)

    val result = acc.accept(listOf(token(" 배포 일정을", 400, 950, isFinal = false)), 0)

    result.partialText shouldBe "오늘 배포 일정을"
    checkNotNull(acc.drain()).text shouldBe "오늘"
}

it("스트림 원점을 더해 회의 축으로 옮긴다") {
    val acc = UtteranceAccumulator()
    acc.accept(listOf(token("이어서", 0, 500, isFinal = true)), streamOriginMs = 600_000)

    checkNotNull(acc.accept(listOf(token(END_TOKEN, 500, 500, true)), 600_000).completed)
        .startedAtMs shouldBe 600_000
}

it("빈 발화는 안 낸다") {
    val acc = UtteranceAccumulator()

    acc.accept(listOf(token(END_TOKEN, 0, 0, isFinal = true)), 0).completed.shouldBeNull()
}
```

- [ ] **Step 2: 돌려서 실패를 본다**

`./gradlew test --tests '*UtteranceAccumulatorTest*'` → 컴파일 실패

- [ ] **Step 3: 구현**

상태는 둘뿐이다.

```kotlin
private val confirmed = mutableListOf<Token>()   // 누적
private var partial: List<Token> = emptyList()   // 통째로 교체
```

`<end>` 를 만나면 `confirmed` 를 발화로 내고 **둘 다 비운다.** 좌표는 첫 토큰의 시작과 마지막
토큰의 끝에 `streamOriginMs` 를 더한 값이다.

`drain()` 은 스트림이 `<end>` 없이 끝날 때 쓴다 — **남은 확정 토큰을 버리지 않는다.**

- [ ] **Step 4: 통과 확인**

- [ ] **Step 5: 커밋**

```bash
git commit -m "feat: 발화 누적기를 만든다 — 확정은 모으고 비확정은 갈아 끼운다"
```

---

### Task 3: 스트림 핸들러 전환

**Files:**
- Modify: `application/TranscriptionStreamHandler.kt`
- Modify: `application/PersistTranscriptSegmentHandler.kt` · `application/dto/PersistTranscriptSegmentCommand.kt`
- Modify: `domain/TranscriptSegment.kt` (`tokens` jsonb)
- Test: `application/TranscriptionStreamHandlerTest.kt`

**Interfaces:**
- Consumes: Task 1 의 `SonioxRealtimeTranscriptionEvent`, Task 2 의 `UtteranceAccumulator`
- Produces: `RuntimeContext.streamOriginMs: Long` — 스트림을 열 때 확정된다

- [ ] **Step 1: 사라지는 것부터 지운다**

| 지우는 것 | 왜 |
|---|---|
| `pendingCommits` · `PendingFinal` · `CommitBoundary` | 커밋 단위가 없어졌다 |
| `awaitingStopCommit` · `rollbackDiscardedCommit` | 위와 한 몸이다 |
| `commit()` · `commitLocked()` | `<end>` 가 경계를 준다 |
| `PCM_BYTES_PER_MILLISECOND` · `lastCommitEndedAtMs` | **좌표가 토큰에서 온다** |
| `droppedAudioBytes` · `drainDroppedAudioBytes` | 버린 바이트로 타임라인을 밀 이유가 없어졌다 |

`totalAudioBytes` 는 **남긴다** — 로그와 메트릭이 쓴다.

- [ ] **Step 2: 스트림 원점을 계산한다**

```kotlin
// 스트림 #0 은 세션 원점, 그 뒤는 그 스트림을 연 시점의 캡처 위치다.
// 되밀기를 안 하므로 이 값은 항상 앞으로만 간다.
context.streamOriginMs = session.noteOffsetMs + MeetingAxis.toMeetingMs(
    captureSamples = context.captureSpanSamples,
    sampleRate = session.sampleRate,
    noteOffsetMs = 0,
)
```

- [ ] **Step 3: 토큰 이벤트를 누적기에 넣는다**

```kotlin
is SonioxRealtimeTranscriptionEvent.Tokens -> {
    val result = context.accumulator.accept(event.tokens, context.streamOriginMs)
    if (result.partialText.isNotEmpty()) emitPartial(context, result.partialText)
    result.completed?.let { persistUtterance(context, it) }
}
```

- [ ] **Step 4: stop 경로**

`connection.finish()` 를 보내고 `Finished` 가 올 때까지 **기존 drain 구조 그대로** 최대
`final-drain-timeout` 기다린다. 타임아웃이면 지금처럼 `STT_TRANSCRIPTION_FAILED` 다.

**남은 확정 토큰을 `drain()` 으로 마저 저장한다** — `<end>` 없이 끝난 발화가 사라지지 않게.

- [ ] **Step 5: 테스트를 고친다**

`TranscriptionStreamHandlerTest` 의 `providerFinal(text)` 헬퍼를 `providerTokens(...)` 로 바꾼다.
커밋 기반 테스트 다섯은 `<end>` 기반으로 다시 쓴다.

- [ ] **Step 6: `./gradlew spotlessCheck build`**

- [ ] **Step 7: 커밋**

---

### Task 4: 봉인과 워치독

**Files:**
- Modify: `application/TranscriptionSessionLifecycleHandler.kt` · `note/domain/Note.kt`
- Create: `application/SealNoteRecordingHandler.kt`
- Modify: `application/RecoverTranscriptionSessionsHandler.kt` (워치독)
- Test: `application/SealNoteRecordingHandlerIT.kt`

**Interfaces:**
- Produces: `SealNoteRecordingHandler.seal(noteId: String)` — 노트의 세션이 **전부 닫힌 뒤** 한 번

- [ ] **Step 1: 테스트를 먼저 쓴다**

```kotlin
@Test
fun `stop 을 받고 finalChunkSeq 까지 받았으면 COMPLETE 다`() { ... }

@Test
fun `마지막 조각을 못 받았으면 TRUNCATED 다`() { ... }

@Test
fun `공백이 있어도 끝까지 받았으면 COMPLETE 다`() {
    // 봉인은 「끝까지 받았나」이지 「완벽한가」가 아니다. 구멍은 gaps[] 가 말한다.
}

@Test
fun `먼저 찍은 쪽이 이긴다`() {
    // UPDATE ... WHERE recording_seal IS NULL — 워치독과 정상 종료가 경합한다
}
```

- [ ] **Step 2~4: 구현하고 통과 확인**

```sql
UPDATE notes SET recording_seal = ? WHERE id = ? AND recording_seal IS NULL
```

- [ ] **Step 5: 워치독**

`RecoverTranscriptionSessionsHandler` 가 이미 열린 세션을 훑는다. `last_chunk_at` 판정을 더하고,
닫은 뒤 봉인까지 간다. **임계는 브라우저 재연결 시간보다 넉넉해야 한다** — 값은 설정으로 뺀다.

- [ ] **Step 6: `./gradlew spotlessCheck build`**

- [ ] **Step 7: 커밋**

---

## 자기 점검

- **spec 커버리지** — 「하는 것」 4개가 Task 1~4 에 하나씩 대응한다. `tokens` jsonb 는 Task 3 Step 1 에 묻혀 있다
- **미지수** — Task 0 의 넷. 그것 없이 Task 1 을 시작하면 안 된다
- **타입 일관성** — `Token` 은 Task 1 이 정의하고 Task 2·3 이 그대로 쓴다. `streamOriginMs` 는 Task 3 이 계산해 Task 2 에 넘긴다
