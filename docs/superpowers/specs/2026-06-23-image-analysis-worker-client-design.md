# Image Analysis Worker Client 설계

작성일: 2026-06-23

## 목적

Inspection 모듈에서 외부 worker 서버로 이미지를 전달하는 HTTP client 틀을 만든다. worker의 구현 언어는 API 경계의 관심사가 아니므로 이름에 `python`을 넣지 않는다. worker의 현재 역할은 AI 생성 이미지 검사이며, 이후 메타데이터 추출, 국소 영역 탐지 등 이미지 분석 기능으로 확장될 수 있다.

이번 라운드는 RestClient와 Spring HTTP Interface 기반 client 구조만 만든다. resilience4j 기반 circuit breaker, retry, bulkhead 등은 다음 라운드에서 도입한다.

## 선택한 접근

Spring Framework 7 / Spring Boot 4의 HTTP Interface 방식을 사용한다.

- `RestClient.Builder`로 base URL, timeout, 공통 에러 처리를 구성한다.
- `HttpServiceProxyFactory`와 `RestClientAdapter`로 `@HttpExchange` interface 구현체를 생성한다.
- application 계층에는 worker 호출 port를 두고, infra/client 계층에는 HTTP 구현체를 둔다.

## 네이밍

주요 이름은 `ImageAnalysisWorker`를 사용한다.

- application port: `ImageAnalysisWorkerClient`
- 설정: `ImageAnalysisWorkerProperties`
- HTTP interface: `ImageAnalysisWorkerHttpClient`
- infra adapter: `ImageAnalysisWorkerRestClient`

이름을 넓게 잡는 이유는 worker가 단순한 AI 생성 여부 판단기를 넘어 이미지 분석 작업을 담당할 가능성이 있기 때문이다. `PythonWorker`처럼 구현 언어를 노출하는 이름은 피한다.

## 패키지 구조

```text
com.realillust.inspection.application
  ImageAnalysisWorkerClient.kt
  ImageAnalysisWorkerProperties.kt

com.realillust.inspection.application.dto
  ImageAnalysisWorkerRequest.kt
  ImageAnalysisWorkerResponse.kt

com.realillust.inspection.infra.client
  ImageAnalysisWorkerClientConfig.kt
  ImageAnalysisWorkerHttpClient.kt
  ImageAnalysisWorkerRestClient.kt
  ImageAnalysisWorkerClientException.kt
```

## 요청/응답 범위

worker의 최종 요청/응답 계약은 아직 확정하지 않는다. 다만 HTTP client 틀이 컴파일되고 이후 계약을 끼워 넣을 수 있도록 최소 DTO만 둔다.

- 요청은 이미지 파일 multipart 전달을 전제로 한다.
- 응답은 임시 필드만 둔다.
- detailed result, score, metadata, local detection result schema는 다음 기획/구현 라운드에서 확정한다.

## 설정

설정 prefix는 `inspection.image-analysis-worker`를 사용한다.

```yaml
inspection:
  image-analysis-worker:
    base-url: ${IMAGE_ANALYSIS_WORKER_BASE_URL:http://localhost:8000}
    connect-timeout: 2s
    read-timeout: 18s
```

timeout은 기존 동기 MVP 목표인 약 20초 응답 대기 기준에 맞춘다.

## 에러 처리

이번 라운드에서는 client exception 분류만 만든다.

- 4xx: 호출 계약 또는 입력 문제로 보고 non-retryable client exception으로 분류한다.
- 429, 5xx: worker 과부하 또는 일시 장애 가능성이 있으므로 retryable client exception으로 분류한다.
- 실제 retry는 아직 수행하지 않는다. 다음 라운드에서 resilience4j 도입 시 정책을 붙인다.

## 제외 범위

- controller에서 worker client 호출까지 연결
- DB 저장
- quota 선차감/복구
- rate limit
- circuit breaker
- retry
- worker 인증
- worker 응답 스키마 확정
- S3/object storage

## 구현 흐름

```mermaid
sequenceDiagram
    participant App as "Inspection Application"
    participant Port as "ImageAnalysisWorkerClient"
    participant Adapter as "ImageAnalysisWorkerRestClient"
    participant Http as "ImageAnalysisWorkerHttpClient"
    participant Worker as "Image Analysis Worker"

    App->>Port: "analyze(request)"
    Port->>Adapter: "interface dispatch"
    Adapter->>Http: "multipart HTTP call"
    Http->>Worker: "POST /inspections"
    Worker-->>Http: "temporary response"
    Http-->>Adapter: "decoded response"
    Adapter-->>App: "ImageAnalysisWorkerResponse"
```

## 검증

이번 구현 후 최소 검증은 다음으로 한다.

- Kotlin compile 또는 Gradle test 실행
- 설정 properties binding이 컴파일되는지 확인
- HTTP Interface 관련 import/API가 Spring Boot 4 환경에서 맞는지 확인

## 다음 라운드

다음 라운드에서는 resilience4j를 도입한다.

- circuit breaker
- connect failure 1회 단기 retry
- read timeout retry 제외
- worker 5xx retry 여부 정책화
- timeout과 circuit breaker open 시 inspection quota 복구 흐름 연결
