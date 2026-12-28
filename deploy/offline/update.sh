#!/usr/bin/env bash
set -euo pipefail
umask 077

pkg=$(cd -- "$(dirname -- "$0")" && pwd -P)
mode=${1:-check}
site=erp.eup-cairo.local
branch=release/administration-v4.2.1
# The installed commit this package starts from. A package for a site that already runs
# 4.1.0 names that commit in base-commit.txt; without the file it starts from 4.0.2.
base=488ad01bf8e2b701e4dcd743e1e81ce3fc7d9035
from=4.0.2
if [[ -f "$pkg/base-commit.txt" ]]; then
  base=$(cat "$pkg/base-commit.txt")
  from=4.1.0
fi
target=$(cat "$pkg/target-commit.txt")
benchdir=${EUP_BENCH_DIR:-"$HOME/frappe-bench"}
cd -- "$benchdir"
benchdir=$(pwd -P)
app=apps/eup_administration
css=eup_administration/public/css/administration.css

fail() { printf '%s\n' "$*" >&2; exit 1; }
repo() { git -C "$app" "$@"; }
snapshot() { (cd sites && "$benchdir/env/bin/python" "$pkg/verify-site.py" "$@"); }

case "$mode" in check|apply|resume|finish) ;; *) fail 'Use check, apply, resume BACKUP_DIR, or finish BACKUP_DIR' ;; esac
[[ $target =~ ^[0-9a-f]{40}$ ]] || fail 'Invalid target commit'
[[ $base =~ ^[0-9a-f]{40}$ ]] || fail 'Invalid base commit'
(cd "$pkg" && sha256sum --strict -c SHA256SUMS.txt)
command -v bench >/dev/null || fail 'Run as the Bench owner with bench on PATH'
shopt -s nullglob
sites=(sites/*/site_config.json)
[[ ${#sites[@]} == 1 && ${sites[0]} == "sites/$site/site_config.json" ]] ||
  fail 'This updater expects the dedicated production Bench and exactly erp.eup-cairo.local'
[[ -d "$app/.git" && ! -L "$app" && $(realpath "$app") == "$benchdir/$app" ]] ||
  fail 'Unexpected app checkout'
[[ $(realpath "sites/$site") == "$benchdir/sites/$site" ]] || fail 'Unexpected production site path'

clean_tree() {
  repo diff --cached --quiet || fail 'Staged application edits exist'
  [[ -z $(repo ls-files --others --exclude-standard) ]] || fail 'Untracked application files exist'
  repo diff --quiet HEAD -- . ":(exclude)$css" || fail 'Unexpected application edits'
  if ! repo diff --quiet HEAD -- "$css"; then
    [[ $(repo hash-object "$css") == 29d18cbb289cc6a3af20907790236bcce8218889 ]] ||
      fail 'Unexpected local CSS edits. Preserve and review them before upgrading.'
  fi
}

# Runs after a verified backup. Every step may be repeated, so resume uses it too.
upgrade() {
  trap 'stopped' EXIT
  [[ $(repo rev-parse HEAD) == "$target" ]] || repo merge --ff-only "$target"
  # Without this setting the standard entry stays hidden behind the old v3 one. An explicit 0 is kept.
  if [[ $(snapshot navigation-unset) == 1 ]]; then bench --site "$site" set-config adm_single_navigation 1; fi
  bench --site "$site" migrate
  bench build --app eup_administration
  bench --site "$site" clear-cache
  bench --site "$site" clear-website-cache
  snapshot verify "$backup/records-before.json"
  printf '%s\n' "$target" > "$backup/applied.ok"
  trap - EXIT
  printf 'Upgrade passed. Run from the bench:\n  bench restart\n  bash %q finish %q\n' "$pkg/update.sh" "$backup"
}

stopped() {
  local status=$?
  trap - EXIT
  {
    echo "Upgrade stopped after the backup. Maintenance remains on. Backup directory: $backup"
    echo 'Read the error above and fix its cause, then continue from the same point:'
    printf '  bash %q resume %q\n' "$pkg/update.sh" "$backup"
    echo "To go back to $from instead, follow the rollback section of README-AR.md."
  } >&2
  exit "$status"
}

# Before the backup completes neither code nor data has changed, so service can return.
abandoned() {
  local status=$?
  trap - EXIT
  echo 'Stopped before the backup completed. Application code and database were not changed.' >&2
  if [[ $maintenance == 0 ]]; then
    if bench --site "$site" set-maintenance-mode off; then
      echo 'Maintenance mode is off again. Fix the cause and run apply again.' >&2
    else
      echo 'Maintenance mode could not be switched off. Do it manually.' >&2
    fi
  fi
  exit "$status"
}

if [[ $mode == resume || $mode == finish ]]; then
  [[ $# == 2 ]] || fail 'Pass the backup directory printed by apply'
  backup=$(realpath -- "$2")
  [[ $backup == "$HOME"/eup-upgrade-backups/eup-4.2.1-* && -d $backup ]] || fail 'Backup directory is wrong'
fi

if [[ $mode == resume ]]; then
  [[ -f "$backup/backup.ok" && $(cat "$backup/backup.ok") == "$target" ]] ||
    fail 'This backup did not complete for this release. Run apply instead'
  [[ ! -f "$backup/applied.ok" ]] || fail 'This upgrade already passed. Run bench restart, then finish'
  head=$(repo rev-parse HEAD)
  [[ $head == "$base" || $head == "$target" ]] || fail 'Unexpected source revision'
  repo cat-file -e "$target^{commit}" || fail 'The release commit is missing from the application repository'
  clean_tree
  # Service may have been reopened since the backup; newer records would make it useless.
  [[ $(snapshot maintenance) == 1 ]] || fail 'The site left maintenance mode after the backup. Ask before continuing'
  snapshot records-match "$backup/records-before.json"
  upgrade
  exit 0
fi

if [[ $mode == finish ]]; then
  [[ -f "$backup/applied.ok" ]] || fail 'Apply did not complete'
  [[ $(cat "$backup/applied.ok") == "$target" && $(repo rev-parse HEAD) == "$target" ]] ||
    fail 'Unexpected running source revision'
  snapshot verify "$backup/records-before.json"
  if [[ ${EUP_RESTART_CONFIRMED:-0} != 1 ]]; then
    "$benchdir/env/bin/python" "$pkg/check-restart.py" "$benchdir" "$backup/applied.ok"
  fi
  if [[ $(cat "$backup/maintenance-before.txt") == 0 ]]; then
    bench --site "$site" set-maintenance-mode off
  else
    echo 'The site was already in maintenance mode before this upgrade. Restore service manually when ready.'
  fi
  exit 0
fi

[[ $(repo rev-parse HEAD) == "$base" ]] || fail "This bundle only upgrades the reviewed $from baseline"
clean_tree
repo bundle verify "$pkg/update.bundle"
[[ $(repo bundle list-heads "$pkg/update.bundle" "refs/heads/$branch") == "$target refs/heads/$branch" ]] ||
  fail 'Bundle does not contain the expected release'
maintenance=$(snapshot preflight "$from")
[[ $maintenance == 0 || $maintenance == 1 ]] || fail 'Site preflight did not complete'
echo "Preflight passed for $site ($from to 4.2.1)."
[[ $mode == apply ]] || exit 0
read -r -p "Type $site to back up and upgrade: " confirmation
[[ $confirmation == "$site" ]] || fail 'Cancelled'

backup="$HOME/eup-upgrade-backups/eup-4.2.1-$(date -u +%Y%m%dT%H%M%SZ)-$$"
mkdir -p -- "$backup/site"
chmod 700 -- "$backup" "$backup/site"
printf '%s\n' "$maintenance" > "$backup/maintenance-before.txt"
printf '%s\n' "$base" > "$backup/previous-commit.txt"
repo branch --show-current > "$backup/previous-branch.txt"
cp -- "sites/$site/site_config.json" "$backup/site_config.before.json"
chmod 600 -- "$backup/site_config.before.json"
tar -czf "$backup/code.tar.gz" -C apps eup_administration
tar -tzf "$backup/code.tar.gz" >/dev/null
repo fetch --no-tags "$pkg/update.bundle" "refs/heads/$branch"
[[ $(repo rev-parse FETCH_HEAD) == "$target" ]] || fail 'Fetched an unexpected commit'
repo merge-base --is-ancestor "$base" "$target" || fail 'Release is not a fast-forward'
repo diff --quiet "$base" "$target" -- "$css" || fail 'Bundled CSS differs; review local overrides'
repo branch "eup-before-4.2.1-$(date -u +%Y%m%dT%H%M%SZ)-$$" "$base"

trap 'abandoned' EXIT
bench --site "$site" set-maintenance-mode on
snapshot record "$backup/records-before.json"
bench --site "$site" backup --with-files --backup-path "$backup/site"
for part in database site_config_backup files private-files; do
  found=0
  for f in "$backup/site/"*"-${part}."* "$backup/site/"*"-${part}-enc."*; do
    if [[ -s $f && ($part != files || $f != *-private-files*) ]]; then found=1; break; fi
  done
  [[ $found == 1 ]] || { echo "Missing backup component $part" >&2; exit 1; }
done
printf '%s\n' "$target" > "$backup/backup.ok"
echo "Backups saved in $backup"
upgrade
