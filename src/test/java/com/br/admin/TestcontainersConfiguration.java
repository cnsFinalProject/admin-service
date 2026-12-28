package com.br.admin;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	MariaDBContainer mariaDbContainer() {
		return new MariaDBContainer(DockerImageName.parse("mariadb:11.4"));
	}

	// 이미지는 infrastructure 저장소 local/compose.yaml과 같다
	@Bean
	GenericContainer<?> valkeyContainer() {
		return new GenericContainer<>(DockerImageName.parse("valkey/valkey:8.1.13")).withExposedPorts(6379);
	}

	@Bean
	DynamicPropertyRegistrar valkeyProperties(GenericContainer<?> valkeyContainer) {
		return registry -> {
			registry.add("VALKEY_HOST", valkeyContainer::getHost);
			registry.add("VALKEY_PORT", () -> valkeyContainer.getMappedPort(6379));
			registry.add("VALKEY_SSL", () -> false);
		};
	}

}
