#!/usr/bin/env bash
# Creates a throwaway FusionPBX user with an API key, linked to ONE extension, so the YeyoFone
# add-on (call forwarding, voicemail...) can be tested end to end. Run as root on the PBX.
#
#   setup-forwarding-test-user.sh              dry run: checks everything, changes nothing
#   setup-forwarding-test-user.sh --apply      create the user, its key and the extension link
#   setup-forwarding-test-user.sh --rollback   remove them, and clear forwarding on that extension
#
# The API key is written to /root/yeyofone-forwarding-test-key (mode 600) and never printed.
# The user is in the ordinary "user" group, so it can only use what that group is allowed to.
set -euo pipefail
export LC_ALL=C

DOMAIN="sysinfos.co.uk"
EXTENSION="${YF_TEST_EXTENSION:-1007}"
USERNAME="yeyofone-api-test"
KEY_FILE=/root/yeyofone-forwarding-test-key

mode="dry-run"
case "${1:-}" in
    "") ;;
    --apply) mode="apply" ;;
    --rollback) mode="rollback" ;;
    *) echo "usage: $0 [--apply|--rollback]" >&2; exit 2 ;;
esac

[[ "$EXTENSION" =~ ^[0-9]{3,8}$ ]] || { echo "YF_TEST_EXTENSION must be digits" >&2; exit 2; }
psql_run() { sudo -u postgres psql fusionpbx -v ON_ERROR_STOP=1 -At "$@"; }
say() { printf '%s\n' "$*"; }

domain_uuid=$(psql_run -c "select domain_uuid from v_domains where domain_name='$DOMAIN'")
extension_uuid=$(psql_run -c "select extension_uuid from v_extensions where domain_uuid='$domain_uuid' and extension='$EXTENSION'")
group_uuid=$(psql_run -c "select group_uuid from v_groups where group_name='user' and domain_uuid is null")
existing=$(psql_run -c "select count(*) from v_users where username='$USERNAME' and domain_uuid='$domain_uuid'")
registered=$(fs_cli -x "sofia status profile internal reg $EXTENSION" 2>/dev/null | grep -c "Call-ID" || true)

check() { if [ -n "$2" ]; then printf '  ok    %s\n' "$1"; else printf '  FAIL  %s\n' "$1"; exit 1; fi; }
say "Checks"
check "domain $DOMAIN" "$domain_uuid"
check "extension $EXTENSION exists" "$extension_uuid"
check "group 'user' exists" "$group_uuid"
say "  info  extension $EXTENSION registered devices: $registered (a person's phone? then pick another with YF_TEST_EXTENSION)"
say "  info  test user already exists: $existing"

case "$mode" in
dry-run)
    say "Dry run only. Nothing changed. Use --apply to create the user, --rollback to remove it."
    ;;
apply)
    [ "$existing" = "0" ] || { echo "The test user already exists. Run --rollback first." >&2; exit 1; }
    key=$(openssl rand -hex 24)
    hash=$(php -r 'echo password_hash(bin2hex(random_bytes(24)), PASSWORD_BCRYPT);')
    user_uuid=$(psql_run -c "select gen_random_uuid()")
    umask 077
    printf '%s' "$key" > "$KEY_FILE"
    psql_run <<SQL
begin;
insert into v_users (user_uuid, domain_uuid, username, password, user_enabled, api_key, add_date, insert_date)
  values ('$user_uuid', '$domain_uuid', '$USERNAME', '$hash', true, '$key', now()::text, now());
insert into v_user_groups (user_group_uuid, domain_uuid, group_name, group_uuid, user_uuid, insert_date)
  values (gen_random_uuid(), '$domain_uuid', 'user', '$group_uuid', '$user_uuid', now());
insert into v_extension_users (extension_user_uuid, domain_uuid, extension_uuid, user_uuid, insert_date)
  values (gen_random_uuid(), '$domain_uuid', '$extension_uuid', '$user_uuid', now());
commit;
SQL
    say "Created user $USERNAME linked to extension $EXTENSION. Key saved in $KEY_FILE (not printed)."
    ;;
rollback)
    user_uuid=$(psql_run -c "select user_uuid from v_users where username='$USERNAME' and domain_uuid='$domain_uuid'")
    psql_run <<SQL
begin;
delete from v_extension_users where user_uuid in (select user_uuid from v_users where username='$USERNAME' and domain_uuid='$domain_uuid');
delete from v_user_groups where user_uuid in (select user_uuid from v_users where username='$USERNAME' and domain_uuid='$domain_uuid');
delete from v_users where username='$USERNAME' and domain_uuid='$domain_uuid';
update v_extensions set forward_all_enabled='false', forward_all_destination=null,
  forward_busy_enabled='false', forward_busy_destination=null,
  forward_no_answer_enabled='false', forward_no_answer_destination=null,
  forward_user_not_registered_enabled='false', forward_user_not_registered_destination=null
  where extension_uuid='$extension_uuid';
commit;
SQL
    rm -f "$KEY_FILE"
    find /var/cache/fusionpbx -name "*${EXTENSION}@${DOMAIN}*" -delete 2>/dev/null || true
    say "Removed user $USERNAME and cleared forwarding on extension $EXTENSION."
    ;;
esac
