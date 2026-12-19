#!/usr/bin/env bash
# Live test of call transfer and merge against the PBX: three staging extensions register from this
# computer and run one scenario (blind | attended | declined | merge). The extensions' SIP
# passwords are read from the PBX over SSH into environment variables only; nothing is printed.
# Each endpoint records its calls (the test tones only) into the logs folder.
#
#   SSHPASS=... pbx/run-transfer-test.sh <scenario> <A-ext> <B-ext> <C-ext> [host] [port]
#
# A calls B and moves B to C. The three extensions must be free: no forwarding, no DND.
set -euo pipefail
scenario=${1:?blind|attended|declined|merge}
a=${2:?A extension}; b=${3:?B extension}; c=${4:?C extension}
host=${5:-sysinfos.co.uk}; port=${6:-5061}
pbx=${PBX_SSH:-root@84.247.130.32}
here=$(cd "$(dirname "$0")/.." && pwd)
logs=${LOGS:-$(mktemp -d)}
remote() { sshpass -e ssh -o StrictHostKeyChecking=no "$pbx" "$@" 2> >(grep -v 'perl: warning\|LANGUAGE\|LC_ALL\|LC_CTYPE\|LANG =\|locale\|are supported' >&2); }
secret() { remote "su - postgres -c \"psql -d fusionpbx -At -c \\\"select password from v_extensions where extension='$1'\\\"\"" | tail -1; }
cd "$here"
cargo build -q -p yeyofone-voip --locked --example transfer_fixture
bin=target/debug/examples/transfer_fixture
epoch=$(( $(python3 -c 'import time;print(int(time.time()*1000))') + 25000 ))
for pair in "A:$a" "B:$b" "C:$c"; do
  role=${pair%%:*}; ext=${pair##*:}
  # The PBX offers plain audio on the legs it bridges to B and C, which must accept it.
  srtp=1; [ "$role" != A ] && srtp=0
  ( YF_SIP_PASSWORD=$(secret "$ext") YF_REQUIRE_SRTP=$srtp YF_REC_DIR="$logs" \
      "$bin" "$host" "$port" "$ext" "$role" "$scenario" "$epoch" "$b" "$c" > "$logs/$role.log" 2>&1 ) &
done
wait
python3 pbx/check-transfers.py "$scenario" "$logs" || status=$?
echo "logs in $logs"
exit "${status:-0}"
