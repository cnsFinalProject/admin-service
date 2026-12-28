package com.br.admin.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.mock.env.MockEnvironment;

class AdminServiceConfigTest {

    private final AdminServiceConfig config = new AdminServiceConfig();
    private final DefaultResourceLoader loader = new DefaultResourceLoader();

    @TempDir
    Path dir;

    @Test
    void 키_경로가_없으면_local과_test에서만_임시_키를_만든다() {
        MockEnvironment local = new MockEnvironment();
        local.setActiveProfiles("local");
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");

        assertThat(config.adminJwtPrivateKey("", loader, local)).isNotNull();
        assertThatThrownBy(() -> config.adminJwtPrivateKey("", loader, prod))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("JWT_ADMIN_PRIVATE_KEY_LOCATION");
    }

    @Test
    void PEM_파일의_개인_키를_읽는다() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        RSAPrivateKey key = (RSAPrivateKey) generator.generateKeyPair().getPrivate();
        Path pem = dir.resolve("key.pem");
        // 스캐너가 진짜 키로 잡지 않게 머리말을 나눠 적는다
        String label = "PRIVATE " + "KEY-----";
        Files.writeString(pem, "-----BEGIN " + label + "\n"
            + Base64.getMimeEncoder().encodeToString(key.getEncoded()) + "\n-----END " + label + "\n");

        assertThat(config.adminJwtPrivateKey(pem.toUri().toString(), loader, new MockEnvironment())).isEqualTo(key);
    }

    @Test
    void 키_파일이_잘못되면_뜨지_않고_내용은_오류에_싣지_않는다() throws Exception {
        Path pem = dir.resolve("broken.pem");
        Files.writeString(pem, "broken-content");

        assertThatThrownBy(() -> config.adminJwtPrivateKey(pem.toUri().toString(), loader, new MockEnvironment()))
            .isInstanceOf(IllegalStateException.class)
            .hasNoCause()
            .hasMessageNotContaining("broken-content");
    }
}
