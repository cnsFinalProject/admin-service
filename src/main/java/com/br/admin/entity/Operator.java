package com.br.admin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 관리자 웹 운영자. 1차는 읽기만 한다(가입과 승인은 2차).
 * 승인자, 등록자 같은 나머지 칸은 쓰는 기능을 만들 때 더한다.
 */
@Entity
@Table(name = "tb_optr_m")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Operator {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sn")
    private Long id;

    @Column(name = "lgn_id", nullable = false, length = 50)
    private String loginId;

    @Column(name = "pswd_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "optr_nm", nullable = false, length = 50)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "role_cd", nullable = false, length = 20)
    private OperatorRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "stts_cd", nullable = false, length = 20)
    private OperatorStatus status;

    public boolean isActive() {
        return status == OperatorStatus.ACTIVE;
    }
}
