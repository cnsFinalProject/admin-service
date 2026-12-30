package com.br.admin.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 서비스 상태를 30초마다 확인하는 데 쓴다. common의 스케줄 설정은 admin이 받지 않는 common-messaging에 있다. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(ServiceHealthProperties.class)
public class ServiceHealthConfig {
}
