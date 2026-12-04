# HTTPS cutover for the API (Amplify to EC2)

Status: prepared, not applied. Review item A1 in the frontend repo:
`docs/reviews/2026-12-04/aws-infra-and-production-write-toggle.md`.

## Why

Amplify's server-side code calls the backend at `API_URL`. Today the instance only listens on
plain HTTP port 8080. If `API_URL` is `http://<ip>:8080`, every request carries
`X-Internal-Secret`, session cookies and login passwords across the internet unencrypted. Anyone
who reads one request can call the API as the frontend.

The fix puts Caddy on ports 80 and 443 in front of the backend, with a Let's Encrypt certificate
for an API hostname. Amplify then calls `https://<api hostname>`, and port 8080 is closed.

## What is already in the repo

| Piece | Where | Default |
|---|---|---|
| Caddy config | `Caddyfile` | Serves `API_DOMAIN`, proxies to `backend:8080` |
| Caddy service | `docker-compose.yml`, service `caddy`, profile `https` | Not started |
| Start Caddy on deploy | `deploy.sh` | Only when `.env` sets `API_DOMAIN` |
| Ports 80 and 443 | `terraform/security.tf`, rules `http` and `https` | Opened on the next apply |
| Port 8080 rule | `terraform/security.tf`, `backend_port_8080_public` | `true` (open, as today) |
| Elastic IP | `terraform/ec2.tf`, `create_elastic_ip` | `false` (none) |
| Backend on loopback | `.env`, `BACKEND_BIND_ADDR=127.0.0.1` | Unset (`0.0.0.0`, as today) |

Caddy's memory limit is `CADDY_MEMORY_LIMIT` (default `64M`). It uses about 15 MiB when idle.

## Decide before starting

1. The API hostname, for example `api.zacedens.com`.
2. Where DNS for that domain lives (registrar, Route 53 or Cloudflare). Nothing in either repo
   manages DNS, so check the registrar.
3. Whether to attach an Elastic IP (step 10). Without one, a stop/start of the instance changes
   its public IP and the DNS record has to follow it by hand.

## What the backend sees after the change

The backend resolves the caller's IP from `X-Real-IP` (`config/ClientIp.java`). The frontend
proxy sets that header to the browser's IP and Caddy passes it through unchanged, so rate limits
and audit logs still see the browser's IP. Caddy replaces any `X-Forwarded-For` the caller sent
with its own, and the backend ignores that header anyway. A request without `X-Real-IP` resolves
to the Caddy container's address on the Docker network (for example `172.20.0.3`), not the
caller's public IP.

## Cutover steps

Run them in order. Each stage says how to undo it.

### 1. Check the `API_URL` scheme in Amplify

Amplify console, the frontend app, Hosting, Environment variables, `API_URL`.

- `http://...`: continue. The secret has been sent in clear text, so step 9 is required.
- `https://...`: something outside these repos already terminates TLS. Find out what before
  going further. A1 drops to low severity and most of this runbook may not be needed.

Write down the current value. Every rollback below that touches Amplify restores it.

Rollback: none needed. Nothing changed.

### 2. Create the DNS record

At the DNS provider, add an `A` record for the API hostname pointing at the instance's current
public IP (`terraform output ec2_public_ip`, or the EC2 console). Set the TTL to 60 seconds so
later changes take effect quickly. On Cloudflare, set the record to "DNS only" (grey cloud);
Caddy needs to answer the certificate challenge itself.

Check it from your laptop:

```bash
dig +short api.zacedens.com
```

Rollback: delete the record.

### 3. Open ports 80 and 443

From `terraform/` on the laptop that holds the state:

```bash
terraform plan
```

Expect exactly this and nothing else:

- two new `aws_vpc_security_group_ingress_rule` resources, `http` (80) and `https` (443);
- `aws_vpc_security_group_ingress_rule.backend_api` moved to `backend_api[0]` with no change.

The state was last written in March and other merged changes may never have been applied
(review item A6). If the plan shows anything else, stop and sort that out first. Then:

```bash
terraform apply
```

Rollback: delete the two rules from `security.tf` and apply, or remove them in the EC2 console.

### 4. Deploy with `API_DOMAIN` set

On the instance, add to `~/portfolio-backend/.env`:

```
API_DOMAIN=api.zacedens.com
```

Then run the normal deploy:

```bash
bash ~/portfolio-backend/repo/deploy.sh
```

After the backend is healthy, the script starts Caddy. The first start gets the certificate,
which takes up to a minute. Watch it:

```bash
cd ~/portfolio-backend/repo && docker compose --profile https logs -f caddy
```

Look for `certificate obtained successfully`. Amplify still uses port 8080 at this point, so the
site is unaffected.

Rollback: remove `API_DOMAIN` from `.env`, then
`cd ~/portfolio-backend/repo && docker compose --profile https stop caddy`.

### 5. Verify HTTPS from outside

From your laptop:

```bash
curl -sf https://api.zacedens.com/actuator/health
curl -s -o /dev/null -w '%{http_code}\n' https://api.zacedens.com/api/read/collections
curl -s -o /dev/null -w '%{http_code}\n' http://api.zacedens.com/actuator/health
```

Expect `{"status":"UP"...}`, then `403` (no secret header), then `308` (redirect to HTTPS).

Rollback: as step 4.

### 6. Point Amplify at HTTPS

In the Amplify console set `API_URL` to `https://api.zacedens.com` (no trailing slash, no port),
then redeploy the frontend. Environment variable changes only take effect on a new build.

Rollback: set `API_URL` back to the value from step 1 and redeploy.

### 7. Verify production

On the live site:

- pages and images load;
- log in as admin, and log out;
- open a client gallery that needs a password, and unlock it;
- in the Amplify logs (CloudWatch), no `proxy` errors with `Bad gateway`.

On the instance, `docker compose --profile https logs --tail=50 caddy` shows no upstream errors.

Rollback: as step 6.

### 8. Close port 8080

Wait until step 7 has held for a day. Then, in `terraform/terraform.tfvars`:

```hcl
backend_port_8080_public = false
```

```bash
terraform plan   # expect: destroy aws_vpc_security_group_ingress_rule.backend_api[0]
terraform apply
```

Then bind the backend to loopback, so port 8080 stays closed even if the security group is
opened again by mistake. In `~/portfolio-backend/.env`:

```
BACKEND_BIND_ADDR=127.0.0.1
```

and run `deploy.sh`. Caddy reaches the backend over the Docker network and the deploy health
check uses `localhost`, so neither needs the public port. Check from your laptop that
`curl -m 5 http://<public ip>:8080/actuator/health` times out.

Rollback: set `backend_port_8080_public = true` and apply; remove `BACKEND_BIND_ADDR` from
`.env` and deploy.

### 9. Rotate `INTERNAL_API_SECRET`

The old secret crossed the internet in clear text, so treat it as known. The backend accepts a
second value during rotation (`INTERNAL_API_SECRET_NEXT`), so this needs no downtime.

1. Generate a new value: `openssl rand -hex 32`.
2. Instance `.env`: set `INTERNAL_API_SECRET_NEXT=<new>`. Run `deploy.sh`. The backend now
   accepts both values.
3. Amplify: set `INTERNAL_API_SECRET=<new>`. Redeploy the frontend. Check that the site loads
   and login works.
4. Instance `.env`: set `INTERNAL_API_SECRET=<new>` and `INTERNAL_API_SECRET_NEXT=` (empty).
   Run `deploy.sh`. The old value is now rejected.
5. Check: `curl -s -o /dev/null -w '%{http_code}\n' https://api.zacedens.com/api/read/collections -H "X-Internal-Secret: <old>"`
   returns `403`.

Rollback: before sub-step 4, set Amplify back to the old value and redeploy. After sub-step 4,
put the old value in `INTERNAL_API_SECRET_NEXT` and deploy until Amplify matches again.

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

The old public IP is released the moment the apply finishes. Update the DNS `A` record to the
new address straight away. With the 60 second TTL from step 2, the API is unreachable for about
a minute. Caddy keeps its certificate, which is tied to the hostname, not the IP.

Rollback: set `create_elastic_ip = false` and apply. The instance gets a new auto-assigned IP;
update the DNS record again.

## What can only be checked on the instance

- Caddy gets a certificate (needs DNS and port 80 reachable from the internet).
- Memory: the backend, Postgres and Caddy together fit in the instance. Check with
  `docker stats --no-stream` after step 4.
- `terraform plan` shows only the changes listed in steps 3, 8 and 10.
