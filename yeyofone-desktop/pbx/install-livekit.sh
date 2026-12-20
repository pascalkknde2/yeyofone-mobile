#!/usr/bin/env bash
# Installs the video meeting server (LiveKit) on the FusionPBX server, for the meeting rooms in the
# YeyoFone apps. The add-on (yeyofone/api.php) hands out the passes; this script sets up what they
# open: the server itself, its key, a TLS address and the firewall ports.
#
# Run on the PBX as root:
#   ./install-livekit.sh sysinfos.co.uk            dry run: checks and lists what would change
#   ./install-livekit.sh sysinfos.co.uk --apply    install (the name must have a Let's Encrypt certificate here)
#   ./install-livekit.sh --rollback                stop and remove everything it added
#
# What --apply adds (nothing of FusionPBX is edited):
#   /usr/local/bin/livekit-server            release 1.14.1 from GitHub, checksum-verified
#   /etc/livekit/livekit.yaml                its settings and a new random key
#   /etc/yeyofone/livekit.conf               the same key, readable by the add-on (www-data)
#   /etc/systemd/system/livekit.service
#   /etc/nginx/sites-enabled/yeyofone-livekit.conf   wss on port 7443, with the PBX's certificate
#   firewall: tcp 7443 and 7881, udp 7882 (marked "yeyofone-livekit")
# The firewall rules are saved only if netfilter-persistent is installed; otherwise run the script
# again after a reboot.
set -euo pipefail

VERSION=1.14.1
BIN=/usr/local/bin/livekit-server
CONF=/etc/livekit/livekit.yaml
ADDON=/etc/yeyofone/livekit.conf
UNIT=/etc/systemd/system/livekit.service
SITE=/etc/nginx/sites-enabled/yeyofone-livekit.conf
TAG=yeyofone-livekit
PORTS=(tcp:7443 tcp:7881 udp:7882)

die() { echo "error: $*" >&2; exit 1; }
rule() { echo "INPUT -p $1 --dport $2 -m comment --comment $TAG -j ACCEPT"; }
save_firewall() { command -v netfilter-persistent >/dev/null && netfilter-persistent save >/dev/null || echo "note: firewall rules are not saved across reboots"; }

[ "$(id -u)" = 0 ] || die "run as root"

if [ "${1:-}" = "--rollback" ]; then
  systemctl disable --now livekit 2>/dev/null || true
  rm -f "$UNIT" "$SITE" "$ADDON" "$CONF" "$BIN"
  for entry in "${PORTS[@]}"; do
    # shellcheck disable=SC2046
    while iptables -C $(rule "${entry%:*}" "${entry#*:}") 2>/dev/null; do iptables -D $(rule "${entry%:*}" "${entry#*:}"); done
  done
  save_firewall
  systemctl daemon-reload
  nginx -t && systemctl reload nginx
  echo "Removed. Meetings are off; calls were not touched."
  exit 0
fi

HOST="${1:-}"
[[ "$HOST" =~ ^[A-Za-z0-9.-]+$ ]] || die "usage: $0 <pbx host name> [--apply] | --rollback"
CERT=/etc/letsencrypt/live/$HOST
[ -r "$CERT/fullchain.pem" ] || die "no certificate at $CERT"
[ "$(uname -m)" = x86_64 ] || die "this script installs the x86_64 release only"
for tool in curl sha256sum openssl nginx iptables systemctl; do command -v "$tool" >/dev/null || die "$tool is missing"; done
if [ ! -e "$UNIT" ]; then
  for port in 7443 7880 7881 7882; do
    if ss -ltnuH | awk '{print $5}' | grep -qE ":$port\$"; then die "port $port is already in use"; fi
  done
fi

echo "Would install LiveKit $VERSION for wss://$HOST:7443 and open: ${PORTS[*]}"
[ "${2:-}" = "--apply" ] || { echo "Dry run: nothing changed. Add --apply to install."; exit 0; }

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
base=https://github.com/livekit/livekit/releases/download/v$VERSION
file=livekit_${VERSION}_linux_amd64.tar.gz
curl -fsSL -o "$work/$file" "$base/$file"
curl -fsSL -o "$work/checksums.txt" "$base/checksums.txt"
(cd "$work" && grep " $file\$" checksums.txt | sha256sum -c -) || die "checksum mismatch"
tar -xzf "$work/$file" -C "$work" livekit-server
install -m 0755 "$work/livekit-server" "$BIN"

id livekit >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin livekit
# Keep the key of an earlier install, so passes and server stay in step.
if [ -r "$ADDON" ]; then
  key=$(sed -n 's/^api_key = "\(.*\)"$/\1/p' "$ADDON"); secret=$(sed -n 's/^api_secret = "\(.*\)"$/\1/p' "$ADDON")
fi
key=${key:-API$(openssl rand -hex 6)}
secret=${secret:-$(openssl rand -hex 32)}

install -d -m 0755 /etc/livekit /etc/yeyofone
(umask 027
cat > "$CONF" <<YAML
port: 7880
bind_addresses: ["127.0.0.1"]
rtc:
  tcp_port: 7881
  udp_port: 7882
  use_external_ip: true
room:
  max_participants: 20
  empty_timeout: 60
keys:
  $key: $secret
YAML
printf 'url = "wss://%s:7443"\napi_key = "%s"\napi_secret = "%s"\n' "$HOST" "$key" "$secret" > "$ADDON")
chown root:livekit "$CONF"; chmod 640 "$CONF"
chown root:www-data "$ADDON"; chmod 640 "$ADDON"

cat > "$UNIT" <<UNITFILE
[Unit]
Description=LiveKit video meeting server
After=network-online.target
Wants=network-online.target

[Service]
User=livekit
ExecStart=$BIN --config $CONF
Restart=on-failure
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
UNITFILE

cat > "$SITE" <<NGINX
server {
    listen 7443 ssl;
    listen [::]:7443 ssl;
    server_name $HOST;
    ssl_certificate     $CERT/fullchain.pem;
    ssl_certificate_key $CERT/privkey.pem;
    # The pass is in the address; keep it out of the logs.
    access_log off;
    location / {
        proxy_pass http://127.0.0.1:7880;
        proxy_http_version 1.1;
        proxy_set_header Upgrade \$http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host \$host;
        proxy_read_timeout 3600s;
    }
}
NGINX
nginx -t || { rm -f "$SITE"; die "nginx refused the new site; removed it"; }

for entry in "${PORTS[@]}"; do
  # shellcheck disable=SC2046
  iptables -C $(rule "${entry%:*}" "${entry#*:}") 2>/dev/null || iptables -I $(rule "${entry%:*}" "${entry#*:}")
done
save_firewall

systemctl daemon-reload
systemctl enable --now livekit
systemctl restart livekit
systemctl reload nginx
# It looks up the server's public address before it listens, which takes a few seconds.
for _ in $(seq 30); do
  curl -fs -o /dev/null http://127.0.0.1:7880/ && break
  sleep 1
done
curl -fsS -o /dev/null http://127.0.0.1:7880/ || die "LiveKit isn't answering: journalctl -u livekit"
echo "Installed. Now install the add-on (pbx/install-yeyofone-api.sh), then join a room from an app."
