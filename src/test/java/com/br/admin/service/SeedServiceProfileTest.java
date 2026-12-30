package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@DisplayName("운영자 시드는 local 프로필에만 있다")
class SeedServiceProfileTest {

    @Test
    void local에는_시드가_있다() {
        contextWith("local").run(context -> assertThat(context).hasSingleBean(SeedService.class));
    }

    /** 빈 값은 프로필을 주지 않은 경우다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "dev", "prod", "test"})
    void local이_아니면_비밀번호가_있어도_시드가_없다(String profile) {
        contextWith(profile).run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SeedService.class));
    }

    private static ApplicationContextRunner contextWith(String profile) {
        return new ApplicationContextRunner()
            .withPropertyValues("SEED_OPERATOR_PASSWORD=it-only-password-1")
            .withInitializer(context -> {
                if (!profile.isEmpty()) {
                    context.getEnvironment().setActiveProfiles(profile);
                }
            })
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(PasswordEncoder.class, () -> mock(PasswordEncoder.class))
            .withUserConfiguration(SeedService.class);
    }
}
