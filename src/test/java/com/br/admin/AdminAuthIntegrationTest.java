package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 실제 MariaDB와 Valkey로 로그인부터 로그아웃까지 본다. gateway가 붙이는 헤더는 접근 토큰에서 꺼내 흉내 낸다. */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("관리자 로그인 흐름(API-ADM-01, 09, 10)")
class AdminAuthIntegrationTest {

    private static final String PASSWORD = "it-only-password-1";
    private static final String LOGIN = "/api/v1/admin/auth/login";
    private static final String REFRESH = "/api/v1/admin/auth/token/refresh";
    private static final String LOGOUT = "/api/v1/admin/auth/logout";
    /** 아직 관리자 조회 API가 없어, 로그인 확인을 지나면 404가 나는 주소로 통과했는지 본다. */
    private static final String ANY_ADMIN_API = "/api/v1/admin/no-such-api";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;

    @BeforeEach
    void 운영자를_넣는다() {
        jdbc.update("DELETE FROM tb_optr_m");
        for (String role : new String[] {"ADMIN", "RISK_MANAGER", "VIEWER"}) {
            insertOperator("it-" + role.toLowerCase(), role, "ACTIVE");
        }
        insertOperator("it-pending", "VIEWER", "PENDING");
        insertOperator("it-disabled", "ADMIN", "DISABLED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "RISK_MANAGER", "VIEWER"})
    void 세_역할_모두_로그인하고_이름과_역할을_받는다(String role) throws Exception {
        MockHttpServletResponse response = login("it-" + role.toLowerCase(), PASSWORD);

        assertThat(response.getStatus()).isEqualTo(200);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Map<String, Object>>read(body, "$")).containsOnlyKeys("tokens", "operator");
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.operator"))
            .isEqualTo(Map.of("name", "시험운영자", "role", role));
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.tokens")).containsOnlyKeys(
            "accessToken", "accessTokenExpiresAt", "refreshToken", "refreshTokenExpiresAt");
        assertThat(JsonPath.<String>read(body, "$.tokens.refreshTokenExpiresAt")).endsWith("Z");
        assertThat(callWith(read(response, "accessToken"), get(ANY_ADMIN_API)).getStatus()).isEqualTo(404);
    }

    @ParameterizedTest
    @CsvSource({
        "it-nobody, it-only-password-1",
        "it-admin, wrong-password",
        "it-pending, it-only-password-1",
        "it-disabled, it-only-password-1"
    })
    void 로그인하지_못하는_까닭은_응답으로_구분할_수_없다(String loginId, String password) throws Exception {
        MockHttpServletResponse response = login(loginId, password);

        assertThat(response.getStatus()).isEqualTo(401);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(body, "$.code")).isEqualTo("ADMIN_LOGIN_FAILED");
        assertThat(JsonPath.<String>read(body, "$.message")).isEqualTo("아이디나 비밀번호가 맞지 않아요.");
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.details")).isEmpty();
    }

    @Test
    void 아이디나_비밀번호가_비면_400이다() throws Exception {
        assertThat(login("", PASSWORD).getStatus()).isEqualTo(400);
        assertThat(login("it-admin", " ").getStatus()).isEqualTo(400);
        assertThat(refresh("").getStatus()).isEqualTo(400);
    }

    @Test
    void 재발급하면_새_토큰으로_이어_쓰고_기한은_그대로다() throws Exception {
        MockHttpServletResponse login = login("it-admin", PASSWORD);

        MockHttpServletResponse renewed = refresh(read(login, "refreshToken"));

        assertThat(renewed.getStatus()).isEqualTo(200);
        assertThat(read(renewed, "refreshToken")).isNotEqualTo(read(login, "refreshToken"));
        assertThat(read(renewed, "refreshTokenExpiresAt")).isEqualTo(read(login, "refreshTokenExpiresAt"));
        assertThat(callWith(read(renewed, "accessToken"), get(ANY_ADMIN_API)).getStatus()).isEqualTo(404);
        assertThat(refresh(read(renewed, "refreshToken")).getStatus()).isEqualTo(200);
    }

    @Test
    void 이미_쓴_갱신_토큰이_다시_오면_그_로그인만_끝난다() throws Exception {
        MockHttpServletResponse stolen = login("it-admin", PASSWORD);
        MockHttpServletResponse other = login("it-admin", PASSWORD);
        MockHttpServletResponse renewed = refresh(read(stolen, "refreshToken"));

        assertCode(refresh(read(stolen, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");

        assertCode(refresh(read(renewed, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");
        assertCode(callWith(read(renewed, "accessToken"), get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");
        assertThat(callWith(read(other, "accessToken"), get(ANY_ADMIN_API)).getStatus()).isEqualTo(404);
    }

    @Test
    void 로그아웃하면_접근_토큰과_갱신_토큰을_모두_거절하고_또_로그아웃해도_401이다() throws Exception {
        MockHttpServletResponse login = login("it-viewer", PASSWORD);
        String accessToken = read(login, "accessToken");

        MockHttpServletResponse logout = callWith(accessToken, post(LOGOUT));

        assertThat(logout.getStatus()).isEqualTo(204);
        assertThat(logout.getContentAsString()).isEmpty();
        assertCode(callWith(accessToken, get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");
        assertCode(callWith(accessToken, post(LOGOUT)), 401, "UNAUTHENTICATED");
        assertCode(refresh(read(login, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");
    }

    @Test
    void 로그인한_뒤_사용_중지된_계정은_요청과_재발급이_모두_거절된다() throws Exception {
        MockHttpServletResponse login = login("it-admin", PASSWORD);

        changeStatus("it-admin", "DISABLED");

        assertCode(callWith(read(login, "accessToken"), get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");
        assertCode(refresh(read(login, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");
    }

    @Test
    void 중지된_동안_이미_쓴_갱신_토큰이_오면_다시_ACTIVE가_되어도_그_로그인은_끝나_있다() throws Exception {
        MockHttpServletResponse login = login("it-admin", PASSWORD);
        MockHttpServletResponse renewed = refresh(read(login, "refreshToken"));
        changeStatus("it-admin", "DISABLED");

        assertCode(refresh(read(login, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");

        changeStatus("it-admin", "ACTIVE");
        assertCode(refresh(read(renewed, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");
        assertCode(callWith(read(renewed, "accessToken"), get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");
    }

    @Test
    void 중지된_동안_관리자_API를_부르면_다시_ACTIVE가_되어도_그_로그인만_끝나_있다() throws Exception {
        MockHttpServletResponse login = login("it-admin", PASSWORD);
        MockHttpServletResponse otherOperator = login("it-viewer", PASSWORD);
        changeStatus("it-admin", "DISABLED");

        assertCode(callWith(read(login, "accessToken"), get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");

        changeStatus("it-admin", "ACTIVE");
        assertCode(callWith(read(login, "accessToken"), get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");
        assertCode(refresh(read(login, "refreshToken")), 401, "REFRESH_TOKEN_INVALID");
        assertThat(callWith(read(otherOperator, "accessToken"), get(ANY_ADMIN_API)).getStatus()).isEqualTo(404);
    }

    @Test
    void 헤더가_없으면_로그인과_재발급_말고는_모두_401이다() throws Exception {
        assertCode(send(post(LOGOUT)), 401, "UNAUTHENTICATED");
        assertCode(send(get(ANY_ADMIN_API)), 401, "UNAUTHENTICATED");
    }

    @Test
    void 비밀번호와_토큰은_로그에_남지_않는다(CapturedOutput output) throws Exception {
        MockHttpServletResponse login = login("it-admin", PASSWORD);
        login("it-admin", "wrong-password");
        MockHttpServletResponse renewed = refresh(read(login, "refreshToken"));
        refresh(read(login, "refreshToken"));
        callWith(read(renewed, "accessToken"), post(LOGOUT));

        // 로그를 잡고 있는지 먼저 확인한다
        assertThat(output).contains("ADMIN_LOGIN_FAILED").contains("이미 쓴 관리자 갱신 토큰");
        assertThat(output).doesNotContain(PASSWORD, "wrong-password",
            read(login, "accessToken"), read(login, "refreshToken"),
            read(renewed, "accessToken"), read(renewed, "refreshToken"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        LOGIN + "|{\"loginId\":\"it-admin\",\"password\":leakprobe1}",
        LOGIN + "|\"leakprobe1\"",
        REFRESH + "|{\"refreshToken\":leakprobe1.a.b}",
        REFRESH + "|\"leakprobe1\""
    })
    void 깨진_JSON이면_400이고_보낸_값은_로그와_응답에_남지_않는다(String path, String body, CapturedOutput output) throws Exception {
        MockHttpServletResponse response = send(json(post(path), body));

        assertCode(response, 400, "VALIDATION_FAILED");
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("leakprobe1");
        assertThat(output).contains("요청 본문을 읽지 못함").doesNotContain("leakprobe1");
    }

    private void insertOperator(String loginId, String role, String status) {
        jdbc.update("""
            INSERT INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES (?, ?, '시험운영자', ?, ?, IF(? = 'PENDING', NULL, CURRENT_TIMESTAMP(3)))
            """, loginId, encoder.encode(PASSWORD), role, status, status);
    }

    private void changeStatus(String loginId, String status) {
        jdbc.update("UPDATE tb_optr_m SET stts_cd = ? WHERE lgn_id = ?", status, loginId);
    }

    private MockHttpServletResponse login(String loginId, String password) throws Exception {
        return send(json(post(LOGIN), """
            {"loginId": "%s", "password": "%s"}""".formatted(loginId, password)));
    }

    private MockHttpServletResponse refresh(String refreshToken) throws Exception {
        return send(json(post(REFRESH), """
            {"refreshToken": "%s"}""".formatted(refreshToken)));
    }

    private MockHttpServletResponse callWith(String accessToken, MockHttpServletRequestBuilder request) throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(accessToken).getJWTClaimsSet();
        return send(request
            .header("X-User-Id", claims.getSubject())
            .header("X-User-Role", claims.getStringClaim("typ"))
            .header("X-Session-Id", claims.getStringClaim("sid")));
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String read(MockHttpServletResponse response, String tokenField) throws Exception {
        return JsonPath.read(response.getContentAsString(StandardCharsets.UTF_8), "$.tokens." + tokenField);
    }

    private static void assertCode(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.getContentAsString(StandardCharsets.UTF_8), "$.code")).isEqualTo(code);
    }
}
