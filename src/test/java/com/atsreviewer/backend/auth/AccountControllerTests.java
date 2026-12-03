package com.atsreviewer.backend.auth;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import com.atsreviewer.backend.ratelimit.RateLimitTestConfiguration;

import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@org.springframework.boot.test.context.SpringBootTest
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@Import(RateLimitTestConfiguration.class)
class AccountControllerTests {
	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JsonMapper objectMapper;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JwtDecoder jwtDecoder;

	@Test
	void deletesTheSignedInAccountAndItsData() throws Exception {
		String signupResponse = mockMvc.perform(post("/v1/auth/signup")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + UUID.randomUUID() + "@example.com\","
						+ "\"password\":\"long-enough-password\"}"))
			.andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		String accessToken = objectMapper.readTree(signupResponse).path("access_token").stringValue();
		UUID userId = UUID.fromString(jwtDecoder.decode(accessToken).getSubject());
		mockMvc.perform(post("/v1/consent")
				.header("Authorization", "Bearer " + accessToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"age_confirmed_18\":true}"))
			.andExpect(status().isCreated());

		mockMvc.perform(delete("/v1/me").header("Authorization", "Bearer " + accessToken))
			.andExpect(status().isNoContent());

		assertEquals(0, count("SELECT COUNT(*) FROM users WHERE id = :id", userId));
		assertEquals(0, count("SELECT COUNT(*) FROM refresh_tokens WHERE user_id = :id", userId));
		assertEquals(0, count("SELECT COUNT(*) FROM consent_records WHERE user_id = :id", userId));
	}

	@Test
	void requiresASignedInUser() throws Exception {
		mockMvc.perform(delete("/v1/me"))
			.andExpect(status().isUnauthorized());
	}

	private int count(String sql, UUID id) {
		return jdbcClient.sql(sql)
				.param("id", id)
				.query((resultSet, rowNumber) -> resultSet.getInt(1))
				.single();
	}
}
