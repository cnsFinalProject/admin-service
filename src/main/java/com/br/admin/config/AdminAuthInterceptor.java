package com.br.admin.config;

import com.br.admin.entity.OperatorRole;
import com.br.admin.service.AdminAuthService;
import com.br.common.auth.UserRole;
import com.br.common.error.BusinessException;
import com.br.common.error.CommonErrorCode;
import com.br.common.web.GatewayHeaders;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 관리자 API마다 관리자 토큰인지, 로그인이 살아 있는지, 역할이 맞는지 확인한다(F-ADM-01 「gateway의 검증과 별개로」).
 * 토큰 서명은 gateway가 확인하고 여기서는 gateway가 붙인 헤더를 본다.
 */
@Component
@RequiredArgsConstructor
public class AdminAuthInterceptor implements HandlerInterceptor {

    /** 로그인 확인을 시작한 때(System.nanoTime). 응답까지 걸리는 시간을 스스로 제한하는 API가 @RequestAttribute로 받는다. */
    public static final String RECEIVED_AT = "com.br.admin.receivedAt";

    private final AdminAuthService adminAuthService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(RECEIVED_AT, System.nanoTime());
        String userId = request.getHeader(GatewayHeaders.USER_ID);
        String userRole = request.getHeader(GatewayHeaders.USER_ROLE);
        String sessionId = request.getHeader(GatewayHeaders.SESSION_ID);
        if (isBlank(userId) || isBlank(userRole) || isBlank(sessionId)) {
            throw new BusinessException(CommonErrorCode.UNAUTHENTICATED);
        }
        if (!UserRole.ADMIN.name().equals(userRole)) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
        OperatorRole role = adminAuthService.authenticate(parseId(userId), sessionId);

        if (handler instanceof HandlerMethod method) {
            AllowedRoles allowed = method.getMethodAnnotation(AllowedRoles.class);
            if (allowed != null && !List.of(allowed.value()).contains(role)) {
                throw new BusinessException(CommonErrorCode.FORBIDDEN);
            }
        }
        return true;
    }

    private static long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new BusinessException(CommonErrorCode.UNAUTHENTICATED);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
