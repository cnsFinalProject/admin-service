package com.br.admin.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 관리자 API는 모두 로그인을 확인한다. 토큰 없이 부르는 로그인과 토큰 재발급만 뺀다(명세 「공개 API」). */
@Configuration
@RequiredArgsConstructor
public class AdminWebConfig implements WebMvcConfigurer {

    private final AdminAuthInterceptor adminAuthInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuthInterceptor)
            .addPathPatterns("/api/v1/admin/**")
            .excludePathPatterns("/api/v1/admin/auth/login", "/api/v1/admin/auth/token/refresh");
    }
}
