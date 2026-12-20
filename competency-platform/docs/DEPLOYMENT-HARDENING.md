# Deployment and hardening checklist (for the approval file)

This is the list the server team follows before the platform is used for official certification.
Each item says what to set and why. Tick every box before the first official test.

## 1. Secrets (environment variables)

| Variable | What it is | Rule |
|---|---|---|
| `CONTENT_KEY` | 32 random bytes, Base64 (`openssl rand -base64 32`). Encrypts the wording of every question in the database. | Production refuses to start without it. Store it in the server's secret store, **never in the same place as database backups**. A stolen backup without this key shows no question text. If the key is lost, the encrypted questions cannot be read again, so keep two sealed copies (for example with the Cell head and in the IT safe). |
| `SSO_SHARED_SECRET` | Secret that the single sign-on gateway sends in the `X-SSO-Gateway-Secret` header. | Needed only when `SSO_HEADER_ENABLED=true`. At least 32 random characters. Without it the app ignores SSO headers. |
| `PUBLIC_BASE_URL` | Address printed on certificates, for example `https://competency.mahametro.org`. | Set it so the printed check link is the official address, not an internal one. |

## 2. Reverse proxy (Nginx) and client address

* The app trusts `X-Forwarded-For` only from the addresses in `TRUSTED_PROXY_REGEX` (default: the same machine). If Nginx runs on another host, set it to that host's address only, for example `10\.20\.1\.5`. Never use a wide pattern such as `10\..*`. The office-network lock on tests and the audit trail rely on the real client address.
* Nginx must **remove any `X-Remote-User` header sent by the browser** and set it only from the SSO module:
  ```nginx
  proxy_set_header X-Remote-User "";          # drop anything the browser sent
  proxy_set_header X-Remote-User $remote_user; # then set it from SSO (only when SSO is on)
  proxy_set_header X-SSO-Gateway-Secret "<SSO_SHARED_SECRET>";
  proxy_set_header X-Forwarded-For $remote_addr;
  proxy_set_header X-Forwarded-Proto $scheme;
  ```
* Serve only over HTTPS. Redirect port 80 to 443.

## 3. Exam rules that must stay on in production

* `ENFORCE_VARIANT_DEPTH=true` (the default). An official test cannot be published unless every topic it uses has at least `MIN_VARIANTS_PER_TOPIC` (default 3) approved exam versions. Turn it off only on a training server.
* T1, T2 and T3 tests always require the camera. T0 can require it per test.
* For tests taken in exam centres, fill in the **office networks** box on the test (for example `10.20.0.0/16`) and use a start PIN.

## 4. Database

* Run the app as a database user that can read and write its tables but has **no `DROP`, `ALTER` or `GRANT` rights** in production. Flyway migrations are run once per release with a separate admin user.
* Turn on daily encrypted backups. Test a restore every quarter.
* The `audit_log` table should only ever receive `INSERT`s from the app user. If the DBA can, remove `UPDATE` and `DELETE` on `audit_log` from the app user.

## 5. Audit trail check

* Every audit line carries a SHA-256 fingerprint of itself and of the line before it. Editing, deleting or inserting a line outside the app breaks the chain.
* **Admin > Audit log > Check for tampering** re-checks every line and names the first broken one. Running the check is itself recorded.
* Run it at least once a month, and before and after each certification round. Save a screenshot of the "Intact" result in the approval file.
* Lines written before this feature was installed have no fingerprint. The check counts them separately and does not treat them as tampering.

## 6. Certificates

* A certificate PDF is available only for a fully scored official test (never for practice, flagged or voided attempts).
* Each certificate carries a random 12-character code (look-alike letters such as 0/O and 1/I are not used). Anyone can type the code at `/verify` without logging in.
* If an attempt is later voided after review, the same code immediately shows **Not valid**. The check page shows only what is printed on the certificate.

## 7. Before the first official round

- [ ] `CONTENT_KEY` set and its two sealed copies stored apart from backups
- [ ] `PUBLIC_BASE_URL` set to the official address
- [ ] HTTPS on; `TRUSTED_PROXY_REGEX` narrowed to the proxy host
- [ ] Nginx strips `X-Remote-User` (if SSO is used, `SSO_SHARED_SECRET` set)
- [ ] Every user has changed the one-time password (the app forces this at first login)
- [ ] Question bank has 3+ approved versions per topic for each official test
- [ ] Audit trail check shows "Intact"
- [ ] A test certificate downloaded and checked at `/verify`
