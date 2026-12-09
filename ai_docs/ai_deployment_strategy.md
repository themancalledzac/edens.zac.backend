# Deployment Strategy (AI Reference)

## Overview

Single EC2 instance running Docker Compose with PostgreSQL 16 + Spring Boot 3.5 (Java 25). A Caddy reverse proxy for HTTPS is in the repo but not yet running in production: Amplify still calls the backend over plain HTTP on port 8080 until the cutover in [ai_api_https_cutover.md](ai_api_https_cutover.md) is done. CI runs on GitHub Actions. Deployment is manual via SSH.

**Design goals**: Cheap (single EC2), simple (a friend could clone and deploy), reliable (health checks, memory limits, backups).

## Architecture

Two separate Docker Compose stacks on the same EC2 instance:

```
┌─────────────────────────────────────────────────────────┐
│ EC2 Instance (t3.small+ recommended)                    │
│                                                         │
│  ~/portfolio-db/          ~/portfolio-backend/repo/     │
│  (separate stack)         (separate stack)              │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  │
│  │  PostgreSQL   │  │  Spring Boot │  │    Caddy     │  │
│  │  (512M limit) │  │  (768M limit)│  │ (not yet on) │  │
│  │  port 5432    │→ │  port 8080   │← │  ports 80/443│  │
│  │  (internal)   │  │  (internal)  │  │  (public)    │  │
│  └──────────────┘  └──────────────┘  └──────────────┘  │
│         ↑                  ↑                            │
│    postgres_data      Named volume                      │
│    (persistent)       for Caddy TLS                     │
└─────────────────────────────────────────────────────────┘
         ↕                                    ↕
    SSH tunnel                           CloudFront
    (local dev)                          (CDN/frontend)
```

**Key point:** The database runs from `~/portfolio-db/` as its own Docker Compose stack. The backend app runs from `~/portfolio-backend/repo/`. This means the database survives backend deploys -- `docker compose down` in the backend directory does not touch PostgreSQL.

## File Map

| File | Purpose | When to edit |
|------|---------|-------------|
| `Dockerfile` | Multi-stage build: Maven → JRE-alpine runtime | Changing Java version, build args, JVM flags |
| `docker-compose.yml` | Backend, plus Caddy under the `https` profile (the database is a separate stack) | Adding services, changing ports, memory limits |
| `Caddyfile` | HTTPS reverse proxy for `API_DOMAIN` | Changing domain, adding routes |
| `deploy.sh` | Deploy script (env check, DB check, build, restart, health check, rollback) | Changing deploy workflow |
| `scripts/setup-ec2.sh` | One-time EC2 instance setup | Adding setup steps |
| `scripts/backup-postgres.sh` | Automated PostgreSQL backup + copy to the private backup bucket | Changing retention, backup format |
| `scripts/restore-postgres.sh` | Restore a backup into an empty database | Changing restore process |
| `.github/workflows/ci-cd.yml` | CI pipeline (lint, test, build, security) | Adding CI steps |
| `.env.example` | Template for environment variables | Adding new env vars |
| `ai_docs/ai_ec2.md` | EC2 infrastructure reference | EC2 config changes |
| `ai_docs/ai_cicd.md` | CI/CD pipeline reference | Pipeline changes |
| `config/InternalSecretFilter.java` | Servlet filter rejecting requests without `X-Internal-Secret` | Changing secret validation logic |

## Deployment Pipeline

### CI/CD Flow (Automatic - GitHub Actions)

```
Push to any branch
    │
    ├── lint (Checkstyle) ──────────────────────────┐
    │       │                                       │
    │       └── test (PostgreSQL 16 service)         │
    │               │                               │
    │               └── build (Maven + Docker)       │
    │                                               │
    └───────────────────────────────────────────────┘
                        │
                  All pass? → PR mergeable
```

**What CI validates:**
- Code style (Google Java Format via Checkstyle)
- All tests pass against real PostgreSQL
- Maven package builds successfully
- Docker image builds successfully
- No HIGH/CRITICAL CVEs in dependencies (advisory only)

**What CI does NOT do:**
- Deploy to EC2 (manual)
- Push Docker images to a registry
- Run integration/E2E tests against a live environment

### Deployment Flow (Manual - SSH to EC2)

```
1. Merge PR to main
2. SSH to EC2:  ssh -i ~/key.pem ec2-user@<ip>
3. Run deploy:  bash ~/portfolio-backend/repo/deploy.sh
4. Verify:      curl http://localhost:8080/actuator/health
```

**What deploy.sh does (in order):**
1. `git fetch` + `git reset --hard origin/main` (pull latest code)
2. Copy `.env` from `~/portfolio-backend/.env` to repo
3. Check `.env` against the prod startup guards (`config/Prod*Guard.java`). A missing or dev-default value aborts before anything is built or stopped. Keys in `.env.example` that the server `.env` does not set print as a warning.
4. Check that `portfolio-postgres` is healthy, then free disk space (escalating only when below `REQUIRED_FREE_MB`)
5. Tag the running image as `edens.zac.backend:previous`
6. `docker compose build` (old container still serves traffic)
7. `docker compose up -d --no-build --force-recreate backend` (container swap; DB is separate, unaffected)
8. Wait up to 60s for `/actuator/health`, stopping early if the container crashes
9. Healthy: drop `:previous`, pull and restart Caddy if `.env` sets `API_DOMAIN` (exit 1 unless HTTPS health answers through it), and prune dangling images. Unhealthy: tag the new build `:failed`, put `:previous` back as `:latest`, restart it, and exit 1

**Key design decisions:**
- Build happens before the swap, so downtime is the container restart only
- A failed deploy rolls back to the previous image instead of leaving the site down. If the new version ran a Flyway migration, check the previous version still works against it
- A new required prod env var needs a line in `check_prod_env` in `deploy.sh` and in `.env.example`
- Never pass `--remove-orphans`: `portfolio-postgres` shows up as an orphan of the backend compose project
- No `--no-cache` — Docker layer caching speeds up builds dramatically
- No `docker system prune -a` — avoids nuking base images and forcing full re-downloads

## Docker Configuration

### Dockerfile (Multi-stage)

**Build stage:** `maven:3.9.11-eclipse-temurin-25`
- Copies `pom.xml` first for dependency caching
- `mvn dependency:go-offline` caches deps in a layer
- `mvn clean package -DskipTests` builds the JAR

**Runtime stage:** `eclipse-temurin:25-jre-alpine` (not JDK — smaller, more secure)
- Copies only the JAR
- JVM flags: `-Xmx512m -Xms256m -XX:-UseBASE64Intrinsics -XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0`
- These flags prevent OOM on small instances shared with PostgreSQL

### docker-compose.yml

**Services** (backend stack only -- database runs separately from `~/portfolio-db/`):

| Service | Image | Memory Limit | Profile | Purpose |
|---------|-------|-------------|---------|---------|
| `backend` | edens.zac.backend:latest | 768M | (always) | Spring Boot application |
| `caddy` | caddy:2.10-alpine | 64M (`CADDY_MEMORY_LIMIT`) | `https` | HTTPS reverse proxy |

**Profile usage:**
- Without `API_DOMAIN`: only `backend` runs (the DB runs from `~/portfolio-db/`). This is production today.
- With `API_DOMAIN` in `.env`: `deploy.sh` also pulls the Caddy image (a failed pull only warns), recreates `caddy`, and fails unless `https://<API_DOMAIN>/actuator/health` answers through it.

**Volumes:**
- `caddy_data` — TLS certificates from Let's Encrypt
- `caddy_config` — Caddy configuration state

### Caddyfile

`Caddyfile` at the repo root serves `API_DOMAIN` on 443 and proxies to `backend:8080`, with an
access log that drops `X-Internal-Secret`. Port 80 answers every request with `426` and never
redirects, so an `http://` `API_URL` fails loudly; the ACME HTTP-01 challenge still works.

Set `API_DOMAIN=api.yourdomain.com` in `.env`, with DNS already pointing at the instance, to get
automatic HTTPS via Let's Encrypt. Caddy passes the frontend's `X-Real-IP` through unchanged, so
the backend still sees the browser's IP (`config/ClientIp.java`). Steps and rollback:
[ai_api_https_cutover.md](ai_api_https_cutover.md).

## EC2 Instance Setup

### Prerequisites
- AWS account with EC2 access
- Domain name (optional, for HTTPS)
- AWS credentials for S3/CloudFront (for image storage)

### First-Time Setup

Run `scripts/setup-ec2.sh` on a fresh Amazon Linux 2023 instance:
```bash
# SSH to instance
ssh -i ~/key.pem ec2-user@<ip>

# Download and run setup
curl -O https://raw.githubusercontent.com/themancalledzac/edens.zac.backend/main/scripts/setup-ec2.sh
bash setup-ec2.sh
```

**What setup-ec2.sh does:**
1. Updates system packages
2. Installs Docker + Docker Compose plugin
3. Clones the repository to `~/portfolio-backend/repo`
4. Copies `.env.example` to `~/portfolio-backend/.env`

**After setup, you must:**
1. Edit `~/portfolio-backend/.env` with real credentials
2. Log out and back in (Docker group membership)
3. Configure swap space (critical for instances with ≤2GB RAM):
   ```bash
   sudo dd if=/dev/zero of=/swapfile bs=128M count=8
   sudo chmod 600 /swapfile
   sudo mkswap /swapfile
   sudo swapon /swapfile
   echo '/swapfile swap swap defaults 0 0' | sudo tee -a /etc/fstab
   ```
4. Run `bash ~/portfolio-backend/repo/deploy.sh`

### EC2 Directory Structure

```
~/portfolio-db/
├── docker-compose.yml      # PostgreSQL stack (managed separately)
└── .env                    # DB credentials

~/portfolio-backend/
├── .env                    # Master credentials (NOT in git)
├── backups/                # PostgreSQL backups
│   ├── postgres_edens_zac_20260314_030000.sql.gz
│   └── ...
└── repo/                   # Git clone of this repository
    ├── deploy.sh
    ├── docker-compose.yml  # Backend, plus Caddy under the https profile (no database)
    ├── Dockerfile
    ├── .env                # Copied from parent by deploy.sh
    └── ...
```

### Security Group Rules

| Port | Protocol | Source | Purpose |
|------|----------|-------|---------|
| 22 | TCP | Your IP | SSH access |
| 80 | TCP | 0.0.0.0/0 | HTTP: Caddy's certificate challenge; everything else gets `426`. Only with `api_https_ports_open = true`; not yet applied. |
| 443 | TCP | 0.0.0.0/0 | HTTPS (Caddy with Let's Encrypt). Only with `api_https_ports_open = true`; not yet applied. |
| 8080 | TCP | 0.0.0.0/0 | Plain HTTP. Amplify (outside the VPC) calls it via the public IP today. Closed by `backend_port_8080_public = false` after the HTTPS cutover. |

**IMPORTANT:** Do NOT expose port 5432. Use SSH tunnel for local dev database access:
```bash
ssh -L 5432:localhost:5432 -i ~/key.pem ec2-user@<ec2-ip>
# Then connect locally to localhost:5432
```

### Recommended Instance Size

| Instance | vCPUs | RAM | Monthly Cost | Notes |
|----------|-------|-----|-------------|-------|
| t2.micro | 1 | 1GB | ~$8 | **DO NOT USE** — confirmed OOM at 904MB with Postgres + Spring Boot |
| **t3.small** | **2** | **2GB** | **~$15** | **Minimum viable — requires swap file** |
| t3.medium | 2 | 4GB | ~$30 | Comfortable headroom, no swap needed |

**Lesson learned (2026-03-14):** A t2.micro instance with 904MB RAM and 8GB disk was completely exhausted running Postgres + Spring Boot. Docker commands hung, disk filled to 100%, and the instance required an AWS console reboot. A 1GB instance is not viable for this stack.

With memory limits set (512M DB + 768M app = 1.28GB), a 2GB instance leaves room for OS and Docker overhead.

## Database Backup & Recovery

### Automated Backups

**Script:** `scripts/backup-postgres.sh`
**Schedule:** Add to crontab: `0 3 * * * bash ~/portfolio-backend/repo/scripts/backup-postgres.sh >> ~/portfolio-backend/backups/backup.log 2>&1`. Amazon Linux 2023 needs `cronie`, which `scripts/setup-ec2.sh` installs.
**Retention:** 7 days on the host. In S3, each dump lives about `db_backup_retention_days` + 1 day (default and minimum 30). Object Lock holds every version, including an overwritten one, for the retention period from its upload.

**What it does:**
1. Reads only the keys it needs from `~/portfolio-backend/.env` (via `scripts/backup-env.sh`). The region defaults to `us-west-2`.
2. `pg_dump` via Docker exec, gzipped to a `.partial` file, renamed to `~/portfolio-backend/backups/postgres_<db>_<timestamp>.sql.gz` (mode 600) only if the dump succeeded
3. Deletes local backups older than 7 days
4. If `DB_BACKUP_S3_BUCKET` is set, copies the dump to `s3://$DB_BACKUP_S3_BUCKET/db-backups/` (STANDARD_IA). If it is unset, it says so and skips the copy. A value that is not a bare bucket name, or equals the image bucket, stops the script.
5. Before keeping the dump, checks it with `gzip -t` and a minimum size (`MIN_DUMP_BYTES`, default 10 KB). A failed check deletes it and stops the script.
6. If `BACKUP_HEALTHCHECK_URL` is set, sends a GET to it, only after the S3 copy succeeded. The URL is never printed.

Which settings mean what: bucket and URL set is the production setup. Bucket only uploads with no monitor. URL without a bucket fails, so a missing or mistyped bucket key cannot look healthy. Neither set is a local-only backup that exits 0 (a dev box). A missing or unreadable `~/portfolio-backend/.env` fails the run. `.env` values are parsed like Docker Compose does, including spaces around `=` and ` # comments`.

**Knowing a backup failed:** cron output goes to `backup.log`, which nobody reads. On production, set `BACKUP_HEALTHCHECK_URL` to a dead-man check (for example a free healthchecks.io check with a 1-day period and a few hours' grace) that emails you when no ping arrives. Any failure, including a skipped or failed S3 copy, means no ping. Test the alert once by pausing the cron job for a day.

**Where dumps go in S3:** a private bucket created by `terraform/backups.tf` when `db_backup_bucket_name` is set. Public access is blocked, encryption and versioning are on, and dumps expire about a day after the retention period. The app's IAM user may `PutObject` under `db-backups/`; the bucket policy denies it every other action, whatever its console-managed policy allows. It can still overwrite a dump by name, so Object Lock in governance mode keeps every version for the retention period. Deleting a version early needs `s3:BypassGovernanceRetention`, which only your own admin credentials have.

Never point `DB_BACKUP_S3_BUCKET` at the image bucket (`AWS_PORTFOLIO_S3_BUCKET`). That bucket is the CloudFront origin, so anything in it can be fetched by URL. The script refuses to upload when the two are equal, and the image bucket policy denies CloudFront on `db-backups/*` as a second guard.

### Manual Backup

```bash
bash ~/portfolio-backend/repo/scripts/backup-postgres.sh
```

### Restore from Backup

The dump has no `DROP` statements, so it can only be restored into an empty database. `restore-postgres.sh` checks that the target has no tables, then runs `psql` with `ON_ERROR_STOP=1` in one transaction. A failed restore leaves the target empty instead of half-loaded.

Test a backup without touching the live database:

```bash
docker exec portfolio-postgres createdb -U zedens restore_check
bash ~/portfolio-backend/repo/scripts/restore-postgres.sh ~/portfolio-backend/backups/postgres_edens_zac_20260314_030000.sql.gz restore_check
docker exec portfolio-postgres dropdb -U zedens restore_check
```

Replace the live database. First take a fresh safety dump and prove the file you mean to restore is good, because the `dropdb` cannot be undone:

```bash
bash ~/portfolio-backend/repo/scripts/backup-postgres.sh
gzip -t ~/portfolio-backend/backups/postgres_edens_zac_20260314_030000.sql.gz
docker exec portfolio-postgres createdb -U zedens restore_check
bash ~/portfolio-backend/repo/scripts/restore-postgres.sh ~/portfolio-backend/backups/postgres_edens_zac_20260314_030000.sql.gz restore_check
docker exec portfolio-postgres dropdb -U zedens restore_check
```

Then replace it:

```bash
cd ~/portfolio-backend/repo && docker compose stop backend
docker exec portfolio-postgres dropdb --force -U zedens edens_zac
docker exec portfolio-postgres createdb -U zedens -O zedens edens_zac
bash ~/portfolio-backend/repo/scripts/restore-postgres.sh ~/portfolio-backend/backups/postgres_edens_zac_20260314_030000.sql.gz
docker compose up -d backend
```

### Disaster Recovery

If the EC2 instance dies completely, restore the data before the backend starts. On startup Flyway creates the schema, and the restore script refuses a database that has tables.

1. Launch new EC2 instance
2. Run `scripts/setup-ec2.sh`
3. Configure `~/portfolio-backend/.env`, including `DB_BACKUP_S3_BUCKET`
4. Start only the database: `mkdir -p ~/portfolio-db && cp ~/portfolio-backend/repo/scripts/ec2-postgres/docker-compose.yml ~/portfolio-db/`, create `~/portfolio-db/.env` from `scripts/ec2-postgres/env.template`, then `cd ~/portfolio-db && docker compose up -d`
5. Download the latest dump with your own AWS credentials (the app key cannot read the backup bucket), copy it to the instance, and restore it into the empty database:
   ```bash
   aws s3 ls s3://<backup-bucket>/db-backups/ | sort | tail -1
   aws s3 cp s3://<backup-bucket>/db-backups/postgres_edens_zac_<timestamp>.sql.gz .
   scp postgres_edens_zac_<timestamp>.sql.gz ec2-user@<host>:~/portfolio-backend/backups/
   bash ~/portfolio-backend/repo/scripts/restore-postgres.sh ~/portfolio-backend/backups/postgres_edens_zac_<timestamp>.sql.gz
   ```
6. Deploy: `bash ~/portfolio-backend/repo/deploy.sh`. Flyway finds the restored schema and applies only newer migrations.

**Recovery time:** ~15-20 minutes (assuming S3 backups exist)
**Data loss window:** Up to 24 hours (daily backup frequency)
**Minimum disk:** 20GB EBS volume (8GB is not enough — fills up with Docker images and journal logs)

## Environment Variables

### Required (in `~/portfolio-backend/.env` on EC2)

| Variable | Example | Purpose |
|----------|---------|---------|
| `SPRING_PROFILES_ACTIVE` | `prod` | Spring profile (`prod` enables InternalSecretFilter + WebConfigProd) |
| `POSTGRES_HOST` | `database` | Docker service name (use `database` on EC2) |
| `POSTGRES_PORT` | `5432` | PostgreSQL port |
| `POSTGRES_DB` | `edens_zac` | Database name |
| `POSTGRES_USER` | `zedens` | Database user |
| `POSTGRES_PASSWORD` | (secret) | Database password |
| `AWS_ACCESS_KEY_ID` | (secret) | AWS credentials for S3 |
| `AWS_SECRET_ACCESS_KEY` | (secret) | AWS credentials for S3 |
| `AWS_PORTFOLIO_S3_BUCKET` | `my-bucket` | S3 bucket for image storage |
| `AWS_CLOUDFRONT_DOMAIN` | `d1234.cloudfront.net` | CloudFront CDN domain |
| `INTERNAL_API_SECRET` | (generate with `openssl rand -hex 32`) | Shared secret — EC2 rejects any request missing this header |

### Optional (EC2 .env)

| Variable | Default | Purpose |
|----------|---------|---------|
| `API_DOMAIN` | (unset) | API hostname for Caddy HTTPS (e.g. `api.example.com`). Unset means no Caddy. |
| `CADDY_MEMORY_LIMIT` | `64M` | Caddy container memory limit |
| `CADDY_GOMEMLIMIT` | `48MiB` | Go soft memory limit for Caddy; raise with `CADDY_MEMORY_LIMIT` |
| `BACKEND_BIND_ADDR` | `0.0.0.0` | Host interface for port 8080. Set `127.0.0.1` after the HTTPS cutover. |

### Amplify Environment Variables

| Variable | Action | Purpose |
|----------|--------|---------|
| `API_URL` | Add | Backend base URL, server-side only, never in JS bundle. `https://<API_DOMAIN>` after the HTTPS cutover. |
| `NEXT_PUBLIC_APP_URL` | Add | Amplify app URL (e.g. `https://yourapp.amplifyapp.com`) — used by Server Components to build absolute proxy URLs |
| `INTERNAL_API_SECRET` | Add | Same value as EC2 — injected by proxy into every backend request |
| `NEXT_PUBLIC_ENV` | Add | Set to `production` — used by `isProduction()` check |
| `NEXT_PUBLIC_API_URL` | **REMOVE** | Was the EC2 URL baked into the client JS bundle — must not exist |

## Troubleshooting

### Deploy fails — out of disk space
```bash
df -h                             # Check disk usage
sudo journalctl --vacuum-size=100M  # Free journal logs (can reclaim 500MB+)
docker system prune -f            # Remove stopped containers, dangling images
docker volume prune -f            # Remove unused volumes (CAUTION: not postgres_data)
docker builder prune -f           # Remove build cache
```

### Instance unresponsive — RAM exhausted
If SSH hangs or Docker commands freeze:
1. Reboot via AWS EC2 console (Instances → select → Instance State → Reboot)
2. SSH back in after ~2 minutes
3. Add swap if not already configured (see EC2 Setup section)
4. Clean Docker: `docker system prune -a -f`
5. Then deploy: `bash ~/portfolio-backend/repo/deploy.sh`

### App won't start — OOM killed
```bash
docker compose logs backend | tail -50
docker stats --no-stream          # Check memory usage
# If consistently hitting limits, increase instance size or tune -Xmx in Dockerfile
```

### Database connection refused
```bash
docker compose ps    # Is backend container healthy?
docker compose logs backend | tail -20
docker exec portfolio-postgres pg_isready -U zedens
```

### Old version still running after deploy
```bash
docker images | grep edens.zac    # Check image timestamps
docker compose down
docker compose build              # Rebuild (uses layer cache, fast)
docker compose up -d
```

### Caddy won't get HTTPS certificate
- Ensure port 80 AND 443 are open in security group
- Ensure `API_DOMAIN` in `.env` points to this EC2's public IP via DNS (DNS only, not proxied)
- Check Caddy logs: `docker compose --profile https logs caddy`

## Remaining Manual Steps (Not Automated Yet)

These require manual action on the EC2 instance or AWS console:

### P0 — Security
- [x] **Port 5432 not exposed** — confirmed not in security group
- [x] **Removed "All TCP 0-65535 from 0.0.0.0/0" security group rule** — was opening every port to the internet
- [ ] **Change database password** if it's still a weak/default value

### P1 — Reliability
- [x] **Backup cron job running:** `0 3 * * * bash ~/portfolio-backend/repo/scripts/backup-postgres.sh >> ~/portfolio-backend/backups/backup.log 2>&1`
- [x] **AWS CLI installed**
- [x] **Log rotation configured** — `/etc/logrotate.d/portfolio-backup` (weekly, 4 rotations, compressed)

### P2 — BFF Proxy Security Hardening — SHIPPED ✅ (2026-03-14)

**Problem solved**: The browser was calling EC2 directly, and the EC2 URL was baked into the client JS bundle via `NEXT_PUBLIC_API_URL`. Anyone could discover the EC2 address and bypass the frontend entirely.

**Solution**: Next.js BFF (Backend-For-Frontend) proxy pattern. All API calls route through `/api/proxy/` on the Amplify app. EC2 rejects any request that doesn't carry a shared secret header. Fully wired end to end and confirmed live — nothing outstanding.

**What was changed:**

Frontend (`edens.zac.frontend`):
- `app/api/proxy/[...path]/route.ts` — reads `API_URL` (server-only env var, never in bundle); injects `X-Internal-Secret` header; removed EC2 URL from 502 error body
- `app/lib/api/core.ts` — production calls now route to `/api/proxy/api/{endpointType}`, never directly to EC2
- `app/utils/environment.ts` — `isProduction()` no longer depends on `NEXT_PUBLIC_API_URL`

Backend (`edens.zac.backend`):
- `config/InternalSecretFilter.java` — `@Order(-200)` filter (runs ahead of Spring Security's `FilterChainProxy`); returns 403 on any request missing/wrong `X-Internal-Secret`; `/actuator/health` (+ liveness/readiness) exempt; supports quarterly secret rotation via `internal.api.secret.next`
- `config/ProdSecretGuard.java` — fail-closed `@PostConstruct` check: refuses to start the `prod` profile if `internal.api.secret` is unset, blank, or still the `dev-internal-secret` default
- `application.properties` — `internal.api.secret=${INTERNAL_API_SECRET:dev-internal-secret}` (+ `internal.api.secret.next`)

**Verification checklist (all confirmed):**
1. Browser devtools Network tab — no direct requests to EC2 IP/domain
2. `curl http://ec2-ip:8080/api/read/collections` → 403
3. `curl http://ec2-ip:8080/api/read/collections -H "X-Internal-Secret: wrongvalue"` → 403
4. `curl http://ec2-ip:8080/actuator/health` → 200
5. Site loads, all collections and images render normally
6. Search built JS bundle for EC2 IP — must not appear

## CloudFront in front of `/api/read/*`

CloudFront historically fronted only S3 images and the frontend, never the API: every page
open was an origin request that ran SQL on EC2. `terraform/cloudfront.tf` can now add the
API as a second origin on the existing distribution, with two ordered cache behaviors:

| Order | Pattern | Origin | Caching |
|-------|---------|--------|---------|
| 1 | `/api/read/*` | API | Per the origin's `Cache-Control` |
| 2 | `/api/*` | API | Disabled (`Managed-CachingDisabled`) |
| 3 | *(default)* | S3 images | — |

The `/api/*` catch-all is what makes a single `API_URL` on the BFF viable. The BFF proxy is
one catch-all route that forwards **every** path through the same base URL -- `/api/auth/*`
(session cookies, ~12 call sites), `/api/admin/*`, `/api/public/*`. Without behavior 2 those
fall through to the default behavior, whose origin is the **S3 image bucket**, and auth breaks
outright. Order matters: CloudFront takes the first matching behavior, so `/api/read/*` must
stay declared first.

Freshness is decided entirely by the origin's `Cache-Control` headers (`CacheControlInterceptor`
/ `ReadCachePolicy`). The CloudFront cache policy sets `min_ttl`/`default_ttl` to 0 and a long
`max_ttl`, so it never overrides the application.

**This is off by default.** Everything is conditional on `api_origin_domain`; unset, the
distribution is unchanged.

### Rollout

1. Set `api_origin_domain` in `terraform/terraform.tfvars` to the Caddy domain (bare host,
   the same value as `API_DOMAIN` in the EC2 `.env`). Do the HTTPS cutover first.
2. `terraform plan` — expect one new cache policy, one origin request policy, and a modified
   distribution. Distribution updates take ~15 minutes to propagate.
3. `terraform apply`, then take the `api_read_base_url` output.
4. **Frontend repo change (required, not automatic):** set the BFF's `API_URL` to
   `https://<distribution-domain>` (the whole API now routes through CloudFront, per the
   table above). Until this happens the behaviors are live but unused — the BFF still talks
   to the origin directly, and nothing is cached.
5. Verify before trusting it: a client gallery unlock (`POST /collections/{slug}/access`)
   must still set its cookie, and login must still work. Both traverse CloudFront now.

### Two things that are easy to get wrong

- **The BFF must keep sending `X-Internal-Secret`.** CloudFront does NOT inject it. The header
  is part of the cache key, so a caller without it computes a different key, misses the cache,
  and is rejected by `InternalSecretFilter` at the origin — the perimeter survives being
  fronted by a CDN. Injecting it at the edge instead would make `/api/read/*` world-readable
  to anyone who found the distribution.
- **Cookies are forwarded to the origin but excluded from the cache key.** That is only safe
  because every response whose body varies on `gallery_access_<slug>` is served `no-store`, so
  CloudFront never stores a cookie-blind copy of a gated gallery. Do not relax the origin's
  cache headers without revisiting the cache policy.

### The default behavior's TTL fields are inert (read this before "fixing" them)

`default_cache_behavior` carries `min_ttl = 0`, `default_ttl = 0`, `max_ttl = 0`. These look
like "images are never cached". They are **ignored**: when `cache_policy_id` is set, CloudFront
takes TTLs from the attached policy and the behavior-level fields do nothing.

That policy is a custom one, not an AWS managed policy, so its ID says nothing about its
values. Check it directly rather than inferring:

```bash
aws cloudfront get-cache-policy --id 0683378f-5712-40d6-80dd-7a89483aa8d5 --query 'CachePolicy.CachePolicyConfig.{Name:Name,MinTTL:MinTTL,DefaultTTL:DefaultTTL,MaxTTL:MaxTTL}'
```

It is `1_year_cache_policy` -- MinTTL 1s, DefaultTTL and MaxTTL 31536000s. **S3 images are
cached at the edge for a year, and always have been.** An earlier revision of this document
claimed the opposite; that was a misreading of the inert fields, corrected here.

## Future Improvements (Not Started)

These are enhancements to consider when the project grows. None are needed now.

### Automated Deployment via CI
Add a `deploy` job to `.github/workflows/ci-cd.yml` that SSHs to EC2 after merge to main:
```yaml
deploy:
  name: Deploy to EC2
  runs-on: ubuntu-latest
  needs: build
  if: github.ref == 'refs/heads/main' && github.event_name == 'push'
  steps:
    - name: Deploy via SSH
      uses: appleboy/ssh-action@v1
      with:
        host: ${{ secrets.EC2_HOST }}
        username: ${{ secrets.EC2_USER }}
        key: ${{ secrets.EC2_SSH_KEY }}
        script: bash ~/portfolio-backend/repo/deploy.sh
```
**Requires:** GitHub secrets for EC2_HOST, EC2_USER, EC2_SSH_KEY.
**Trade-off:** Convenience vs. manual control. Manual is safer for a solo project.

### Container Registry
Push Docker images to ECR or GitHub Container Registry so EC2 pulls pre-built images instead of building on the instance:
- Faster deploys (pull vs. build)
- Less CPU/memory pressure on EC2 during deploy
- ECR free tier: 500MB storage

### Blue-Green Deployments
Run two backend containers and swap traffic between them for zero-downtime deploys. Overkill for a portfolio site but interesting if traffic grows.

### Terraform / Infrastructure as Code
Terraform has been added in the `terraform/` directory for managing AWS infrastructure. The project intentionally migrated FROM RDS to a local PostgreSQL instance (cheaper, simpler, co-located). Terraform manages EC2, security groups, and other AWS resources.

### Monitoring & Alerting
- Spring Boot Actuator metrics are already exposed
- Add Prometheus + Grafana (Docker containers) for dashboards
- Or use CloudWatch agent for simpler AWS-native monitoring
- Set up alerts for disk space, memory, and health check failures

### Log Aggregation
Currently logs are in Docker json-file driver (10MB max, 3 files). For searchable logs:
- CloudWatch Logs agent (AWS-native, ~$0.50/GB)
- Loki + Grafana (self-hosted, free)

## Notes for AI Agents

- **Deploy script**: `deploy.sh` at repo root (env check, DB check, build, restart, health check, rollback)
- **Database runs separately**: PostgreSQL runs from `~/portfolio-db/` as its own Docker Compose stack
- **Profile `https`**: Adds the Caddy reverse proxy. `deploy.sh` starts it only when `.env` sets `API_DOMAIN`; not yet on in production
- **Memory limits are enforced**: 512M for DB (in portfolio-db stack), 768M for backend, via Docker deploy.resources
- **JVM is capped**: `-Xmx512m` hard limit even without Docker memory enforcement
- **No automatic deployment**: Merge to main does NOT deploy. Manual SSH required.
- **Database is co-located**: PostgreSQL runs on same EC2 instance but in a separate Docker Compose stack (`~/portfolio-db/`)
- **Backups go to a private S3 bucket**: only when `DB_BACKUP_S3_BUCKET` is set, never the image bucket
- **Legacy MySQL scripts exist**: `scripts/backup-database.sh`, `scripts/restore-database.sh`, `scripts/migrate-from-rds.sh` — these are deprecated, PostgreSQL equivalents are `scripts/backup-postgres.sh` and `scripts/restore-postgres.sh`
- **Security**: Port 5432 should NOT be in the security group. Use SSH tunnel.
