package com.br.admin.service;

import com.br.common.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** admin-service 전용 오류 코드(API 명세 오류 코드 탭). 공통 코드는 CommonErrorCode를 쓴다. */
public enum AdminErrorCode implements ErrorCode {

    /** 없는 아이디, 틀린 비밀번호, 승인 대기, 거절, 사용 중지. 어느 경우인지 알리지 않는다. */
    ADMIN_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "아이디나 비밀번호가 맞지 않아요."),
    /** 갱신 토큰 만료, 폐기, 재사용 */
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "로그인 시간이 끝났어요. 다시 로그인해 주세요."),
    /** 활동 기록을 남기지 못해 조회 결과를 주지 않거나 실행하지 않음 */
    AUDIT_LOG_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "활동 기록을 남기지 못해 요청을 처리하지 않았어요. 잠시 뒤에 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    AdminErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String message() {
        return message;
    }
}
