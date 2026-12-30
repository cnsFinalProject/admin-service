package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.br.admin.dto.AdminLoginRequest;
import com.br.admin.entity.OperatorRole;
import com.br.admin.service.AdminAuthService;
import com.br.admin.service.AdminErrorCode;
import com.br.admin.service.SeedService;
import com.br.common.error.BusinessException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/** local 프로필로 띄운다. 이 PC의 infrastructure/local/.env 값이 섞이지 않게 쓰는 값은 모두 여기서 준다. */
@ActiveProfiles("local")
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
    "SEED_OPERATOR_PASSWORD=" + OperatorSeedIntegrationTest.PASSWORD,
    "JWT_ADMIN_PRIVATE_KEY_LOCATION=",
    "VALKEY_PASSWORD="
})
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("로컬 운영자 시드")
class OperatorSeedIntegrationTest {

    static final String PASSWORD = "it-only-password-1";

    @Autowired
    private SeedService seed;
    @Autowired
    private AdminAuthService auth;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;

    @BeforeEach
    void 비우고_다시_넣는다() {
        jdbc.update("DELETE FROM tb_optr_m");
        seed.run(null);
    }

    @ParameterizedTest
    @CsvSource({"seed-admin, ADMIN", "seed-risk, RISK_MANAGER", "seed-viewer, VIEWER"})
    void 세_역할은_로그인된다(String loginId, OperatorRole role) {
        assertThat(auth.login(new AdminLoginRequest(loginId, PASSWORD)).operator().role()).isEqualTo(role);
    }

    @ParameterizedTest
    @CsvSource({"seed-pending, PENDING", "seed-disabled, DISABLED"})
    void 승인_대기와_사용_중지는_비밀번호가_맞아도_로그인되지_않는다(String loginId, String status) {
        Map<String, Object> row = jdbc.queryForMap("SELECT stts_cd, pswd_hash FROM tb_optr_m WHERE lgn_id = ?", loginId);
        assertThat(row.get("stts_cd")).isEqualTo(status);
        assertThat(encoder.matches(PASSWORD, (String) row.get("pswd_hash"))).isTrue();

        assertThatThrownBy(() -> auth.login(new AdminLoginRequest(loginId, PASSWORD)))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.ADMIN_LOGIN_FAILED));
    }

    @Test
    void 다시_켜면_없는_계정만_넣고_있는_계정은_고치지_않는다() {
        jdbc.update("DELETE FROM tb_optr_m WHERE lgn_id = 'seed-viewer'");
        jdbc.update("""
            UPDATE tb_optr_m SET pswd_hash = 'changed', optr_nm = '바꾼 이름', role_cd = 'VIEWER', stts_cd = 'DISABLED'
            WHERE lgn_id = 'seed-admin'
            """);
        List<Map<String, Object>> before = rowsExceptViewer();

        seed.run(null);
        seed.run(null);

        assertThat(rowsExceptViewer()).hasSize(4).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tb_optr_m WHERE lgn_id = 'seed-viewer'", Integer.class)).isOne();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 73})
    void 비밀번호가_비거나_너무_길면_멈추지_않고_넣지_않는다(int length) {
        jdbc.update("DELETE FROM tb_optr_m");

        new SeedService(jdbc, encoder, new MockEnvironment().withProperty("SEED_OPERATOR_PASSWORD", "a".repeat(length))).run(null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tb_optr_m", Integer.class)).isZero();
    }

    @Test
    void 비밀번호가_딱_72바이트면_다섯_계정을_넣고_로그인된다() {
        jdbc.update("DELETE FROM tb_optr_m");
        String password = "a".repeat(72);

        new SeedService(jdbc, encoder, new MockEnvironment().withProperty("SEED_OPERATOR_PASSWORD", password)).run(null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tb_optr_m", Integer.class)).isEqualTo(5);
        assertThat(auth.login(new AdminLoginRequest("seed-admin", password)).operator().role()).isEqualTo(OperatorRole.ADMIN);
    }

    @Test
    void 비밀번호에_풀_수_없는_변수가_있으면_멈추지_않고_넣지_않으며_값은_로그에_남지_않는다(CapturedOutput output) {
        jdbc.update("DELETE FROM tb_optr_m");

        new SeedService(jdbc, encoder,
            new MockEnvironment().withProperty("SEED_OPERATOR_PASSWORD", "leakprobe1${LEAKPROBE2}")).run(null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tb_optr_m", Integer.class)).isZero();
        assertThat(output).contains("운영자 시드를 넣지 않았다").doesNotContain("leakprobe1", "LEAKPROBE2");
    }

    @Test
    void 비밀번호와_해시는_로그에_남지_않는다(CapturedOutput output) {
        jdbc.update("DELETE FROM tb_optr_m");

        seed.run(null);

        assertThat(output).contains("없던 5명을 넣었다").doesNotContain(PASSWORD, "$2a$");
    }

    private List<Map<String, Object>> rowsExceptViewer() {
        return jdbc.queryForList("SELECT * FROM tb_optr_m WHERE lgn_id <> 'seed-viewer' ORDER BY sn");
    }
}
