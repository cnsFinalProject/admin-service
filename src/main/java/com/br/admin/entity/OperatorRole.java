package com.br.admin.entity;

/** 운영자 역할(tb_optr_m.role_cd). 1차는 셋이 같은 화면을 보고 재반환(F-ADM-06)만 ADMIN이 할 수 있다. */
public enum OperatorRole {
    ADMIN,
    RISK_MANAGER,
    VIEWER
}
