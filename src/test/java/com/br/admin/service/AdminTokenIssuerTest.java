package com.br.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.br.admin.dto.TokenPair;
import com.br.admin.service.AdminTokenIssuer.RefreshClaims;
import com.br.common.error.BusinessException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("관리자 토큰 발급과 갱신 토큰 확인")
class AdminTokenIssuerTest {

    private static final Instant NOW = Instant.parse("2026-12-31T01:00:00Z");
    private static final Instant LOGIN_EXPIRES_AT = NOW.plus(Duration.ofHours(8));

    private static KeyPair adminKeys;
    private static KeyPair otherKeys;

    private final AdminTokenIssuer issuer = issuerAt(NOW);

    @BeforeAll
    static void 키를_만든다() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        adminKeys = generator.generateKeyPair();
        otherKeys = generator.generateKeyPair();
    }

    @Test
    void 접근_토큰은_gateway가_확인하는_모양이고_15분이다() throws Exception {
        TokenPair tokens = issuer.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT);

        SignedJWT jwt = SignedJWT.parse(tokens.accessToken());
        assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
        assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) adminKeys.getPublic()))).isTrue();
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        assertThat(claims.getIssuer()).isEqualTo("baroborrow-admin");
        assertThat(claims.getStringClaim("typ")).isEqualTo("ADMIN");
        assertThat(claims.getSubject()).isEqualTo("7");
        assertThat(claims.getStringClaim("sid")).isEqualTo("sid-1");
        assertThat(claims.getExpirationTime().toInstant()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(tokens.accessTokenExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(tokens.refreshTokenExpiresAt()).isEqualTo(LOGIN_EXPIRES_AT);
    }

    @Test
    void 갱신_토큰은_접근_토큰으로_쓸_수_없는_종류이고_매번_다르다() throws Exception {
        String first = issuer.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT).refreshToken();
        String second = issuer.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT).refreshToken();

        assertThat(SignedJWT.parse(first).getJWTClaimsSet().getStringClaim("typ")).isEqualTo("REFRESH");
        assertThat(issuer.hash(first)).isNotEqualTo(issuer.hash(second));
        assertThat(issuer.verifyRefreshToken(first)).isEqualTo(new RefreshClaims(7L, "sid-1", LOGIN_EXPIRES_AT));
    }

    @Test
    void 기한이_된_갱신_토큰은_거절한다() {
        String token = issuer.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT).refreshToken();

        assertThat(issuerAt(LOGIN_EXPIRES_AT.minusSeconds(1)).verifyRefreshToken(token)).isNotNull();
        assertInvalid(issuerAt(LOGIN_EXPIRES_AT), token);
    }

    @Test
    void 접근_토큰으로는_갱신할_수_없다() {
        assertInvalid(issuer, issuer.issue(7L, "sid-1", NOW, LOGIN_EXPIRES_AT).accessToken());
    }

    @Test
    void 다른_키로_서명했거나_다른_서비스가_만든_토큰은_거절한다() throws Exception {
        assertInvalid(issuer, signed(otherKeys, "baroborrow-admin", "7", "sid-1", LOGIN_EXPIRES_AT));
        assertInvalid(issuer, signed(adminKeys, "baroborrow-user", "7", "sid-1", LOGIN_EXPIRES_AT));
    }

    @Test
    void 운영자_번호나_로그인_번호나_기한이_없으면_거절한다() throws Exception {
        assertInvalid(issuer, signed(adminKeys, "baroborrow-admin", null, "sid-1", LOGIN_EXPIRES_AT));
        assertInvalid(issuer, signed(adminKeys, "baroborrow-admin", "not-number", "sid-1", LOGIN_EXPIRES_AT));
        assertInvalid(issuer, signed(adminKeys, "baroborrow-admin", "7", null, LOGIN_EXPIRES_AT));
        assertInvalid(issuer, signed(adminKeys, "baroborrow-admin", "7", "sid-1", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain-text", "a.b.c", "eyJhbGciOiJub25lIn0.e30."})
    void JWT가_아니거나_서명이_없으면_거절한다(String token) {
        assertInvalid(issuer, token);
    }

    private static AdminTokenIssuer issuerAt(Instant now) {
        return new AdminTokenIssuer((RSAPrivateKey) adminKeys.getPrivate(), Clock.fixed(now, ZoneOffset.UTC));
    }

    private static void assertInvalid(AdminTokenIssuer issuer, String token) {
        assertThatThrownBy(() -> issuer.verifyRefreshToken(token))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.REFRESH_TOKEN_INVALID));
    }

    private static String signed(KeyPair keys, String iss, String sub, String sid, Instant exp) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
            .issuer(iss).subject(sub).claim("typ", "REFRESH").claim("sid", sid)
            .expirationTime(exp == null ? null : Date.from(exp)).build());
        jwt.sign(new RSASSASigner(keys.getPrivate()));
        return jwt.serialize();
    }
}
