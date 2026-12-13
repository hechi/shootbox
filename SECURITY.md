# Security Policy

ShootBox was built with the help of AI by a single developer, who reviews the code and tries to keep it as secure as possible. There is **no guarantee** of any kind. Do not run it on the open internet without reviewing it yourself.

## Report a vulnerability

Do not open a public issue. Use GitHub's private report instead:
<https://github.com/hechi/shootbox/security/advisories/new> (Security tab, "Report a vulnerability").

Please include what you found, the steps to reproduce it, and the version or commit. This is a one-person project, so a first answer can take a few days. Fixes go into the next release. If you want to be named in the release notes, say so.

## Supported versions

The project is in early development. Only the latest commit on `main` and the latest release get fixes.

## Hardening checklist for operators

- Serve it over HTTPS only and keep `SHOOTBOX_COOKIE_SECURE=true`.
- Never use `deploy/docker-compose.dev.yml` on a server. Its password is public.
- Choose your own admin password (12 characters or more) in `deploy/.env`, and do not commit that file. `deploy/.env.example` lists every setting.
- Set your own `SHOOTBOX_SIGNING_KEY` (32 bytes or more) if you move or replicate the data.
- Set `SHOOTBOX_TRUST_PROXY=true` only behind your own reverse proxy.
- Back up the data volume and keep the images up to date.
- Give API keys only the scopes they need, and revoke keys you no longer use (Integrations).

## What is in place

Passwords are hashed with argon2id. Share links are scoped, can expire and can have a password. Downloads and media use signed URLs. Sign-in and share-link endpoints are rate limited. State-changing actions write an audit event. There is no telemetry and there are no third-party trackers. See `AGENTS.md` for the rules the code follows.
