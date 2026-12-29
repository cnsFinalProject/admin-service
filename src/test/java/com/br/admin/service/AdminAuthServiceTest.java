package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.br.admin.dto.AdminLoginRequest;
import com.br.admin.dto.AdminLoginResponse;
import com.br.admin.dto.AdminTokenRefreshRequest;
import com.br.admin.dto.TokenPair;
import com.br.admin.entity.Operator;
import com.br.admin.entity.OperatorRole;
import com.br.admin.repository.OperatorRepository;
import com.br.admin.repository.OperatorSessionRepository;
import com.br.admin.repository.OperatorSessionRepository.RotateResult;
import com.br.common.error.BusinessException;
import com.br.common.error.CommonErrorCode;
import com.br.common.error.ErrorCode;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
@DisplayName("관리자 로그인, 재발급, 로그아웃, 요청마다 로그인 확인")
class AdminAuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-31T01:00:00.123Z");
    private static final Instant LOGIN_EXPIRES_AT = Instant.parse("2026-12-31T09:00:00Z");
    private static final String PASSWORD = "test-password";

    @Mock
    private OperatorRepository operators;
    @Mock
    private OperatorSessionRepository sessions;

    private final PasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private AdminTokenIssuer issuer;
    private AdminAuthService service;

    @BeforeEach
    void 준비한다() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        issuer = new AdminTokenIssuer((RSAPrivateKey) generator.generateKeyPair().getPrivate(), clock);
        service = new AdminAuthService(operators, sessions, issuer, encoder, clock);
    }

    @Test
    void 로그인하면_토큰과_이름과_역할을_주고_갱신_토큰은_해시로_저장한다() {
        operator(true);

        AdminLoginResponse response = service.login(new AdminLoginRequest(" operator ", PASSWORD));

        assertThat(response.operator().name()).isEqualTo("시험운영자");
        assertThat(response.operator().role()).isEqualTo(OperatorRole.VIEWER);
        assertThat(response.tokens().refreshTokenExpiresAt()).isEqualTo(LOGIN_EXPIRES_AT);
        verify(sessions).save(anyString(), eq(7L),
            eq(issuer.hash(response.tokens().refreshToken())), eq(LOGIN_EXPIRES_AT));
    }

    @Test
    void 없는_아이디와_틀린_비밀번호와_ACTIVE가_아닌_계정은_같은_오류다() {
        assertFails(() -> service.login(new AdminLoginRequest("nobody", PASSWORD)), AdminErrorCode.ADMIN_LOGIN_FAILED);

        operator(true);
        assertFails(() -> service.login(new AdminLoginRequest("operator", "wrong")), AdminErrorCode.ADMIN_LOGIN_FAILED);

        operator(false);
        assertFails(() -> service.login(new AdminLoginRequest("operator", PASSWORD)), AdminErrorCode.ADMIN_LOGIN_FAILED);
        verify(sessions, never()).save(any(), anyLong(), any(), any());
    }

    @Test
    void 없는_아이디도_비밀번호_확인을_한_번_해서_걸리는_시간으로_구분할_수_없다() {
        assertFails(() -> service.login(new AdminLoginRequest("nobody", PASSWORD)), AdminErrorCode.ADMIN_LOGIN_FAILED);

        verify(encoder).matches(eq(PASSWORD), anyString());
    }

    @Test
    void 비밀번호가_72바이트를_넘으면_로그인할_수_없다() {
        operator(true);

        assertFails(() -> service.login(new AdminLoginRequest("operator", PASSWORD + "가".repeat(30))),
            AdminErrorCode.ADMIN_LOGIN_FAILED);
    }

    @Test
    void 재발급하면_토큰을_바꾸고_기한은_로그인한_때부터_8시간_그대로다() {
        operator(true);
        // 7시간 전에 로그인해 1시간 남았다
        Instant expiresAt = LOGIN_EXPIRES_AT.minus(Duration.ofHours(7));
        TokenPair old = issuer.issue(7L, "sid-1", NOW.minus(Duration.ofHours(7)), expiresAt);
        when(sessions.rotate(eq("sid-1"), eq(7L), eq(issuer.hash(old.refreshToken())), anyString()))
            .thenReturn(RotateResult.ROTATED);

        TokenPair renewed = service.refresh(new AdminTokenRefreshRequest(old.refreshToken())).tokens();

        assertThat(renewed.refreshToken()).isNotEqualTo(old.refreshToken());
        assertThat(renewed.refreshTokenExpiresAt()).isEqualTo(expiresAt);
        assertThat(issuer.verifyRefreshToken(renewed.refreshToken()).expiresAt()).isEqualTo(expiresAt);
    }

    @Test
    void 이미_쓴_토큰이나_끝난_로그인은_재발급하지_않는다() {
        operator(true);
        AdminTokenRefreshRequest request = refreshRequest();

        when(sessions.rotate(any(), anyLong(), any(), any())).thenReturn(RotateResult.REUSED, RotateResult.ENDED);

        assertFails(() -> service.refresh(request), AdminErrorCode.REFRESH_TOKEN_INVALID);
        assertFails(() -> service.refresh(request), AdminErrorCode.REFRESH_TOKEN_INVALID);
    }

    @Test
    void ACTIVE가_아닌_계정은_재발급하지_않고_그_로그인을_지운다() {
        operator(false);

        assertFails(() -> service.refresh(refreshRequest()), AdminErrorCode.REFRESH_TOKEN_INVALID);
        verify(sessions, never()).rotate(any(), anyLong(), any(), any());
        verify(sessions).deleteOwned("sid-1", 7L);
    }

    @Test
    void 서명이_맞지_않는_갱신_토큰으로는_로그인을_지우지_못한다() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        AdminTokenIssuer otherKey = new AdminTokenIssuer(
            (RSAPrivateKey) generator.generateKeyPair().getPrivate(), Clock.fixed(NOW, ZoneOffset.UTC));
        String forged = otherKey.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT).refreshToken();

        assertFails(() -> service.refresh(new AdminTokenRefreshRequest(forged)), AdminErrorCode.REFRESH_TOKEN_INVALID);
        verifyNoInteractions(sessions);
    }

    @Test
    void 요청마다_로그인과_계정_상태를_보고_지금_역할을_돌려준다() {
        when(sessions.exists("sid-1", 7L)).thenReturn(true);
        operator(true);
        assertThat(service.authenticate(7L, "sid-1")).isEqualTo(OperatorRole.VIEWER);

        operator(false);
        assertFails(() -> service.authenticate(7L, "sid-1"), CommonErrorCode.UNAUTHENTICATED);
        assertFails(() -> service.authenticate(7L, "ended-sid"), CommonErrorCode.UNAUTHENTICATED);
        verify(sessions).deleteOwned("sid-1", 7L);
        verify(sessions, never()).deleteOwned("ended-sid", 7L);
    }

    @Test
    void Valkey를_쓸_수_없으면_통과시키지_않고_503이다() {
        operator(true);
        RedisConnectionFailureException down = new RedisConnectionFailureException("down");
        doThrow(down).when(sessions).save(any(), anyLong(), any(), any());
        doThrow(down).when(sessions).delete(any());
        when(sessions.rotate(any(), anyLong(), any(), any())).thenThrow(down);
        when(sessions.exists(any(), anyLong())).thenThrow(down);

        assertFails(() -> service.login(new AdminLoginRequest("operator", PASSWORD)), CommonErrorCode.UPSTREAM_UNAVAILABLE);
        assertFails(() -> service.refresh(refreshRequest()), CommonErrorCode.UPSTREAM_UNAVAILABLE);
        assertFails(() -> service.logout("sid-1"), CommonErrorCode.UPSTREAM_UNAVAILABLE);
        assertFails(() -> service.authenticate(7L, "sid-1"), CommonErrorCode.UPSTREAM_UNAVAILABLE);

        operator(false);
        doThrow(down).when(sessions).deleteOwned(any(), anyLong());
        assertFails(() -> service.refresh(refreshRequest()), CommonErrorCode.UPSTREAM_UNAVAILABLE);
    }

    private AdminTokenRefreshRequest refreshRequest() {
        return new AdminTokenRefreshRequest(issuer.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT).refreshToken());
    }

    private void operator(boolean active) {
        String passwordHash = encoder.encode(PASSWORD);
        Operator operator = mock(Operator.class);
        lenient().when(operator.getId()).thenReturn(7L);
        lenient().when(operator.getName()).thenReturn("시험운영자");
        lenient().when(operator.getRole()).thenReturn(OperatorRole.VIEWER);
        lenient().when(operator.getPasswordHash()).thenReturn(passwordHash);
        lenient().when(operator.isActive()).thenReturn(active);
        lenient().when(operators.findByLoginId("operator")).thenReturn(Optional.of(operator));
        lenient().when(operators.findById(7L)).thenReturn(Optional.of(operator));
    }

    private static void assertFails(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
