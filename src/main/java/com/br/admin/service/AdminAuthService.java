package com.br.admin.service;

import com.br.admin.dto.AdminLoginRequest;
import com.br.admin.dto.AdminLoginResponse;
import com.br.admin.dto.AdminTokenRefreshRequest;
import com.br.admin.dto.AdminTokenRefreshResponse;
import com.br.admin.dto.OperatorResponse;
import com.br.admin.dto.TokenPair;
import com.br.admin.entity.Operator;
import com.br.admin.entity.OperatorRole;
import com.br.admin.repository.OperatorRepository;
import com.br.admin.repository.OperatorSessionRepository;
import com.br.admin.repository.OperatorSessionRepository.RotateResult;
import com.br.admin.service.AdminTokenIssuer.RefreshClaims;
import com.br.common.error.BusinessException;
import com.br.common.error.CommonErrorCode;
import com.br.common.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 관리자 로그인, 토큰 재발급, 로그아웃과 요청마다 하는 로그인 확인(F-ADM-01).
 * 로그인 상태를 Valkey에서 확인하지 못하면 통과시키지 않고 503으로 답한다.
 * 요청 수 제한은 gateway가 한다(로그인과 재발급을 합쳐 IP당 1분에 10번, 가안).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuthService {

    /** 로그인한 때부터 다시 로그인해야 할 때까지. 갱신해도 늘어나지 않는다. */
    static final Duration LOGIN_TTL = Duration.ofHours(8);

    /** BCrypt가 받는 가장 긴 비밀번호(UTF-8 바이트) */
    private static final int BCRYPT_MAX_BYTES = 72;

    /** 없는 아이디도 비밀번호 확인과 같은 시간이 걸리게 대 보는 해시. 어떤 계정의 것도 아니다. */
    private static final String DUMMY_HASH = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final OperatorRepository operatorRepository;
    private final OperatorSessionRepository sessionRepository;
    private final AdminTokenIssuer tokenIssuer;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    /** API-ADM-01 */
    public AdminLoginResponse login(AdminLoginRequest request) {
        Operator operator = operatorRepository.findByLoginId(request.loginId().strip()).orElse(null);
        boolean passwordMatches = matches(request.password(), operator == null ? DUMMY_HASH : operator.getPasswordHash());
        if (operator == null || !passwordMatches || !operator.isActive()) {
            throw new BusinessException(AdminErrorCode.ADMIN_LOGIN_FAILED);
        }

        // JWT의 시각은 초 단위라, 응답의 기한과 토큰의 기한이 갱신 뒤에도 같도록 처음부터 초로 맞춘다
        Instant now = now();
        Instant loginExpiresAt = now.plus(LOGIN_TTL);
        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenIssuer.issue(operator.getId(), sessionId, now, loginExpiresAt);
        inValkey(() -> {
            sessionRepository.save(sessionId, operator.getId(), tokenIssuer.hash(tokens.refreshToken()), loginExpiresAt);
            return null;
        });
        return new AdminLoginResponse(tokens, new OperatorResponse(operator.getName(), operator.getRole()));
    }

    /** API-ADM-09 */
    public AdminTokenRefreshResponse refresh(AdminTokenRefreshRequest request) {
        RefreshClaims used = tokenIssuer.verifyRefreshToken(request.refreshToken());
        findActive(used.operatorId(), used.sessionId(), AdminErrorCode.REFRESH_TOKEN_INVALID);

        TokenPair tokens = tokenIssuer.issue(used.operatorId(), used.sessionId(), now(), used.expiresAt());
        RotateResult result = inValkey(() -> sessionRepository.rotate(
            used.sessionId(), used.operatorId(),
            tokenIssuer.hash(request.refreshToken()), tokenIssuer.hash(tokens.refreshToken())));
        if (result == RotateResult.REUSED) {
            log.warn("이미 쓴 관리자 갱신 토큰이 들어와 로그인을 끝냄: operatorId={}", used.operatorId());
        }
        if (result != RotateResult.ROTATED) {
            throw new BusinessException(AdminErrorCode.REFRESH_TOKEN_INVALID);
        }
        return new AdminTokenRefreshResponse(tokens);
    }

    /** API-ADM-10. 로그인 상태를 지우면 접근 토큰과 갱신 토큰이 함께 못 쓰게 된다. */
    public void logout(String sessionId) {
        inValkey(() -> {
            sessionRepository.delete(sessionId);
            return null;
        });
    }

    /** 관리자 API 요청마다 부른다. 로그인이 끝났거나 계정이 ACTIVE가 아니면 401. 역할은 지금 DB 값을 돌려준다. */
    public OperatorRole authenticate(long operatorId, String sessionId) {
        if (!inValkey(() -> sessionRepository.exists(sessionId, operatorId))) {
            throw new BusinessException(CommonErrorCode.UNAUTHENTICATED);
        }
        return findActive(operatorId, sessionId, CommonErrorCode.UNAUTHENTICATED).getRole();
    }

    /** ACTIVE가 아니면 그 로그인도 지운다. 남겨 두면 계정이 다시 ACTIVE가 됐을 때 옛 토큰이 되살아난다. */
    private Operator findActive(long operatorId, String sessionId, ErrorCode otherwise) {
        Optional<Operator> active = operatorRepository.findById(operatorId).filter(Operator::isActive);
        if (active.isEmpty()) {
            inValkey(() -> {
                sessionRepository.deleteOwned(sessionId, operatorId);
                return null;
            });
            throw new BusinessException(otherwise);
        }
        return active.get();
    }

    private boolean matches(String password, String hash) {
        return password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES
            && passwordEncoder.matches(password, hash);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static <T> T inValkey(Supplier<T> call) {
        try {
            return call.get();
        } catch (DataAccessException e) {
            log.warn("관리자 로그인 상태를 Valkey에서 다루지 못함: {}", e.getClass().getSimpleName());
            throw new BusinessException(CommonErrorCode.UPSTREAM_UNAVAILABLE);
        }
    }
}
