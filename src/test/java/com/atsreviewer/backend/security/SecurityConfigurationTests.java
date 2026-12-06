package com.atsreviewer.backend.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

class SecurityConfigurationTests {
	@Test
	void corsAllowsConfiguredOriginsOnly() {
		SecurityConfiguration configuration = new SecurityConfiguration();
		CorsConfiguration cors = configuration.corsConfigurationSource(List.of("https://ats.example"))
				.getCorsConfiguration(new MockHttpServletRequest());

		assertNotNull(cors);
		assertEquals("https://ats.example", cors.checkOrigin("https://ats.example"));
		assertNull(cors.checkOrigin("https://unexpected.example"));
	}
}
