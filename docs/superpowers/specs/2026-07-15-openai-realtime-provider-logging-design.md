# OpenAI Realtime STT 공급자 로깅 설계

## 목표

브라우저 WebSocket 연결 뒤 Spring 서버가 OpenAI Realtime STT 공급자에 연결하는 과정에서 실패 지점과 원인을 운영 로그만으로 구분할 수 있게 한다.

## 범위

`OpenAiRealtimeTranscriptionClient`의 공급자 연결 경계에 다음 로그를 추가한다.

- INFO: 연결 시도, WebSocket open, `session.updated` 준비 완료, 정상 종료
- WARN: API 키 미설정, 준비 시간 초과, 준비 전 종료, 비정상 close, 프로토콜 오류
- ERROR: WebSocket 연결 생성 실패와 transport 오류

로그에는 endpoint의 host/path, close code, 공급자 event/error code, 연결 준비 소요 시간처럼 진단에 필요한 메타데이터만 포함한다. API 키, Authorization 헤더, 오디오 데이터, 전사 원문은 기록하지 않는다. endpoint query도 민감정보가 포함될 수 있으므로 기록하지 않는다.

## 구현 방식

프로젝트의 기존 규칙에 맞춰 SLF4J `LoggerFactory`를 사용한다. 공급자 이벤트 전체를 무차별 기록하지 않고 연결 수명주기와 terminal 오류만 기록해 정상 전사 중 로그 양을 제한한다. 기존 예외 변환과 외부 WebSocket 메시지 계약은 변경하지 않는다.

## 검증

`OpenAiRealtimeTranscriptionClientTest`에서 테스트용 Logback appender로 로그를 수집한다.

- 정상 연결 시 연결 시작과 준비 완료 로그를 검증한다.
- 연결 실패 시 원인과 stack trace가 보존되는지 검증한다.
- 로그에 테스트 API 키가 포함되지 않는지 검증한다.

기존 OpenAI client 단위 테스트와 전사 WebSocket E2E 테스트를 함께 실행해 동작 변경이 없음을 확인한다.
