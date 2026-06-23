# Inspection 모듈 중간 기획 기록

작성일: 2026-06-23

## 목적

이 문서는 realillust의 `inspection` 모듈 기획 중 현재까지 합의한 내용을 기록한다. 아직 구현 계획이 아니며, Python worker 응답 스키마와 검사 결과 저장 정책은 의도적으로 확정하지 않는다.

초기 MVP의 큰 방향은 다음과 같다.

> 사용자는 웹에서 이미지를 업로드하고, Kotlin Spring 서버가 요청 검증과 제한 정책을 처리한 뒤 Python worker에 동기 요청을 보내고, Kotlin 서버가 응답을 정규화해 사용자에게 반환한다.

## 현재 전제

- Kotlin Spring 서버는 이중화되어 있다.
- Redis는 아직 운영하지 않는다.
- Python worker는 DB를 직접 처리하지 않는다.
- Python worker는 AI 모델 또는 외부 API 처리만 담당한다.
- 초기 MVP는 동기 응답 구조를 기준으로 한다.
- Python worker의 응답 스키마는 아직 불확실하므로 임시로 둔다.
- 검사 결과의 상세 저장 여부도 아직 확정하지 않는다.

## 모듈 이름

모듈 이름은 `inspection`을 우선 사용한다.

예상 네이밍:

- Package: `com.realillust.inspection`
- API: `POST /api/v1/inspections`
- Controller: `InspectionV1Controller`
- Service: `InspectionService`
- 주요 개념: `Inspection`, `InspectionResult`, `InspectionHistory`, `GuestInspectionQuota`, `InspectionRateLimit`

`detection`은 AI 생성 여부 판별에 더 직접적이지만 범위가 좁다. `analysis`는 의미가 넓고, `generation`, `ai`, `checker`, `moderation`은 현재 기능의 의도를 정확히 담기 어렵다.

## 이미지 전달 정책

초기 MVP에서는 S3 또는 object storage 저장 방식을 제외한다.

권장 흐름:

```text
Web
-> multipart/form-data
-> Kotlin Spring API
-> 파일/권한/제한 검증
-> Python worker multipart relay
-> Kotlin 응답 정규화
-> Web 동기 응답
```

`base64` JSON 전달은 특별한 이유가 없으면 피한다. 같은 이미지라도 base64는 payload가 커지고, JSON body에 포함하면 메모리 사용량도 늘어난다. 브라우저 업로드와 서버 간 파일 전달에는 `multipart/form-data`가 더 적합하다.

원본 이미지 정책:

- 원본 이미지는 DB에 저장하지 않는다.
- 원본 이미지는 S3/object storage에 저장하지 않는다.
- 서버와 worker는 검사 처리 중에만 메모리 또는 임시 파일로 사용한다.
- 사용자 이력용 원본 저장은 하지 않는다.
- 장기 보관은 하지 않는다.

나중에 장애 재처리, 검사 이력, 대용량 파일, 비동기 처리 요구가 커지면 임시 object storage 방식을 다시 검토한다.

## 업로드 제한

초기 MVP 제한:

```text
최대 파일 크기: 10MB
허용 형식: jpg, png, webp
제외: gif, heic, pdf, 기타 비이미지 파일
```

검증은 MIME type만 믿지 않고 계층적으로 둔다.

- multipart file 존재 여부
- file size
- content type
- 확장자
- 가능하면 이미지 헤더 또는 magic bytes

## 동기 응답 시간

사용자가 검사 버튼을 누른 뒤 기다리는 목표 시간은 20초 내외로 본다.

timeout은 바깥쪽 목표 시간 안에서 내부 단계 예산을 나눠 정한다.

예시:

```text
전체 사용자-facing 목표: 약 20초
worker connect timeout: 짧게, 예: 1~2초
worker read timeout: 전체 목표보다 짧게, 예: 15~18초
Kotlin 전체 처리 timeout: worker timeout보다 조금 크게
```

정확한 값은 worker 모델/API 특성과 인프라 timeout을 보고 조정한다.

## 요청 기록

원본 이미지는 저장하지 않지만, 검사 요청 metadata는 최소한으로 저장하는 방향을 권장한다.

저장 목적:

- 운영 관측
- rate limit 및 quota 상태 추적
- worker 장애 분석
- 차감 확정/복구 추적
- CS 대응의 최소 근거 확보

초기 metadata 후보:

```text
inspection_id
user_id 또는 guest_session_id
status
file_size
content_type
duration_ms
error_code
created_at
completed_at
```

worker 상세 결과는 아직 스키마가 불확실하므로 저장을 확정하지 않는다. 필요하면 임시 응답 필드 또는 raw summary를 별도 그레이존으로 둔다.

## 비인증 사용자 제한

비인증 사용자 제한은 이전 기획 문서의 균형형을 따른다.

관련 문서:

- `docs/superpowers/specs/2026-06-23-guest-ai-rate-limit-planning.md`

초기 방향:

```text
guest session: 총 3회
IP hash rate limit: 1시간 10회 / 24시간 30회
guest in-flight: 1건
Turnstile: 위험 신호가 있을 때 조건부 검토
```

IP만으로 정확히 3회 제한하지 않는다. 쿠키/guest session만으로도 제한하지 않는다. guest session은 제품 체험 정책이고, IP hash는 쿠키 우회와 자동화 방어용 보조 제한이다.

## 인증 사용자 제한

인증 사용자는 제품 quota를 두지 않는다. 사용자에게는 로그인 후 계속 검사할 수 있는 경험을 제공한다.

다만 시스템 보호용 rate limit은 둔다.

초기 기준:

```text
product quota: 없음
rate limit 기준: user_id
rate limit 예시: 1분 5회 / 1시간 60회 / 24시간 200회
in-flight 기준: user_id 1건
IP 기준 제한: MVP에서는 제외
```

`in-flight 1건`은 한 사용자가 이미 처리 중인 검사 요청을 가지고 있으면 같은 사용자의 두 번째 요청을 worker로 보내지 않는다는 뜻이다.

예시:

```text
요청 A 시작
-> worker 처리 중

요청 B 수신
-> "이미 처리 중인 검사가 있습니다" 응답
-> worker 호출 안 함
```

rate limit은 기간당 요청 수를 막고, in-flight limit은 동시에 worker를 점유하는 요청 수를 막는다. AI 이미지 검사는 보통 한 장씩 확인하는 UX이므로, MVP에서는 `user_id in-flight 1건`이 서버 보호 대비 UX 손상이 작다.

## quota 차감과 복구

비인증 사용자 3회 제한은 worker 호출 전 quota reservation 또는 선차감으로 처리한다.

의도:

- 동시에 여러 요청을 던져 3회 제한을 우회하지 못하게 한다.
- 사용자-facing으로는 성공한 검사만 차감되는 것처럼 보이게 한다.
- 시스템 실패 시에는 차감을 복구할 수 있게 한다.

상태 흐름:

```text
파일/정책 검증 통과
-> rate limit 확인
-> quota reservation 또는 선차감
-> worker 호출
-> worker 정상 응답: 차감 확정
-> worker 시스템 실패: 차감 복구
```

차감 복구 대상:

- worker unavailable
- connect failure
- read timeout
- worker 5xx
- circuit breaker open
- Kotlin 내부 시스템 오류

차감 유지 또는 차감 전 실패:

- 파일 크기 초과
- 지원하지 않는 형식
- 인증/권한 실패
- rate limit 초과
- worker가 정상 응답으로 "검사 불가"를 반환한 경우

worker 응답의 구체적인 성공/실패 분류는 아직 그레이존이다. Kotlin 서버는 우선 시스템 실패와 정상 응답을 구분할 수 있는 최소 wrapper를 둔다.

## retry, timeout, circuit breaker

Kotlin 서버와 Python worker 사이의 호출 경계에 resilience 정책을 둔다.

초기 방향:

```text
retry:
- connect 단계 실패만 짧게 1회 재시도
- read timeout, worker 5xx, 응답 파싱 실패는 재시도하지 않음

timeout:
- 사용자-facing 목표 20초 안에서 단계별 예산을 나눔
- worker read timeout은 전체 요청 timeout보다 짧게 둠

circuit breaker:
- 기본 적용
- 최근 실패율 또는 연속 실패 기준으로 worker 호출을 잠시 차단
- circuit open이면 worker를 호출하지 않고 즉시 503 계열 응답
- circuit open으로 실패한 요청은 quota를 차감하지 않거나 즉시 복구
```

retry를 제한하는 이유는 worker가 이미 요청을 받았는지 알 수 없는 상황에서 중복 처리와 중복 비용이 생길 수 있기 때문이다.

## 전체 요청 흐름

```mermaid
sequenceDiagram
    autonumber
    actor User as 사용자
    participant Web as Web
    participant Kotlin as Kotlin Spring API
    participant DB as PostgreSQL
    participant Worker as Python Worker

    User->>Web: 이미지 선택 후 검사 요청
    Web->>Kotlin: POST /api/v1/inspections multipart/form-data
    Kotlin->>Kotlin: 인증 상태 확인
    Kotlin->>Kotlin: 파일 크기/형식/header 검증
    Kotlin->>DB: guest/user rate limit 및 in-flight 확인
    Kotlin->>DB: inspection metadata 생성 + quota reservation/선차감
    Kotlin->>Worker: multipart로 이미지 검사 요청
    Worker-->>Kotlin: 임시 검사 결과 또는 오류
    alt worker 정상 응답
        Kotlin->>DB: inspection 완료 기록 + quota 확정
        Kotlin-->>Web: 200 임시 검사 응답
    else 시스템 실패(timeout/5xx/circuit open)
        Kotlin->>DB: inspection 실패 기록 + quota 복구
        Kotlin-->>Web: 503/504 오류 응답
    else 입력 또는 정책 문제
        Kotlin->>DB: inspection 실패 기록 또는 차감 전 실패
        Kotlin-->>Web: 400/401/413/415/422/429 오류 응답
    end
```

## 문제 상황 목록

웹 진입 및 인증:

- access token 만료
- refresh 실패
- 비인증 사용자의 guest session 없음
- guest session 쿠키 삭제 또는 시크릿 모드 우회
- 같은 IP에서 guest session 대량 생성

업로드:

- 파일 없음
- 빈 파일
- 10MB 초과
- 지원하지 않는 content type
- 확장자와 실제 파일 내용 불일치
- 손상된 이미지
- 매우 큰 해상도의 이미지
- multipart 파싱 실패

제한 정책:

- guest 3회 초과
- IP hash rate limit 초과
- 인증 user_id rate limit 초과
- 동일 user/guest in-flight 요청 존재
- quota reservation 생성 중 DB 동시성 충돌

worker 호출:

- worker DNS/connect 실패
- worker connect timeout
- worker read timeout
- worker 5xx
- worker 4xx
- worker 응답 파싱 실패
- worker 응답 스키마 변경
- circuit breaker open

응답 처리:

- worker 정상 응답이지만 검사 불가 결과
- Kotlin normalized response 생성 실패
- 사용자 연결 종료
- quota 확정 실패
- quota 복구 실패
- inspection metadata 상태 업데이트 실패

운영:

- worker 평균 처리 시간이 20초 목표를 초과
- 특정 사용자의 자동화 요청
- 특정 guest/IP의 반복 우회
- rate limit 값이 너무 강해 정상 사용자를 막음
- rate limit 값이 너무 약해 비용 방어가 안 됨

## 미결정 사항

다음 항목은 다음 기획 세션에서 이어서 결정한다.

- Python worker의 최소 request/response contract
- Kotlin normalized response schema
- inspection metadata의 정확한 DB schema
- quota reservation 상태 모델
- 에러 코드 및 사용자 메시지
- circuit breaker 구체 파라미터
- Turnstile 조건부 적용 여부
- worker 인증 방식
- worker 배포/스케일링 방식
- 모델/API 비용 측정 방식
- 검사 결과 히스토리 기능 포함 여부

## 다음에 이어갈 질문

1. Python worker 요청 contract는 multipart file 외에 어떤 metadata를 받을 것인가?
2. Kotlin 서버가 사용자에게 반환할 임시 응답은 어떤 필드까지 포함할 것인가?
3. worker 4xx와 "검사 불가"를 quota 차감 관점에서 어떻게 분류할 것인가?
4. inspection metadata status는 어떤 상태 집합으로 둘 것인가?
5. worker 인증은 내부망 신뢰, shared secret, mTLS 중 무엇을 사용할 것인가?

## 현재 권장안

현재까지의 권장안은 다음이다.

> S3 없이 multipart relay로 시작하고, 원본 이미지는 저장하지 않는다. Kotlin 서버는 파일 검증, 인증/비인증 제한, in-flight 제한, quota reservation, worker 호출 보호, 응답 정규화를 담당한다. Python worker는 DB를 보지 않고 AI 모델 또는 외부 API 처리만 수행한다. worker 응답과 결과 저장은 MVP에서 임시로 두되, inspection metadata는 최소한으로 저장한다.
