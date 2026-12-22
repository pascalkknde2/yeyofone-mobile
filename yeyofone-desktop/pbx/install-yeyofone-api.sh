#!/bin/bash
# Installs (or updates) the YeyoFone pages on the FusionPBX server:
#   /var/www/fusionpbx/app/yeyofone/api.php   the add-on the apps talk to
#   /var/www/fusionpbx/app/yeyofone/meet.php   the page a meeting invitation link opens
# Run from the yeyofone-desktop folder, with SSH set to reach the PBX as root, for example:
#   SSH="ssh root@pbx.example.com" pbx/install-yeyofone-api.sh
# Each file is syntax-checked on the server before it replaces the old one.
# Undo: ssh to the PBX and remove /var/www/fusionpbx/app/yeyofone.
set -euo pipefail
: "${SSH:?Set SSH to the ssh command that reaches the PBX, e.g. SSH=\"ssh root@pbx\"}"
here=$(cd "$(dirname "$0")" && pwd)
for page in api.php meet.php; do
  $SSH "set -e
dir=/var/www/fusionpbx/app/yeyofone
mkdir -p \"\$dir\"
cat > \"\$dir/$page.new\"
php -l \"\$dir/$page.new\"
mv \"\$dir/$page.new\" \"\$dir/$page\"
chown -R www-data:www-data \"\$dir\"
chmod 755 \"\$dir\"; chmod 644 \"\$dir/$page\"
echo \"Installed \$dir/$page\"" < "$here/yeyofone/$page"
done
