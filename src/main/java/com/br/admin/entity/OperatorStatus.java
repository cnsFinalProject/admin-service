package com.br.admin.entity;

/** 운영자 계정 상태(tb_optr_m.stts_cd). ACTIVE만 로그인할 수 있다. */
public enum OperatorStatus {
    PENDING,
    ACTIVE,
    REJECTED,
    DISABLED
}
