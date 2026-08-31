# 레이어와 엔티티

## 서비스는 유스케이스 하나

- 서비스 클래스 하나가 유스케이스 하나를 맡습니다. `@Service`로 직접 선언하고, 동사형 접두어 + `Service` 접미어로 이름 짓습니다. 예를 들어 분석 접수를 만드는 유스케이스면 `CreateAnalysisReceiptService`입니다.
- 진입 메서드는 `operator fun invoke` 하나입니다. 유스케이스가 하나뿐이라 이름을 또 지을 것이 없고, 호출부가 `createWorkspaceService(command)`로 읽힙니다.
- public 메서드가 둘이 되면 앞의 절반은 대개 조율 로직입니다. `Handler`로 내리고 컨트롤러가 직접 부르게 합니다. SSE처럼 스트림을 열기 전에 검증해야 하는 자리도 같습니다.
- 인터페이스는 구현이 둘 이상일 때 만듭니다. 유스케이스마다 `UseCase` 인터페이스를 두는 것은 보일러플레이트입니다 (YAGNI).

## 의존은 한 방향으로 흐릅니다

```
Service → Handler → Repository/Infra
```

여러 서비스가 공유하는 로직이나 컨트롤러에 직접 노출되지 않는 조율 로직은 `Handler`
(application 계층)에 둡니다. 서비스가 다른 서비스의 일을 필요로 하면 그 일을 Handler로
내려 둘이 같이 부릅니다.

**강한 규칙** — `Service → Service` 직접 호출은 두지 않습니다. 순환 참조가 생기고 결합도가
올라갑니다.

감지기는 리뷰뿐입니다. hook은 경로가 아니라 코드 구조라 판정이 안 되고, ArchUnit·Konsist
같은 강제 도구도 도입하지 않기로 했습니다.

## 조회는 DAO로 가릅니다

- 목록·상세 조합·통계 요약처럼 화면 조회에 최적화된 코드는 `Dao`/`QueryDao`에 둡니다. Repository는 애그리게이트 단위 영속을 맡습니다.
- 구현은 Querydsl `JPAQueryFactory`와 `@QueryProjection` 기반 Q DTO를 씁니다. `Projections.constructor(...)`는 문자열·생성자 매칭 오류가 컴파일에 안 잡혀 쓰지 않습니다.
- 조회 DAO는 읽기만 합니다. 상태 변경·aggregate row 생성·외부 HTTP 호출은 부르는 쪽이 맡습니다.

## 엔티티는 스스로를 지킵니다

- 생성 시 불변식 검증이나 정규화가 필요하면 주 생성자를 `private`으로 두고 의미 있는 정적 팩토리를 엽니다. Hibernate용 기본 생성자는 Hibernate 몫으로 남깁니다.
- 검증·정규화는 private 생성자의 프로퍼티 초기화 시점에 둡니다. 그래야 모든 팩토리 경로가 같은 불변식을 지납니다.
- 상태 변경은 검증·정규화를 수행하는 도메인 메서드로 합니다. 밖으로는 `protected set`까지만 엽니다 — Hibernate 프록시가 getter를 오버라이드할 수 있어야 합니다.
- 영속 프로퍼티에 `final`을 명시하지 않습니다. `allOpen`이 `@Entity` 프로퍼티를 open으로 바꿔야 하는데 `final`이 그것을 막습니다.
