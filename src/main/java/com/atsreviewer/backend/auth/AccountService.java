package com.atsreviewer.backend.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

import com.atsreviewer.backend.resume.ResumeFileDeletionService;

/** Deletes an account together with its stored files, résumés, job descriptions and analyses. */
@Service
public class AccountService {
	private final JdbcClient jdbcClient;
	private final ResumeFileDeletionService resumeFileDeletionService;
	private final TransactionTemplate transactionTemplate;

	public AccountService(
			JdbcClient jdbcClient,
			ResumeFileDeletionService resumeFileDeletionService,
			PlatformTransactionManager transactionManager) {
		this.jdbcClient = jdbcClient;
		this.resumeFileDeletionService = resumeFileDeletionService;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	public void deleteAccount(UUID userId) {
		// Files go first: if storage is down nothing is deleted and the user can retry.
		try {
			resumeFileDeletionService.deleteForUser(userId);
		} catch (RestClientException exception) {
			throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "FILE_STORAGE_UNAVAILABLE",
					"Your files could not be deleted because storage is unavailable. Try again later.");
		}

		transactionTemplate.executeWithoutResult(status -> {
			// Consent records are kept as content-free proof of consent, detached from the account.
			jdbcClient.sql("""
					UPDATE consent_records
					SET withdrawn_at = COALESCE(withdrawn_at, :now), user_id = NULL
					WHERE user_id = :userId
					""")
				.param("now", Timestamp.from(Instant.now()))
				.param("userId", userId)
				.update();
			jdbcClient.sql("DELETE FROM job_descriptions WHERE user_id = :userId")
				.param("userId", userId)
				.update();
			jdbcClient.sql("DELETE FROM resumes WHERE user_id = :userId")
				.param("userId", userId)
				.update();
			jdbcClient.sql("DELETE FROM refresh_tokens WHERE user_id = :userId")
				.param("userId", userId)
				.update();
			jdbcClient.sql("DELETE FROM users WHERE id = :userId")
				.param("userId", userId)
				.update();
		});
	}
}
