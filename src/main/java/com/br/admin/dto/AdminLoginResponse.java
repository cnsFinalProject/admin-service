package com.br.admin.dto;

/** API-ADM-01 응답 */
public record AdminLoginResponse(TokenPair tokens, OperatorResponse operator) {
}
