# HTTPS cutover for the API (Amplify to EC2)

Status: prepared, not applied. Review item A1 in the frontend repo:
`docs/reviews/2026-12-04/aws-infra-and-production-write-toggle.md`. Review of this change:
`docs/reviews/2026-12-08/pr-341-https-review.md`.

## Why

Amplify's server-side code calls the backend at `API_URL`. Today the instance only listens on
plain HTTP port 8080. If `API_URL` is `http://<ip>:8080`, every request carries
`X-Internal-Secret`, session cookies, login passwords and client-gallery passwords across the
internet unencrypted. Anyone who reads one request can call the API as the frontend.

The fix puts Caddy on ports 80 and 443 in front of the backend, with a Let's Encrypt certificate
for an API hostname. Amplify then calls `https://<api hostname>`, port 8080 is closed, and
everything that crossed in clear text is rotated.

## What is already in the repo

| Piece | Where | Default |
|---|---|---|
| Caddy config | `Caddyfile` | Serves `API_DOMAIN` on 443, proxies to `backend:8080`, access log without the secret |
| Port 80 | `Caddyfile`, site `:80` | Answers every request with `426`, never redirects; ACME HTTP-01 still works |
| Caddy service | `docker-compose.yml`, service `caddy`, profile `https` | Not started |
| Start Caddy on deploy | `deploy.sh` | Only when `.env` sets `API_DOMAIN`; the deploy fails if HTTPS health does not answer |
| Ports 80 and 443 | `terraform/security.tf`, `api_https_ports_open` | `false` (closed) |
| Port 8080 rule | `terraform/security.tf`, `backend_port_8080_public` | `true` (open, as today) |
| Elastic IP | `terraform/ec2.tf`, `create_elastic_ip` | `false` (none) |
| Backend on loopback | `.env`, `BACKEND_BIND_ADDR=127.0.0.1` | Unset (`0.0.0.0`, as today) |

Caddy's limits are `CADDY_MEMORY_LIMIT` (default `64M`) and `CADDY_GOMEMLIMIT` (default `48MiB`,
Go's soft limit; raise both together). It uses about 15 MiB when idle. The `https` profile needs
`API_DOMAIN`: without it the Caddyfile does not parse and Caddy restarts in a loop.

## Decide before starting

1. The API hostname, for example `api.zacedens.com`.
2. Where DNS for that domain lives (registrar, Route 53 or Cloudflare). Nothing in either repo
   manages DNS, so check the registrar.
3. Whether to attach an Elastic IP (step 10).
4. What to do about client-gallery passwords and share links (step 9d). It helps to decide this
   before the session, since steps 8 and 9 run back to back.

## What the backend sees after the change

The backend resolves the caller's IP from `X-Real-IP` (`config/ClientIp.java`), else from the
connection's remote address.

- Calls through the frontend proxy (`app/api/proxy/[...path]/route.ts`, every browser call): the
  proxy sets `X-Real-IP` to the browser's IP and Caddy passes it through unchanged. No change.
- Server-side calls from the frontend (`app/lib/api/serverBackend.ts`: `fetchBase`, `meServer`,
  `getInvitePreview`) skip the proxy and send no `X-Real-IP`. Today they resolve to Amplify's
  egress IPs. After the change they all resolve to the Caddy container's address on the Docker
  network (for example `172.20.0.3`), one value for all of them. Only `/api/public/*` is rate
  limited by IP, so the effect is small.
- Caddy replaces any `X-Forwarded-For` the caller sent with its own. The backend ignores that
  header.

## Running env-only changes without a rebuild

Several steps only change `~/portfolio-backend/.env`. `deploy.sh` rebuilds the image and needs
2 GB free disk, so use these instead:

```bash
cd ~/portfolio-backend/repo && cp ../.env .env
docker compose up -d --no-build --force-recreate backend
until curl -sf http://localhost:8080/actuator/health > /dev/null; do sleep 2; done; echo healthy
```

For Caddy alone:

```bash
cd ~/portfolio-backend/repo && cp ../.env .env
docker compose --profile https up -d --no-deps --force-recreate --pull always caddy
```

## Cutover steps

Run them in order. Each stage says how to undo it. Steps 8 and 9 run in the same sitting, right
after step 7 passes.

### 1. Check the `API_URL` scheme in Amplify

Amplify console, the frontend app, Hosting, Environment variables, `API_URL`. Note which branch
the production build uses, and check the variable on that branch.

- `http://...`: continue. The secret has been sent in clear text, so step 9 is required.
- `https://...`: something outside these repos already terminates TLS. Find out what before
  going further. A1 drops to low severity and most of this runbook may not be needed.

Write down the current value.

Rollback: none needed. Nothing changed.

### 2. Create the DNS record

At the DNS provider, add an `A` record for the API hostname pointing at the instance's current
public IP (`terraform output ec2_public_ip`, or the EC2 console). Set the TTL to 60 seconds so
later changes take effect quickly. On Cloudflare, set the record to "DNS only" (grey cloud);
Caddy needs to answer the certificate challenge itself.

Do not look the name up before the record exists: a resolver can cache the "no such name" answer
for several minutes. Then check from your laptop:

```bash
dig +short A api.zacedens.com
dig +short CAA zacedens.com
```

The `A` answer must be the instance IP. The `CAA` answer must be empty or include
`letsencrypt.org`; otherwise Let's Encrypt refuses to issue.

Rollback: delete the record.

### 3. Open ports 80 and 443

Terraform state is a local file last written in March 2026. Copy it before anything else:

```bash
cd terraform
cp terraform.tfstate "terraform.tfstate.pre-https-$(date +%F)"
```

Set `api_https_ports_open = true` in `terraform/terraform.tfvars`, then:

```bash
terraform plan
```

The changes from this work are:

- create `aws_vpc_security_group_ingress_rule.http[0]` (80) and `.https[0]` (443);
- `aws_vpc_security_group_ingress_rule.backend_api` has moved to `backend_api[0]`, no change.

Stop and do not apply if the plan shows any of these:

- any update to `aws_instance.portfolio`, above all `instance_type`, or anything marked
  "must be replaced". The instance may have been resized by hand (review item A7). Changing the
  type stops and starts the instance, which gives it a new public IP, which breaks Amplify's
  `API_URL` and the DNS record from step 2.
- a create, update or destroy of `aws_vpc_security_group_ingress_rule.ssh`. `scripts/db-tunnel.sh`
  deletes and re-adds the SSH rule with your current IP, so the rule in state may no longer
  exist, and an apply could lock you out or add a stale rule.
- if PR #340 merged first: its backup bucket, its IAM policy and an in-place change to
  `aws_s3_bucket_policy.cloudfront_access`. These are expected but belong to a separate change.
- anything else not in the list of changes above.

When the plan shows more than the listed changes, apply only the two rules and sort the rest out
separately (review item A6):

```bash
terraform apply \
  -target='aws_vpc_security_group_ingress_rule.http[0]' \
  -target='aws_vpc_security_group_ingress_rule.https[0]'
```

Otherwise run `terraform apply` and check it lists the same changes as the plan.

Rollback: set `api_https_ports_open = false` and apply (with the same `-target` flags if needed).
If the state got damaged, restore the copy.

### 4. Start Caddy

This PR must be merged and deployed once first (a normal `deploy.sh` with `API_DOMAIN` unset,
which changes nothing). Then add to `~/portfolio-backend/.env`:

```
API_DOMAIN=api.zacedens.com
```

and start Caddy without a rebuild (see "Running env-only changes without a rebuild"). The first
start gets the certificate, which takes up to a minute:

```bash
cd ~/portfolio-backend/repo && docker compose --profile https logs -f caddy
```

Look for `certificate obtained successfully`. Amplify still uses port 8080, so the site is
unaffected. From now on every `deploy.sh` also pulls Caddy and fails unless
`https://<API_DOMAIN>/actuator/health` answers through it.

Rollback: remove `API_DOMAIN` from `.env`, then
`cd ~/portfolio-backend/repo && docker compose --profile https stop caddy`.

### 5. Verify HTTPS from outside

From your laptop, without `-k`, so a bad certificate fails here and not in production:

```bash
curl -sf https://api.zacedens.com/actuator/health
curl -s -o /dev/null -w '%{http_code}\n' https://api.zacedens.com/api/read/collections
curl -s -o /dev/null -w '%{http_code}\n' http://api.zacedens.com/actuator/health
```

Expect `{"status":"UP"...}`, then `403` (no secret header), then `426` (plain HTTP refused).

Rollback: as step 4.

### 6. Point Amplify at HTTPS

In the Amplify console set `API_URL` to `https://api.zacedens.com` (no trailing slash, no port)
on the branch from step 1. Read the saved value back and confirm it starts with `https://`. A
value starting with `http://` gets `426` on every call; nothing is redirected.

Redeploy the frontend. Variable changes only take effect on a new build, which takes about 15
minutes. The old build keeps serving over port 8080 until the new one is live.

Rollback: set `API_URL` back to the value from step 1 and redeploy.

### 7. Verify production

After the new build is live, on the live site:

- the home page and a collection page load, with images (server-rendered pages call the backend
  directly, not through the proxy);
- log in as admin, open `/user`, and log out;
- open an invite link, if you have an unused one (`getInvitePreview` renders on the server);
- open a client gallery that needs a password, and unlock it;
- in the Amplify logs (CloudWatch), no `proxy` errors with `Bad gateway`.

Required before step 8: prove that these requests arrived through Caddy. On the instance:

```bash
cd ~/portfolio-backend/repo
docker compose --profile https logs --since 10m caddy | grep '"http.log.access' | grep -c '"uri":"/api/'
docker compose --profile https logs --since 10m caddy | grep '"http.log.access' | tail -3
```

The count must be above zero, and the entries must show your clicks: `/api/...` paths and an
`X-Real-Ip` header with your own browser's IP. If the count is zero, Amplify is still calling
port 8080. Do not continue; recheck step 6.

Rollback: as step 6.

### 8. Close port 8080

Same sitting as step 7. In `terraform/terraform.tfvars`:

```hcl
backend_port_8080_public = false
```

```bash
terraform plan   # expect: destroy aws_vpc_security_group_ingress_rule.backend_api[0], nothing else
terraform apply  # or with -target='aws_vpc_security_group_ingress_rule.backend_api[0]', as in step 3
```

Then bind the backend to loopback, so port 8080 stays closed even if the security group is
opened again by mistake. In `~/portfolio-backend/.env`:

```
BACKEND_BIND_ADDR=127.0.0.1
```

and recreate the backend without a rebuild. Caddy reaches the backend over the Docker network,
and the health checks use `localhost`, so neither needs the public port. Check from your laptop
that `curl -m 5 http://<public ip>:8080/actuator/health` times out, and that the site still
works.

Rollback: "Emergency fallback" below.

### 9. Rotate what crossed in clear text

Same sitting, right after step 8. Port 8080 is closed first so that nothing new leaks.

#### 9a. `INTERNAL_API_SECRET`

The backend accepts a second value during rotation (`INTERNAL_API_SECRET_NEXT`), so this needs no
downtime. Use the env-only commands for every backend restart here.

1. Generate a new value: `openssl rand -hex 32`.
2. Instance `.env`: set `INTERNAL_API_SECRET_NEXT=<new>`. Recreate the backend. It now accepts
   both values.
3. Amplify: set `INTERNAL_API_SECRET=<new>`. Redeploy the frontend and wait for the build. Check
   that the site loads and login works.
4. Instance `.env`: set `INTERNAL_API_SECRET=<new>` and `INTERNAL_API_SECRET_NEXT=` (empty).
   Recreate the backend. The old value is now rejected.
5. Check: `curl -s -o /dev/null -w '%{http_code}\n' https://api.zacedens.com/api/read/collections -H "X-Internal-Secret: <old>"`
   returns `403`.

Rollback: before sub-step 4, set Amplify back to the old value and redeploy. After sub-step 4,
put the old value in `INTERNAL_API_SECRET_NEXT` and recreate the backend until Amplify matches.

#### 9b. Revoke every login session

Session cookies (`ezac_session`) crossed in clear, including admin sessions, and live for up to
90 days. There is no endpoint that revokes every user's sessions, so use SQL on the instance (user and
database names as in `~/portfolio-db/.env`):

```bash
docker exec portfolio-postgres psql -U zedens -d edens_zac \
  -c "UPDATE user_session SET revoked_at = now() WHERE revoked_at IS NULL;"
```

`SessionService` rejects any session with `revoked_at` set on its next request, so everyone,
you included, is logged out. Passkeys need no change: a passkey login signs a one-time challenge
and nothing reusable crosses the wire.

Rollback: none. Users log in again.

#### 9c. Change the admin password

The admin password crossed in clear at every password login. There is no change-password form;
use the invite flow, which doubles as a password reset for an active account:

1. Log in (over HTTPS now) and open the admin users page.
2. Re-issue the invite link for your own account. This calls
   `POST /api/admin/users/{your id}/invite` and shows the link (with email off, no email is sent;
   the link is in the response).
3. Open the link and set a new password. Accepting it revokes your other sessions and logs you
   in with the new password.

Then clear `ADMIN_BOOTSTRAP_PASSWORD` in `~/portfolio-backend/.env` (leave
`ADMIN_BOOTSTRAP_EMAIL`). It may hold the old password, and it is only read to create the admin
account when that account does not exist, so it never overwrites the new password. Leaving it
empty means a copy of a leaked password no longer sits on the server. It takes effect at the next
backend restart; no restart is needed for that alone.

Rollback: none needed.

#### 9d. Decide: client-gallery passwords and share links

What crossed in clear:

- Gallery passwords, in the body of each unlock. They are stored in plain text by design and
  gate photos only, with no account behind them.
- Gallery unlock cookies (`gallery_access_*`). They are HMAC tokens that expire after 24 hours
  and are tied to the gallery's current password.
- Share-link tokens, in the shared URL and its cookie. They do not expire.

Options, pick per gallery or link:

| Option | Effect | Cost |
|---|---|---|
| Leave it | Captured unlock cookies expire within 24 hours | A captured password keeps opening that gallery |
| Change the gallery's password (admin manage page) | Kills that gallery's unlock cookies and the captured password | Tell the client the new password |
| Reset a share link | Kills the captured link and its cookies | Send the recipient the new link |
| Rotate `ACCESS_TOKEN_SECRET` | Kills every unlock cookie at once | Every stored share link becomes unreadable and must be reset |

Recommended: change the password on galleries with private client work, reset share links that
matter, and leave `ACCESS_TOKEN_SECRET` alone.

### 10. Optional: attach an Elastic IP

Do this after step 6, when Amplify calls the hostname, so only DNS has to follow the new address.
In `terraform/terraform.tfvars`:

```hcl
create_elastic_ip = true
```

```bash
terraform plan   # expect: create aws_eip.portfolio[0], nothing else
terraform apply
terraform output ec2_public_ip
```

The old public IP is released the moment the apply finishes. Update everything that holds it:

- the DNS `A` record (with the 60 second TTL, the API is unreachable for about a minute);
- `API_URL` in Amplify, only if it still uses the IP;
- `EC2_HOST` for `scripts/db-tunnel.sh`;
- your SSH config and `known_hosts` entry for the instance.

The SSH allow rule is by your source address and is not affected. Caddy keeps its certificate,
which is tied to the hostname, not the IP.

Rollback: set `create_elastic_ip = false` and apply. The instance gets a new auto-assigned IP;
update the same list again.

### 11. Add an external uptime check

Set up a check from outside AWS (for example UptimeRobot or Better Stack, free tier) on
`https://api.zacedens.com/actuator/health`, alerting by email on failure, with certificate expiry
alerts on if the service offers them.

Caddy renews the certificate about 30 days before it expires and keeps serving the old one while
it retries. A renewal that keeps failing is silent until the old certificate expires, and then
every backend call fails. This check is what catches it.

Rollback: none needed.

## Emergency fallback

Use this when Caddy or the certificate is broken after step 8 and the site is down. It puts
Amplify back on plain HTTP port 8080. The backend needs no image rebuild, but Amplify does need a
new frontend build to pick up the changed `API_URL`. Expect the site to stay down for about 20
minutes: a few minutes for steps 1 to 3, then about 15 for the Amplify build.

First spend a minute on the cheap fixes, since they are faster than the fallback: read Caddy's
logs (command at the end of this section), and restart Caddy with the Caddy-only command from
"Running env-only changes without a rebuild".

1. Reopen port 8080. Fastest: EC2 console, security group `launch-wizard-1`, add inbound TCP 8080
   from `0.0.0.0/0`. Or set `backend_port_8080_public = true` and
   `terraform apply -target='aws_vpc_security_group_ingress_rule.backend_api[0]'`. If you used
   the console, import or delete that rule before the next Terraform apply.
2. Instance `.env`: set `BACKEND_BIND_ADDR=` (empty). Recreate the backend without a rebuild.
3. Check from your laptop: `curl -sf http://<current public ip>:8080/actuator/health`. Use the
   current IP (`terraform output ec2_public_ip` or the console), not the value from step 1 if an
   Elastic IP was attached since.
4. Amplify: set `API_URL=http://<current public ip>:8080` and redeploy.

The secret crosses in clear text again from step 4 on. Once Caddy is fixed, redo steps 5 to 9a.

To find the cause: `cd ~/portfolio-backend/repo && docker compose --profile https logs --tail=100 caddy`.

## What can only be checked on the instance

- Caddy gets a certificate (needs DNS and port 80 reachable from the internet).
- Memory: the backend, Postgres and Caddy together fit in the instance. Check with
  `docker stats --no-stream` and `free -m` after step 4.
- `terraform plan` shows only the changes listed in steps 3, 8 and 10.
- The access log shows Amplify's requests (step 7).
