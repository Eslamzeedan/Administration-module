# EuP Administration 4.2.0 and Android Pilot 1.15.0

EuP Administration for Frappe and ERPNext v16. This version incorporates the Stage-tested approval and dispatch changes, inventory posting safeguards, transactional mobile request replay and optional Firebase Cloud Messaging.

- Request flow covers staff, department approval, dispatch, runner execution and verification.
- Duplicate submissions use a database claim per request type and client UUID. Identical replays return the original request.
- The production offline package targets the documented EuP Administration 4.0.2 baseline, or an installed 4.1.0 named in `base-commit.txt`. Read `deploy/offline/README-AR.md` before updating.
- The Pilot APK has a dedicated signing certificate. Existing Pilot installations signed with the former test key require a reinstall. Server records are unaffected.
- Foreground notification refresh is enabled in Pilot. Background push requires configuring a separate production Firebase project, server credentials and a worker. The Stage Firebase configuration is not published.

The offline archive holds `update.sh`, `verify-site.py`, `check-restart.py`, `README-AR.md`, `update.bundle`, `target-commit.txt` and a `SHA256SUMS.txt` covering the other files. Rebuild it from the final commit after any source change.

The release includes source, a verified Pilot APK and an offline upgrade archive. It does not contain site backups, credentials, signing keys or Firebase configuration files.
