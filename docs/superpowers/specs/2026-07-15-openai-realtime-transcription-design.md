# OpenAI Realtime 전사 단순화 설계

## 배경

현재 `transcription` 코드는 STT 공급자와 원본 오디오 저장소가 정해지지 않은 MVP를 전제로 만들어졌다. 그 결과 `StreamingSttClient`, `StreamingSttConnection`, 공급자 중립 이벤트, Fake STT, `AudioArchive` 계층과 범용 오디오 형식 모델이 실제 요구보다 먼저 도입됐다. 테스트도 이 추상화를 검증하느라 mock과 fixture가 많다.

이번 변경은 OpenAI Realtime 전사를 실제 구현 대상으로 확정하고, 브라우저와 서버가 주고받는 계약부터 다시 정의한다. 공급자 교체 가능성보다 현재 제품의 실시간 전사 흐름, 장애 처리와 검증 가능성을 우선한다.

이 문서는 `2026-07-13-app-33-note-realtime-transcription-mvp-design.md`의 Note 모델과 접근 권한 결정은 유지하되, 공급자 미정 전사 구조, 오디오 archive와 전사 테스트 전략을 대체한다. 두 문서가 충돌하면 전사 영역에서는 이 문서를 따른다.

## 목표

- 브라우저의 실시간 PCM 오디오를 Heymoa 서버가 받아 OpenAI Realtime Transcription으로 전달한다.
- partial 전사를 브라우저에 실시간으로 전달하고 final 전사만 DB에 저장한다.
- 브라우저, Heymoa 서버, OpenAI 사이의 계약을 문서와 테스트로 고정한다.
- OpenAI 전용 구체 구현을 사용하고 공급자 교체를 위한 추상화를 제거한다.
- MVP 범위에서도 정상 중지, 연결 단절, upstream 실패, 순서 역전과 timeout을 실무적으로 처리한다.

## 제외 범위

- OpenAI 외 STT 공급자 지원
- 원본 오디오 저장과 보존 정책
- 브라우저 재연결과 기존 OpenAI session 재개
- 다중 서버 WebSocket routing, lease와 distributed session
- 화자 분리, confidence, word timestamp
- 서버 측 음성 코덱 변환과 resampling
- 자동 provider failover와 실시간 연결 재시도

## 핵심 결정

### 연결 소유권

브라우저가 OpenAI에 직접 연결하지 않는다. 연결은 다음과 같이 서버가 중계한다.

```text
Browser
  <-> raw WebSocket
Heymoa Server
  <-> OpenAI WebSocket
OpenAI Realtime Transcription
```

Heymoa 서버가 access-token cookie 인증, Note 접근 권한, session 상태, OpenAI API key, final 저장과 오류 처리를 책임진다.

### 오디오 계약

브라우저는 `AudioWorklet` 등으로 마이크 입력을 다음 형식으로 변환한 뒤 WebSocket binary frame으로 전송한다.

- signed PCM16
- 24 kHz
- mono
- little-endian

서버는 WebM/Opus decode나 resampling을 수행하지 않는다. OpenAI가 요구하는 형식이 고정되므로 REST 요청의 `mimeType`, `sampleRate`, `channels`와 application의 범용 `AudioFormat`을 제거한다.

### 전사 모델

실시간 partial delta가 제품 요구이므로 `gpt-realtime-whisper`와 `language=ko`를 사용한다. 기본 latency/accuracy 설정은 live caption에 적합한 `delay=low`로 시작하고 실제 한국어 회의 음성으로 평가한다.

`gpt-4o-transcribe`, `gpt-4o-mini-transcribe`, `whisper-1`은 같은 방식의 native realtime delta 계약을 보장하지 않으므로 설정값만 바꾸는 호환 모델로 간주하지 않는다. 모델 전략이나 provider 인터페이스도 만들지 않는다.

참고:

- [OpenAI Realtime transcription](https://developers.openai.com/api/docs/guides/realtime-transcription)
- [GPT-Realtime-Whisper](https://developers.openai.com/api/docs/models/gpt-realtime-whisper)

현재 공식 가격은 오디오 1분당 USD 0.017이다. 가격은 운영 전 공식 페이지에서 다시 확인한다.

### partial, final과 원본 오디오

- partial은 연결 중 UI 표시 전용이며 저장하지 않는다.
- final은 DB transaction commit 성공 후에만 브라우저에 전달한다.
- 이미 저장된 final은 이후 session이 중단돼도 유지한다.
- 원본 오디오는 저장하지 않는다.

## 계약 문서

### REST: OpenAPI 3

기존 REST Docs와 `restdocs-api-spec` 흐름을 유지해 `build/api-spec/openapi3.yml`을 생성한다. 다음 REST 계약을 포함한다.

- `POST /v1/notes/{noteId}/transcription-sessions`
- `GET /v1/transcription-sessions/{sessionId}`
- `GET /v1/notes/{noteId}/transcript`

session 생성 요청에는 body가 없다. 입력 오디오 형식은 WebSocket 계약에 고정되어 REST 요청으로 선택하지 않는다.

### Browser-Heymoa: AsyncAPI 3.0

저장소 루트의 소스 관리 대상 `asyncapi.yml`에 `/ws/transcription-sessions/{sessionId}` 계약을 작성한다. AsyncAPI 문서는 다음을 포함한다.

- WebSocket server와 channel address
- 13자리 TSID `sessionId` path parameter
- access-token cookie security scheme
- Origin 검증 요구사항
- binary PCM message와 최대 frame 크기
- client command 및 server event schema
- 필수/nullable 필드, enum, pattern, 제약과 예시
- 메시지 순서, timeout, terminal event와 WebSocket close code 설명

AsyncAPI 문서 자체는 공식 CLI의 `asyncapi validate asyncapi.yml`로 검증한다. Kotlin 테스트는 문서 안의 message schema와 실제 직렬화 payload가 일치하는지 별도로 검증한다.

참고:

- [AsyncAPI 3.0 specification](https://www.asyncapi.com/docs/reference/specification/v3.0.0)
- [AsyncAPI document validation](https://www.asyncapi.com/docs/guides/validate)

### Heymoa-OpenAI: adapter contract test

OpenAI가 소유한 전체 protocol을 우리 AsyncAPI 문서로 복제하지 않는다. 구체 adapter가 사용하는 최소 이벤트만 Kotlin DTO와 mock WebSocket fixture로 고정한다.

Outbound:

- `session.update`
- `input_audio_buffer.append`
- `input_audio_buffer.commit`

Inbound:

- `session.created`
- `session.updated`
- `input_audio_buffer.committed`
- `conversation.item.input_audio_transcription.delta`
- `conversation.item.input_audio_transcription.completed`
- `conversation.item.input_audio_transcription.failed`
- 일반 `error`

알지 못하는 non-terminal OpenAI event는 debug log 후 무시한다. 알지 못하는 terminal/error 형태나 필수 필드가 없는 사용 대상 이벤트는 protocol 오류로 session을 중단한다.

## Browser-Heymoa WebSocket 메시지

### Browser가 보내는 frame

Binary frame은 PCM 오디오다. Text frame은 다음 두 command 중 하나다.

```json
{"type":"commit"}
```

```json
{"type":"stop"}
```

`commit`은 브라우저가 무음을 감지했을 때 현재 OpenAI audio buffer를 확정하도록 요청한다. `stop`은 더 이상 audio를 보내지 않고 남은 buffer와 pending final을 처리한 뒤 session을 정상 완료하도록 요청한다.

### 서버가 보내는 frame

모든 server event는 JSON text frame이다.

```json
{"type":"connected","sessionId":"0HZX2K7M9Q4AB"}
```

```json
{
  "type":"partial",
  "utteranceId":"0HZX2K7M9Q4AC",
  "text":"오늘 회의에서는"
}
```

```json
{
  "type":"final",
  "segmentId":"0HZX2K7M9Q4AD",
  "utteranceId":"0HZX2K7M9Q4AC",
  "sequence":1,
  "text":"오늘 회의에서는 출시 일정을 논의했습니다.",
  "startedAtMs":0,
  "endedAtMs":8230
}
```

```json
{"type":"completed","sessionId":"0HZX2K7M9Q4AB"}
```

```json
{
  "type":"error",
  "code":"OPENAI_TRANSCRIPTION_FAILED",
  "message":"전사 처리에 실패했습니다."
}
```

`partial.text`는 OpenAI delta 원문이 아니라 `utteranceId`별 누적 snapshot이다. 브라우저는 같은 `utteranceId`의 partial UI를 교체하고 final 수신 시 확정 segment로 교체한다.

`utteranceId`는 연결 중 서버가 생성하는 13자리 TSID다. OpenAI `item_id`, `event_id`와 `utteranceId`는 runtime correlation과 log에만 사용하고 DB에는 저장하지 않는다.

## commit과 순서 처리

`gpt-realtime-whisper`는 server VAD 대신 수동 commit을 사용한다. commit 경계는 다음 두 조건으로 만든다.

1. 브라우저가 무음을 감지하고 `commit` command 전송
2. 마지막 commit 이후 PCM 오디오가 15초에 도달하면 서버가 강제 commit

서버는 받은 PCM byte 수로 buffer의 오디오 길이를 계산한다. 빈 buffer에 대한 commit command는 성공적으로 무시한다. stop 시 남은 buffer가 있으면 마지막 commit을 수행한다.

commit 시점에 서버가 local `sequence`, `startedAtMs`, `endedAtMs`를 확정한다. 이 시각은 음성 인식 모델이 추정한 실제 발화 시각이 아니라 session 시작 기준 PCM 구간이다.

OpenAI는 서로 다른 발화의 completion 순서를 보장하지 않는다. runtime context는 `item_id`를 local commit 정보와 연결하고, completed가 역순으로 도착해도 DB와 browser event를 `sequence` 기준으로 정리한다. 동일 `item_id`의 completed가 중복되면 무시한다.

## 도메인과 영속화

관계는 다음과 같다.

```text
Note 1 --- N TranscriptionSession 1 --- N TranscriptSegment
```

`TranscriptionSession`은 한 번의 녹음 시작부터 정상 종료 또는 단절까지를 나타낸다. 여러 번 녹음하면 같은 Note 아래 새 session을 만든다.

### TranscriptionSession

- `id: String?`
- `noteId: String`
- `status: READY | ACTIVE | COMPLETED | INTERRUPTED`
- `readyExpiresAt: Instant`
- `startedAt: Instant?`
- `endedAt: Instant?`
- `endReason: TranscriptionSessionEndReason?`
- 감사 시각

다음 필드는 제거한다.

- `audioMimeType`
- `audioSampleRate`
- `audioChannels`

### TranscriptSegment

- `id: String?`
- `transcriptionSessionId: String`
- `sequence: Long`
- `text: String`
- `startedAtMs: Long`
- `endedAtMs: Long`
- 감사 시각

`startedAtMs`, `endedAtMs`는 고정 PCM byte 수로 항상 계산하므로 nullable이 아니다. `(transcription_session_id, sequence)` unique constraint를 유지한다. OpenAI provider ID는 저장하지 않는다.

## 애플리케이션 구조

```text
TranscriptionWebSocketHandler
  -> TranscriptionStreamHandler
       -> TranscriptionSessionLifecycleHandler
       -> PersistTranscriptSegmentHandler
       -> OpenAiRealtimeTranscriptionClient
            -> OpenAiRealtimeTranscriptionConnection
```

### TranscriptionWebSocketHandler

- 인증 principal과 path의 session ID 추출
- binary audio와 JSON command parse
- application event를 JSON text frame으로 serialize
- WebSocket close code 처리
- OpenAI protocol을 알지 못함

### TranscriptionStreamHandler

- process 내부의 session별 runtime context 관리
- 한 session에 하나의 browser connection만 허용
- OpenAI connection 수명주기 조율
- audio append, browser commit과 15초 강제 commit
- `item_id`, `utteranceId`, sequence와 PCM 구간 runtime correlation
- partial 누적, final 저장 후 순서대로 emit
- 정상 stop, disconnect와 failure 처리

### OpenAiRealtimeTranscriptionClient

- OpenAI 전용 concrete class
- API key와 OpenAI WebSocket 연결
- session configuration 전송과 준비 완료 대기
- exact OpenAI JSON protocol serialize/deserialize
- `OpenAiRealtimeTranscriptionConnection` 반환

`OpenAiRealtimeTranscriptionConnection`도 concrete class이며 `appendAudio`, `commit`, `close`와 OpenAI event callback만 제공한다. 범용 STT client/connection/event interface는 만들지 않는다.

OpenAI WebSocket은 Java 21 표준 `HttpClient.WebSocket`으로 구현한다. OpenAI SDK나 별도 provider SDK를 추가하지 않는다. endpoint는 test의 local mock WebSocket server로 교체할 수 있게 설정하되 model과 wire protocol은 `gpt-realtime-whisper`로 고정한다.

### Transaction handler

`TranscriptionSessionLifecycleHandler`는 activate, complete와 interrupt를 각각 짧은 transaction으로 처리한다. `PersistTranscriptSegmentHandler`는 final 하나의 저장을 독립 transaction으로 처리한다. 외부 WebSocket 연결이나 callback을 DB transaction 안에서 기다리지 않는다.

## 연결 및 종료 흐름

### session 생성과 연결

1. `POST /v1/notes/{noteId}/transcription-sessions`
2. Note 접근 권한과 기존 READY/ACTIVE session 확인
3. 1분 후 만료되는 READY session 생성
4. 브라우저가 `/ws/transcription-sessions/{sessionId}`에 cookie와 Origin을 포함해 연결
5. 동일 session runtime connection 선점
6. OpenAI WebSocket 연결 및 `session.update`
7. `session.updated` 확인
8. DB session을 ACTIVE로 전환
9. browser에 `connected` 전송

OpenAI 준비 전에 받은 audio는 처리하지 않는다.

### 정상 stop

1. 새 binary frame 수신 중단
2. 남은 audio가 있으면 commit
3. pending completed와 final 저장을 최대 10초 대기
4. OpenAI connection 정상 종료
5. DB session을 COMPLETED로 변경
6. browser에 `completed` 전송
7. browser WebSocket을 close code 1000으로 종료

### 비정상 disconnect

1. browser connection 종료 감지
2. OpenAI connection 종료
3. 저장된 final 유지
4. 미확정 partial과 audio buffer 폐기
5. DB session을 `INTERRUPTED / CLIENT_DISCONNECTED`로 변경

재시작은 같은 Note 아래 새 TranscriptionSession을 생성한다. Note transcript 조회는 여러 session의 final을 시간과 sequence 순으로 이어서 반환한다.

## 오류와 timeout

### end reason

- `READY_TIMEOUT`
- `CLIENT_DISCONNECTED`
- `CLIENT_PROTOCOL_ERROR`
- `OPENAI_ERROR`
- `INTERNAL_ERROR`

세부 OpenAI 오류를 domain enum에 추가하지 않는다. OpenAI error code, `event_id`, `item_id`는 구조화 log에 기록한다.

### client-facing error code

- `INVALID_CLIENT_MESSAGE`
- `INVALID_AUDIO_FRAME`
- `OPENAI_CONNECTION_FAILED`
- `OPENAI_TRANSCRIPTION_FAILED`
- `INTERNAL_ERROR`

### WebSocket close code

- 정상 완료: 1000
- client protocol 위반: 1008
- OpenAI 또는 server failure: 1011

### timeout과 제한

- READY 연결 대기: 1분
- OpenAI 연결과 `session.updated`: 5초
- stop 후 final drain: 10초
- 한 commit의 최대 오디오 길이: 15초
- browser idle timeout과 frame 크기: 기존 `TranscriptionProperties.websocket` 설정 유지

빈 frame과 홀수 byte PCM frame은 거부한다. 빈 completed transcript는 저장하거나 final로 보내지 않고 해당 commit만 완료 처리한다. final DB 저장 실패는 전체 session을 `INTERNAL_ERROR`로 중단한다.

실시간 OpenAI 연결은 자동 재시도하지 않는다. 원본 오디오가 없으므로 새 연결에 정확히 재전송할 수 없고 중복과 누락 경계를 만들 수 있기 때문이다.

단일 서버 MVP에서는 애플리케이션 시작 시 남아 있는 READY/ACTIVE session을 `INTERRUPTED / INTERNAL_ERROR`로 정리한다. 다중 서버 배포 전에는 이 처리 대신 lease와 instance ownership을 별도로 설계해야 한다.

## 설정

OpenAI 설정은 다음 운영값만 노출한다.

- API key: 환경변수에서 주입하고 log나 응답에 노출하지 않음
- Realtime WebSocket endpoint: 운영 기본값과 local mock server 교체용
- transcription delay: 기본 `low`, 허용 값은 OpenAI 계약의 enum으로 제한
- connect/session-update timeout: 기본 5초
- final drain timeout: 기본 10초
- maximum commit audio duration: 기본 15초

model은 `gpt-realtime-whisper`, language는 `ko`, audio format은 PCM16 24 kHz mono로 고정한다. 이 값을 API 요청이나 사용자 선택 설정으로 노출하지 않는다.

## 삭제 대상

- `StreamingSttClient`
- `StreamingSttConnection`
- `StreamingSttEvent`
- `FakeStreamingSttClient`와 관련 테스트
- `AudioArchive`
- `AudioArchiveSink`
- `FakeAudioArchive`와 관련 테스트
- `AudioFormat`
- 공급자 중립 변환만을 위한 DTO와 mock fixture
- session의 MIME type, sample rate, channel 필드와 DB column

Repository와 QueryDao interface는 프로젝트의 persistence boundary 규칙이므로 유지한다. 제거 대상은 미래 STT 공급자를 위한 추상화이지, 기존 application-persistence 경계가 아니다.

## 테스트 전략

### TranscriptionWebSocketDocsTest

- 실제 client command와 server event 직렬화 결과를 AsyncAPI message schema와 검증
- 모든 메시지 예시 검증
- required, nullable, enum, TSID pattern과 숫자 범위 검증
- binary frame의 짝수 byte, 최대 크기와 고정 format 규칙 검증

AsyncAPI 테스트 지원은 `src/test/kotlin/com/heymoa/support/docs/asyncapi`에 둔다.

### OpenAiRealtimeTranscriptionClientTest

로컬 mock WebSocket server와 실제 JSON frame을 주고받는다.

- 인증 header와 session configuration
- PCM Base64 append와 commit
- delta, completed, failed와 error parse
- completion 순서 역전
- duplicate completed
- connect/session update timeout
- 비정상 close

Spring profile에 등록되는 Fake OpenAI client는 만들지 않는다.

### TranscriptionStreamHandlerTest

- partial은 저장하지 않고 누적 snapshot으로 emit
- final은 DB commit 뒤 emit
- browser commit과 15초 강제 commit
- out-of-order final 정렬
- duplicate completed 무시
- 빈 completed 처리
- stop drain 성공과 timeout
- disconnect와 각 terminal failure의 상태 전이

### TranscriptionWebSocketHandlerE2eTest

실제 Spring Security, REST session 생성, raw WebSocket, PostgreSQL과 local mock OpenAI server를 연결한다.

- 정상 partial/final 저장과 transcript 조회
- cookie 없는 handshake 거부
- 허용되지 않은 Origin 거부
- 잘못된 frame과 command
- browser disconnect
- OpenAI failure
- 같은 Note의 새 session 재시작

단위 테스트와 E2E에서 같은 분기를 반복하지 않는다. E2E는 실제 경계 연결을 증명하는 핵심 흐름에 집중한다.

### OpenAiRealtimeTranscriptionSmokeTest

- 기본 `test` task에서 제외
- 실제 API key가 있을 때 명시적으로 실행
- 짧은 한국어 PCM fixture로 delta와 completed 수신 확인
- 수동 또는 정기 실행으로 OpenAI protocol 변경 감지
- PR test는 외부 API 가용성, secret과 비용에 의존하지 않음

### 기존 REST 문서 테스트

`TranscriptionSessionControllerDocsTest`는 body 없는 session 생성 계약으로 수정한다. `TranscriptControllerDocsTest`와 session 조회 문서는 새 non-null timestamp와 단순화된 session response를 반영한다.

## 운영 관찰 항목

구조화 log와 metric은 최소한 다음을 구분한다.

- OpenAI 연결 성공/실패와 준비 시간
- session duration과 commit 수
- partial 최초 수신 latency
- completed latency
- empty, failed, delayed transcript 수
- client disconnect와 stop drain timeout
- session별 수신 audio byte와 추정 비용

오디오 원문과 전체 transcript text는 log에 남기지 않는다. correlation에는 Heymoa session ID, OpenAI event/item ID와 local sequence만 사용한다.

## 성공 기준

- 브라우저가 raw WebSocket binary PCM을 보내고 partial을 실시간으로 받는다.
- browser VAD commit 또는 15초 server fallback으로 final이 생성된다.
- final만 DB에 저장되고 commit 뒤 browser에 전달된다.
- OpenAI completion 순서가 뒤바뀌어도 transcript sequence가 안정적이다.
- 정상 stop은 pending final을 처리한 뒤 COMPLETED가 된다.
- disconnect와 upstream failure는 저장된 final을 보존하고 INTERRUPTED가 된다.
- `openapi3.yml`과 저장소 루트 `asyncapi.yml`이 각 REST와 WebSocket 계약을 설명한다.
- mock upstream contract test와 browser-server E2E가 외부 API 없이 기본 test에서 통과한다.
- 범용 STT와 audio archive 추상화 및 Fake 구현이 제거된다.
