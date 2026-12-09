# EC2 Infrastructure Documentation (AI Reference)

## Architecture Overview

**Single EC2 Instance** running two services:
1. PostgreSQL 16 database (standalone container in `~/portfolio-db/`)
2. Java Spring Boot application (container in `~/portfolio-backend/`)

**Database Connectivity**:
- EC2 Spring app → PostgreSQL via `localhost:5432` (same machine)
- Local dev Spring app → PostgreSQL via `<ec2-ip>:5432` (remote connection)
- **Shared database**: Both local and EC2 apps use the same PostgreSQL instance on EC2

## Directory Structure on EC2

```
~/portfolio-db/              # PostgreSQL service
├── docker compose.yml       # PostgreSQL container config
├── .env                     # Database credentials (not in git)
├── data/                    # PostgreSQL data volume (persistent)
└── scripts/                 # Initialization scripts
    └── postgres-init.sql

~/portfolio-backend/         # Application service
├── repo/                    # Git repository clone
│   ├── docker compose.yml   # Application container config
│   └── .env                 # App environment variables (copied from parent)
└── .env                     # Master environment file (not in git)
```

## PostgreSQL Service

### Configuration
**File**: `scripts/ec2-postgres/docker compose.yml`
**Image**: `postgres:16-alpine`
**Container name**: `portfolio-postgres`
**Port**: `5432` (exposed to host)
**Data volume**: `~/portfolio-db/data` (persistent)

**Environment variables** (from `~/portfolio-db/.env`):
```bash
POSTGRES_DB=edens_zac
POSTGRES_USER=zedens
POSTGRES_PASSWORD=<secure-password>
```

**PostgreSQL tuning**:
- `shared_buffers=256MB`
- `max_connections=100`
- `log_statement=all`

### Initial Deployment

**1. Copy files to EC2**:
```bash
scp -i "$EC2_PEM_FILE" scripts/ec2-postgres/docker compose.yml "$EC2_USER@$EC2_HOST:~/portfolio-db/"
scp -i "$EC2_PEM_FILE" scripts/ec2-postgres/env.template "$EC2_USER@$EC2_HOST:~/portfolio-db/"
scp -i "$EC2_PEM_FILE" scripts/postgres-init.sql "$EC2_USER@$EC2_HOST:~/portfolio-db/scripts/"
```

**2. Create `.env` file on EC2**:
```bash
ssh -i "$EC2_PEM_FILE" "$EC2_USER@$EC2_HOST"
cd ~/portfolio-db
cp env.template .env
nano .env  # Set POSTGRES_PASSWORD
```

**3. Start PostgreSQL**:
```bash
cd ~/portfolio-db
docker compose up -d
```

**4. Initialize database schema**:
```bash
docker compose exec postgres psql -U zedens -d edens_zac -f /scripts/postgres-init.sql
```

**5. Verify**:
```bash
docker compose ps
docker compose exec postgres psql -U zedens -d edens_zac -c "\dt"
```

### Database Management

**Access PostgreSQL shell**:
```bash
cd ~/portfolio-db
docker compose exec postgres psql -U zedens -d edens_zac
```

**Manual backup**:
```bash
bash ~/portfolio-backend/repo/scripts/backup-postgres.sh
```

**Restore from backup**: restore only into an empty database. `restore-postgres.sh` refuses a target that has tables and stops on the first error. Full steps, including replacing the live database, are in [ai_deployment_strategy.md](ai_deployment_strategy.md#restore-from-backup).
```bash
bash ~/portfolio-backend/repo/scripts/restore-postgres.sh ~/portfolio-backend/backups/postgres_edens_zac_YYYYMMDD_HHMMSS.sql.gz <empty-db>
```

**View logs**:
```bash
cd ~/portfolio-db
docker compose logs -f postgres
```

**Restart PostgreSQL**:
```bash
cd ~/portfolio-db
docker compose restart
```

## Application Service

### Configuration
**File**: `docker compose.yml` (root of repo)
**Image**: `edens.zac.backend:latest`
**Port**: `8080`, published on `BACKEND_BIND_ADDR` (default `0.0.0.0`; `127.0.0.1` after the HTTPS cutover)
**No local PostgreSQL**: Database service commented out, uses EC2 PostgreSQL

**Environment variables**: the host's `~/portfolio-backend/.env` is built from
[`.env.example`](../.env.example) in the repo root. That file is the template `docker-compose.yml`
reads, and it is the only place the variable list and its defaults are maintained.

### Deployment Process

**Automated deployment script**: `deploy.sh` (repo root)

**What it does**:
1. Pulls latest code from `main` branch (`git fetch` + `git reset --hard`)
2. Copies `.env` from `~/portfolio-backend/.env` to repo
3. Aborts if `.env` would fail the prod startup guards (nothing is built or stopped)
4. Tags the running image as `edens.zac.backend:previous`
5. Builds new Docker image (with layer caching, while the old container still serves)
6. Recreates the backend container and waits for health checks
7. On success, cleans up dangling images. On failure, restarts the previous image and exits 1

See `ai_docs/ai_deployment_strategy.md` for the full sequence.

**Manual deployment**:
```bash
ssh -i ~/path/to/key.pem ec2-user@<ec2-ip>
bash ~/portfolio-backend/repo/deploy.sh
```

**Deployment verification**:
```bash
# Check container status
cd ~/portfolio-backend/repo
docker compose ps

# Check application logs
docker compose logs -f backend

# Test health endpoint
curl http://localhost:8080/actuator/health

# Test specific endpoint
curl http://localhost:8080/api/read/home
```

### Application Management

**View application logs**:
```bash
cd ~/portfolio-backend/repo
docker compose logs -f backend
```

**Restart application** (without rebuild):
```bash
cd ~/portfolio-backend/repo
docker compose restart backend
```

**Full restart** (with rebuild):
```bash
cd ~/portfolio-backend/repo
docker compose down
docker compose up -d --build
```

**Access application shell**:
```bash
cd ~/portfolio-backend/repo
docker compose exec backend /bin/sh
```

## Local Development Setup

**Connecting local Spring app to EC2 PostgreSQL**:

Copy [`.env.example`](../.env.example) to `.env` in the local repo root and fill in the values.
Point `POSTGRES_HOST` at the EC2 public IP, and set `SPRING_PROFILES_ACTIVE` as that file's comment
describes.

**Security**: Use SSH tunnel for database access (do NOT open port 5432 in security group):
```bash
ssh -L 5432:localhost:5432 -i ~/key.pem ec2-user@<ec2-ip>
```

**Connection string in Spring**:
```
jdbc:postgresql://<ec2-public-ip>:5432/edens_zac
```

**Local admin login (mirrors prod — no local-only bypass)**:

Admin access locally works the same as prod: log in with your own account; admin capability is the `users.is_admin` flag on that account. To designate your local admin account:

```bash
# In ~/.zshrc (docker-compose already forwards these; see docker-compose.yml):
export ADMIN_BOOTSTRAP_EMAIL="<your-admin-email>"   # existing account -> flag flipped on boot; no password needed
# (ADMIN_BOOTSTRAP_PASSWORD only needed to SEED a brand-new admin account)
```

Restart the backend once (`docker compose up -d --build` if code changed, else `docker compose restart backend`), then log in once via `/login`. The DB-backed `ezac_session` persists across restarts, so subsequent restarts need no re-login. Local now mirrors prod: same login, same `is_admin` gate, no local-only bypass.

## Scripts Reference

| Script | Location | Purpose |
|--------|----------|---------|
| `deploy.sh` | Repo root | Deploy application to EC2 (run on EC2) |
| `setup-ec2.sh` | `scripts/setup-ec2.sh` | One-time EC2 instance setup |
| `backup-postgres.sh` | `scripts/backup-postgres.sh` | PostgreSQL backup, copied to the private bucket named by `DB_BACKUP_S3_BUCKET` |
| `restore-postgres.sh` | `scripts/restore-postgres.sh` | Restore a PostgreSQL backup into an empty database |
| `backup-database.sh` | `scripts/backup-database.sh` | **DEPRECATED** — Legacy MySQL backup |
| `restore-database.sh` | `scripts/restore-database.sh` | **DEPRECATED** — Legacy MySQL restore |
| `migrate-from-rds.sh` | `scripts/migrate-from-rds.sh` | **DEPRECATED** — RDS → EC2 MySQL migration |
| `postgres-init.sql` | `scripts/postgres-init.sql` | PostgreSQL schema initialization |

**Note**: `backup-database.sh`, `restore-database.sh` and `migrate-from-rds.sh` are legacy MySQL scripts. PostgreSQL uses `backup-postgres.sh` and `restore-postgres.sh`.

## File Locations

| File | Location | Purpose |
|------|----------|---------|
| `scripts/ec2-postgres/docker compose.yml` | Repo | PostgreSQL container config (copy to EC2) |
| `scripts/ec2-postgres/env.template` | Repo | Template for PostgreSQL `.env` file |
| `scripts/postgres-init.sql` | Repo | Database schema and initial data |
| `docker compose.yml` | Repo root | Application container config (backend only, no local DB) |
| `~/portfolio-db/.env` | EC2 only | PostgreSQL credentials (not in git) |
| `~/portfolio-backend/.env` | EC2 only | Application environment variables (not in git) |

## Troubleshooting

### PostgreSQL Issues

**Container won't start**:
```bash
cd ~/portfolio-db
docker compose logs postgres
docker compose restart postgres
```

**Connection refused**:
```bash
# Check if PostgreSQL is running
docker compose ps

# Check if port is listening
netstat -tlnp | grep 5432

# Check health
docker compose exec postgres pg_isready -U zedens
```

**Data corruption**:
```bash
# Stop PostgreSQL
cd ~/portfolio-db
docker compose down

# Remove corrupted data (WARNING: data loss)
rm -rf data/

# Restart and re-initialize
docker compose up -d
docker compose exec postgres psql -U zedens -d edens_zac -f /scripts/postgres-init.sql
```

### Application Issues

**Application won't connect to database**:
```bash
# Check PostgreSQL is accessible
cd ~/portfolio-db
docker compose exec postgres psql -U zedens -d edens_zac -c "SELECT 1;"

# Check environment variables
cd ~/portfolio-backend/repo
docker compose exec backend env | grep POSTGRES

# Verify connection string
# EC2 app should use: POSTGRES_HOST=localhost or <ec2-private-ip>
```

**Application container crashes**:
```bash
# Check logs for errors
cd ~/portfolio-backend/repo
docker compose logs backend

# Check health endpoint
curl http://localhost:8080/actuator/health

# Restart application
docker compose restart backend
```

**Old version still running**:
```bash
# Verify image tag
docker images | grep edens.zac.backend

# Force recreate with new build
cd ~/portfolio-backend/repo
docker compose down
docker compose build --no-cache
docker compose up -d
```

### Deployment Issues

**Deploy script fails**:
```bash
# Check disk space
df -h

# Clear Docker space
docker system prune -a -f

# Check git status
cd ~/portfolio-backend/repo
git status
git fetch
git reset --hard origin/main
```

**Environment variables missing**:
```bash
# Verify .env exists and has correct permissions
ls -la ~/portfolio-backend/.env
cat ~/portfolio-backend/.env  # Check contents

# deploy.sh copies this to repo
ls -la ~/portfolio-backend/repo/.env
```

## Security Notes

- **Never commit `.env` files** - Keep credentials out of git
- **Use same credentials** - Local dev and EC2 share same PostgreSQL password
- **SSH key security** - Store EC2 PEM files securely, never commit
- **Security groups** - Limit PostgreSQL port 5432 access to trusted IPs only
- **AWS credentials** - Use IAM users with minimal required permissions
- **Port 5432 should NOT be in the security group** — Use SSH tunnel: `ssh -L 5432:localhost:5432 ec2-user@<ip>`
- **Swap file is mandatory** on instances with ≤2GB RAM — without it, OOM kills Postgres or the app with no recovery path except reboot

## CI/CD Integration

**Pipeline**: GitHub Actions runs CI checks (lint, test, build, security scan)
**Deployment**: Manual SSH deployment via `deploy.sh`
**No automation**: No automatic deployment configured (by design)

**Post-merge workflow**:
1. CI pipeline passes on merge to `main`
2. SSH to EC2: `ssh -i ~/key.pem ubuntu@<ec2-ip>`
3. Run deployment: `bash ~/portfolio-backend/repo/deploy.sh`
4. Verify: `curl http://localhost:8080/actuator/health`

## EC2 Instance Requirements

**Minimum specifications**:
- Instance type: t3.small or larger (2GB+ RAM required — t2.micro confirmed insufficient)
- Storage: 20GB+ EBS volume (8GB fills up with Docker images and logs)
- OS: Amazon Linux 2023 or Ubuntu 22.04 LTS
- Docker installed
- Docker Compose plugin installed
- Swap file configured (1GB, critical for ≤2GB RAM instances)

**Ports to expose** (`terraform/security.tf`):
- `22` - SSH access
- `8080` - Application HTTP. Amplify calls it directly today, unencrypted.
- `80` - HTTP for Caddy's certificate challenge; everything else gets `426`. Behind `api_https_ports_open`, not yet applied.
- `443` - HTTPS through Caddy. Behind `api_https_ports_open`, not yet applied.
- ~~`5432`~~ - **Do NOT expose** — Use SSH tunnel instead

Caddy is not running in production yet. The cutover that starts it, moves Amplify to HTTPS and
then closes 8080 is in [ai_api_https_cutover.md](ai_api_https_cutover.md).

**Security group inbound rules**:
- SSH (22) from your IP
- HTTP (8080) from 0.0.0.0/0 until the HTTPS cutover (`backend_port_8080_public`)
- HTTP (80) and HTTPS (443) from 0.0.0.0/0 for Caddy
- ~~PostgreSQL (5432)~~ — **Do NOT expose**. Use SSH tunnel: `ssh -L 5432:localhost:5432 ec2-user@<ip>`

## Notes for AI Agents

- **Architecture**: Single EC2 instance, two separate Docker Compose services
- **Database sharing**: Local dev connects to EC2 PostgreSQL remotely (not localhost)
- **No local database**: `docker compose.yml` has PostgreSQL service commented out
- **Deployment is manual**: `deploy.sh` must be run via SSH, no GitHub Actions automation
- **Environment files**: `.env` files exist only on EC2 and local dev, never in git
- **Legacy scripts**: MySQL backup/restore/migration scripts are deprecated (PostgreSQL now)
- **PostgreSQL backups**: Automated via `scripts/backup-postgres.sh` to a private S3 bucket (`DB_BACKUP_S3_BUCKET`, never the image bucket), restore via `scripts/restore-postgres.sh` into an empty database
- **Connection patterns**:
  - EC2 app uses `POSTGRES_HOST=localhost` or EC2 private IP
  - Local dev uses `POSTGRES_HOST=<ec2-public-ip>`
