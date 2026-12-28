package com.br.admin.service;

import com.br.admin.dto.TokenPair;
import com.br.common.error.BusinessException;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 관리자 토큰을 admin 개인 키로 서명한다(RS256). gateway는 iss로 admin 공개 키를 골라 확인하고 typ이 ADMIN일 때만 통과시킨다.
 * 갱신 토큰은 typ이 REFRESH라 접근 토큰으로 쓸 수 없다.
 */
@Component
public class AdminTokenIssuer {

    public static final String ISSUER = "baroborrow-admin";
    static final Duration ACCESS_TTL = Duration.ofMinutes(15);

    private final RSAPrivateKey privateKey;
    private final RSAPublicKey publicKey;
    private final Clock clock;

    public AdminTokenIssuer(RSAPrivateKey adminJwtPrivateKey, Clock clock) {
        if (!(adminJwtPrivateKey instanceof RSAPrivateCrtKey crtKey)) {
            throw new IllegalStateException("관리자 JWT 개인 키에서 공개 키를 만들 수 없습니다.");
        }
        try {
            this.publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new RSAPublicKeySpec(crtKey.getModulus(), crtKey.getPublicExponent()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("관리자 JWT 공개 키를 만들지 못했습니다.", e);
        }
        this.privateKey = adminJwtPrivateKey;
        this.clock = clock;
    }

    /** @param refreshExpiresAt 로그인한 때부터 8시간. 갱신할 때도 처음 값을 그대로 넘긴다. JWT에 맞춰 초 단위여야 한다. */
    public TokenPair issue(long operatorId, String sessionId, Instant issuedAt, Instant refreshExpiresAt) {
        Instant accessExpiresAt = issuedAt.plus(ACCESS_TTL);
        String accessToken = sign(claims(operatorId, sessionId, "ADMIN", issuedAt, accessExpiresAt).build());
        String refreshToken = sign(claims(operatorId, sessionId, "REFRESH", issuedAt, refreshExpiresAt)
            .jwtID(UUID.randomUUID().toString())
            .build());
        return new TokenPair(accessToken, accessExpiresAt, refreshToken, refreshExpiresAt);
    }

    /** 서명, 만든 곳, 종류, 기한을 확인한다. 하나라도 틀리면 REFRESH_TOKEN_INVALID. 이미 썼는지는 Valkey에서 본다. */
    public RefreshClaims verifyRefreshToken(String refreshToken) {
        try {
            SignedJWT jwt = SignedJWT.parse(refreshToken);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(new RSASSAVerifier(publicKey))) {
                throw new BusinessException(AdminErrorCode.REFRESH_TOKEN_INVALID);
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            String sessionId = claims.getStringClaim("sid");
            Date expiresAt = claims.getExpirationTime();
            if (!ISSUER.equals(claims.getIssuer()) || !"REFRESH".equals(claims.getStringClaim("typ"))
                || sessionId == null || sessionId.isBlank()
                || expiresAt == null || !expiresAt.toInstant().isAfter(clock.instant())) {
                throw new BusinessException(AdminErrorCode.REFRESH_TOKEN_INVALID);
            }
            return new RefreshClaims(Long.parseLong(claims.getSubject()), sessionId, expiresAt.toInstant());
        } catch (ParseException | JOSEException | IllegalArgumentException e) {
            throw new BusinessException(AdminErrorCode.REFRESH_TOKEN_INVALID);
        }
    }

    /** Valkey에는 갱신 토큰 원문 대신 이 해시(SHA-256)를 둔다. */
    public String hash(String refreshToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없습니다.", e);
        }
    }

    private static JWTClaimsSet.Builder claims(
        long operatorId, String sessionId, String type, Instant issuedAt, Instant expiresAt
    ) {
        return new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .subject(String.valueOf(operatorId))
            .claim("typ", type)
            .claim("sid", sessionId)
            .issueTime(Date.from(issuedAt))
            .expirationTime(Date.from(expiresAt));
    }

    private String sign(JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(privateKey));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("관리자 JWT 서명에 실패했습니다.", e);
        }
    }

    public record RefreshClaims(long operatorId, String sessionId, Instant expiresAt) {
    }
}
