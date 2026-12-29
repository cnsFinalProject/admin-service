package com.br.admin.repository;

import com.br.admin.entity.AuditLog;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 활동 기록은 추가만 한다. 지우는 메서드가 생기지 않게 JpaRepository를 쓰지 않는다. */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog auditLog);

    Optional<AuditLog> findById(Long id);

    Optional<AuditLog> findFirstByOrderByIdDesc();
}
