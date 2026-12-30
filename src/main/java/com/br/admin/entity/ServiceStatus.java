package com.br.admin.entity;

/** 서비스 상태(API 명세 코드 정의 ServiceStatus). 정상, 느림, 응답 없음, 확인 전. 저장하지 않는다. */
public enum ServiceStatus {
    UP, SLOW, DOWN, UNKNOWN
}
