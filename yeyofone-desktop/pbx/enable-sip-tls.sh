#!/usr/bin/env bash
#
# Enable SIP over TLS (port 5061) on the FusionPBX "internal" SIP profile, using the
# Let's Encrypt certificate that already exists for the PBX domain.
#
# Run on the PBX as root:
#   ./enable-sip-tls.sh              dry run: checks everything and prints what it would change
#   ./enable-sip-tls.sh --apply      make the change
#   ./enable-sip-tls.sh --rollback   undo it using the newest backup
#
# What --apply changes (nothing else):
#   1. Builds /etc/freeswitch/tls/agent.pem (certificate chain + private key) and cafile.pem.
#   2. Sets the FusionPBX variable internal_ssl_enable to true, in the database and in vars.xml,
#      and clears the cached SIP profile XML (it has tls=false baked in).
#   3. Installs a certbot deploy hook so a renewed certificate is picked up by FreeSWITCH.
#   4. Restarts the internal SIP profile. Registered phones drop for a few seconds and re-register.
#
# It does not touch the firewall: TCP 5060-5091 is already accepted, which covers 5061.
# It does not change TLS versions, SRTP or any extension. If TLS does not come up after the
# restart (it waits for the restart to finish first), it restores the previous settings and
# removes the files it created.

set -euo pipefail
export LC_ALL=C

DOMAIN="sysinfos.co.uk"
LIVE="/etc/letsencrypt/live/${DOMAIN}"
TLS_DIR="/etc/freeswitch/tls"
VARS="/etc/freeswitch/vars.xml"
EVENT_SOCKET_CONF="/etc/freeswitch/autoload_configs/event_socket.conf.xml"
HOOK="/etc/letsencrypt/renewal-hooks/deploy/freeswitch-sip-tls.sh"
BACKUP_ROOT="/root/sip-tls-backup"
VAR_NAME="internal_ssl_enable"
VAR_CATEGORY="SIP Profile: Internal"
TLS_PORT=5061

MODE="dry"
case "${1:-}" in
  "") ;;
  --apply) MODE="apply" ;;
  --rollback) MODE="rollback" ;;
  *) echo "usage: $0 [--apply | --rollback]"; exit 2 ;;
esac

say()  { printf '%s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
step() { printf '\n== %s\n' "$*"; }

[ "$(id -u)" -eq 0 ] || fail "run as root"

fs_password() { sed -n 's/.*name="password" value="\([^"]*\)".*/\1/p' "$EVENT_SOCKET_CONF" | head -1; }
fs() { fs_cli -p "$(fs_password)" -x "$1" 2>&1; }
db() { (cd /tmp && sudo -u postgres psql fusionpbx -At -v ON_ERROR_STOP=1 -c "$1"); }
fs_owner() { ps -o user= -C freeswitch | head -1 | tr -d ' '; }
listening() { ss -lnt 2>/dev/null | awk '{print $4}' | grep -q ":${TLS_PORT}\$"; }

# Wrapper for every change: prints in a dry run, executes in --apply.
act() {
  if [ "$MODE" = "apply" ]; then "$@"; else say "  would run: $*"; fi
}

current_var() {
  db "select var_value from v_vars where var_name='${VAR_NAME}' and var_category='${VAR_CATEGORY}'"
}

set_var() { # $1 = true|false: database and vars.xml together
  db "update v_vars set var_value='$1' where var_name='${VAR_NAME}' and var_category='${VAR_CATEGORY}'" >/dev/null
  sed -i "s#data=\"${VAR_NAME}=[a-z]*\"#data=\"${VAR_NAME}=$1\"#" "$VARS"
}

restart_internal() {
  fs "sofia profile internal restart" | head -2
}

# A profile restart waits for the old profile's worker thread to stop (about 30 seconds on this
# PBX), so wait for the profile to be running again before judging the result.
profile_running() { fs "sofia status" | grep -Eq '^[[:space:]]*internal[[:space:]]+profile.*RUNNING'; }
wait_for_profile() {
  local i
  for i in $(seq 1 120); do profile_running && return 0; sleep 1; done
  return 1
}
wait_for_tls() {
  local i
  for i in $(seq 1 30); do listening && return 0; sleep 1; done
  return 1
}
restart_and_wait() {
  restart_internal
  sleep 3
  wait_for_profile || fail "the internal profile did not come back within 120 seconds; check the FreeSWITCH log"
}

# FusionPBX builds the SIP profile XML from the database, expands the $${...} variables itself and
# caches the result in a file. A cached copy made while internal_ssl_enable was false keeps
# "tls=false" whatever the variable says, so the cache has to be cleared together with the change.
CACHE_DIR="/var/cache/fusionpbx"
sofia_cache_files() { ls -1 "${CACHE_DIR}"/*configuration.sofia.conf 2>/dev/null || true; }
clear_sofia_cache() { local f; for f in $(sofia_cache_files); do rm -f "$f"; done; }
restore_sofia_cache() { # $1 = backup dir: put back the cached copy saved there, or just clear it
  local f
  clear_sofia_cache
  if [ -d "${1}cache" ]; then
    for f in "${1}cache"/*; do if [ -e "$f" ]; then cp -p "$f" "${CACHE_DIR}/$(basename "$f")"; fi; done
  fi
}

latest_backup() { ls -1d "${BACKUP_ROOT}"/*/ 2>/dev/null | sort | tail -1; }

# ---------------------------------------------------------------- rollback
if [ "$MODE" = "rollback" ]; then
  B="$(latest_backup)"; [ -n "$B" ] || fail "no backup found in ${BACKUP_ROOT}"
  step "Rolling back using ${B}"
  cp -p "${B}vars.xml" "$VARS"
  set_var "$(cat "${B}${VAR_NAME}.value")"
  restore_sofia_cache "$B"
  rm -f "$HOOK"
  for f in agent.pem cafile.pem; do
    if [ -f "${B}created-${f}" ]; then rm -f "${TLS_DIR}/${f}"; fi
  done
  restart_and_wait
  say "internal profile restarted. ${VAR_NAME} is now $(current_var). TLS listener present: $(listening && echo yes || echo no)"
  exit 0
fi

# ---------------------------------------------------------------- preflight
step "Preflight (read-only)"

for f in cert.pem chain.pem fullchain.pem privkey.pem; do
  [ -r "${LIVE}/${f}" ] || fail "missing ${LIVE}/${f}"
done
say "certificate files present in ${LIVE}"

openssl x509 -in "${LIVE}/cert.pem" -noout -checkend $((14*86400)) >/dev/null \
  || fail "the certificate expires in less than 14 days; renew it first"
say "certificate valid for at least 14 more days: $(openssl x509 -in "${LIVE}/cert.pem" -noout -enddate)"

openssl x509 -in "${LIVE}/cert.pem" -noout -ext subjectAltName 2>/dev/null | grep -q "DNS:${DOMAIN}" \
  || fail "the certificate does not cover ${DOMAIN}"
say "certificate covers ${DOMAIN}"

cert_key="$(openssl x509 -in "${LIVE}/cert.pem" -noout -pubkey | openssl sha256)"
priv_key="$(openssl pkey -in "${LIVE}/privkey.pem" -pubout | openssl sha256)"
[ "$cert_key" = "$priv_key" ] || fail "the private key does not match the certificate"
say "private key matches the certificate"

OWNER="$(fs_owner)"; [ -n "$OWNER" ] || fail "FreeSWITCH is not running"
say "FreeSWITCH runs as ${OWNER}"

fs "status" | grep -q "UP" || fail "FreeSWITCH did not answer on the event socket"
say "event socket works"

CUR="$(current_var)"; [ -n "$CUR" ] || fail "FusionPBX variable ${VAR_NAME} (${VAR_CATEGORY}) not found"
say "${VAR_NAME} is currently: ${CUR}"
grep -q "data=\"${VAR_NAME}=" "$VARS" || fail "${VAR_NAME} is not in ${VARS}"

if listening; then say "note: something already listens on TCP ${TLS_PORT}"; else say "nothing listens on TCP ${TLS_PORT} yet (expected)"; fi
iptables -S INPUT | grep -q -- "--dport 5060:5091 -j ACCEPT" \
  && say "firewall already accepts TCP 5060-5091 (covers ${TLS_PORT})" \
  || say "WARNING: no firewall rule covering TCP ${TLS_PORT} was found; open it before testing from a phone"

say "registrations that will drop for a few seconds on restart: $(fs 'sofia status profile internal reg' | grep -c '^Call-ID' || true)"

# ---------------------------------------------------------------- plan / apply
step "Changes (${MODE})"

if [ "$MODE" = "apply" ]; then
  B="${BACKUP_ROOT}/$(date +%Y%m%d-%H%M%S)/"
  mkdir -p "$B"; chmod 700 "$BACKUP_ROOT" "$B"
  cp -p "$VARS" "${B}vars.xml"
  printf '%s' "$CUR" > "${B}${VAR_NAME}.value"
  for f in agent.pem cafile.pem; do
    if [ -f "${TLS_DIR}/${f}" ]; then cp -p "${TLS_DIR}/${f}" "${B}${f}.old"; else : > "${B}created-${f}"; fi
  done
  mkdir -p "${B}cache"
  for f in $(sofia_cache_files); do cp -p "$f" "${B}cache/"; done
  say "backup written to ${B}"
fi

say "1. certificate files for FreeSWITCH"
if [ "$MODE" = "apply" ]; then
  ( umask 027
    cat "${LIVE}/fullchain.pem" "${LIVE}/privkey.pem" > "${TLS_DIR}/agent.pem"
    cp "${LIVE}/chain.pem" "${TLS_DIR}/cafile.pem" )
  chown "${OWNER}:${OWNER}" "${TLS_DIR}/agent.pem" "${TLS_DIR}/cafile.pem"
  chmod 640 "${TLS_DIR}/agent.pem" "${TLS_DIR}/cafile.pem"
else
  say "  would write ${TLS_DIR}/agent.pem (fullchain + key) and ${TLS_DIR}/cafile.pem, owner ${OWNER}, mode 640"
fi

say "2. ${VAR_NAME}=true in the database and ${VARS}, and clear the cached SIP profile XML"
act set_var true
act clear_sofia_cache

say "3. certbot deploy hook ${HOOK}"
if [ "$MODE" = "apply" ]; then
  cat > "$HOOK" <<'HOOK_EOF'
#!/usr/bin/env bash
# After certbot renews the PBX certificate, rebuild the FreeSWITCH TLS files and restart the
# internal SIP profile so it serves the new certificate.
set -euo pipefail
DOMAIN="__DOMAIN__"
case "${RENEWED_LINEAGE:-}" in */"$DOMAIN") ;; *) exit 0 ;; esac
TLS_DIR="__TLS_DIR__"
OWNER="$(ps -o user= -C freeswitch | head -1 | tr -d ' ')"
( umask 027
  cat "$RENEWED_LINEAGE/fullchain.pem" "$RENEWED_LINEAGE/privkey.pem" > "$TLS_DIR/agent.pem"
  cp "$RENEWED_LINEAGE/chain.pem" "$TLS_DIR/cafile.pem" )
chown "$OWNER:$OWNER" "$TLS_DIR/agent.pem" "$TLS_DIR/cafile.pem"
chmod 640 "$TLS_DIR/agent.pem" "$TLS_DIR/cafile.pem"
PW="$(sed -n 's/.*name="password" value="\([^"]*\)".*/\1/p' __EVENT_SOCKET_CONF__ | head -1)"
fs_cli -p "$PW" -x "sofia profile internal restart" >/dev/null 2>&1
HOOK_EOF
  sed -i "s#__DOMAIN__#${DOMAIN}#; s#__TLS_DIR__#${TLS_DIR}#; s#__EVENT_SOCKET_CONF__#${EVENT_SOCKET_CONF}#" "$HOOK"
  chmod 750 "$HOOK"
else
  say "  would install a hook that rebuilds agent.pem and restarts the internal profile after a renewal"
fi

say "4. restart the internal SIP profile"
if [ "$MODE" = "apply" ]; then
  restart_and_wait
  if wait_for_tls; then
    say "   TLS listener is up on ${TLS_PORT}"
  else
    say "   TLS did not come up: restoring the previous settings"
    cp -p "${B}vars.xml" "$VARS"; set_var "$CUR"; restore_sofia_cache "$B"
    rm -f "$HOOK"
    for f in agent.pem cafile.pem; do
      if [ -f "${B}created-${f}" ]; then rm -f "${TLS_DIR}/${f}"; elif [ -f "${B}${f}.old" ]; then cp -p "${B}${f}.old" "${TLS_DIR}/${f}"; fi
    done
    restart_and_wait
    fail "rolled back; check: tail -50 /var/log/freeswitch/freeswitch.log"
  fi
else
  say "  would run: sofia profile internal restart, then wait for the profile to run again (up to 120 s) and for TCP ${TLS_PORT}; roll back automatically if it does not appear"
fi

# ---------------------------------------------------------------- verify
if [ "$MODE" = "apply" ]; then
  step "Verify"
  # The profile listens on the server's own address, not on 127.0.0.1.
  addr="$(ss -lnt | awk '{print $4}' | grep ":${TLS_PORT}\$" | head -1)"
  out="$(echo | timeout 20 openssl s_client -connect "${addr}" -servername "${DOMAIN}" -verify_hostname "${DOMAIN}" -CAfile /etc/ssl/certs/ca-certificates.crt 2>&1 || true)"
  echo "$out" | grep -E "Protocol|Cipher is|Verification|Verify return code|subject=|issuer=" | head -8 || true
  echo "$out" | grep -q "Verify return code: 0" \
    && say "the certificate chain verifies for ${DOMAIN}" \
    || say "WARNING: the chain did not verify; phones that check certificates will refuse this server"
  say "registrations after restart: $(fs 'sofia status profile internal reg' | grep -c '^Call-ID' || true)"
  say "undo with: $0 --rollback"
else
  say ""
  say "Dry run only: nothing was changed. Run with --apply to make the change."
fi
