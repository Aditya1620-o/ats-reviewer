package com.atsreviewer.backend.auth;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/me")
public class AccountController {
	private final AccountService accountService;

	public AccountController(AccountService accountService) {
		this.accountService = accountService;
	}

	@DeleteMapping
	public ResponseEntity<Void> deleteAccount(Authentication authentication) {
		if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
			throw new AuthException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
					"Sign in to delete your account.");
		}
		UUID userId;
		try {
			userId = UUID.fromString(jwtAuthentication.getToken().getSubject());
		} catch (IllegalArgumentException exception) {
			throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_ACCESS_TOKEN",
					"The access token does not contain a valid user ID.");
		}
		accountService.deleteAccount(userId);
		return ResponseEntity.noContent().build();
	}
}
