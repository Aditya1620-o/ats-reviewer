package com.atsreviewer.backend.analysis;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.apache.poi.ooxml.POIXMLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.atsreviewer.backend.engine.Scorer;
import com.atsreviewer.backend.engine.extract.ResumeParser;
import com.atsreviewer.backend.engine.model.JdSkill;
import com.atsreviewer.backend.engine.model.ParsedResume;
import com.atsreviewer.backend.engine.model.ScoreItem;
import com.atsreviewer.backend.engine.model.ScoreResult;
import com.atsreviewer.backend.jobdescription.JobDescriptionSkillCatalog;
import com.atsreviewer.backend.resume.ResumeFileStorage;

/**
 * Claims queued analyses one at a time, scores them and saves the result.
 *
 * <p>Storage and database errors are retried up to {@value #MAX_ATTEMPTS} times. Inputs that can
 * never succeed (an unreadable file, a résumé with no text, a job description with no known
 * skills) fail at once with a specific error code. A sweeper re-queues analyses left in
 * {@code processing} by a crashed worker.
 */
@Component
public class AnalysisWorker {
	public static final String PROCESSING_FAILED = "PROCESSING_FAILED";
	public static final String UNREADABLE_FILE = "UNREADABLE_FILE";
	public static final String NO_TEXT_EXTRACTED = "NO_TEXT_EXTRACTED";
	public static final String NO_SKILLS_IN_JOB_DESCRIPTION = "NO_SKILLS_IN_JOB_DESCRIPTION";
	public static final String TIMED_OUT = "TIMED_OUT";

	private static final Logger LOGGER = LoggerFactory.getLogger(AnalysisWorker.class);
	private static final int MAX_ATTEMPTS = 3;
	private static final Duration STUCK_AFTER = Duration.ofMinutes(5);

	private final JdbcClient jdbcClient;
	private final ResumeParser resumeParser;
	private final JobDescriptionSkillCatalog skillCatalog;
	private final ResumeFileStorage fileStorage;
	private final TransactionTemplate transactionTemplate;

	public AnalysisWorker(
			JdbcClient jdbcClient,
			ResumeParser resumeParser,
			JobDescriptionSkillCatalog skillCatalog,
			ResumeFileStorage fileStorage,
			PlatformTransactionManager transactionManager) {
		this.jdbcClient = jdbcClient;
		this.resumeParser = resumeParser;
		this.skillCatalog = skillCatalog;
		this.fileStorage = fileStorage;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	@Scheduled(fixedDelay = 5000)
	public void processOne() {
		UUID analysisId = claimNext();
		if (analysisId == null) {
			return;
		}

		try {
			AnalysisInput input = loadInput(analysisId);
			List<JdSkill> jdSkills = skillCatalog.classify(input.jobDescriptionText());
			if (jdSkills.isEmpty()) {
				saveFailure(analysisId, NO_SKILLS_IN_JOB_DESCRIPTION, true);
				return;
			}

			byte[] file = fileStorage.read(input.storageKey());
			ParsedResume resume;
			try {
				resume = resumeParser.parse(input.mime(), file);
			} catch (IOException | IllegalArgumentException | POIXMLException exception) {
				LOGGER.warn("Analysis {} failed: the resume file could not be parsed", analysisId);
				saveFailure(analysisId, UNREADABLE_FILE, true);
				return;
			}
			if (!resume.hasText()) {
				saveFailure(analysisId, NO_TEXT_EXTRACTED, true);
				return;
			}

			ScoreResult result = new Scorer(skillCatalog.skillMatcher()).score(resume, jdSkills);
			saveSuccess(analysisId, result);
		} catch (RuntimeException exception) {
			LOGGER.error("Analysis {} failed", analysisId, exception);
			saveFailure(analysisId, PROCESSING_FAILED, false);
		}
	}

	/**
	 * Moves analyses that have been processing for too long back to the queue, or fails them once
	 * they have used all their attempts.
	 */
	@Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
	public int requeueStuckAnalyses() {
		Timestamp now = Timestamp.from(Instant.now());
		Timestamp cutoff = Timestamp.from(Instant.now().minus(STUCK_AFTER));
		Integer changed = transactionTemplate.execute(status -> {
			int failed = jdbcClient.sql("""
					UPDATE analyses
					SET status = 'failed', error_code = :errorCode, finished_at = :now
					WHERE status = 'processing' AND started_at < :cutoff AND attempts >= :maxAttempts
					""")
					.param("errorCode", TIMED_OUT)
					.param("now", now)
					.param("cutoff", cutoff)
					.param("maxAttempts", MAX_ATTEMPTS)
					.update();
			int requeued = jdbcClient.sql("""
					UPDATE analyses
					SET status = 'queued', error_code = :errorCode
					WHERE status = 'processing' AND started_at < :cutoff AND attempts < :maxAttempts
					""")
					.param("errorCode", TIMED_OUT)
					.param("cutoff", cutoff)
					.param("maxAttempts", MAX_ATTEMPTS)
					.update();
			return failed + requeued;
		});
		int total = changed == null ? 0 : changed;
		if (total > 0) {
			LOGGER.warn("Recovered {} analyses that were stuck in processing", total);
		}
		return total;
	}

	public UUID claimNext() {
		UUID analysisId = jdbcClient.sql("""
				SELECT id
				FROM analyses
				WHERE status = 'queued' AND attempts < :maxAttempts
				ORDER BY created_at, id
				LIMIT 1
				""")
				.param("maxAttempts", MAX_ATTEMPTS)
				.query((resultSet, rowNumber) -> resultSet.getObject("id", UUID.class))
				.optional()
				.orElse(null);
		if (analysisId == null) {
			return null;
		}

		// The status check makes the claim safe when several workers race for the same row.
		int updated = jdbcClient.sql("""
				UPDATE analyses
				SET status = 'processing', attempts = attempts + 1, started_at = :now, error_code = NULL
				WHERE id = :id AND status = 'queued'
				""")
				.param("id", analysisId)
				.param("now", Timestamp.from(Instant.now()))
				.update();
		return updated == 1 ? analysisId : null;
	}

	private AnalysisInput loadInput(UUID analysisId) {
		return jdbcClient.sql("""
				SELECT rv.storage_file_id, rv.mime,
				       jd.raw_text
				FROM analyses a
				JOIN resume_versions rv ON rv.id = a.resume_version_id
				JOIN job_descriptions jd ON jd.id = a.jd_id
				WHERE a.id = :id
				""")
			.param("id", analysisId)
			.query((resultSet, rowNumber) -> new AnalysisInput(
					resultSet.getString("storage_file_id"),
					resultSet.getString("mime"),
					resultSet.getString("raw_text")))
			.single();
	}

	/** Saves the score and its items in one transaction, replacing items from earlier attempts. */
	public void saveSuccess(UUID analysisId, ScoreResult result) {
		transactionTemplate.executeWithoutResult(status -> {
			jdbcClient.sql("""
					UPDATE analyses
					SET status = 'done', score = :score, error_code = NULL, finished_at = :finishedAt
					WHERE id = :id
					""")
					.param("id", analysisId)
					.param("score", result.score())
					.param("finishedAt", Timestamp.from(Instant.now()))
					.update();

			jdbcClient.sql("DELETE FROM analysis_items WHERE analysis_id = :id")
					.param("id", analysisId)
					.update();
			for (ScoreItem item : result.items()) {
				jdbcClient.sql("""
						INSERT INTO analysis_items
							(analysis_id, skill_id, weight, status, found_in, points)
						VALUES
							(:analysisId, :skillId, :weight, :status,
							 :foundIn, :points)
						""")
						.param("analysisId", analysisId)
						.param("skillId", item.skillId())
						.param("weight", item.weight())
						.param("status", item.status().name().toLowerCase(Locale.ROOT))
						.param("foundIn",
								item.foundIn() == null
										? null
										: item.foundIn().name().toLowerCase(Locale.ROOT))
						.param("points", item.points())
						.update();
			}
		});
	}

	public void saveFailure(UUID analysisId, String errorCode) {
		saveFailure(analysisId, errorCode, false);
	}

	/**
	 * Records a failed attempt. A permanent failure, or the last allowed attempt, marks the
	 * analysis failed; otherwise it goes back to the queue for another attempt.
	 */
	public void saveFailure(UUID analysisId, String errorCode, boolean permanent) {
		transactionTemplate.executeWithoutResult(status -> {
			int attempts = jdbcClient.sql("SELECT attempts FROM analyses WHERE id = :id")
					.param("id", analysisId)
					.query((resultSet, rowNumber) -> resultSet.getInt("attempts"))
					.single();
			boolean failed = permanent || attempts >= MAX_ATTEMPTS;
			jdbcClient.sql("""
					UPDATE analyses
					SET status = :status,
					    error_code = :errorCode,
					    finished_at = :finishedAt
					WHERE id = :id
					""")
					.param("id", analysisId)
					.param("status", failed ? "failed" : "queued")
					.param("errorCode", errorCode)
					.param("finishedAt", failed ? Timestamp.from(Instant.now()) : null)
					.update();
		});
	}

	private record AnalysisInput(String storageKey, String mime, String jobDescriptionText) {
	}
}
