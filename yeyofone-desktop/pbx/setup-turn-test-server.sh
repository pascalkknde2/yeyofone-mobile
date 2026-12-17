#!/usr/bin/env bash
# Sets up a small TURN relay (coturn) on the PBX host so the desktop app's relay-only media can be
# tested. Run as root on the PBX. UDP only, one test account, a 100-port relay range.
#
#   setup-turn-test-server.sh              dry run: checks everything, changes nothing
#   setup-turn-test-server.sh --apply      install and start it
#   setup-turn-test-server.sh --rollback   stop it, restore the saved files, remove the firewall rules
#
# The test password is written to /root/turn-test-credentials (mode 600) and never printed.
# Open UDP 3478 and the relay range below in any provider-level firewall as well.
set -euo pipefail
# The checks below read command output, so fix the language it comes in.
export LC_ALL=C

TURN_PORT=3478
RELAY_MIN=49152
RELAY_MAX=49252
REALM="sysinfos.co.uk"
TURN_USER="yeyofone-test"
CRED_FILE=/root/turn-test-credentials
CONF=/etc/turnserver.conf
DEFAULTS=/etc/default/coturn
BACKUP_ROOT=/root/turn-backup

mode="dry-run"
case "${1:-}" in
    "") ;;
    --apply) mode="apply" ;;
    --rollback) mode="rollback" ;;
    *) echo "usage: $0 [--apply|--rollback]" >&2; exit 2 ;;
esac

say() { printf '%s\n' "$*"; }
# Reads all of its input, so a matching early line cannot break the pipe under pipefail.
matches() { grep -E "$1" >/dev/null; }
# Column 4 of `ss -lnu` is the local address:port.
udp_listening() { ss -lnu | awk '{print $4}' | matches "$1"; }
ok() { printf '  ok    %s\n' "$*"; }
bad() { printf '  FAIL  %s\n' "$*"; failures=$((failures + 1)); }
failures=0
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }

rule_present() { iptables -C INPUT -p udp -m udp --dport "$1" -j ACCEPT 2>/dev/null; }
add_rule() { rule_present "$1" || iptables -A INPUT -p udp -m udp --dport "$1" -j ACCEPT; }
drop_rule() { while rule_present "$1"; do iptables -D INPUT -p udp -m udp --dport "$1" -j ACCEPT; done; }
persist_rules() {
    if command -v netfilter-persistent >/dev/null 2>&1; then
        netfilter-persistent save >/dev/null && say "  firewall rules saved with netfilter-persistent"
    else
        say "  note: netfilter-persistent is not installed, so the firewall rules last until the next reboot"
    fi
}

rollback() {
    latest="$(ls -1d "$BACKUP_ROOT"/* 2>/dev/null | tail -1 || true)"
    say "== rollback"
    systemctl stop coturn 2>/dev/null || true
    systemctl disable coturn 2>/dev/null || true
    if [ -n "$latest" ] && [ -f "$latest/turnserver.conf.old" ]; then cp -p "$latest/turnserver.conf.old" "$CONF"; say "  restored $CONF"; fi
    if [ -n "$latest" ] && [ -f "$latest/created-conf" ]; then rm -f "$CONF"; say "  removed the config this script created"; fi
    if [ -n "$latest" ] && [ -f "$latest/coturn-defaults.old" ]; then cp -p "$latest/coturn-defaults.old" "$DEFAULTS"; fi
    drop_rule "$TURN_PORT"
    drop_rule "${RELAY_MIN}:${RELAY_MAX}"
    persist_rules
    rm -f "$CRED_FILE"
    say "  coturn stopped and disabled; the package is left installed (apt-get purge coturn removes it)"
}
if [ "$mode" = rollback ]; then
    rollback
    exit 0
fi

say "== preflight ($mode)"
. /etc/os-release
case "$ID" in debian|ubuntu) ok "OS: $PRETTY_NAME" ;; *) bad "unsupported OS: $PRETTY_NAME" ;; esac
if dpkg -s coturn >/dev/null 2>&1; then ok "coturn already installed"
elif apt-cache policy coturn 2>/dev/null | matches "Candidate: [0-9]"; then ok "coturn available from apt"
else bad "coturn is not available from apt"; fi
if udp_listening ":${TURN_PORT}\$"; then bad "UDP ${TURN_PORT} already has a listener"; else ok "UDP ${TURN_PORT} is free"; fi
if udp_listening ":(4915[2-9]|491[6-9][0-9]|492[0-4][0-9]|49252)\$"; then bad "something listens inside the relay range"; else ok "relay range ${RELAY_MIN}-${RELAY_MAX} is free"; fi
PUBLIC_IP="$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p' | head -1)"
if [ -n "$PUBLIC_IP" ] && ip -4 addr show | matches "inet ${PUBLIC_IP}/"; then ok "listening address ${PUBLIC_IP} is on this host (no NAT in front of it)"; else bad "could not find the host's public IPv4 address"; fi
case "$PUBLIC_IP" in 10.*|192.168.*|172.1[6-9].*|172.2[0-9].*|172.3[0-1].*) bad "${PUBLIC_IP} is a private address; coturn would need external-ip" ;; esac
command -v iptables >/dev/null 2>&1 && ok "iptables present" || bad "iptables missing"
if rule_present "$TURN_PORT"; then ok "UDP ${TURN_PORT} already accepted by the firewall"; else say "  will   add a firewall rule for UDP ${TURN_PORT}"; fi
if rule_present "${RELAY_MIN}:${RELAY_MAX}"; then ok "relay range already accepted by the firewall"; else say "  will   add a firewall rule for UDP ${RELAY_MIN}:${RELAY_MAX}"; fi
[ -f "$CONF" ] && say "  note: $CONF exists and will be backed up first"

if [ "$failures" -gt 0 ]; then say "== $failures check(s) failed; nothing changed"; exit 1; fi
if [ "$mode" = dry-run ]; then say "== dry run complete; nothing changed. Re-run with --apply."; exit 0; fi

say "== apply"
ts="$(date +%Y%m%d-%H%M%S)"
backup="$BACKUP_ROOT/$ts"
mkdir -p "$backup"
chmod 700 "$BACKUP_ROOT"
if [ -f "$CONF" ]; then cp -p "$CONF" "$backup/turnserver.conf.old"; else : > "$backup/created-conf"; fi
[ -f "$DEFAULTS" ] && cp -p "$DEFAULTS" "$backup/coturn-defaults.old"
iptables-save > "$backup/iptables.before"
say "  backup in $backup"

on_error() {
    echo "== apply failed; rolling back" >&2
    rollback || true
}
trap on_error ERR

DEBIAN_FRONTEND=noninteractive apt-get install -y coturn >/dev/null
say "  coturn installed"
if [ -f "$DEFAULTS" ]; then
    if grep -q '^#\?TURNSERVER_ENABLED' "$DEFAULTS"; then sed -i 's/^#\?TURNSERVER_ENABLED=.*/TURNSERVER_ENABLED=1/' "$DEFAULTS"; else echo "TURNSERVER_ENABLED=1" >> "$DEFAULTS"; fi
fi

PASSWORD="$(openssl rand -hex 16)"
umask 077
printf 'server=%s:%s\nuser=%s\npassword=%s\nrealm=%s\nrelay-range=udp %s-%s\n' "$PUBLIC_IP" "$TURN_PORT" "$TURN_USER" "$PASSWORD" "$REALM" "$RELAY_MIN" "$RELAY_MAX" > "$CRED_FILE"
cat > "$CONF" <<EOF
# Written by setup-turn-test-server.sh: a UDP-only relay for testing, one account.
listening-port=${TURN_PORT}
listening-ip=${PUBLIC_IP}
relay-ip=${PUBLIC_IP}
min-port=${RELAY_MIN}
max-port=${RELAY_MAX}
fingerprint
lt-cred-mech
realm=${REALM}
user=${TURN_USER}:${PASSWORD}
no-tls
no-dtls
no-tcp-relay
no-cli
no-multicast-peers
user-quota=20
total-quota=50
simple-log
EOF
chown root:turnserver "$CONF" 2>/dev/null || true
chmod 640 "$CONF"
unset PASSWORD
say "  config written; test credentials saved to $CRED_FILE (mode 600, not printed)"

add_rule "$TURN_PORT"
add_rule "${RELAY_MIN}:${RELAY_MAX}"
persist_rules

systemctl enable coturn >/dev/null 2>&1
systemctl restart coturn
for _ in $(seq 1 20); do
    udp_listening ":${TURN_PORT}\$" && break
    sleep 0.5
done
udp_listening ":${TURN_PORT}\$" || { echo "coturn did not start listening" >&2; false; }
trap - ERR
say "  coturn is listening on UDP ${PUBLIC_IP}:${TURN_PORT}"
say "== done. Credentials: $CRED_FILE. Undo with: $0 --rollback"
