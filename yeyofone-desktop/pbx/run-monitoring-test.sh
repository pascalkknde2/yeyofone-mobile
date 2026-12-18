#!/usr/bin/env bash
# Live test of Listen / Whisper / Barge against the PBX: three staging extensions register from
# this computer, the agent calls the callee, and the manager eavesdrops with *33<callee>. It reads
# the extensions' SIP passwords and the eavesdrop PIN from the PBX over SSH into environment
# variables only; nothing is printed. Each endpoint records its call (audio of the test tones only)
# into the logs folder.
#
#   SSHPASS=... pbx/run-monitoring-test.sh <agent-ext> <callee-ext> <manager-ext> [host] [port]
#
# Needs the repository's ssh settings (root password in SSHPASS), `cargo`, and a built native
# stack (see docs/pjsip-build.md). The three extensions must be free: no forwarding, no DND.
set -euo pipefail
agent=${1:?agent extension}; callee=${2:?callee extension}; manager=${3:?manager extension}
host=${4:-sysinfos.co.uk}; port=${5:-5061}
pbx=${PBX_SSH:-root@84.247.130.32}
here=$(cd "$(dirname "$0")/.." && pwd)
logs=${LOGS:-$(mktemp -d)}
remote() { sshpass -e ssh -o StrictHostKeyChecking=no "$pbx" "$@" 2> >(grep -v 'perl: warning\|LANGUAGE\|LC_ALL\|LC_CTYPE\|LANG =\|locale\|are supported' >&2); }
query() { remote "su - postgres -c \"psql -d fusionpbx -At -c \\\"$1\\\"\"" | tail -1; }
secret() { query "select password from v_extensions where extension='$1'"; }
pin=$(query "select regexp_replace(dialplan_detail_data, '^.*=', '') from v_dialplan_details where dialplan_uuid in (select dialplan_uuid from v_dialplans where dialplan_name = 'eavesdrop') and dialplan_detail_data ilike '%pin_number%' limit 1")
[ -n "$pin" ] || { echo "no eavesdrop PIN found"; exit 1; }
cd "$here"
cargo build -q -p yeyofone-voip --locked --example monitoring_fixture
bin=target/debug/examples/monitoring_fixture
epoch=$(( $(python3 -c 'import time;print(int(time.time()*1000))') + 25000 ))
for pair in "agent:$agent" "callee:$callee" "manager:$manager"; do
  role=${pair%%:*}; ext=${pair##*:}
  extra=""; [ "$role" = manager ] && extra="$pin"
  # The PBX offers plain audio on the leg it bridges to the callee, which must accept it.
  srtp=1; [ "$role" = callee ] && srtp=0
  ( YF_SIP_PASSWORD=$(secret "$ext") YF_EAVESDROP_PIN="$extra" YF_REQUIRE_SRTP=$srtp YF_REC_DIR="$logs" \
      "$bin" "$host" "$port" "$ext" "$role" "$epoch" "$callee" > "$logs/$role.log" 2>&1 ) &
done
wait
python3 pbx/check-monitoring.py "$logs" || status=$?
echo "logs in $logs"
exit "${status:-0}"
