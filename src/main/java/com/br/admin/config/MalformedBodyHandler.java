package com.br.admin.config;

import com.br.common.error.ErrorResponse;
import com.br.common.error.GlobalExceptionHandler;
import feign.codec.DecodeException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 깨진 JSON의 파서 문구에는 보낸 값(비밀번호, 갱신 토큰)이 들어 있을 수 있고, common의 처리기는 그 문구를 로그에 남긴다.
 * 그래서 문구만 바꿔 넘긴다. 응답(400 VALIDATION_FAILED)은 common이 만드는 그대로다.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class MalformedBodyHandler {

    private final GlobalExceptionHandler globalExceptionHandler;

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handle(HttpMessageNotReadableException e) {
        return globalExceptionHandler.handleMalformed(
            new HttpMessageNotReadableException("요청 본문을 읽지 못함", e.getHttpInputMessage()));
    }

    /** 다른 서비스의 답을 읽지 못한 것도 원인이 같은 예외라, 위에서 잡혀 운영자의 입력 오류(400)로 나가지 않게 common에 넘긴다. */
    @ExceptionHandler(DecodeException.class)
    public ResponseEntity<ErrorResponse> handle(DecodeException e) {
        return globalExceptionHandler.handleUpstreamBody(e);
    }
}
