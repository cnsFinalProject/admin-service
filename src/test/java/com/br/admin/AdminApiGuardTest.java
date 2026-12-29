package com.br.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.admin.config.AdminAuthInterceptor;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

/** 새 관리자 API를 더할 때 권한 확인이 빠지면 실패한다(NFR-08). */
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DisplayName("모든 관리자 API의 권한 확인")
class AdminApiGuardTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mapping;

    @Test
    void 로그인과_재발급_말고_이_서비스의_모든_API가_권한을_확인한다() throws Exception {
        Set<String> open = new TreeSet<>();
        Set<String> guarded = new TreeSet<>();
        for (var api : mapping.getHandlerMethods().entrySet()) {
            if (!api.getValue().getBeanType().getName().startsWith("com.br.")) {
                continue;
            }
            RequestMappingInfo info = api.getKey();
            // 메서드를 적지 않으면 모든 메서드로 열려 아래 반복에서 빠진다
            assertThat(info.getMethodsCondition().getMethods())
                .as("HTTP 메서드를 적지 않은 API: %s", api.getValue()).isNotEmpty();
            for (String pattern : info.getPatternValues()) {
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    (isGuarded(method, pattern) ? guarded : open).add(method + " " + pattern);
                }
            }
        }

        assertThat(guarded).contains("POST /api/v1/admin/auth/logout");
        assertThat(open).containsExactly("POST /api/v1/admin/auth/login", "POST /api/v1/admin/auth/token/refresh");
    }

    private boolean isGuarded(RequestMethod method, String pattern) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method.name(), pattern.replaceAll("\\{[^}]+}", "1"));
        ServletRequestPathUtils.parseAndCache(request);
        HandlerExecutionChain chain = mapping.getHandler(request);
        return chain != null && chain.getInterceptorList().stream().anyMatch(AdminAuthInterceptor.class::isInstance);
    }
}
