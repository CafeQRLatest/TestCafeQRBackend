# CafeQR Production — Maintenance & Monitoring Plan

Status: **draft for review** (prepared 2026-12-10). Every server change below needs an owner, a YouTrack issue, and a go-ahead before it is applied.

Server: Oracle Cloud `ap-hyderabad-1`, `VM.Standard.A1.Flex` (2 OCPU ARM, 11 GiB RAM, 45 GB disk), host `production-cafe-qr`.
Stack (`/home/ubuntu/cafeqr-production/docker-compose.yml`): `cafeqr-backend`, `cafeqr-db` (Postgres 15), `cafeqr-redis`, `cafeqr-caddy`, `cafeqr-waha`, `cafeqr-whatsapp-gateway`.

> `OBSERVABILITY.md` describes the old Render/Supabase deployment and is out of date for this server.

---

## 1. Current state (measured 2026-12-10, read-only)

| Area | Value | Verdict |
|---|---|---|
| CPU load | 0.2–1.3 on 2 vCPU | OK |
| RAM | 7.6 GiB available of 11 GiB | OK |
| Disk `/` | 26 of 45 GB (56%) | OK, but growing |
| Backend memory | 2.04 / 2.5 GiB (82%), heap max 2 GB | Watch |
| WAHA memory | 492 / 512 MiB (96%) | **Near limit** |
| DB size | 4.2 GB; compressed dump ≈ 655 MB | OK |
| DB backups | none since July | **Critical** |
| Docker log rotation | not configured; backend log 2.8 GB | **High** |
| systemd journal | 1.9 GB, no cap | Medium |
| Unused images / build cache | ≈ 6.2 GB / 1.1 GB | Low |
| Pending reboot | `/var/run/reboot-required` present, uptime 141 days | Medium |
| SSH | password auth off; ~570 failed logins/day; fail2ban not running | Medium |
| Secrets on disk | `.env`, `render-jwt-env.txt` world-readable (`664`) | **High** |
| Image tags | backend runs `:latest` (no pinned version) | Medium |
| Print outbox | ~270 failed events/day (all duplicates; prints were made) | Medium |
| App logs | JWT filter prints user emails via `System.out` on every request | **High (PII)** |
| SSE timeouts | ~16 ERROR stack traces/minute | Low |
| `pg_stat_statements` | not installed | Low |

---

## 2. Priorities

| # | Item | Severity | Effort | Section |
|---|---|---|---|---|
| 1 | Nightly DB backup + off-site copy + restore test | Critical | 1 day | 3 |
| 2 | Lock down `.env` / secret files (`chmod 600`) and stop logging emails | High | 1 hour + code fix | 8, 6 |
| 3 | Docker log rotation + journald cap | High | 1 hour + container recreate | 6 |
| 4 | Monitoring and alerting (external uptime + server checks) | High | 1–2 days | 4 |
| 5 | Raise WAHA memory limit, clean stale sessions | Medium | 1 hour | 5 |
| 6 | Versioned image tags + rollback procedure | Medium | half day | 7 |
| 7 | Print outbox fixes (tenant context + idempotent dedupe) | Medium | code fix | 5 |
| 8 | OS patch reboot window, fail2ban | Medium | 1 hour | 8 |
| 9 | Data retention for `print_jobs`, `accounting_posting_jobs`, `outbox_events` | Low | code + job | 5 |
| 10 | Disk cleanup (images, build cache, old exports) | Low | 30 min | 5 |

---

## 3. Backup & restore

### 3.1 Nightly logical dump (on server)
- Cron at **20:30 UTC** (02:00 IST, after closing): `pg_dump -Fc -Z6` inside `cafeqr-db`, streamed to `/home/ubuntu/backups/db/pos_db_YYYY-MM-DD.dump.partial`, renamed on success.
- Verify with `pg_restore --list` (must succeed and list `orders`, `payments`, `invoices`).
- Keep **7 daily** locally (≈ 4.6 GB). Directory `700`, files `600` — dumps contain customer data.
- Write a one-line status to `/home/ubuntu/backups/db/last_status` (`OK <date> <size>` / `FAIL <reason>`), read by monitoring.

### 3.2 Off-site copy
- Private OCI Object Storage bucket, preferably in a **second region**; versioning on.
- Server authenticates with **instance principal** (no keys on disk). Needs: bucket, dynamic group, IAM policy — created by the infra owner in the OCI console.
- Lifecycle: 30 daily, 12 monthly (first of month).

### 3.3 Volume-level safety net
- Enable an OCI boot-volume backup policy (e.g. Bronze). Crash-consistent only; it complements, not replaces, the dumps.

### 3.4 Before every deploy that includes a DB migration
- Take an on-demand dump first (same script, tag `pre-deploy-<version>`).

### 3.5 Restore test
- Right after setup, then **monthly**: restore the latest dump into a throwaway `postgres:15-alpine` container, compare row counts for `orders`, `payments`, `invoices`, `journal_entries` with production, then delete the container. Record the result in YouTrack.
- Targets: **RPO ≤ 24 h**, **RTO ≤ 2 h** (restore ≈ 655 MB dump + restart backend).

---

## 4. Monitoring & alerting

Principle: someone gets a message within minutes when customers are affected; everything else shows up in a daily summary.

### 4.1 Layers
| Layer | What | How |
|---|---|---|
| External uptime | HTTPS health URL, TLS cert expiry | External monitor (e.g. UptimeRobot / Better Stack free tier), 1-min interval, alert to team channel |
| Host | CPU, RAM, swap, disk %, reboot-required | Server check script every 5 min (cron) |
| Containers | running, restarts, OOMKilled, memory % of limit, health | Same script (`docker inspect`, `docker stats`) |
| Database | connections, long queries, locks, deadlocks, cache hit, dead tuples, size | Same script (psql) |
| Application | `/actuator/health`, error rate, 5xx, outbox FAILED/PENDING, posting job backlog | Same script (DB + logs) |
| WhatsApp | gateway health, WAHA session status | Same script (gateway `/health`) |
| Backups | age and status of last dump and off-site copy | Same script (`last_status`) |
| Security | failed SSH logins, new sudo users, `.env` permissions | Daily summary |

Optional later: Netdata (single container, ~150–300 MB RAM) for live dashboards and history. Not required for alerting; add only if the team will use the dashboards.

### 4.2 Alert thresholds
| Check | Warn | Critical (page) |
|---|---|---|
| External health check | — | 2 consecutive failures |
| TLS cert expiry | < 21 days | < 7 days |
| Disk `/` used | ≥ 75% | ≥ 85% |
| RAM available | < 1.5 GiB | < 700 MiB |
| Swap used | > 1 GiB | > 2 GiB |
| Container memory % of limit | ≥ 85% | ≥ 95% |
| Container restarts / OOMKilled | any new restart | OOMKilled = true |
| Backend `/actuator/health` | — | not `UP` |
| DB connections | > 70% of `max_connections` | > 90% |
| Query running > 30 s | 1 | > 3 |
| Blocked locks | > 0 for 5 min | > 0 for 15 min |
| Outbox PENDING older than 10 min | > 20 | > 200 |
| Outbox FAILED new in 1 h | > 10 | > 100 |
| Backend ERROR log lines / 5 min (excluding SSE timeouts) | > 20 | > 100 |
| Last DB dump age | > 26 h | > 50 h or `FAIL` |
| Off-site copy age | > 26 h | > 50 h |
| WAHA session of a paying client | not `WORKING` 15 min | not `WORKING` 1 h |

### 4.3 Alert delivery
- Critical: instant message to the on-call person (Telegram/Slack/email — team to choose one).
- Warn: collected into a **daily 09:00 IST summary**.
- Every alert names the check, value, threshold, and the runbook entry in section 9.
- No customer PII in alert text (IDs and counts only).

### 4.4 Existing `check-server-health.ps1`
Keep it for manual deep checks. Changes:
- Replace `StrictHostKeyChecking=no` with `accept-new`.
- Do not print WAHA `me` objects (phone numbers, names) — print session name + status only.
- Add: last backup status/age, reboot-required, `.env` permissions, cert expiry.

---

## 5. Capacity, resources & data growth

- **WAHA**: raise memory limit 512 MiB → 1 GiB in compose; delete WAHA sessions that have been `FAILED` for more than 30 days (confirm with support which orgs still use WhatsApp).
- **Backend**: 2 GB heap inside a 2.5 GiB limit leaves ~0.5 GiB for metaspace/threads/off-heap. Watch GC log; if RSS keeps > 90% of limit, raise the limit to 3 GiB (host has room) rather than the heap.
- **DB / Redis / Caddy**: no limits today; add a DB limit only after a week of monitoring data.
- **Growth tables**: `orders` 809 MB, `journal_entries` 545 MB, `accounting_posting_jobs` 442 MB, `print_jobs` 414 MB, `outbox_events` 14 MB. Add retention jobs:
  - `print_jobs`: delete completed jobs older than 30 days.
  - `accounting_posting_jobs`: delete DONE jobs older than 90 days (keep failures).
  - `outbox_events`: delete COMPLETED older than 14 days; FAILED older than 30 days after review.
  - Each retention job: dry-run count first, batch deletes, run after the nightly dump.
- **Print outbox errors** (code fix): keep tenant context for the whole `PrintEventConsumer` handler, and make `PrintJobService.createJob` idempotent (look up `dedupe_key` before insert, or `ON CONFLICT DO NOTHING`). Both together — fixing only the tenant context turns the KOT failures into duplicate-key failures.
- **Disk cleanup** (after a backup exists): remove the duplicate `waha:arm`/`:latest` image (keep the one in use), the two 4-month-old `cafeqr-production-backend` images, `maven`/`temurin` build images, build cache, `/home/ubuntu/log-export-20261018`. Keep the current and one previous backend image.

---

## 6. Logging

- **Docker log rotation**: in compose, for every service:
  ```yaml
  logging:
    driver: json-file
    options: { max-size: "50m", max-file: "5" }
  ```
  Takes effect when containers are recreated (do it in a deploy window).
- **journald**: `SystemMaxUse=500M` in `/etc/systemd/journald.conf`, then `journalctl --vacuum-size=500M`.
- **Code fixes**:
  - `JwtAuthenticationFilter`: replace `System.out.println` with `log.debug`, never log emails or token fragments.
  - `GlobalExceptionHandler`: dedicated handler for `AsyncRequestTimeoutException` (no ERROR log, no JSON body on `text/event-stream`).
  - Review other `System.out` / `[DEBUG]` prints (e.g. `[AUTH] EntryPoint`).
- Log level in prod: `INFO` for app, `WARN` for frameworks.

---

## 7. Deployments & rollback

- Build and push images with a **version tag** (`cafeqr-backend:2026.12.10-<gitsha>`) in addition to `latest`; compose references the version tag.
- Deploy checklist:
  1. YouTrack issue linked; release notes written.
  2. Pre-deploy DB dump (3.4).
  3. `docker compose pull` → `up -d <service>`.
  4. Wait for `/actuator/health` = `UP`; check logs for 5 minutes; check outbox and error rate.
  5. Record deployed version in YouTrack.
- Rollback: set compose back to previous tag → `up -d`. If a migration must be undone, restore the pre-deploy dump (Flyway migrations are forward-only).
- Deploy window: outside service hours (IST mornings before opening), never during peak.
- Keep the last 2 backend images on the server.

---

## 8. Security

- `chmod 600` on `/home/ubuntu/cafeqr-production/.env`, `.env.bak`, `render-jwt-env.txt`; remove files that are no longer needed (`.env.bak`, `render-jwt-env.txt`) after confirming.
- Rotate any secret that was in a world-readable file if other users ever had access to the host.
- SSH: keep password auth off; set `PermitRootLogin no`; enable fail2ban (sshd jail); restrict port 22 in the OCI security list to office/VPN IPs if possible.
- SSH keys: store the production key in the team password manager, not in Downloads folders; one key per person so access can be revoked.
- OS patches: unattended-upgrades is on; schedule a **monthly reboot window** (a reboot is pending now) — stop backend gracefully, reboot, verify all containers come back.
- Postgres port must not be exposed publicly (verify in compose/security list).
- Database credentials: never in tickets, chat, or scripts — read from `.env` only.

---

## 9. Runbook — common incidents

| Symptom | First checks | Action |
|---|---|---|
| Site down / 502 | `docker ps`, Caddy logs, `/actuator/health` | Restart the failed container; if backend OOM, check memory and GC log |
| Disk ≥ 85% | `docker system df`, container log sizes, `/var/log/journal` | Vacuum journal, truncate oversized container log, prune unused images |
| DB slow | long queries, locks, connections | Cancel runaway query (`pg_cancel_backend`), check recent deploy |
| Outbox backlog | FAILED/PENDING by event type and error | Fix cause; requeue only after confirming no duplicate side effects |
| WhatsApp not sending | gateway `/health`, WAHA session status | Restart session; if WAHA OOM, raise limit |
| Sale fails with "Data constraint error" | backend log `Duplicate resource or data integrity violation` | Read the constraint name; open a YouTrack issue |
| Bad deploy | errors started at deploy time | Roll back to previous tag (section 7) |
| Data loss / corruption | scope and time | Stop writes, restore from latest dump to a side container, recover selectively |

---

## 10. Routine schedule

| Frequency | Task | Owner |
|---|---|---|
| Every 5 min | Automated checks (section 4) | automated |
| Daily | Backup + off-site copy; 09:00 IST summary review | automated / on-call |
| Weekly | Review error trends, outbox failures, disk and table growth, failed SSH logins | backend lead |
| Monthly | Restore test; OS patch + reboot window; prune images; review WAHA sessions | DevOps |
| Quarterly | Secret/key rotation review; capacity review (RAM/disk/DB growth); review this document | DevOps + backend lead |

---

## 11. Open questions (need a named owner)

- Who is on call, and which alert channel is used?
- Is there any backup outside this server today (OCI volume backups, other jobs)?
- Who can create the Object Storage bucket and IAM policy?
- Production domain and health URL for the external monitor.
- Which WAHA sessions belong to active clients?
