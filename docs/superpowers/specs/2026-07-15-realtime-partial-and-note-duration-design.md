# 실시간 Partial 전사와 회의록 녹음 시간 설계

## 목표

- 녹음 도중 OpenAI 전사 delta가 주기적으로 발생해 사용자가 partial 문장을 볼 수 있게 한다.
- 회의록 목록의 `--:--` placeholder를 실제 누적 녹음 시간으로 교체한다.
- 기존 Browser → Spring WebSocket → OpenAI Realtime WebSocket 구조와 final 저장 순서를 유지한다.

## 원인

현재 `gpt-realtime-whisper` session은 `turn_detection: null`로 동작한다. 이 구성에서는
`input_audio_buffer.commit` 이후에 전사가 시작된다. Browser는 녹음 중 commit을 호출하지 않고,
Spring은 15초 분량의 PCM이 쌓이거나 stop을 받을 때만 commit한다. 따라서 UI가 처리할 수 있는
partial 계약은 존재하지만 녹음 초반에는 provider delta가 발생하지 않는다.

회의록 목록 API의 Note 항목에는 녹음 길이 필드가 없다. 목록 UI도 활성 녹음이 아닌 경우 시간을
항상 `--:--`로 렌더링한다.

## 설계

### Partial 전사

- Spring의 오디오 byte 누적 경계를 사용해 2초 분량마다 OpenAI buffer를 자동 commit한다.
- 주기는 `transcription.openai.max-commit-audio-duration` 설정으로 유지하며 기본값만 `2s`로 낮춘다.
- Browser 타이머는 추가하지 않는다. 탭 throttling이나 일시적인 렌더링 정지와 무관하게 서버가 실제
  수신한 PCM 길이를 기준으로 commit한다.
- 기존 `input_audio_buffer.committed` → item binding → delta 누적 snapshot → partial WebSocket event
  흐름은 유지한다.
- stop 시 남은 2초 미만 buffer도 기존처럼 마지막으로 commit하고 final drain을 기다린다.
- 빈 buffer commit 금지, final sequence ordering, 중복 completed 방지는 그대로 유지한다.
- 서버는 세션별 최초 partial에 item ID나 transcript 본문 없이 sequence와 경과 시간만 INFO로 기록한다.

2초 commit은 지속적인 한 문장을 2초 단위 provider item으로 나눈다. 이는 현재 모델의 manual commit
요건 안에서 목록형 회의 기록에 예측 가능한 낮은 지연을 제공하는 선택이다.

### 회의록 목록 시간

- Note 목록 전용 projection과 response 항목에 다음 계산 필드를 추가한다.
  - `lastRecordedAt: Instant?`
  - `recordedDurationMs: Long`
- `lastRecordedAt`은 해당 Note에서 `startedAt`이 가장 최근인 전사 세션의 시작 시각이다.
- `recordedDurationMs`는 전사 세션별 마지막 Segment의 `endedAtMs`를 합산한다. Segment가 없는 세션은
  0으로 계산한다.
- 목록 정렬은 기존 동작을 보존한다. 이번 변경에서는 cursor나 정렬 정책을 확장하지 않는다.
- Note 생성/상세 response는 계산 필드를 추가하지 않고, 목록 항목 DTO만 분리한다.
- Web 목록 행은 활성 녹음 중에는 현재 `elapsedMs`, 그 외에는 `recordedDurationMs`를 `MM:SS`로 표시한다.
  녹음 이력이 없는 Note는 `00:00`을 표시한다.

## 데이터 흐름

1. Browser가 24 kHz mono PCM frame을 Spring WebSocket으로 전송한다.
2. Spring이 2초 byte 경계마다 OpenAI buffer를 commit한다.
3. OpenAI delta를 Spring이 item별 전체 partial snapshot으로 누적해 Browser로 보낸다.
4. completed event를 DB Segment로 저장하고 final event로 보낸다.
5. Note 목록 조회 시 DB가 Session별 마지막 Segment offset을 집계해 누적 녹음 시간을 반환한다.
6. Web은 실시간 또는 저장된 녹음 시간을 목록 행에 표시한다.

## 오류 처리와 관측성

- 자동 commit 실패는 기존 `OPENAI_TRANSCRIPTION_FAILED` terminal 흐름을 사용한다.
- 최초 partial 로그에는 `sessionId`, `sequence`, `elapsedMs`만 남긴다.
- transcript, PCM, API key는 로그에 남기지 않는다.
- 목록 집계에서 데이터가 없으면 null이 아니라 `recordedDurationMs=0`을 반환한다.

## 테스트

- Server unit: 기본 2초 PCM 경계에서 자동 commit되고 첫 partial 로그가 민감정보 없이 남는지 검증한다.
- Server query integration: 여러 Session의 마지막 Segment 길이 합계와 최근 시작 시각을 검증한다.
- Server REST Docs: 목록 항목의 두 계산 필드와 nullable/format/range 계약을 검증한다.
- Web component: 저장된 duration은 `MM:SS`, 활성 녹음은 live elapsed를 우선 표시하는지 검증한다.
- Web generated contract: 갱신된 OpenAPI에서 Orval 모델을 재생성하고 타입 검증을 실행한다.
- 전체 검증: Server `spotlessCheck test build`, Web `pnpm lint && pnpm build`.
