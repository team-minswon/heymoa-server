# Note 실시간 전사 MVP 설계

## 목표

회의 중심 서비스에서 Project 하위에 Note를 만들고, 브라우저가 전송하는 음성을 WebSocket으로 받아 실시간 전사하는 MVP를 구축한다. 이번 단계의 목적은 특정 STT 공급자의 인식 품질을 검증하는 것이 아니라 다음 파이프라인을 검증하는 것이다.

- Note와 전사 세션의 수명주기
- REST와 WebSocket을 조합한 인증·인가
- 오디오 binary frame 수신
- 임시 전사와 확정 전사의 구분
- 확정 전사의 영속화와 복구
- 정상 중지, 비정상 종료, 새 세션을 통한 재시작

STT 공급자와 원본 오디오 저장소는 아직 결정하지 않는다. application에 외부 인프라 경계를 정의하고 local/test 환경에서는 Fake 구현을 사용한다.

## 제품 규칙

- Note는 반드시 하나의 Project에 속한다.
- Workspace의 `ADMIN`, `MEMBER`는 해당 Workspace Project의 Note를 생성·조회·수정하고 전사할 수 있다.
- Note는 전사를 시작하기 전에 제목을 입력해 생성한다.
- 한 Note에서 전사를 여러 차례 중지하고 다시 시작할 수 있다.
- 중지는 일시 정지가 아니다. 현재 전사 세션을 종료하고, 재시작 시 새 세션을 생성한다.
- 완료되거나 중단된 전사 세션은 다시 활성화하지 않는다.
- 동일 Note에는 `READY` 또는 `ACTIVE` 상태인 세션이 최대 하나만 존재한다.
- 하나의 전사 세션에는 하나의 브라우저 WebSocket만 연결한다. 이 연결이 음성을 보내고 전사 응답도 받는다.
- 임시 전사는 현재 연결의 화면 표시용이며 저장하지 않는다.
- 확정 전사는 DB commit이 성공한 후에만 WebSocket으로 전달한다.
- 여러 세션에서 생성된 확정 전사는 하나의 Note 타임라인으로 조회한다.
- Note가 존재하는 Project 삭제는 거부한다. 전사와 원본 오디오의 보존 정책 없이 하위 데이터를 cascade 삭제하지 않는다.
- Note 자체에는 아직 상태를 두지 않는다. 요약 및 최종 확정 정책이 정해질 때 `OPEN`, `FINALIZED` 같은 상태를 별도로 설계한다.

## 범위

### 포함

- Project 하위 Note 생성, 목록, 상세, 수정
- Note가 있는 Project 삭제 방지
- 전사 세션 생성과 상태 조회
- Note의 전체 확정 전사 조회
- raw WebSocket을 통한 binary 오디오 수신과 JSON 제어·응답
- `READY`, `ACTIVE`, `COMPLETED`, `INTERRUPTED` 상태 전이
- cookie 기반 WebSocket 인증과 Origin 검증
- Fake STT와 Fake 오디오 아카이브
- 임시 전사 전달과 확정 전사 저장
- 핵심 단위, PostgreSQL 통합, REST/WS E2E 테스트
- 운영 전 스키마에 맞춘 `V1__init.sql` 재작성

### 제외

- 실제 OpenAI, Google, Deepgram 등 STT 공급자 연동
- 실제 S3·GCS 등 원본 오디오 저장소
- 공급자별 오디오 코덱 선택, 변환, 재표본화
- 동일 전사 세션 재연결과 이어 보내기
- 여러 브라우저의 실시간 전사 참관과 broadcast
- STOMP topic, message broker와 구독 모델
- pause/resume 프로토콜
- 요약, 결정 사항, 액션 아이템
- Note 최종 확정 및 이후 전사 금지
- Note 삭제와 보관·복구
- 참석자, 회의 맥락, 태그
- 다중 서버 WebSocket 라우팅과 분산 lease
- 프로세스 강제 종료 후 남은 `ACTIVE` 세션 자동 복구
- 다자간 음성·영상 통화와 WebRTC

## 도메인 모델

### Note

`Note`는 `com.heymoa.note.domain`에 두고 `AuditableEntity`를 상속한다.

- `id: String?`: `@Tsid`로 생성하는 13자리 공개 식별자
- `projectId: String`: Note가 속한 Project의 TSID
- `title: String`: 앞뒤 공백을 제거한 1~200자 제목
- `createdAt`, `updatedAt`: 공통 감사 시각

private constructor와 정적 팩토리 메서드를 사용한다. `Note.create(projectId, title)`이 생성 시 불변식을 적용하고, `updateTitle(title)`이 같은 검증과 정규화를 적용한다. 변경 가능한 영속 프로퍼티는 `final var`와 `private set`으로 선언한다. JPA 객체 연관관계 대신 `projectId` 문자열을 저장한다.

Note에는 전사 여부나 완료 여부를 나타내는 상태를 저장하지 않는다. 현재 전사 가능 여부는 Note의 활성 세션 존재 여부로 판단한다.

### TranscriptionSession

`TranscriptionSession`은 한 번의 연속적인 전사 실행을 표현한다.

- `id: String?`: 13자리 TSID
- `noteId: String`: 대상 Note TSID
- `status: TranscriptionSessionStatus`
- `audioMimeType: String`: 클라이언트가 선언한 오디오 MIME type
- `audioSampleRate: Int`: 양수인 표본화 주파수
- `audioChannels: Int`: 양수인 채널 수
- `readyExpiresAt: Instant`: WebSocket 연결 대기 만료 시각
- `startedAt: Instant?`: `ACTIVE` 전환 시각
- `endedAt: Instant?`: `COMPLETED` 또는 `INTERRUPTED` 전환 시각
- `endReason: TranscriptionSessionEndReason?`: 비정상 종료 사유
- `createdAt`, `updatedAt`: 공통 감사 시각

`TranscriptionSessionStatus`는 다음 값만 가진다.

- `READY`: REST로 생성됐지만 WebSocket이 아직 활성화되지 않음
- `ACTIVE`: WebSocket과 STT·archive 연결이 초기화되어 오디오를 받을 수 있음
- `COMPLETED`: 사용자의 정상 중지 처리가 끝남
- `INTERRUPTED`: 연결 종료 또는 처리 실패로 비정상 종료됨

상태 전이는 `READY → ACTIVE → COMPLETED` 또는 `READY/ACTIVE → INTERRUPTED`만 허용한다. `COMPLETED`, `INTERRUPTED`는 종결 상태다. 별도 `FAILED` 상태는 두지 않고 중단 사유를 다음 enum으로 기록한다.

- `CLIENT_DISCONNECTED`
- `READY_TIMEOUT`
- `STT_FAILURE`
- `AUDIO_ARCHIVE_FAILURE`
- `INTERNAL_ERROR`

정상 완료의 `endReason`은 `null`이고, 중단 상태는 반드시 사유를 가진다. 세션 생성 시 `readyExpiresAt`은 생성 시각으로부터 1분 뒤로 설정한다.

### TranscriptSegment

`TranscriptSegment`는 공급자 독립적인 확정 전사 한 조각이다.

- `id: String?`: 13자리 TSID
- `transcriptionSessionId: String`: 소속 세션 TSID
- `sequence: Long`: 세션 안에서 1부터 증가하는 순서
- `text: String`: 비어 있지 않은 확정 문장
- `startedAtMs: Long?`: 세션 시작 기준 상대 시작 시각
- `endedAtMs: Long?`: 세션 시작 기준 상대 종료 시각
- `createdAt`, `updatedAt`: 공통 감사 시각

공급자가 단어·문장 시각을 제공하지 않을 수 있으므로 상대 시각은 nullable이다. 현재 partial을 교체하기 위한 `segmentKey`는 연결 중에만 사용하고 저장하지 않는다.

## 데이터베이스

운영 전 프로젝트이므로 새 Flyway 버전을 추가하지 않고 `V1__init.sql`을 현재 모델에 맞게 재작성한다.

### notes

- `id VARCHAR(13) PRIMARY KEY`
- `project_id VARCHAR(13) NOT NULL`, `projects.id` 외래 키
- `title VARCHAR(200) NOT NULL`
- 감사 시각 컬럼
- `(project_id, created_at DESC, id DESC)` 목록 인덱스

외래 키에는 cascade delete를 설정하지 않는다. Note가 존재하는 Project 삭제 요청은 application에서 먼저 확인하여 `PROJECT_HAS_NOTES`, `409 Conflict`로 거부하고 DB 외래 키도 최종 방어선으로 사용한다.

### transcription_sessions

- `id VARCHAR(13) PRIMARY KEY`
- `note_id VARCHAR(13) NOT NULL`, `notes.id` 외래 키
- `status VARCHAR(20) NOT NULL`, 허용 값 체크 제약
- `audio_mime_type VARCHAR(100) NOT NULL`
- `audio_sample_rate INTEGER NOT NULL`, 양수 체크 제약
- `audio_channels INTEGER NOT NULL`, 양수 체크 제약
- `ready_expires_at TIMESTAMP(6) WITH TIME ZONE NOT NULL`
- `started_at TIMESTAMP(6) WITH TIME ZONE NULL`
- `ended_at TIMESTAMP(6) WITH TIME ZONE NULL`
- `end_reason VARCHAR(30) NULL`, 허용 값 체크 제약
- 감사 시각 컬럼
- `(note_id, created_at, id)` 조회 인덱스
- `status IN ('READY', 'ACTIVE')`인 행에 한정한 `note_id` partial unique index

application의 Note 비관적 락과 partial unique index를 함께 사용한다. 락은 동시 요청의 정상적인 직렬화를 담당하고, unique index는 최종 일관성 방어선이다.

### transcript_segments

- `id VARCHAR(13) PRIMARY KEY`
- `transcription_session_id VARCHAR(13) NOT NULL`, 세션 외래 키
- `sequence BIGINT NOT NULL`, 양수 체크 제약
- `text TEXT NOT NULL`
- `started_at_ms BIGINT NULL`
- `ended_at_ms BIGINT NULL`
- 감사 시각 컬럼
- `(transcription_session_id, sequence)` 유니크 제약

## 모듈과 패키지 구조

presentation은 전송 방식에 따라 `api`와 `ws`로 나누고 application은 기존 프로젝트 구조처럼 평평하게 둔다. Kafka 같은 비동기 메시지 소비가 생기기 전까지 `presentation/consumer`는 만들지 않는다.

```text
note/
  application/
    CreateNoteService
    GetNoteService
    GetNotesService
    UpdateNoteService
    NoteRepository
    NoteQueryDao
    dto/
  domain/
    Note
  infra/persistence/
  presentation/api/
    NoteController
    dto/

transcription/
  application/
    StartTranscriptionSessionService
    GetTranscriptionSessionService
    GetNoteTranscriptService
    TranscriptionStreamHandler
    TranscriptionSessionLifecycleHandler
    PersistFinalTranscriptHandler
    StreamingSttClient
    AudioArchive
    TranscriptionSessionRepository
    TranscriptSegmentRepository
    TranscriptQueryDao
    dto/
  domain/
    TranscriptionSession
    TranscriptionSessionStatus
    TranscriptionSessionEndReason
    TranscriptSegment
  infra/
    persistence/
    stt/fake/
    audio/fake/
  presentation/
    api/
      TranscriptionSessionController
      TranscriptController
      dto/
    ws/
      TranscriptionWebSocketConfig
      TranscriptionWebSocketHandler
      dto/
```

API 요청·응답 DTO와 WS JSON 계약은 외부 계약이므로 각각 `presentation/api/dto`, `presentation/ws/dto`에 둔다. application의 Command, Result, Projection은 `application/dto`에 둔다. Swagger 어노테이션은 `presentation/api`의 Controller와 DTO에만 사용한다.

## 애플리케이션 구성요소

### Note Service

- `CreateNoteService`: Project와 Workspace 멤버십을 확인하고 Note를 생성한다.
- `GetNotesService`: 접근 가능한 Project의 Note를 생성 시각 내림차순, ID 내림차순으로 조회한다.
- `GetNoteService`: Note의 Project를 통해 Workspace 접근 권한을 확인하고 상세를 조회한다.
- `UpdateNoteService`: 같은 접근 검증 후 제목을 변경한다.

기존 `WorkspaceAccessHandler`를 재사용하고, Project 소속 검증은 Repository 또는 QueryDao 조회 조건에 `projectId`와 상위 Workspace 범위를 함께 적용한다. Service가 다른 Service를 호출하지 않는다.

기존 `DeleteProjectService`는 삭제 전에 Note 존재 여부를 조회한다. 하나라도 존재하면 `PROJECT_HAS_NOTES`로 거부하고 Project와 하위 데이터를 유지한다.

### 전사 세션 Service

`StartTranscriptionSessionService`는 다음 순서로 실행한다.

1. Note와 상위 Project·Workspace 접근 권한을 확인한다.
2. 대상 Note 행을 비관적으로 잠근다.
3. 만료된 `READY` 세션이 있으면 `READY_TIMEOUT`으로 중단한다.
4. 만료되지 않은 `READY` 또는 `ACTIVE` 세션이 있으면 새 세션 생성을 거부한다.
5. 오디오 메타데이터를 검증하고 1분 뒤 만료되는 `READY` 세션을 생성한다.

`GetTranscriptionSessionService`는 세션과 Note 소속을 통해 접근 권한을 확인하고 상태를 반환한다. `GetNoteTranscriptService`는 Note 접근 권한을 확인한 뒤 모든 종결·진행 세션의 확정 segment를 세션 시작 시각, 세션 ID, sequence 순으로 조회한다.

`TranscriptionSessionLifecycleHandler`는 WebSocket orchestration에서 필요한 `READY → ACTIVE`, 정상 완료, 비정상 중단을 각각 독립 트랜잭션으로 처리한다. `TranscriptionStreamHandler`는 이 Handler를 호출하고, 상태 transaction이 commit된 뒤에만 `connected` 또는 `completed`를 보낸다. 이 경계는 WebSocket 연결 객체나 공급자 connection을 JPA transaction 안에서 오래 유지하지 않게 한다.

### 외부 인프라 경계

`StreamingSttClient`는 세션 오디오 형식으로 `StreamingSttConnection`을 연다. connection은 오디오 chunk 수신, 정상 finish, 비정상 abort를 제공하고 다음 공급자 중립 이벤트를 callback으로 전달한다.

- `Partial(segmentKey, text)`
- `Final(segmentKey, text, startedAtMs?, endedAtMs?)`
- `Failure(reason, retryable)`

공급자 구현체는 공급자 고유의 interim/final 의미, endpointing, 스트림 시간 제한과 transport 재연결을 내부에서 처리한다. application은 공급자 transport stream과 도메인 `TranscriptionSession`을 동일시하지 않는다. 향후 하나의 도메인 세션이 여러 공급자 transport stream에 걸칠 수 있다.

`AudioArchive`는 세션 단위 `AudioArchiveSink`를 열며 chunk 저장, complete, abort를 제공한다. 이번 Fake는 실제 바이트를 외부 저장소에 기록하지 않고 받은 chunk 수와 byte 수, complete/abort 호출 여부만 메모리에 기록한다.

외부 인프라만 interface로 추상화한다. 내부 단일 유스케이스 Service에는 `UseCase` interface를 만들지 않는다.

### Fake 동작

`FakeStreamingSttClient`는 local profile에서 받은 chunk 수를 기준으로 고정된 한국어 partial/final 문장을 내보낸다. test에서는 테스트 코드가 partial, final, failure 이벤트를 직접 발생시킬 수 있다. 범용 스크립트 편집 API나 관리자용 Fake API는 만들지 않는다.

Fake는 audio binary를 해석하거나 MIME type의 실제 디코딩 가능성을 검사하지 않는다. 오디오 형식 메타데이터는 세션에 저장하지만, 실제 허용 코덱과 변환 정책은 첫 실공급자 연동 설계에서 확정한다.

Fake 구현은 local/test profile에서만 활성화한다. 실 STT와 archive 구현이 없는 상태에서 production profile이 실행되면 필수 bean 부재로 애플리케이션 시작을 실패시켜 가짜 처리를 운영에서 사용하지 못하게 한다.

## REST API 계약

모든 API는 인증이 필요하고 외부 식별자는 13자리 TSID 문자열이다. REST 요청에는 기존 HttpOnly JWT cookie를 사용한다.

### Note 생성

`POST /v1/projects/{projectId}/notes`

```json
{
  "title": "주간 제품 회의"
}
```

성공 시 `201 Created`와 `noteId`, `projectId`, `title`, 감사 시각을 반환한다.

### Note 목록

`GET /v1/projects/{projectId}/notes`

Project의 Note를 생성 시각 최신순으로 반환한다. MVP에서는 페이지네이션하지 않는다.

### Note 상세

`GET /v1/notes/{noteId}`

### Note 수정

`PATCH /v1/notes/{noteId}`

```json
{
  "title": "주간 제품·디자인 회의"
}
```

이번 PATCH는 제목만 변경한다. 성공 시 변경된 Note를 반환한다.

### 전사 세션 생성

`POST /v1/notes/{noteId}/transcription-sessions`

```json
{
  "audioFormat": {
    "mimeType": "audio/webm;codecs=opus",
    "sampleRate": 48000,
    "channels": 1
  }
}
```

성공 시 `201 Created`와 다음 정보를 반환한다.

```json
{
  "sessionId": "0HZX2K7M9Q4AB",
  "noteId": "0HZX2K7M9Q4AC",
  "status": "READY",
  "readyExpiresAt": "2026-07-13T10:01:00Z"
}
```

브라우저는 마이크 권한과 MediaRecorder 초기화를 먼저 마친 뒤 이 API를 호출한다. 생성한 세션은 1분 안에 WebSocket으로 연결해야 한다.

### 전사 세션 상태

`GET /v1/transcription-sessions/{sessionId}`

상태, 시작·종료 시각, 중단 사유를 반환한다. 클라이언트는 `completed` 메시지를 놓쳤거나 화면을 다시 연 경우 이 API로 상태를 복구한다.

### Note 전체 전사

`GET /v1/notes/{noteId}/transcript`

여러 세션에서 확정된 segment를 시간순으로 반환한다. partial은 포함하지 않는다. 각 항목에는 `segmentId`, `transcriptionSessionId`, `sequence`, `text`, 상대 시작·종료 시각을 포함한다.

정상 중지나 재활성화를 위한 별도 REST endpoint는 만들지 않는다. 정상 중지는 현재 WS 연결의 `stop` 명령이고, 재시작은 세션 생성 API를 다시 호출하는 것이다.

## WebSocket 계약

### 연결

경로는 `/ws/transcription-sessions/{sessionId}`이다. 브라우저는 별도 one-time ticket이나 query access token 없이 기존 HttpOnly JWT cookie를 handshake에 사용한다.

서버는 handshake와 연결 활성화 과정에서 다음을 검증한다.

- 허용된 frontend Origin인지 확인
- cookie access token 인증
- 인증 사용자가 세션의 Note·Project·Workspace에 접근 가능한지 확인
- 세션이 만료되지 않은 `READY`인지 확인
- 동일 세션에 활성 socket이 없는지 확인

검증 후 `READY → ACTIVE`를 원자적으로 전환하고 STT connection과 archive sink를 연다. 두 외부 경계의 초기화가 끝난 뒤에만 `connected`를 전송한다. 초기화 실패 시 세션을 적절한 사유로 `INTERRUPTED` 처리하고 연결을 종료한다. 클라이언트는 `connected`를 받기 전에 오디오를 보내지 않는다.

MVP에서는 producer와 viewer 역할을 나누지 않는다. 세션을 활성화한 단일 브라우저가 audio producer이자 전사 event consumer다. 서버가 여러 socket에 전사를 broadcast하지 않으므로 STOMP를 도입하지 않고 같은 raw WebSocket의 binary frame과 text frame을 양방향으로 사용한다.

### Client → Server

- binary frame: 오디오 chunk
- text frame: `{ "type": "stop" }`

raw WebSocket은 raw PCM을 의미하지 않는다. binary frame의 payload는 세션 생성 시 선언한 형식의 MediaRecorder 데이터다. `AUDIO` enum 값은 만들지 않고 WebSocket frame 종류로 오디오와 JSON을 구분한다.

### Server → Client

```json
{ "type": "connected", "sessionId": "0HZX2K7M9Q4AB" }
```

```json
{ "type": "partial", "segmentKey": "current-1", "text": "이번 주 출시" }
```

같은 `segmentKey`의 partial은 화면에서 이전 문장을 교체한다.

```json
{
  "type": "final",
  "segmentId": "0HZX2K7M9Q4AD",
  "segmentKey": "current-1",
  "sequence": 1,
  "text": "이번 주 출시 일정을 확인하겠습니다.",
  "startedAtMs": 1200,
  "endedAtMs": 4300
}
```

```json
{ "type": "completed", "sessionId": "0HZX2K7M9Q4AB" }
```

```json
{
  "type": "error",
  "code": "STT_STREAM_FAILED",
  "message": "전사 스트림 처리에 실패했습니다."
}
```

방향별 enum을 분리한다.

- `TranscriptionClientMessageType`: `STOP`
- `TranscriptionServerMessageType`: `CONNECTED`, `PARTIAL`, `FINAL`, `COMPLETED`, `ERROR`
- `TranscriptionErrorCode`: `INVALID_AUDIO`, `SESSION_NOT_ACTIVE`, `STT_STREAM_FAILED`, `AUDIO_ARCHIVE_FAILED`, `INTERNAL_ERROR`

JSON에서는 소문자로 직렬화한다. 현재 메시지 수가 적으므로 복잡한 Jackson 다형성 계층이나 커스텀 조합 어노테이션을 만들지 않고 `type`을 명시적으로 분기한다. 애플리케이션 수준의 별도 heartbeat 메시지는 만들지 않고 WebSocket protocol ping/pong과 인프라 timeout을 사용한다.

## 실시간 처리와 트랜잭션

`TranscriptionStreamHandler`는 활성 session별 runtime context를 관리한다.

- WebSocket session
- `StreamingSttConnection`
- `AudioArchiveSink`
- 다음 segment sequence

MVP는 서버 한 인스턴스의 메모리 registry를 사용한다. 같은 session에서 발생한 provider callback은 직렬화하여 sequence 부여, DB 저장, WebSocket 응답 순서가 뒤바뀌지 않게 한다.

### 오디오와 partial

binary frame을 받으면 archive sink와 STT connection에 전달한다. partial 이벤트는 저장하지 않고 즉시 WS 응답으로 변환한다.

### final

공급자 구현이 `StreamingSttEvent.Final`을 전달하면 다음 순서를 지킨다.

1. `TranscriptionStreamHandler`가 다음 sequence를 결정한다.
2. 별도 Spring bean인 `PersistFinalTranscriptHandler`를 호출한다.
3. Handler의 최외곽 `@Transactional` 메서드가 `TranscriptSegment`를 저장하고 commit한다.
4. 트랜잭션 메서드가 성공적으로 반환된 후 `final` WS 응답을 전송한다.

`save()` 반환만으로 저장 성공으로 판단하지 않는다. `PersistFinalTranscriptHandler`를 기존 transaction 안에서 호출하지 않아 메서드 반환 시점이 실제 commit 이후가 되게 한다. DB commit이 실패하면 `final`을 보내지 않고 세션을 `INTERNAL_ERROR`로 중단한다.

DB commit 후 WS 전송이 실패해도 저장을 롤백하지 않는다. DB가 확정 전사의 source of truth이며 클라이언트는 transcript REST API로 복구한다.

### 정상 중지

`stop`을 받으면 다음 순서로 처리한다.

1. 이후 audio frame 수신을 막는다.
2. STT connection의 `finish`를 호출한다.
3. finish 과정에서 전달되는 남은 final을 모두 commit한다.
4. archive sink의 `complete`를 호출한다.
5. 세션을 `COMPLETED`로 commit한다.
6. `completed`를 전송하고 socket을 정상 종료한다.

STT finish 또는 archive complete가 실패하면 해당 사유로 `INTERRUPTED` 처리하고 error를 보낸 뒤 연결을 종료한다. 이미 commit된 segment는 유지한다.

### 비정상 종료

클라이언트 network 단절, route 이동, tab 종료 등 정상 stop 없이 socket이 닫히면 STT connection과 archive sink를 abort하고 세션을 `CLIENT_DISCONNECTED`로 중단한다. 공급자 failure는 `STT_FAILURE`, archive write failure는 `AUDIO_ARCHIVE_FAILURE`로 중단한다. 가능한 경우 error를 보내지만 연결이 이미 끊겼다면 상태 조회 API가 복구 수단이다.

서버 프로세스가 강제 종료되면 메모리 registry와 함께 `ACTIVE` 세션이 남을 수 있다. 자동 lease와 recovery job은 다중 인스턴스 설계와 함께 후속 범위로 둔다.

## Next.js 클라이언트 고려사항

- 마이크와 WebSocket 코드는 `'use client'` component에서 실행한다.
- 브라우저가 Spring REST/WSS endpoint에 직접 연결하며 Next.js route handler가 오디오를 중계하지 않는다.
- REST `fetch`는 `credentials: 'include'`를 사용한다.
- WSS base URL은 `NEXT_PUBLIC_WS_BASE_URL` 같은 공개 build-time 환경 변수로 제공한다.
- `getUserMedia`는 HTTPS 또는 localhost secure context에서만 사용한다.
- WebSocket과 MediaStream은 render와 분리해 ref로 관리한다.
- 마이크 권한과 recorder 초기화 후 세션 생성 REST를 호출한다.
- 정상 종료는 recorder 중지, 마지막 chunk 전송, `stop` 전송, `completed` 대기, media track 종료, socket 종료 순서로 수행한다.
- `WebSocket.bufferedAmount`를 감시해 브라우저 송신 버퍼가 임계치를 넘으면 녹음을 중단하고 오류를 표시한다. raw browser WebSocket에는 강한 backpressure 제어가 없음을 전제로 한다.
- route 이동, component unmount, tab 종료는 정상 stop 보장이 없으므로 서버에서 `INTERRUPTED`로 처리될 수 있다.

현재 JWT cookie가 frontend와 API가 공유 가능한 domain/path로 설정되어 있어야 하며, cross-origin 배포에서는 credential CORS와 cookie 속성을 함께 검증한다. access token을 WS query string에 넣지 않는다.

## 인증과 권한 오류

- REST 인증 없음: `401 Unauthorized`
- WS 인증 실패: handshake 거부
- 허용되지 않은 Origin: handshake 거부
- Note·세션의 Workspace 비멤버: 리소스 존재를 숨기고 `404 Not Found` 또는 WS 연결 거부
- 다른 socket이 이미 활성화했거나 세션이 종결됨: `SESSION_NOT_ACTIVE`
- 만료된 READY 세션: `READY_TIMEOUT`으로 중단 후 연결 거부
- Note 제목이 비었거나 200자를 넘음: `400 Bad Request`
- 잘못된 TSID 길이 또는 오디오 메타데이터: `400 Bad Request`
- Note가 존재하는 Project 삭제: `PROJECT_HAS_NOTES`, `409 Conflict`

WebSocket handshake 단계에서 응답 가능한 오류와 연결 후 error message를 구분한다. 인증·Origin·리소스 접근 실패는 연결 자체를 만들지 않는다.

## 테스트 전략

보일러플레이트와 프레임워크 자체 동작을 반복 검증하지 않고 상태 전이, 동시성, commit 순서, 인증 경계에 집중한다. 모든 테스트 이름은 한글로 작성한다.

### 단위 테스트

Kotest `DescribeSpec`과 MockK를 사용한다.

- Note 제목 정규화, 빈 값과 200자 초과 거부, 제목 변경
- TranscriptionSession의 허용 상태 전이와 종결 상태 변경 거부
- `INTERRUPTED`의 end reason 필수 불변식
- partial은 저장하지 않고 현재 연결에만 전달
- final은 persistence 성공 후에만 응답
- final 저장 실패 시 응답하지 않고 세션 중단
- 정상 stop에서 finish, 잔여 final, archive complete, session complete 순서
- disconnect에서 abort와 `CLIENT_DISCONNECTED` 전이
- STT/archive failure 사유 매핑
- 동일 session callback 직렬화와 sequence 증가

DTO mapping, enum getter, 단순 Repository 위임은 별도 단위 테스트를 만들지 않는다.

### PostgreSQL 통합 테스트

JUnit 5, `AbstractIntegrationTest`, AssertJ를 사용한다. 클래스는 대상 이름에 `IT`를 붙이고 한글 backtick 메서드명을 사용하며 `@DisplayName`은 사용하지 않는다.

`StartTranscriptionSessionServiceIT`의 핵심 검증:

- 접근 가능한 Note에 READY 세션 생성
- 기존 READY/ACTIVE 세션이 있으면 중복 생성 거부
- 만료된 READY를 중단하고 새 세션 생성
- 동시 생성 요청 중 하나만 활성 가능 상태로 성공
- partial unique index가 최종 중복을 차단

`TranscriptQueryDaoIT`의 핵심 검증:

- 여러 세션의 segment를 세션·sequence 순으로 조회
- 다른 Note의 segment가 누출되지 않음
- segment가 없을 때 빈 결과

### REST E2E 테스트

`NoteControllerE2eTest`에서 `AbstractE2eTest`, RestAssured, AssertJ를 사용한다.

- Note 생성, 목록, 상세, 제목 수정의 핵심 흐름
- 다른 Workspace 사용자 접근 거부
- 비인증 요청 거부
- 제목과 TSID 검증
- Note가 존재하는 Project 삭제의 `409 Conflict`
- 전사 세션 생성 및 상태 조회
- 저장된 전체 transcript 복구 조회

### WebSocket E2E 테스트

RestAssured는 WebSocket frame을 지원하지 않으므로 REST 사전 데이터 생성과 사후 조회에만 사용한다. 실제 RANDOM_PORT의 WebSocket 연결은 Spring `StandardWebSocketClient`를 사용한다. 별도 OkHttp 의존성은 추가하지 않는다.

`TranscriptionWebSocketHandlerE2eTest`는 `WebSocketHttpHeaders`에 Origin과 인증 Cookie를 설정하고 `BlockingQueue`, `CountDownLatch` 또는 `CompletableFuture`와 짧은 timeout으로 비동기 결과를 기다린 뒤 AssertJ로 검증한다.

핵심 시나리오:

- REST로 Note와 세션 생성
- cookie와 Origin을 포함해 WS 연결
- `connected` 수신 후 binary audio 전송
- Fake partial과 final 수신
- final 수신 시점에 DB segment가 이미 존재함을 확인
- stop 후 `completed` 수신과 세션 `COMPLETED` 확인
- 인증 없는 handshake, 잘못된 Origin, 다른 사용자의 세션 연결 거부
- 두 번째 socket 연결 거부
- 비정상 종료 후 `INTERRUPTED`와 `CLIENT_DISCONNECTED` 확인
- DB 저장 실패 시 final이 전송되지 않음

## 의존성과 운영 경계

- raw WebSocket server/client를 위해 `spring-boot-starter-websocket`을 추가한다.
- STOMP, SockJS, Socket.IO, WebRTC 의존성은 추가하지 않는다.
- 초기 제한은 binary frame 1 MiB, text frame 16 KiB, audio frame 수신 idle timeout 60초로 두고 설정 프로퍼티로 노출한다.
- Next.js 클라이언트는 `bufferedAmount`가 4 MiB를 넘으면 녹음을 중단하고 재시작을 안내한다.
- MVP 서버는 단일 인스턴스로 실행한다.
- production profile에는 실제 `StreamingSttClient`와 `AudioArchive`가 생기기 전까지 배포하지 않는다.

## 완료 기준

- Project 멤버가 Note를 생성·조회·수정할 수 있다.
- Note가 존재하는 Project를 삭제하면 `409 Conflict`로 거부된다.
- REST로 READY 전사 세션을 만들고 인증된 WS로 ACTIVE 전환할 수 있다.
- 브라우저 binary frame이 Fake STT와 Fake archive까지 전달된다.
- partial은 저장되지 않고 화면 갱신 이벤트로 전달된다.
- final은 `TranscriptSegment` commit 이후에만 전달된다.
- 정상 stop은 세션을 COMPLETED로 만들고 새 세션으로 같은 Note의 전사를 다시 시작할 수 있다.
- 비정상 종료는 원인과 함께 INTERRUPTED로 남는다.
- 여러 세션의 확정 전사를 하나의 Note transcript로 복구할 수 있다.
- 동시 세션 생성, 접근 제어, commit-before-response가 자동화 테스트로 검증된다.
