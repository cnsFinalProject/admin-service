package com.br.admin.service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로컬 개발용 운영자 계정 시드(F-ADM-01). local 프로필에서만 동작하고, 그 밖의 프로필에는 이 빈이 없다.
 * 없는 아이디만 넣고, 이미 있는 계정은 비밀번호와 상태를 포함해 아무것도 고치지 않는다.
 * 비밀번호는 저장소에 두지 않고 SEED_OPERATOR_PASSWORD로 받는다. 쓸 수 없는 값이면 경고만 남기고 넣지 않는다.
 */
@Slf4j
@Service
@Profile("local")
@RequiredArgsConstructor
public class SeedService implements ApplicationRunner {

    private static final List<Seed> SEEDS = List.of(
        new Seed("seed-admin", "로컬 관리자", "ADMIN", "ACTIVE"),
        new Seed("seed-risk", "로컬 위험 관리자", "RISK_MANAGER", "ACTIVE"),
        new Seed("seed-viewer", "로컬 조회 담당", "VIEWER", "ACTIVE"),
        // 아래 둘은 비밀번호가 맞아도 로그인되지 않는 것을 확인하는 계정이다
        new Seed("seed-pending", "로컬 승인 대기", "VIEWER", "PENDING"),
        new Seed("seed-disabled", "로컬 사용 중지", "ADMIN", "DISABLED"));

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String password = password();
        if (password.isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > AdminAuthService.BCRYPT_MAX_BYTES) {
            log.warn("운영자 시드를 넣지 않았다. infrastructure/local/.env 확인: SEED_OPERATOR_PASSWORD 비어 있거나 {}바이트를 넘거나 풀 수 없는 변수가 들어 있음",
                AdminAuthService.BCRYPT_MAX_BYTES);
            return;
        }
        String passwordHash = passwordEncoder.encode(password);
        int inserted = SEEDS.stream().mapToInt(seed -> insertIfAbsent(seed, passwordHash)).sum();
        log.info("운영자 시드 {}명 가운데 없던 {}명을 넣었다", SEEDS.size(), inserted);
    }

    /** 풀 수 없는 ${이름}이 들어 있으면 빈 값으로 본다. 예외의 문구에 비밀번호가 들어 있어 예외는 로그에 남기지 않는다. */
    private String password() {
        try {
            return environment.getProperty("SEED_OPERATOR_PASSWORD", "").strip();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** 첫 운영자처럼 승인자는 비우고 승인 시각만 채운다(V2). 승인 대기는 승인 시각도 비운다. */
    private int insertIfAbsent(Seed seed, String passwordHash) {
        return jdbc.update("""
            INSERT IGNORE INTO tb_optr_m (lgn_id, pswd_hash, optr_nm, role_cd, stts_cd, aprv_dt)
            VALUES (?, ?, ?, ?, ?, IF(? = 'PENDING', NULL, CURRENT_TIMESTAMP(3)))
            """, seed.loginId(), passwordHash, seed.name(), seed.role(), seed.status(), seed.status());
    }

    private record Seed(String loginId, String name, String role, String status) {
    }
}
