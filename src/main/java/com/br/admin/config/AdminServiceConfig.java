package com.br.admin.config;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Slf4j
@Configuration
public class AdminServiceConfig {

    @Bean
    public Clock utcClock() {
        return Clock.systemUTC();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 관리자 토큰 서명용 개인 키(PKCS#8 PEM). 회원 토큰의 키와 다른 키다.
     * 없으면 뜨지 않는다. local, test 프로필에서만 임시 키를 만든다(user-service와 같은 방식).
     */
    @Bean
    public RSAPrivateKey adminJwtPrivateKey(
        @Value("${JWT_ADMIN_PRIVATE_KEY_LOCATION:}") String location,
        ResourceLoader resourceLoader,
        Environment environment
    ) {
        if (location.isBlank()) {
            if (!environment.acceptsProfiles(Profiles.of("local", "test"))) {
                throw new IllegalStateException("JWT_ADMIN_PRIVATE_KEY_LOCATION이 없습니다. local, test 말고는 관리자 개인 키 경로가 꼭 있어야 합니다.");
            }
            log.warn("JWT_ADMIN_PRIVATE_KEY_LOCATION이 없어 임시 관리자 키를 만듭니다. gateway를 거치는 요청은 401이 됩니다.");
            return temporaryKey();
        }
        try {
            String pem = resourceLoader.getResource(location).getContentAsString(StandardCharsets.UTF_8);
            String base64 = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
            return (RSAPrivateKey) KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (Exception e) {
            // 원인 예외의 문구에 키 내용이 섞일 수 있어 종류만 남긴다
            throw new IllegalStateException(
                "관리자 JWT 개인 키를 읽지 못했습니다: " + location + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static RSAPrivateKey temporaryKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return (RSAPrivateKey) generator.generateKeyPair().getPrivate();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("임시 관리자 키를 만들지 못했습니다.", e);
        }
    }
}
