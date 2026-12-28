package com.br.admin.repository;

import com.br.admin.entity.Operator;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OperatorRepository extends JpaRepository<Operator, Long> {

    Optional<Operator> findByLoginId(String loginId);
}
