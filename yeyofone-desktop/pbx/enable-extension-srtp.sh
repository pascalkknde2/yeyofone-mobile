#!/usr/bin/env bash
#
# Make the FusionPBX offer SRTP (SDES) to chosen extensions when it rings them, so that a call from a
# phone that requires SRTP is encrypted on the PBX-to-callee leg too.
#
# Why: with TLS + "Require SRTP", the caller's leg to the PBX is encrypted, but the PBX still offered
# plain RTP to the callee. A callee that also requires SRTP answers 488 Not Acceptable Here, and the
# call never rings it (seen 2026-12-19: iPhone 1008 -> Samsung 1001).
#
# Run on the PBX as root:
#   ./enable-extension-srtp.sh                       dry run for extension 1001: checks and prints the plan
#   ./enable-extension-srtp.sh 1001 1008             dry run for several extensions (1008 = calls to the iPhone)
#   ./enable-extension-srtp.sh --apply 1001          make the change
#   ./enable-extension-srtp.sh --optional --apply 1001   offer SRTP but accept a plain-RTP answer
#   ./enable-extension-srtp.sh --rollback            restore the dial strings saved by the newest --apply
#
# What --apply changes (nothing else):
#   The extension's "dial string" (Accounts > Extensions > Advanced) gets rtp_secure_media=true (or
#   =optional) added. That is the string FreeSWITCH uses to call the extension, so only calls TO these
#   extensions are affected. Calls FROM them, other extensions, the SIP profiles and the registrations
#   are untouched; no profile restart, so nobody is dropped.
#
# "true" makes SRTP mandatory on that leg: any device registered as the extension that cannot do SDES
# SRTP (an old desk phone, a registration of the same extension on another app) will no longer be
# rung successfully. The dry run lists the devices currently registered so you can check. Use
# --optional if unsure; note that PJSIP-based apps set to "Require SRTP" may refuse an optional offer.

set -euo pipefail
export LC_ALL=C

EVENT_SOCKET_CONF="/etc/freeswitch/autoload_configs/event_socket.conf.xml"
CACHE_DIR="/var/cache/fusionpbx"
BACKUP_ROOT="/root/extension-srtp-backup"
VALUE="true"
MODE="dry"
EXTENSIONS=()

while [ $# -gt 0 ]; do
  case "$1" in
    --apply) MODE="apply" ;;
    --rollback) MODE="rollback" ;;
    --optional) VALUE="optional" ;;
    -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
    [0-9]*) case "$1" in *[!0-9*#+]*) echo "bad extension: $1"; exit 2 ;; esac; EXTENSIONS+=("$1") ;;
    *) echo "usage: $0 [--apply | --rollback] [--optional] [extension ...]"; exit 2 ;;
  esac
  shift
done
[ ${#EXTENSIONS[@]} -gt 0 ] || EXTENSIONS=(1001)

say()  { printf '%s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
step() { printf '\n== %s\n' "$*"; }

fs_password() { sed -n 's/.*name="password" value="\([^"]*\)".*/\1/p' "$EVENT_SOCKET_CONF" | head -1; }
fs() { fs_cli -p "$(fs_password)" -x "$1" 2>&1; }
# Read-only query; one value per line.
db() { (cd /tmp && sudo -u postgres psql fusionpbx -At -v ON_ERROR_STOP=1 -c "$1"); }
# Write with the value passed as a psql variable, so $, { and quotes in a dial string are safe.
db_set_dial_string() { # $1 extension_uuid, $2 new value (empty = NULL)
  (cd /tmp && sudo -u postgres psql fusionpbx -At -v ON_ERROR_STOP=1 -v uuid="$1" -v val="$2" >/dev/null <<'SQL'
update v_extensions
   set dial_string = nullif(:'val', '')
 where extension_uuid = :'uuid';
SQL
  )
}

# Is the value one we can put inside an SQL literal without escaping? Extension numbers and domains only.
safe() { case "$1" in *[!A-Za-z0-9._*#+-]*|"") return 1 ;; *) return 0 ;; esac; }

# FreeSWITCH's default FusionPBX dial string, used when the extension has none of its own.
default_dial_string() {
  printf '%s' '{sip_invite_domain=${dialed_domain},presence_id=${dialed_user}@${dialed_domain}}${sofia_contact(*/${dialed_user}@${dialed_domain})}'
}

# Put rtp_secure_media=$VALUE into a dial string: first in the leading {...} variable block.
with_srtp() { # $1 current dial string (may be empty)
  local cur="$1" sep
  # No string of its own: start from the one FreeSWITCH really uses for it (it carries leg_timeout etc.),
  # and only fall back to a built-in guess if that cannot be read.
  [ -n "$cur" ] || cur="${LIVE_DEFAULT:-$(default_dial_string)}"
  case "$cur" in
    *rtp_secure_media=*) printf '%s' "$cur" ;;                       # already set: leave as is
    '{^^'*) sep="${cur:3:1}"; printf '%s' "{^^${sep}rtp_secure_media=${VALUE}${sep}${cur:4}" ;;
    '{'*) printf '%s' "{rtp_secure_media=${VALUE},${cur:1}" ;;
    *) printf '%s' "{rtp_secure_media=${VALUE}}${cur}" ;;
  esac
}

clear_directory_cache() { # $1 extension, $2 domain
  local f
  for f in "${CACHE_DIR}"/directory."${1}@${2}" "${CACHE_DIR}"/*"${1}@${2}"*; do
    [ -e "$f" ] && rm -f "$f" || true
  done
}

latest_backup() { ls -1d "${BACKUP_ROOT}"/*/ 2>/dev/null | sort | tail -1; }

[ "$(id -u)" -eq 0 ] || fail "run as root"

# ---------------------------------------------------------------- rollback
if [ "$MODE" = "rollback" ]; then
  B="$(latest_backup)"; [ -n "$B" ] || fail "no backup found in ${BACKUP_ROOT}"
  step "Rolling back using ${B}"
  for f in "${B}"*.uuid; do
    [ -e "$f" ] || fail "the backup ${B} has no saved extensions"
    base="${f%.uuid}"; uuid="$(cat "$f")"; ext="$(cat "${base}.ext")"; dom="$(cat "${base}.domain")"
    db_set_dial_string "$uuid" "$(cat "${base}.dial_string")"
    clear_directory_cache "$ext" "$dom"
    say "extension ${ext}@${dom}: dial string restored to: '$(cat "${base}.dial_string")' (empty = FusionPBX default)"
  done
  exit 0
fi

# ---------------------------------------------------------------- preflight
step "Preflight (read-only)"
fs "status" | grep -q "UP" || fail "FreeSWITCH did not answer on the event socket"
say "FreeSWITCH event socket works"

declare -A UUID DOMAIN CURRENT LIVE
LIVE_DEFAULT=""
for ext in "${EXTENSIONS[@]}"; do
  safe "$ext" || fail "unexpected characters in extension ${ext}"
  rows="$(db "select e.extension_uuid || '|' || d.domain_name || '|' || coalesce(e.dial_string,'') from v_extensions e join v_domains d on d.domain_uuid = e.domain_uuid where e.extension = '${ext}' and e.enabled = 'true'")"
  [ -n "$rows" ] || fail "extension ${ext} not found (or disabled)"
  [ "$(printf '%s\n' "$rows" | wc -l)" -eq 1 ] || fail "extension ${ext} exists in more than one domain; run the change by hand:
$rows"
  UUID[$ext]="${rows%%|*}"; rest="${rows#*|}"; DOMAIN[$ext]="${rest%%|*}"; CURRENT[$ext]="${rest#*|}"
  safe "${DOMAIN[$ext]}" || fail "unexpected characters in domain ${DOMAIN[$ext]}"
  LIVE[$ext]="$(fs "user_data ${ext}@${DOMAIN[$ext]} param dial-string" | head -1)"
  case "${LIVE[$ext]}" in *sofia_contact*) ;; *) LIVE[$ext]="" ;; esac
  LIVE_DEFAULT="${LIVE[$ext]}"

  say ""
  say "extension ${ext}@${DOMAIN[$ext]}"
  say "  current dial string : '${CURRENT[$ext]}' $( [ -n "${CURRENT[$ext]}" ] || printf '(empty: FusionPBX default)' )"
  say "  live dial string    : '${LIVE[$ext]}'"
  say "  new dial string     : '$(with_srtp "${CURRENT[$ext]}")'"
  if [ -z "${CURRENT[$ext]}" ]; then
    contact="$(fs "sofia_contact */${ext}@${DOMAIN[$ext]}" | head -1)"
    case "$contact" in
      *"error/"*|"") fail "FreeSWITCH could not build a contact for ${ext}@${DOMAIN[$ext]} (is it registered?): '${contact}'
       The default dial string this script would write does not apply on this FusionPBX version; set the dial string by hand in
       the web UI (Accounts > Extensions > ${ext} > Advanced > Dial String) to a copy of your PBX's default with rtp_secure_media=${VALUE} added." ;;
      *) say "  sofia_contact works : ${contact}" ;;
    esac
  fi
  say "  registered devices  :"
  fs "sofia status profile internal reg ${ext}" | grep -E '^(Call-ID|User|Contact|Agent|Status)' | sed 's/^/    /' || true
done

# ---------------------------------------------------------------- plan / apply
step "Changes (${MODE})"

if [ "$MODE" = "apply" ]; then
  B="${BACKUP_ROOT}/$(date +%Y%m%d-%H%M%S)/"
  mkdir -p "$B"; chmod 700 "$BACKUP_ROOT" "$B"
  for ext in "${EXTENSIONS[@]}"; do
    printf '%s' "${UUID[$ext]}" > "${B}${ext}.uuid"
    printf '%s' "$ext" > "${B}${ext}.ext"
    printf '%s' "${DOMAIN[$ext]}" > "${B}${ext}.domain"
    printf '%s' "${CURRENT[$ext]}" > "${B}${ext}.dial_string"
  done
  say "backup written to ${B}"
fi

for ext in "${EXTENSIONS[@]}"; do
  LIVE_DEFAULT="${LIVE[$ext]}"
  new="$(with_srtp "${CURRENT[$ext]}")"
  if [ "$new" = "${CURRENT[$ext]}" ]; then say "${ext}: already has rtp_secure_media, nothing to do"; continue; fi
  if [ "$MODE" = "apply" ]; then
    db_set_dial_string "${UUID[$ext]}" "$new"
    clear_directory_cache "$ext" "${DOMAIN[$ext]}"
    say "${ext}: dial string updated"
  else
    say "${ext}: would set the dial string to '${new}' and clear its cached directory entry"
  fi
done

# ---------------------------------------------------------------- verify
if [ "$MODE" = "apply" ]; then
  step "Verify"
  for ext in "${EXTENSIONS[@]}"; do
    stored="$(db "select coalesce(dial_string,'') from v_extensions where extension_uuid = '${UUID[$ext]}'")"
    case "$stored" in *rtp_secure_media=*) say "${ext}: stored in the database: ${stored}" ;; *) say "WARNING: ${ext}: the database does not show rtp_secure_media" ;; esac
    live="$(fs "user_data ${ext}@${DOMAIN[$ext]} param dial-string" | head -1)"
    case "$live" in
      *rtp_secure_media=*) say "${ext}: FreeSWITCH now uses: ${live}" ;;
      *) say "NOTE: ${ext}: FreeSWITCH still reports '${live}'. The directory may be cached; in the web UI open the extension and press Save once, or run: fs_cli -x 'reloadxml'" ;;
    esac
  done
  say ""
  say "Test: call the extension from a phone that requires SRTP. A phone registered as the extension should ring."
  say "In fs_cli, during the call: 'sofia status profile internal reg <ext>' and 'show channels' (look for secure=srtp in the SDP of the callee leg: 'sofia global siptrace on')."
  say "undo with: $0 --rollback"
else
  say ""
  say "Dry run only: nothing was changed. Run with --apply to make the change."
fi
