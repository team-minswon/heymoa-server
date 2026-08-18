# 합본 FLAC 조립과 pyannote 제출 (APP-419) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 봉인된 회의의 S3 조각을 이어 붙여 FLAC 합본을 만들고 pyannote 에 제출한 뒤, webhook 이나 워치독 조회로 결과를 받는다.

**Architecture:** `diarization_jobs` 행이 큐다(SQS 없음). CAS + `SKIP LOCKED` 로 집고 lease 를 건다. **모든 외부 작업 전에 상태를 먼저 쓴다** — Spring 20초 · Docker 30초라 장시간 조립은 배포마다 반드시 중단되고, 재개는 「어디까지 갔는지」로만 가능하다. 조립은 S3 스트림 → ffmpeg stdin → 임시 파일 → S3 PUT 으로 흘려 합본을 메모리에 안 올린다.

**Tech Stack:** Kotlin 2.3, Spring Boot 3.5, JPA/Querydsl, Flyway, AWS SDK v2 (S3 · S3Presigner), ffmpeg

**Spec:** `../docs` repo `projects/PRO-32-화자-분리/spec/APP-419/spec.md` · [architecture.md](../../../../docs/projects/PRO-32-화자-분리/spec/APP-419/architecture.md)

## Global Constraints

- 마이그레이션은 **`V26`** — `origin/dev` 최댓값이 `V25__meeting_axis_coordinates.sql`
- `PYANNOTE_API_KEY` 가 비면 **조립을 시작하지 않는다.** 조립까지 하고 제출에서 실패하면 디스크만 쓰고 아무것도 안 남는다
- webhook 은 **외부가 부른다.** `/internal/**` 필터 체인에 넣지 않는다 — 그 체인은 `InternalTokenAuthenticationFilter` 가 막는다
- **서명은 raw body 로 검증한다.** `@RequestBody String` 로 받고 파싱은 그 뒤
- 임시 파일은 **root overlay 밖**. 채우면 조립만이 아니라 API 도 멈춘다
- 커밋 전: `./gradlew spotlessCheck build`
- 로그: 한글 동사구 + `key={}`. **외부 호출 경계는 반드시 INFO** (rule `logging`)

## File Structure

| 파일 | 책임 |
|---|---|
| `db/migration/V26__diarization.sql` | `diarization_jobs` · `diarization_turns` · `notes` 확장 |
| `diarization/domain/DiarizationJob.kt` | 잡 엔티티. stage·outcome **두 열** |
| `diarization/domain/DiarizationStage.kt` · `DiarizationOutcome.kt` | 진행 단계와 결과를 가른다 |
| `diarization/domain/DiarizationTurn.kt` | turn 하나. 회의 축 좌표로 저장 |
| `diarization/domain/MergePlan.kt` | **순수.** 세션 목록 → `file_offset_samples` 누적합 + 기대 바이트 |
| `diarization/application/AssembleDiarizationJobService.kt` | 집기 → 조립 → 제출. 유스케이스 하나 |
| `diarization/application/DiarizationJobRepository.kt` | CAS 집기 · lease 갱신 |
| `diarization/application/MergedAudioAssembler.kt` | S3 스트림 → ffmpeg → 임시 파일 → S3 |
| `diarization/infra/ffmpeg/FlacEncoder.kt` | ProcessBuilder. stderr 를 읽는다 |
| `diarization/infra/pyannote/PyannoteClient.kt` | 제출 · 조회 |
| `diarization/infra/pyannote/PyannoteWebhookVerifier.kt` | **순수.** HMAC + 상수 시간 + 타임스탬프 창 |
| `diarization/presentation/api/PyannoteWebhookController.kt` | raw body 수신 |
| `diarization/infra/DiarizationProperties.kt` | 설정 바인딩 |
| `diarization/infra/DiarizationScheduler.kt` | 주기 실행 어댑터 |
| `deploy/app/Dockerfile` | **ffmpeg** |
| `deploy/app/compose.yml` | 전용 tmp 볼륨 |

---

### Task 1: 스키마와 좌표 계산

**Files:**
- Create: `src/main/resources/db/migration/V26__diarization.sql`
- Create: `.../diarization/domain/{DiarizationStage,DiarizationOutcome,DiarizationJob,DiarizationTurn,MergePlan}.kt`
- Test: `src/test/.../diarization/domain/MergePlanTest.kt`

**Interfaces:**
- Produces: `MergePlan.of(sessions): MergePlan` · `MergePlan.expectedBytes: Long` · `MergePlan.offsetSamplesOf(sessionId): Long`

**진행 단계와 결과를 두 열로 가른다.** 한 열이면 「업체가 실패했지만 확인 대기까지 왔다」를 못 적고, **실패했다는 사실이 사라진다.** `확인대기 + 실패` 가 정상 조합이다.

- [ ] **Step 1: 실패하는 테스트**

```kotlin
@Test
fun `세션 오프셋은 앞선 세션들의 audio_samples 누적합이다`() {
    val plan = MergePlan.of(listOf(session("s1", 16_000), session("s2", 32_000), session("s3", 8_000)))

    assertThat(plan.offsetSamplesOf("s1")).isZero()
    assertThat(plan.offsetSamplesOf("s2")).isEqualTo(16_000)
    assertThat(plan.offsetSamplesOf("s3")).isEqualTo(48_000)
    // 표를 안 만든다 — 누적합이라 계산으로 나온다
    assertThat(plan.expectedBytes).isEqualTo(112_000)
}
```

- [ ] **Step 2: 돌려서 실패 확인** — `Unresolved reference: MergePlan`
- [ ] **Step 3: `MergePlan` 과 엔티티·마이그레이션 작성**
- [ ] **Step 4: 통과 확인 + `./gradlew build`** (Hibernate `validate` 가 스키마 불일치를 잡는다)
- [ ] **Step 5: 커밋**

### Task 2: 크기 검산이 있는 조립 (ffmpeg 없이)

**Files:**
- Create: `.../diarization/application/MergedAudioAssembler.kt`
- Test: `src/test/.../diarization/application/MergedAudioAssemblerTest.kt`

**Interfaces:**
- Consumes: `MergePlan` (Task 1), `AudioObjectStore` (APP-416)
- Produces: `assemble(plan, sink: OutputStream): Long` — 쓴 바이트 수

**이 검산이 없으면 짧은 합본을 정상으로 제출**하고 뒤의 turn 좌표가 통째로 밀린다.

- [ ] **Step 1: 실패하는 테스트 둘**

```kotlin
@Test
fun `조각을 세션 순서대로 이어 붙인다`() {
    val written = assembler.assemble(plan, sink)

    assertThat(sink.toByteArray()).isEqualTo(byteArrayOf(1, 0, 2, 0, 3, 0))
    assertThat(written).isEqualTo(6)
}

@Test
fun `조각이 빠지면 크기 검산에서 중단한다`() {
    // 기대 = Σ audio_samples × 2. 실제가 모자라면 조립이 조각을 빠뜨린 것이다
    assertThatThrownBy { assembler.assemble(planMissingOneObject, sink) }
        .isInstanceOf(MergedAudioSizeMismatchException::class.java)
}
```

- [ ] **Step 2~5**: 실패 확인 → 구현 → 통과 → 커밋

### Task 3: FLAC 인코더

**Files:**
- Create: `.../diarization/infra/ffmpeg/FlacEncoder.kt`
- Test: `src/test/.../diarization/infra/ffmpeg/FlacEncoderIT.kt`

**ffmpeg 가 없는 환경에서는 skip 한다.** 있는 환경에서만 왕복을 본다 — 조용한 skip 은 금지라 이유를 남긴다.

```kotlin
@EnabledIf("ffmpegAvailable")
class FlacEncoderIT {
    @Test
    fun `FLAC 을 디코드하면 샘플 수가 합본 PCM 과 같다`() { … }
}
```

- [ ] **Step 1: 실패하는 테스트** · **Step 2: 실패 확인**
- [ ] **Step 3: 구현** — `ffmpeg -f s16le -ar 16000 -ac 1 -i - -c:a flac -`. **stderr 를 읽는다** (안 읽으면 「exit 1」만 남는다) · 타임아웃
- [ ] **Step 4: 통과 · Step 5: 커밋**

### Task 4: pyannote 제출과 조회

**Files:**
- Create: `.../diarization/infra/pyannote/{PyannoteClient,PyannoteProperties,PyannoteException}.kt`
- Test: `src/test/.../diarization/infra/pyannote/PyannoteClientIT.kt` (공유 `MockWebServer`)

**Interfaces:**
- Produces: `submit(url, webhook): ProviderJob` · `poll(providerJobId): ProviderResult`

`takeRequest()` 로 **실제 도착한 요청을 단언**한다 — 응답만 `enqueue` 하면 본문 유실이 안 잡힌다 (rule `testing`).

- [ ] **Step 1~5**: 테스트 → 실패 → 구현 → 통과 → 커밋

### Task 5: webhook 서명 검증 (순수)

**Files:**
- Create: `.../diarization/infra/pyannote/PyannoteWebhookVerifier.kt`
- Test: `src/test/.../diarization/infra/pyannote/PyannoteWebhookVerifierTest.kt`

- [ ] **Step 1: 실패하는 테스트 셋**

```kotlin
@Test fun `서명이 맞으면 통과한다`()
@Test fun `서명이 틀리면 거절한다`()
@Test fun `타임스탬프가 창을 벗어나면 거절한다`()   // 재생 공격
```

- [ ] **Step 2~3**: 실패 확인 → `hmacSha256(secret, "$timestamp.$rawBody")` + `MessageDigest.isEqual` (상수 시간)
- [ ] **Step 4~5**: 통과 → 커밋

### Task 6: webhook 엔드포인트와 멱등

**Files:**
- Create: `.../diarization/presentation/api/PyannoteWebhookController.kt`
- Create: `.../diarization/application/ReceiveDiarizationResultService.kt`
- Modify: `.../common/presentation/api/security/SecurityConfig.kt`
- Test: `src/test/.../diarization/presentation/api/PyannoteWebhookApiTest.kt`

**`@RequestBody String` 으로 받는다.** 객체로 받으면 Spring 이 파싱 후 재직렬화하면서 공백·키 순서가 달라져 **서명이 절대 안 맞는다.**

`/internal/**` 이 아니라 **공개 경로**에 둔다. 서명 검증이 유일한 문지기다.

- [ ] **Step 1: 실패하는 테스트**

```kotlin
@Test fun `같은 webhook 을 두 번 받아도 turn 이 안 는다`()   // job_id 가 멱등 키
@Test fun `서명이 틀리면 401 이고 turn 이 안 생긴다`()
```

- [ ] **Step 2~5**

### Task 7: 잡 집기와 조립 유스케이스

**Files:**
- Create: `.../diarization/application/{AssembleDiarizationJobService,DiarizationJobRepository}.kt`
- Create: `.../diarization/infra/persistence/DiarizationJobRepositoryImpl.kt`
- Test: `src/test/.../diarization/application/AssembleDiarizationJobServiceIT.kt`

**`SKIP LOCKED` 가 있어야** 서버 두 대가 같은 잡을 안 집는다. **만료된 lease 를 다시 집는 조건이 재개 경로다.**

- [ ] **Step 1: 실패하는 테스트 둘**

```kotlin
@Test fun `두 스레드가 같은 잡을 안 집는다`()
@Test fun `lease 가 만료되면 다시 집힌다`()   // 죽은 서버의 잡이 여기로 돌아온다
```

- [ ] **Step 2~5**

### Task 8: 워치독 조회 복구

**Files:**
- Create: `.../diarization/application/RecoverStaleDiarizationJobsService.kt`
- Create: `.../diarization/infra/DiarizationScheduler.kt`
- Test: `src/test/.../diarization/application/RecoverStaleDiarizationJobsServiceIT.kt`

**결과 보존이 24시간**이다. 넘기면 복구가 불가능하므로 그때는 `outcome = 실패` + `확인대기` 로 마감한다.

- [ ] **Step 1: 실패하는 테스트**

```kotlin
@Test fun `webhook 이 안 오면 조회로 가져온다`()      // submitted_at 을 과거로
@Test fun `24시간을 넘기면 실패로 마감하고 확인대기로 보낸다`()
```

- [ ] **Step 2~5**

### Task 9: 운영 격리

**Files:**
- Modify: `deploy/app/Dockerfile` · `deploy/app/compose.yml` · `.env.example`

**ffmpeg 없이 조립을 켜면 첫 배포에서 잘린다.** 나중에 붙이는 것이 아니라 같은 이슈다.

- [ ] **Step 1**: Dockerfile 에 ffmpeg (**버전 고정** — 인코더가 바뀌면 결과 크기가 달라진다)
- [ ] **Step 2**: 전용 볼륨 `diarization-tmp:/var/tmp/diarization`
- [ ] **Step 3**: `docker compose config` 로 파싱 확인 — **여기는 어떤 린터도 안 본다**
- [ ] **Step 4**: 이미지 빌드해서 `ffmpeg -version` 이 나오는지
- [ ] **Step 5**: 커밋

## Self-Review

**spec 「하는 것」 9개 대조** — 1·2 → Task 1 / 3 → Task 7 / 4 → Task 2·3 / 5 → Task 4 / 6 → Task 5·6 / 7 → Task 8 / 8 → Task 8 (`webhookStatusOnly` 는 조회 재사용) / 9 → Task 9. **빠짐 없음.**

**「함께 재는 것」** 은 코드가 아니라 관측이다 — Task 4·7 의 INFO 로그에 합본 크기·조립 소요·제출 왕복 ms 를 싣고, 실제 회의를 한 번 돌린 뒤 이슈 댓글로 남긴다.

**미결 셋을 코드로 굳히지 않는다** — `model`(`precision-2` vs `community-1`), `numSpeakers` 힌트, `exclusive` 는 **설정값**으로 두고 기본만 정한다. 실측 전에 상수로 박으면 바꿀 때 배포가 필요해진다.
