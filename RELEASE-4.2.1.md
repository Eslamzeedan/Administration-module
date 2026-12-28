# EuP Administration 4.2.1

For Frappe and ERPNext v16. It contains everything in 4.2.0 (errand transfer and cancellation from the phone, and the Careem cost report) plus a lasting fix for the Desk entry.

- The single EuP Administration icon stays on the main desk after every `bench migrate`, and the old v2 and v3 icons stay hidden.
- The Administration sidebar links the ADM Errand Costs report.
- Users who arranged their own desk get the icon too, once.

This needs the site setting `adm_single_navigation`. The offline updater sets it unless the site already has a value. For any other installation, run `bench --site SITE set-config adm_single_navigation 1` before `bench --site SITE migrate`.

## Files

- `EuP-Administration-4.2.1-Source.zip`: the source at this tag.
- `EuP-Administration-4.2.1-Offline-from-4.1.0.tar.gz`: offline update for a site that runs the published 4.1.0 (commit `0dd9a68`). It refuses any other version.
- `UPGRADE-AND-ROLLBACK-AR.md`: update and rollback steps in Arabic, also inside the archive.
- `SHA256SUMS.txt`: checksums.

This release has no APK. The Android source is unchanged since 4.2.0 (1.15.0).
