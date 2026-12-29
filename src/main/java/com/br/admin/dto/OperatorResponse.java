package com.br.admin.dto;

import com.br.admin.entity.OperatorRole;

/** API-ADM-01 응답의 operator. 관리자 웹 위쪽에 보이는 이름과 역할 */
public record OperatorResponse(String name, OperatorRole role) {
}
