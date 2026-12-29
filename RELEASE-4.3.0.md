# EuP Administration 4.3.0

For Frappe and ERPNext v16. It contains everything in 4.2.1, plus:

- expiry alerts for vehicles, drivers, contracts and other dated records
- a daily summary for managers
- grouping nearby errands and assigning them to one runner in one step
- runner work without a connection, in Android 1.16.0

The [changelog](CHANGELOG.md) has the details.

## Before the update

Alerts and the daily summary are on by default and start at 8:00 site time on the first day. Change the hour, the notice days or either switch in ADM Settings. They reach accounts with the Administration Manager role. Contract alerts also need that manager to have an active Employee record in the contract's company.

Update the server before the phones. Android 1.16.0 hides the new screens on an older server, and older app versions keep working with 4.3.0.

Instant notifications are optional. They need a Firebase project and the build in `android/push` or `android/Pilot/push`. Without them the app checks for notices about every 15 minutes in the background. Keep `google-services.json`, server credentials and signing keys out of Git.

## Files

- `EuP-Administration-4.3.0-Source.zip`: the source at this tag.
- `EuP-Administration-4.3.0-Offline-from-4.2.1.tar.gz`: offline update for a site that runs the published 4.2.1 (commit `afd697e`). It refuses any other version.
- `UPGRADE-AND-ROLLBACK-AR.md`: update and rollback steps in Arabic, also inside the archive.
- `SHA256SUMS.txt`: checksums.
