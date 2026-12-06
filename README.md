# ATS Reviewer Backend

A Java 25+ Spring Boot server built with Maven. The Maven Wrapper is included, so a separate Maven installation is not required.

## Prerequisites

- JDK 25 or newer
- Internet access on the first build so the Maven Wrapper can download Maven and project dependencies

Check your Java version:

```powershell
java -version
```

## Start the server

Run the command from the project root.

**Windows PowerShell:**

```powershell
.\mvnw.cmd spring-boot:run
```

**Git Bash, macOS, or Linux:**

```bash
./mvnw spring-boot:run
```

The server starts on port `8080`. Check its health at <http://localhost:8080/actuator/health>; a running server returns a status of `UP`. Stop the server with `Ctrl+C` in the terminal running it.

## Run tests

**Windows PowerShell:**

```powershell
.\mvnw.cmd test
```

**Git Bash, macOS, or Linux:**

```bash
./mvnw test
```

## Build and run the JAR

Build the executable JAR from PowerShell:

```powershell
.\mvnw.cmd package
```

Or from Git Bash, macOS, or Linux:

```bash
./mvnw package
```

Run the built JAR:

```powershell
java -jar target/ats-reviewer-backend-0.0.1-SNAPSHOT.jar
```

## Configuration

The default server port is `8080`. To use another port for a run, pass a Spring Boot property:

```powershell
java -jar target/ats-reviewer-backend-0.0.1-SNAPSHOT.jar --server.port=8081
```

The health endpoint will then be available at <http://localhost:8081/actuator/health>.

## Connect to Supabase PostgreSQL

1. In the Supabase dashboard, open **Project Settings > Database** and copy the **Session pooler** connection details. Use the session pooler for this long-running Spring Boot server.
2. Set `SUPABASE_DB_URL` in the root `.env` file, using the pooler host and project-specific username shown by Supabase:

	```dotenv
	SUPABASE_DB_URL=jdbc:postgresql://<session-pooler-host>:5432/postgres?sslmode=require&user=postgres.<project-ref>&password=<url-encoded-password>
	```

	Replace the placeholders with your project's values. URL-encode the database password if it contains reserved URL characters. `.env` is ignored by Git; do not commit database credentials.
3. Start the server using the command in [Start the server](#start-the-server). Spring Boot reads `.env` automatically.

The connection uses JDBC. Flyway applies the PostgreSQL schema from `src/main/resources/db/migration` at startup. Tests use an in-memory H2 database and do not require Supabase credentials; PostgreSQL migrations are disabled for the H2 test profile.

## Deploy on Render

The root `render.yaml` defines a Docker web service and a Render Key Value instance. In the Render Dashboard, choose **New > Blueprint**, connect this repository, and deploy the Blueprint. Both services use Render's free plan. Free web services spin down after 15 minutes without inbound traffic and can take about a minute to wake; scheduled analysis jobs do not run while the backend is asleep. Free Key Value is in-memory only, so rate-limit state is lost whenever it restarts. These limitations make the free setup suitable for testing or a hobby deployment, not production.

During the initial Blueprint setup, provide:

- `SUPABASE_DB_URL`: the JDBC session-pooler URL described above.
- `GOOGLE_CLIENT_ID`: the frontend's Google OAuth client ID (needed for Google sign-in).
- `TURNSTILE_SECRET`: the Cloudflare Turnstile secret key.
- `CORS_ALLOWED_ORIGINS`: the frontend origin, such as `https://your-site.pages.dev` (comma-separated origins if there is more than one; do not include paths or trailing slashes).
- `IMAGEKIT_PRIVATE_KEY` and `IMAGEKIT_URL_ENDPOINT`: the ImageKit credentials/configuration described under [Resume uploads](#resume-uploads).

Render generates `JWT_SECRET`, `IP_HASH_SALT`, and `CONSENT_SUBJECT_PEPPER`. The Blueprint connects the service to its managed Valkey-compatible Key Value instance and enables secure guest cookies. After deployment, check `https://<your-service>.onrender.com/actuator/health`.

## Authentication

Set `JWT_SECRET` in `.env` to a Base64-encoded random secret containing at least 32 bytes before starting the server. For example, generate one with `openssl rand -base64 32`. Access tokens last 15 minutes by default; refresh tokens last 14 days. Override these values with `ACCESS_TOKEN_TTL_MIN` and `REFRESH_TOKEN_TTL_DAYS`.

Authentication endpoints:

- `POST /v1/auth/signup` accepts `{ "email": "person@example.com", "password": "a-long-password" }` and returns access and refresh tokens.
- `POST /v1/auth/login` accepts the same fields and returns a fresh token pair.
- `POST /v1/auth/refresh` accepts `{ "refresh_token": "..." }`, revokes that refresh token, and returns a rotated pair.
- `POST /v1/auth/logout` accepts `{ "refresh_token": "..." }` and revokes it; the response is `204 No Content`.

Use the access token as `Authorization: Bearer <access-token>`. Other API routes require a valid access token. Refresh tokens are stored as SHA-256 hashes and are single-use; passwords are stored as BCrypt hashes.

- `POST /v1/auth/google` accepts `{ "id_token": "..." }` from the frontend's Google Identity flow and returns the same access and refresh token pair as password login.
- Set `GOOGLE_CLIENT_ID` to the OAuth client ID used by the frontend. The backend verifies Google's signature, issuer, expiration, audience, and verified email before sign-in.
- A verified Google email can link to an existing account with the same email. A Google identity already linked to a different email cannot be linked again.

## Guest sessions

- `POST /v1/guest-sessions` accepts `{ "captcha_token": "..." }`, creates a 24-hour guest session by default, and sets a signed, httpOnly `guest_session` cookie.
- Set `TURNSTILE_SECRET` and keep `TURNSTILE_ENABLED=true` in production to verify Cloudflare Turnstile tokens.
- Set `GUEST_TTL_HOURS`, `GUEST_COOKIE_SECURE`, and `IP_HASH_SALT` to override guest-session defaults.
- `POST /v1/guest-sessions/claim` requires both a valid access token and the guest cookie. It moves the guest's resumes and job descriptions to the authenticated account.
- Expired guest sessions are deleted hourly; their stored resume files are removed before database cascades delete owned rows.

## Resume uploads

- `POST /v1/resumes` accepts `multipart/form-data` with a `file` field and a PDF or DOCX resume, up to 5 MB.
- Uploads require either a valid access token or a valid `guest_session` cookie. The response includes the resume and version IDs.
- Files are stored privately in ImageKit. Configure `IMAGEKIT_PRIVATE_KEY`, `IMAGEKIT_URL_ENDPOINT`, and `IMAGEKIT_FOLDER` in `.env`.
- The server checks the filename, media type, file signature, and whether the document can be parsed before storing it.
- `GET /v1/resumes/{id}/versions/{versionId}/parsed` is the parser view: the plain text, sections and layout warnings the scoring engine reads from that version.
- Layout warnings: `TWO_COLUMN_LAYOUT:<page>` and `IMAGE_ONLY_PAGE:<page>` for PDFs, `TABLE_LAYOUT` and `TEXT_BOXES` for DOCX, and `NO_TEXT_EXTRACTED` when nothing is readable. Two-column PDF pages are read one column at a time, and DOCX table text is included.

## Job descriptions

- `POST /v1/job-descriptions` saves a job description with a title and text of 200–10,000 characters, classifies known skills as required or preferred, and returns their skill IDs.
- `GET /v1/job-descriptions` lists the signed-in user's or guest session's saved job descriptions.
- `GET /v1/job-descriptions/{id}` returns one description owned by the current user or guest session.
- `DELETE /v1/job-descriptions/{id}` deletes one description owned by the current user or guest session and returns `204 No Content`.
- These endpoints require either a valid access token or a valid `guest_session` cookie. A request cannot read or delete another owner's description.
- Flyway seeds a catalogue of 223 technical skills with about 360 aliases (`V4__expand_skill_catalog.sql`), covering languages, frameworks, databases, cloud, DevOps, data, testing and cybersecurity. The dev profile's `schema-dev.sql` carries the same list. Add future catalogue changes through new migrations, and avoid aliases that are common English words (for example `excel` or `solid`), because job descriptions use them as verbs and adjectives. Creation returns `503` if the catalogue is empty.

## Analyses

- `POST /v1/analyses` accepts `{ "resume_version_id": "...", "job_description_id": "..." }` and returns `202 Accepted` with a queued analysis.
- The resume version and job description must belong to the same authenticated account or guest session.
- Repeating a request for the same resume version, job description, and engine version returns the existing analysis.
- `GET /v1/analyses/{id}` returns the current status and, when available, the score and skill breakdown.
- `GET /v1/analyses` lists the owner's analyses, newest first, with the résumé version number and job title; add `?resume_id=...` to compare the versions of one résumé.
- A scheduled worker claims queued analyses, parses the resume, scores it against the job description, and saves the score and its items in one transaction.
- Storage and database errors retry up to three attempts. Inputs that can never succeed fail at once with a specific `error_code`: `UNREADABLE_FILE`, `NO_TEXT_EXTRACTED` (for example an image-only PDF) or `NO_SKILLS_IN_JOB_DESCRIPTION`.
- A sweeper runs every minute and re-queues analyses left in `processing` for more than five minutes by a crashed worker (`TIMED_OUT`), failing them once all attempts are used.

## Shared reports

- `POST /v1/analyses/{id}/share` creates a public link for an owned completed analysis. Sign in or provide a valid `guest_session` cookie.
- `GET /v1/shared-reports/{token}` returns the score and skill breakdown without authentication.
- `DELETE /v1/shared-reports/{token}` revokes a link and requires the owner account or guest session.
- Shared report tokens are random 22-character URL-safe values and expire after seven days by default. Override the lifetime with `SHARED_REPORT_TTL`.
- Expired, revoked, unknown, and incomplete reports cannot be viewed.

## Rate limits

Set `VALKEY_URL` to a Valkey/Redis-compatible URL. Shared token buckets enforce 10 analyses per hour per signed-in user, 3 per hour per guest session, 20 per day per guest IP, 20 resume uploads per day per owner, and 5 login attempts per 15 minutes per IP and email. Rate-limited responses return `429` with a `Retry-After` header. If Valkey is unavailable, login fails closed with `503`; other rate-limited actions log the outage and proceed.

## Consent

- `POST /v1/consent` accepts `{ "age_confirmed_18": true }` for an authenticated account or a valid guest-session cookie.
- `DELETE /v1/consent` withdraws consent and deletes the subject's stored resume files, resumes, and job descriptions.
- The active consent notice is configured with `NOTICE_VERSION`.
- `CONSENT_SUBJECT_PEPPER` protects the content-free subject hash stored in consent and audit records.
- Guest creation rejects `age_confirmed_18: false` and stores no guest data.

## Account deletion

- `DELETE /v1/me` deletes the signed-in account: stored résumé files first, then résumés, versions, analyses, job descriptions and refresh tokens. Consent records are kept as content-free proof of consent, marked withdrawn and detached from the account. Returns `204 No Content`.

## How scoring reads a résumé

1. **Extract.** PDFBox gives every character with its position. Characters are grouped into lines from the top of the page down, and words are separated by their horizontal gaps, because many PDFs (LaTeX output in particular) contain no space characters. A page whose lines show a second, left-aligned column is read one column at a time. DOCX paragraphs and table cells are read in document order.
2. **Find sections.** About 130 heading variants ("Internships", "Academic Projects", "Skills & Tools", letter-spaced "S K I L L S", and so on) start a section. Headings that are not scored, such as Certifications or Achievements, start an "other" section so their text is never credited to the projects above them.
3. **Match and score.** Skills are matched through the alias table and scored as in the design: weight 3 for required and 1 for preferred; 1.0 when used in Experience or Projects, 0.6 when only listed elsewhere, 0 when missing.

## Where the code differs from the design documents

The documents in `docs/` describe the original plan. The code made these choices instead:

| Design document | Code | Why |
| --- | --- | --- |
| Gradle | Maven with the wrapper | Simpler setup on Windows |
| Argon2id password hashes | BCrypt (cost 12) | Built into Spring Security, no native library |
| JobRunr background jobs | A `@Scheduled` worker with a database-backed queue, retries and a stuck-job sweeper | No extra dependency; the `analyses` table is the queue |
| S3-compatible storage | ImageKit private files | Free tier without a card |
| PyMuPDF / python-docx | Apache PDFBox / Apache POI | The backend is Java only |
| Role templates via `GET /v1/jds` | Templates are built into the frontend and saved as the user's own job description | No shared, editable rows to secure |
