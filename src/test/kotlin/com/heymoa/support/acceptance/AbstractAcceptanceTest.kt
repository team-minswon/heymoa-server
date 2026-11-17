package com.heymoa.support.acceptance

import com.heymoa.support.AbstractApiTest

/** [AbstractApiTest] 를 상속합니다. 애노테이션을 새로 달면 Spring 컨텍스트 캐시 키가 갈라져 컨텍스트가 한 벌 더 뜹니다. */
abstract class AbstractAcceptanceTest : AbstractApiTest()
