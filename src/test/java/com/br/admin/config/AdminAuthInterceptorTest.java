package com.br.admin.config;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.br.admin.entity.OperatorRole;
import com.br.admin.service.AdminAuthService;
import com.br.common.error.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@DisplayName("관리자 API 권한 확인")
class AdminAuthInterceptorTest {

    private final AdminAuthService service = mock(AdminAuthService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
        .setControllerAdvice(new GlobalExceptionHandler())
        .addInterceptors(new AdminAuthInterceptor(service))
        .build();

    @ParameterizedTest
    @EnumSource(OperatorRole.class)
    void 조회는_세_역할_모두_되고_ADMIN만_되는_API는_나머지가_403이다(OperatorRole role) throws Exception {
        when(service.authenticate(7L, "sid-1")).thenReturn(role);

        mvc.perform(withHeaders(get("/read"), "7", "ADMIN", "sid-1")).andExpect(status().isOk());
        mvc.perform(withHeaders(post("/admin-only"), "7", "ADMIN", "sid-1"))
            .andExpect(status().is(role == OperatorRole.ADMIN ? 200 : 403));
    }

    @Test
    void 회원_토큰이면_403이고_로그인을_찾아보지_않는다() throws Exception {
        mvc.perform(withHeaders(get("/read"), "7", "USER", "sid-1"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verify(service, never()).authenticate(anyLong(), anyString());
    }

    @ParameterizedTest
    @CsvSource(value = {"null,ADMIN,sid-1", "7,null,sid-1", "7,ADMIN,null", "abc,ADMIN,sid-1"}, nullValues = "null")
    void 헤더가_빠지거나_번호가_아니면_401이다(String userId, String role, String sid) throws Exception {
        mvc.perform(withHeaders(get("/read"), userId, role, sid))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private static MockHttpServletRequestBuilder withHeaders(
        MockHttpServletRequestBuilder request, String userId, String role, String sid
    ) {
        if (userId != null) {
            request.header("X-User-Id", userId);
        }
        if (role != null) {
            request.header("X-User-Role", role);
        }
        if (sid != null) {
            request.header("X-Session-Id", sid);
        }
        return request;
    }

    @RestController
    static class ProbeController {

        @GetMapping("/read")
        void read() {
        }

        @AllowedRoles(OperatorRole.ADMIN)
        @PostMapping("/admin-only")
        void adminOnly() {
        }
    }
}
