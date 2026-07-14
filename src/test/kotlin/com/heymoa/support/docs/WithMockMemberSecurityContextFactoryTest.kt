package com.heymoa.support.docs

import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WithMockMemberSecurityContextFactoryTest {
    private class SecuredFixture {
        @WithMockMember
        fun secured() = Unit
    }

    @Test
    fun `mock member는 운영 인증 토큰과 principal을 만든다`() {
        val annotation = SecuredFixture::class.java
            .getDeclaredMethod("secured")
            .getAnnotation(WithMockMember::class.java)
        val context = WithMockMemberSecurityContextFactory().createSecurityContext(annotation)

        assertThat(context.authentication).isInstanceOf(UserAuthenticationToken::class.java)
        assertThat(context.authentication.name).isEqualTo(DocsFixtures.MEMBER_ID)
        assertThat(context.authentication.isAuthenticated).isTrue()
    }
}
