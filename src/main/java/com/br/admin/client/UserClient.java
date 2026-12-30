package com.br.admin.client;

import com.br.admin.dto.MemberDetailResponse;
import com.br.admin.dto.MemberListResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** user-service의 관리자용 회원 조회(INT-USR-06). 응답은 API-ADM-03, 11과 같은 모양이다. */
@FeignClient(name = "user-service", url = "${br.user.base-url}")
public interface UserClient {

    @GetMapping("/internal/admin/users")
    MemberListResponse searchMembers(@RequestParam("q") String q);

    /** 없는 회원이면 404 MEMBER_NOT_FOUND */
    @GetMapping("/internal/admin/users")
    MemberDetailResponse getMember(@RequestParam("userId") long userId);
}
