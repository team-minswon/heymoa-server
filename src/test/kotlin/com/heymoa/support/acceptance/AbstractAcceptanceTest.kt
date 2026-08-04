package com.heymoa.support.acceptance

import com.heymoa.support.AbstractApiTest

/**
 * 여러 API를 엮은 **흐름**을 검증하는 테스트의 기반.
 *
 * 층을 셋으로 가른다.
 *
 * | 층 | 무엇을 | 접미어 |
 * |---|---|---|
 * | Docs | 문서(OpenAPI 스니펫)를 만든다 | `DocsTest` |
 * | API | API **하나**를 처음부터 끝까지 | `ApiTest` |
 * | Acceptance | 여러 API를 **엮은 흐름** | `AcceptanceTest` |
 *
 * [AbstractApiTest]를 상속하는 것이 핵심이다. 애노테이션을 새로 달면 Spring 컨텍스트 캐시 키가
 * 갈라져 **컨텍스트가 한 벌 더 뜬다** — APP-357이 13개를 5개로 줄인 것을 그대로 되돌리게 된다.
 * 상속하면 키가 같아 `ApiTest`와 컨텍스트를 공유한다.
 *
 * 각 단계는 `*Steps` 컴포넌트의 **한글 메서드**로 부른다. RestAssured의 포트는
 * [AbstractApiTest]의 `beforeEach`가 static `RestAssured.requestSpecification`에 심으므로
 * 단계 컴포넌트 안에서도 `given()`이 그대로 동작한다.
 */
abstract class AbstractAcceptanceTest : AbstractApiTest()
