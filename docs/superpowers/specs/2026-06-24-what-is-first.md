우선순위는 **“개인 API 사용자 MVP가 실제로 API를 호출하고, 사용량을 보고, 나중에 조직/공모전 관리자로 확장 가능한 상태”** 를 기준으로 잡는 게 좋아.

**추천 구현 순서**

1. **Organization / Member 기반부터**
  - 회원가입 또는 OAuth 첫 로그인 시 `personal organization` 자동 생성
  - 가입자는 `OWNER`
  - 이후 API Key, Webhook, Usage, Inspection이 전부 `organization_id` 기준으로 붙게 됨
  - 이걸 먼저 해야 나중에 개인 사용자에서 팀/공모전 관리자로 확장할 때 덜 흔들림

2. **Free Entitlement / Plan 상태**
  - 결제는 미루더라도 `FREE` 권한/제한 모델은 있어야 함
  - 예: 월 검사 가능 수, API 사용 가능 여부, webhook 사용 가능 여부
  - 실제 숫자는 중요하지 않으니 config로 빼두면 됨

3. **가입 후 온보딩**
  - 로그인 후 `onboarding completed` 여부 확인
  - 미완료면 온보딩 페이지로 이동
  - 수집 항목:
    - 어디서 알게 됐는지
    - 사용자 유형: 학생, 개발자, 크리에이터, 교육자, 공모전 관리자 등
    - 사용 목적: AI 이미지 검사, 공모전 심사, API 연동, 연구 등
  - 이건 회원가입 트랜잭션에 넣지 말고 별도 저장

4. **API Key**
  - 개인 사용자가 API를 실제로 쓸 수 있게 하는 핵심
  - 생성, 목록, revoke
  - 원문 key는 최초 1회만 노출
  - DB에는 hash만 저장
  - `organization_id` 소유

5. **Public API 인증 필터**
  - `Authorization: Bearer ri_live_xxx`
  - key hash 검증
  - API 요청 주체를 `ApiPrincipal(organizationId, apiKeyId)` 형태로 만든다
  - 기존 브라우저 JWT 인증과 분리하는 게 좋음

6. **Monthly Usage / Quota**
  - API 호출 전에 이번 달 사용량 확인
  - 검사 성공 기준으로 차감할지, 요청 생성 기준으로 차감할지 결정
  - MVP는 단순하게 “검사 요청 생성 시 사용량 증가”로 가도 됨
  - 나중에 실패 복구가 필요하면 reserve/restore 구조로 확장

7. **Public Inspection API**
  - API Key로 이미지 검사 요청 가능
  - 기존 inspection/worker 구조를 재사용
  - 결과 조회 API도 필요하면 추가
  - 이 단계가 MVP의 실질적인 첫 완성 지점

8. **Dashboard Summary**
  - 월 사용량
  - 남은 검사 수
  - 최근 검사
  - API key 상태
  - webhook 상태
  - 최근 에러
  - 처음부터 예쁜 차트보다 “운영에 필요한 숫자” 위주

9. **Webhook Endpoint**
  - webhook URL 등록/수정/삭제
  - secret 생성
  - event 타입은 MVP에서 `inspection.completed`, `inspection.failed` 정도면 충분

10. **Webhook Delivery**
- 검사 완료 후 webhook 발송
- delivery 기록 저장
- 성공/실패/응답 코드/재시도 횟수 저장
- 재시도는 처음엔 단순하게 1~3회 정도

11. **Rate Limit**
- quota와 별개로 API 보호용
- MVP 단일 서버면 DB 또는 Caffeine으로도 가능
- 서버 이중화하면 Redis 같은 공유 저장소로 옮기기 쉽게 port/interface로 감싸두기
- 너무 먼저 하지 말고 API가 실제로 생긴 뒤 붙이는 게 좋음

12. **Public API Error Format**
- Copyleaks처럼 일관된 에러 형식
- 예:
  - `invalid_api_key`
  - `quota_exceeded`
  - `rate_limited`
  - `onboarding_required`
  - `webhook_delivery_failed`
- SDK나 외부 연동을 고려하면 초기에 잡아두는 게 좋음

내가 한다면 첫 구현 단위는 이렇게 끊을 것 같아.

```mermaid
flowchart TD
    A["Organization / Member"] --> B["Free Entitlement"]
    B --> C["Profile Onboarding"]
    B --> D["API Key"]
    D --> E["API Key Auth"]
    E --> F["Monthly Usage / Quota"]
    F --> G["Public Inspection API"]
    G --> H["Dashboard Summary"]
    G --> I["Webhook Endpoint"]
    I --> J["Webhook Delivery"]
    F --> K["Rate Limit"]
    G --> L["Public API Error Format"]
```

즉, **1차 목표는 Organization + Free Entitlement + Onboarding + API Key** 까지야.
그 다음 **API Key 인증 + Usage/Quota + Public Inspection API** 를 붙이면 “개인 사용자가 API 서비스를 실제로 쓸 수 있는 MVP”가 된다.
