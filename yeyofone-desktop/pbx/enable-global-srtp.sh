#!/usr/bin/env bash
#
# Make the whole FusionPBX offer SRTP (SDES) on every call, by setting the global FreeSWITCH variable
# rtp_secure_media. Use this only if the per-extension script (enable-extension-srtp.sh) did not work.
#
# Why: with TLS + "Require SRTP", the phone's leg to the PBX is encrypted, but the PBX still offered plain
# RTP to the callee, and a callee that requires SRTP answers 488 Not Acceptable Here (seen 2026-12-19,
# both iPhone 1008 -> Samsung 1001 and Samsung 1001 -> iPhone 1008).
#
# Run on the PBX as root:
#   ./enable-global-srtp.sh                  dry run: checks everything, lists the devices that would be affected
#   ./enable-global-srtp.sh --apply          make the change (value "true")
#   ./enable-global-srtp.sh --optional --apply   value "optional": offer SRTP but accept plain RTP
#   ./enable-global-srtp.sh --rollback       undo it using the newest backup
#
# What --apply changes (nothing else):
#   1. The FusionPBX variable rtp_secure_media (Advanced > Variables) in the database and in vars.xml.
#   2. reloadxml, so FreeSWITCH reads it. No SIP profile restart: nobody is dropped, and the variable is
#      read when each call is set up, so it applies to the next call.
#
# READ THIS FIRST. This is global:
#   "true"      every call leg the PBX makes or accepts must use SRTP. A phone, trunk or gateway that cannot do
#               SDES SRTP will fail to call or be called. That includes SIP trunks to a carrier, if you have any.
#               Voicemail, IVR and the echo test (*9196) are PBX legs and keep working for SRTP phones.
#   "optional"  the PBX offers SRTP and falls back to plain RTP for devices that cannot do it, so nothing
#               breaks. But a PJSIP app set to "Require SRTP" (this project's apps) may refuse an offer that is
#               not RTP/SAVP, so "optional" may not fix the 488.
# The dry run lists the devices registered right now and their user agents, so you can see who would be affected.
# Trunks are not shown; check Accounts > Gateways yourself before using "true".

set -euo pipefail
export LC_ALL=C

VARS="/etc/freeswitch/vars.xml"
EVENT_SOCKET_CONF="/etc/freeswitch/autoload_configs/event_socket.conf.xml"
BACKUP_ROOT="/root/global-srtp-backup"
VAR_NAME="rtp_secure_media"
VAR_CATEGORY="Media"
VALUE="true"
MODE="dry"

for arg in "$@"; do
  case "$arg" in
    --apply) MODE="apply" ;;
    --rollback) MODE="rollback" ;;
    --optional) VALUE="optional" ;;
    -h|--help) sed -n '2,32p' "$0"; exit 0 ;;
    *) echo "usage: $0 [--apply | --rollback] [--optional]"; exit 2 ;;
  esac
done

say()  { printf '%s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
step() { printf '\n== %s\n' "$*"; }

[ "$(id -u)" -eq 0 ] || fail "run as root"

fs_password() { sed -n 's/.*name="password" value="\([^"]*\)".*/\1/p' "$EVENT_SOCKET_CONF" | head -1; }
fs() { fs_cli -p "$(fs_password)" -x "$1" 2>&1; }
db() { (cd /tmp && sudo -u postgres psql fusionpbx -At -v ON_ERROR_STOP=1 -c "$1"); }
act() { if [ "$MODE" = "apply" ]; then "$@"; else say "  would run: $*"; fi; }

latest_backup() { ls -1d "${BACKUP_ROOT}"/*/ 2>/dev/null | sort | tail -1; }
var_row_count() { db "select count(*) from v_vars where var_name='${VAR_NAME}'"; }
var_row_value() { db "select var_value from v_vars where var_name='${VAR_NAME}' limit 1"; }
vars_xml_has() { grep -q "data=\"${VAR_NAME}=" "$VARS"; }
global_value() { fs "global_getvar ${VAR_NAME}" | head -1; }

# FusionPBX stores the variable in v_vars and also writes it to vars.xml; keep both the same.
set_var() { # $1 = value
  if [ "$(var_row_count)" -gt 0 ]; then
    db "update v_vars set var_value='$1', var_enabled='true' where var_name='${VAR_NAME}'" >/dev/null
  else
    db "insert into v_vars (var_uuid, var_category, var_name, var_value, var_command, var_hostname, var_enabled, var_order, var_description)
        values (gen_random_uuid(), '${VAR_CATEGORY}', '${VAR_NAME}', '$1', 'set', null, 'true', 90, 'SRTP on all calls (enable-global-srtp.sh)')" >/dev/null
  fi
  if vars_xml_has; then
    sed -i "s#data=\"${VAR_NAME}=[a-z]*\"#data=\"${VAR_NAME}=$1\"#" "$VARS"
  else
    # After the last <X-PRE-PROCESS cmd="set" .../> line, so it is read with the other settings.
    last="$(grep -n '<X-PRE-PROCESS cmd="set"' "$VARS" | tail -1 | cut -d: -f1)"
    [ -n "$last" ] || fail "no <X-PRE-PROCESS cmd=\"set\"> line found in ${VARS}"
    sed -i "${last}a\\  <X-PRE-PROCESS cmd=\"set\" data=\"${VAR_NAME}=$1\"/>" "$VARS"
  fi
}

remove_var() {
  db "delete from v_vars where var_name='${VAR_NAME}' and var_description like 'SRTP on all calls%'" >/dev/null
  sed -i "/data=\"${VAR_NAME}=[a-z]*\"/d" "$VARS"
}

reload() {
  fs "reloadxml" | head -2
}

# ---------------------------------------------------------------- rollback
if [ "$MODE" = "rollback" ]; then
  B="$(latest_backup)"; [ -n "$B" ] || fail "no backup found in ${BACKUP_ROOT}"
  step "Rolling back using ${B}"
  cp -p "${B}vars.xml" "$VARS"
  case "$(cat "${B}row.state")" in
    absent) db "delete from v_vars where var_name='${VAR_NAME}'" >/dev/null ;;
    *) db "update v_vars set var_value='$(cat "${B}row.value")' where var_name='${VAR_NAME}'" >/dev/null ;;
  esac
  reload
  # reloadxml re-reads vars.xml but does not remove a variable that is no longer in it.
  if ! vars_xml_has; then fs "global_setvar ${VAR_NAME}=" >/dev/null; fi
  say "vars.xml restored. ${VAR_NAME} in FreeSWITCH now: '$(global_value)' (empty means unset)"
  exit 0
fi

# ---------------------------------------------------------------- preflight
step "Preflight (read-only)"
fs "status" | grep -q "UP" || fail "FreeSWITCH did not answer on the event socket"
say "FreeSWITCH event socket works"
[ -r "$VARS" ] || fail "cannot read ${VARS}"
grep -q '<X-PRE-PROCESS cmd="set"' "$VARS" || fail "${VARS} has no <X-PRE-PROCESS cmd=\"set\"> lines; this is not the layout the script expects"
say "vars.xml present: $(vars_xml_has && grep "data=\"${VAR_NAME}=" "$VARS" | head -1 | sed 's/^ *//' || echo "no ${VAR_NAME} line yet")"

ROWS="$(var_row_count)"
if [ "$ROWS" -gt 0 ]; then say "v_vars row exists, current value: '$(var_row_value)'"; else say "v_vars has no ${VAR_NAME} row yet (it will be added)"; fi
db "select 1 from information_schema.columns where table_name='v_vars' and column_name='var_uuid'" | grep -q 1 || fail "v_vars does not have the columns this script expects; add the variable in the web UI instead (Advanced > Variables: category ${VAR_CATEGORY}, name ${VAR_NAME}, value ${VALUE}, command set) and run: fs_cli -x reloadxml"
db "select gen_random_uuid()" >/dev/null 2>&1 || fail "gen_random_uuid() is not available in this PostgreSQL; add the variable in the web UI instead"
say "FreeSWITCH's current value: '$(global_value)'"

say ""
say "Devices registered now (these will be asked for SRTP on every call; the value is '${VALUE}'):"
fs "sofia status profile internal reg" | awk '/^User:/ {u=$2} /^Agent:/ {sub(/^Agent:[ \t]*/,""); print "  " u "  " $0}' | sort | uniq -c | sed 's/^/  /' || true
say ""
say "Check by hand: Accounts > Gateways (carrier trunks must support SDES SRTP) and any desk phones in the list above."

# ---------------------------------------------------------------- plan / apply
step "Changes (${MODE})"

if [ "$MODE" = "apply" ]; then
  B="${BACKUP_ROOT}/$(date +%Y%m%d-%H%M%S)/"
  mkdir -p "$B"; chmod 700 "$BACKUP_ROOT" "$B"
  cp -p "$VARS" "${B}vars.xml"
  if [ "$ROWS" -gt 0 ]; then printf 'present' > "${B}row.state"; printf '%s' "$(var_row_value)" > "${B}row.value"; else printf 'absent' > "${B}row.state"; : > "${B}row.value"; fi
  say "backup written to ${B}"
fi

say "1. set ${VAR_NAME}=${VALUE} in the database and ${VARS}"
act set_var "$VALUE"
say "2. reloadxml"
act reload

# ---------------------------------------------------------------- verify
if [ "$MODE" = "apply" ]; then
  step "Verify"
  got="$(global_value)"
  if [ "$got" = "$VALUE" ]; then
    say "FreeSWITCH now reports ${VAR_NAME}='${got}'"
  else
    say "WARNING: FreeSWITCH reports ${VAR_NAME}='${got}', expected '${VALUE}'. Try: fs_cli -x 'global_setvar ${VAR_NAME}=${VALUE}' (lasts until FreeSWITCH restarts) and tell the developer."
  fi
  say "vars.xml: $(grep "data=\"${VAR_NAME}=" "$VARS" | head -1 | sed 's/^ *//')"
  say "registrations still present: $(fs 'sofia status profile internal reg' | grep -c '^Call-ID' || true)"
  say ""
  say "Test: place a call between two SRTP phones. If something that used to work stops working, undo with: $0 --rollback"
else
  say ""
  say "Dry run only: nothing was changed. Run with --apply to make the change."
fi
