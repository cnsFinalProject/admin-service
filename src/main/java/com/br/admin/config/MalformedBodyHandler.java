package com.br.admin.config;

import com.br.common.error.ErrorResponse;
import com.br.common.error.GlobalExceptionHandler;
import feign.codec.DecodeException;
import lombok.RequiredArgsConstructor;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 읽을 수 없는 요청을 값이 로그에 남지 않게 400으로 답한다.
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

    /**
     * 주소나 폼의 값을 Tomcat이 풀지 못함(예: q=%FF). common에는 처리기가 없어 500이 되고, 예외 문구에 든 값이 로그에 남는다.
     */
    @ExceptionHandler(InvalidParameterException.class)
    public ResponseEntity<ErrorResponse> handle(InvalidParameterException e) {
        return globalExceptionHandler.handleMalformed(new IllegalArgumentException("요청 값의 글자를 읽지 못함"));
    }

    /** 숫자 자리에 글자가 오면(예: 회원번호) 예외 문구에 그 값이 들어 있어 어느 칸인지만 남긴다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handle(MethodArgumentTypeMismatchException e) {
        return globalExceptionHandler.handleMalformed(new IllegalArgumentException("값의 형식이 맞지 않음: " + e.getName()));
    }

    /** 다른 서비스의 답을 읽지 못한 것도 원인이 같은 예외라, 위에서 잡혀 운영자의 입력 오류(400)로 나가지 않게 common에 넘긴다. */
    @ExceptionHandler(DecodeException.class)
    public ResponseEntity<ErrorResponse> handle(DecodeException e) {
        return globalExceptionHandler.handleUpstreamBody(e);
    }
}
