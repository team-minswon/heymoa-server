# heymoa-ai 호출을 HTTP/1.1로 고정한다 (APP-217)

추적: [APP-217](https://linear.app/minswon/issue/APP-217)

## 1. 문제

프로덕션에서 분석 디스패치가 100% 실패했다. 10시간 동안 고유 잡 10건, 성공 0건이다.

heymoa-server가 heymoa-ai에 보내는 `POST /internal/v1/analyses`가 전부 `400 INVALID_REQUEST:
body: Field required`로 튕긴다. FastAPI가 이 문구를 내는 조건은 **요청 본문이 아예 없을 때**다.

## 2. 원인

`spring.http.client`의 auto-config가 고르는 request factory는 `JdkClientHttpRequestFactory`이고,
JDK `HttpClient`의 **기본 버전은 HTTP/2**다. 평문 대상에는 h2c 업그레이드를 시도하는데, 이때
첫 요청을 **본문 없이** HTTP/1.1로 보낸다. 본문은 업그레이드 성사 후 h2 스트림에 실릴 예정이었다.

uvicorn(h11)은 HTTP/2를 지원하지 않는다. 업그레이드를 무시하고 그 본문 없는 요청을 그대로
처리하므로, FastAPI는 본문이 없다고 판정한다.

```mermaid
sequenceDiagram
    participant S as heymoa-server<br/>JDK HttpClient
    participant A as heymoa-ai<br/>uvicorn / h11

    rect rgb(255, 235, 235)
    S->>A: POST · Upgrade: h2c · HTTP2-Settings · 본문 없음
    Note over A: HTTP/2를 모른다<br/>Unsupported upgrade request
    A->>A: 본문 없는 HTTP/1.1 요청으로 처리
    A-->>S: 400 body: Field required
    end
```

### 2.1 재현

heymoa-ai와 같은 스택(uvicorn 0.51 · FastAPI 0.139)으로 최소 엔드포인트를 띄우고, 프로덕션과
같은 auto-config된 `RestClient.Builder`로 호출했다.

| 클라이언트 | 결과 |
|---|---|
| 기본 (JDK HttpClient, HTTP/2) | `400 body: Field required` |
| `HttpClient.Version.HTTP_1_1` 지정 | `202 ACCEPTED` |

같은 순간 uvicorn이 `WARNING: Unsupported upgrade request`를 남긴다. 프로덕션 heymoa-ai
로그에도 실패 요청마다 같은 경고가 있다.

### 2.2 배제한 것

프로덕션 heymoa-ai에 curl로 직접 쏴서 확인했다.

| 가설 | 왜 아닌가 |
|---|---|
| 계약 drift | 배포된 `openapi.json`의 required가 server가 보내는 필드와 정확히 같다 |
| `segments` 빈 배열 | 그 경우 메시지가 `body.segments: List should have at least 1 item`으로 다르다 |
| chunked 인코딩 | `Transfer-Encoding: chunked`로 쏴도 정상 처리된다 |
| `@RequestBody` 누락 | 붙어 있고, `MockRestServiceServer` 테스트가 본문을 확인하고 있다 |

## 3. 영향 범위

주입받는 `RestClient.Builder`(auto-config)로 **평문** heymoa-ai를 부르는 곳이 결함 대상이다.

| 클라이언트 | 대상 | 상태 |
|---|---|---|
| `HeymoaAiApi` | `POST /internal/v1/analyses` | **깨져 있다** |
| `AgentChatApprovalClient` | `POST /internal/v1/agent-chats/{id}/approvals/{id}` | **같은 결함.** 아직 안 터졌을 뿐 |
| `AgentChatSseClient` | `POST /internal/v1/agent-chats/{id}/messages` | 무사. 자체 `SimpleClientHttpRequestFactory`가 HTTP/1.1 전용이라 **우연히** 피했다 |
| `OAuthTokenClient` | Linear · GitHub (HTTPS) | 무사. ALPN으로 협상하고 상대가 h2를 지원한다 |

`AgentChatSseClient`가 무사한 것은 설계가 아니라 부작용이다. read timeout을 늘리려고 고른
factory가 마침 HTTP/1.1 전용이었을 뿐이다. **그 이유를 코드에 적어 다음 사람이 factory를
바꾸다가 이 결함을 되살리지 않게 한다.**

## 4. 무엇을 고치나

### 4.1 결정 — 전역이 아니라 heymoa-ai 전용

| 안 | 방법 | 왜 안 골랐나 |
|---|---|---|
| A. 전역 다운그레이드 | `spring.http.client.factory: simple` 또는 전역 `RestClientCustomizer` | HTTPS 상대(Linear·GitHub)까지 HTTP/2를 잃는다. 문제가 없는 곳을 같이 내린다 |
| B. Apache HttpClient5 추가 | 의존성 추가로 factory 교체 | 프로토콜 결함을 의존성으로 우회하는 것이라 원인이 코드에 안 남는다 |
| **C. heymoa-ai 전용 factory** | 평문 대상 클라이언트만 HTTP/1.1 고정 | **고른 것** |

C를 고른 이유는 **범위가 원인과 정확히 겹치기 때문**이다. 원인은 "평문 + HTTP/2 기본값 +
h2c 미지원 서버"이고, 그 셋이 동시에 성립하는 곳이 heymoa-ai 호출뿐이다.

### 4.2 구조

heymoa-ai를 부르는 클라이언트가 셋(분석·승인·SSE)이고 셋 다 `AnalysisProperties.ai`를
공유한다. request factory도 같은 자리에서 하나로 준다.

```mermaid
flowchart TD
    F["`HeymoaAiClientConfig`<br/>HTTP/1.1 고정 factory"] --> A["`HeymoaAiApi`<br/>분석 디스패치"]
    F --> B["`AgentChatApprovalClient`<br/>도구 승인 재개"]
    C["`AgentChatSseClient`<br/>`SimpleClientHttpRequestFactory`"] -.->|"이미 HTTP/1.1 전용<br/>주석으로 이유만 고정"| F
```

**SSE 클라이언트의 factory는 바꾸지 않는다.** `SimpleClientHttpRequestFactory`는 이미
HTTP/1.1 전용이라 지금 동작이 옳고, 긴급 수정 중에 스트리밍 경로의 factory를 교체하는 것은
얻을 것 없이 위험만 는다. 대신 **왜 HTTP/1.1이어야 하는지를 주석으로 못박아**, 다음 사람이
read timeout을 조정하려다 factory를 갈아끼우고 이 결함을 되살리는 것을 막는다.

바꾸지 않기로 한 근거가 하나 더 있다 — `AgentChatSseClientIT`가 `MockWebServer`로 **실제
소켓**을 쓴다. 누가 factory를 HTTP/2 기본값으로 바꾸면 그 테스트가 깨진다. 이미 안전망이 있다.

### 4.3 안 하는 것

* `spring.http.client.factory` 전역 변경. 4.1 A와 같은 이유다
* `AnalysisDispatchHandler`의 실패 삼키기 구조 변경. 이 이슈는 400의 원인 제거다
* 알람 구성. 별도 이슈이고, 이 건이 첫 후보다
* 이미 FAILED로 마감된 잡 10건의 재처리. 전사 원본이 남아 있어 사용자가 다시 요청할 수 있고,
  일괄 재처리 스크립트는 이 이슈의 범위를 넘는다

## 5. 테스트

**기존 `HeymoaAiApiTest`가 통과하고 있었다.** `MockRestServiceServer`는 요청을 가로채
검증만 하므로 실제 소켓이 없고, 따라서 h2c 업그레이드가 일어나지 않는다. 이 결함은
그 테스트로 못 잡는다.

회귀 테스트는 **실제 소켓**을 써야 한다. 레포에 이미 `MockWebServer`를 쓰는 선례가 있다
(`AgentChatSseClientIT`).

| 무엇을 | 어떻게 |
|---|---|
| 분석 디스패치가 본문을 싣는가 | `MockWebServer`로 받은 요청의 본문이 비어 있지 않은지 확인 |
| h2c 업그레이드를 시도하지 않는가 | 같은 요청에 `Upgrade`·`HTTP2-Settings` 헤더가 없는지 확인 |
| 승인 재개도 같은 factory를 쓰는가 | 같은 방식으로 본문 도착 확인 |

**본문 비어 있음 검사가 핵심이다.** HTTP/1.1 고정을 되돌리면 JDK 클라이언트가 본문 없는
업그레이드 요청을 보내고, MockWebServer가 101이 아닌 정상 응답을 주므로 클라이언트는
재시도하지 않는다 — 프로덕션에서 벌어진 일 그대로다. 그때 이 검사가 깨진다.

**기존 `HeymoaAiApiTest`는 지운다.** 처음에는 계약 필드 검증용으로 남기려 했으나, 우리가
`requestFactory()`를 끼우는 순간 `MockRestServiceServer`가 심어둔 factory가 덮여서 그 테스트가
성립하지 않는다. 계약 필드 단언을 `HeymoaAiApiIT`로 옮기면 **같은 검증을 실제 소켓 위에서**
하게 되므로, 약한 사본을 억지로 살려두는 것보다 낫다.

### 5.1 타임아웃을 잃지 않는다

`RestClient.Builder`에 `requestFactory()`로 다른 factory를 끼우면 auto-config된 factory가 통째로
교체되고, 거기 붙어 있던 `spring.http.client.connect-timeout`·`read-timeout`(3s·10s)이 **같이
사라진다.** heymoa-ai 호출이 무한정 스레드를 잡는 것은 지금 고치는 결함보다 나쁘다.

그래서 factory를 `ClientHttpRequestFactoryBuilder.jdk().build(settings)`로 만들고 `settings`는
Boot의 `ClientHttpRequestFactorySettings` 빈을 그대로 받는다. 타임아웃 값은 여전히
`application.yml` 한 곳에서만 관리된다.

## 6. 성공 기준

- [ ] heymoa-ai를 부르는 모든 클라이언트가 HTTP/1.1로 나간다
- [ ] 실제 소켓 기반 회귀 테스트가 있고, HTTP/1.1 고정을 되돌리면 깨진다
- [ ] `AgentChatSseClient`가 왜 HTTP/1.1이어야 하는지 코드에 적혀 있다
- [ ] 프로덕션에서 분석 디스패치가 성공한다 (로그로 확인)
- [ ] `./gradlew spotlessCheck build` 통과
