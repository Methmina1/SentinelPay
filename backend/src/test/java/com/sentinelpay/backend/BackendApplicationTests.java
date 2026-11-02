package com.sentinelpay.backend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestPasswordEncoderConfiguration.class)
class BackendApplicationTests extends PostgresIntegrationTestSupport {

	@Test
	void contextLoads() {
	}

}
