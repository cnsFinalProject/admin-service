package com.br.admin;

import org.springframework.boot.SpringApplication;

public class TestAdminServiceApplication {

	public static void main(String[] args) {
		// test 프로필이면 관리자 토큰 키가 없어도 임시 키로 뜬다
		SpringApplication.from(AdminServiceApplication::main).with(TestcontainersConfiguration.class)
				.withAdditionalProfiles("test").run(args);
	}

}
