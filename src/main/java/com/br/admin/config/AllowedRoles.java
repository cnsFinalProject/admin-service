package com.br.admin.config;

import com.br.admin.entity.OperatorRole;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 정해진 역할만 부를 수 있는 관리자 API에 붙인다. 없으면 로그인한 운영자 모두 부를 수 있다. 아니면 403 FORBIDDEN. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AllowedRoles {

    OperatorRole[] value();
}
