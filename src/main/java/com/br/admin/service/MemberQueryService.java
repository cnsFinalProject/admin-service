package com.br.admin.service;

import com.br.admin.client.UserClient;
import com.br.admin.dto.MemberDetailResponse;
import com.br.admin.dto.MemberListResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 회원 조회(F-ADM-03). user를 부르는 동안 DB 연결을 잡지 않게 트랜잭션을 열지 않는다. */
@Service
@RequiredArgsConstructor
public class MemberQueryService {

    private static final String MEMBER_NOT_FOUND = "MEMBER_NOT_FOUND";

    private final UserClient userClient;
    private final AuditedLookup auditedLookup;

    /** API-ADM-03. 정확히 맞는지와 대소문자는 user가 본다. */
    public MemberListResponse search(long operatorId, String q) {
        return auditedLookup.search(
            () -> userClient.searchMembers(q.strip()),
            result -> AuditEntry.memberSearch(operatorId, !result.items().isEmpty()));
    }

    /** API-ADM-11 */
    public MemberDetailResponse get(long operatorId, long userId) {
        return auditedLookup.view(
            () -> userClient.getMember(userId),
            result -> AuditEntry.memberView(operatorId, userId, true),
            MEMBER_NOT_FOUND, AuditEntry.memberView(operatorId, userId, false));
    }
}
