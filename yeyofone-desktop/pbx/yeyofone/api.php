<?php
/*
	YeyoFone desktop API for FusionPBX: live calls and voicemail for the signed-in user, as JSON.

	Install as /var/www/fusionpbx/app/yeyofone/api.php (see ../install-yeyofone-api.sh).
	Authentication is FusionPBX's own: a user's API key, sent as the POST field "key", is checked
	by resources/check_auth.php. Each action also requires that user's FusionPBX permission:
	  live_calls       call_active_view   (calls in the user's domain)
	  voicemails       voicemail_message_view (messages in the user's own extensions' mailboxes)
	  voicemail_audio  voicemail_message_view (one of those messages, as audio)
	  voicemail_mark   voicemail_message_view (new / saved, own mailboxes only)
	  voicemail_delete voicemail_message_delete (own mailboxes only; also removes the audio)
	  ring_groups      ring_group_view (the domain's ring groups and their destinations)
	  ring_group_toggle ring_group_edit (enable or disable a group and its dialplan entry)
	  ring_group_save  ring_group_edit (change a group's strategy and replace its list of destinations)
	  queues           call_center_queue_view (queues, their agents, waiting callers)
	  agent_status     call_center_agent_view (the user's own agent: Available / On Break / Logged Out)
	  faxes            fax_extension_view (fax boxes the user is linked to, with received and sent files)
	  fax_file         fax_inbox_view / fax_sent_view (one such file, as PDF or TIFF)
	  fax_send         fax_send (upload a PDF/TIFF and queue it for transmission)
	  hot_desk         follow_me (the user's extensions and where their calls also ring)
	  hot_desk_sign_in follow_me (ring a desk number as well as the extension, via FusionPBX follow-me)
	  hot_desk_sign_out follow_me (stop ringing the desk)
	  forwarding       call_forward (the user's extensions: forward all, busy, no answer, unreachable, do not disturb)
	  forwarding_set   call_forward (change one of those for one of the user's own extensions)
	  meeting_token    an extension assigned to the user (a short-lived pass into a video meeting room
	                   of the user's own domain; needs /etc/yeyofone/livekit.conf)
	  colleagues       an extension assigned to the user (the domain's other extensions, with names, to invite)
	  meetings         an extension assigned to the user (scheduled meetings the user hosts or is invited to)
	  meeting_save     an extension assigned to the user (create, or change one's own, scheduled meeting)
	  meeting_delete   an extension assigned to the user (delete one's own scheduled meeting)
	Only POST is accepted so the key never appears in web server logs.
*/

	if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') {
		http_response_code(405);
		header('Allow: POST');
		exit;
	}

//includes files
	require_once dirname(__DIR__, 2) . "/resources/require.php";
	require_once "resources/check_auth.php";

	function yeyofone_reply(int $status, $data): void {
		http_response_code($status);
		header('Content-Type: application/json; charset=utf-8');
		header('Cache-Control: no-store');
		header('X-Content-Type-Options: nosniff');
		echo json_encode(['version' => 1, 'data' => $data], JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
		exit;
	}

	$domain_uuid = $_SESSION['domain_uuid'] ?? '';
	$domain_name = $_SESSION['domain_name'] ?? '';
	$user_uuid = $_SESSION['user_uuid'] ?? '';
	if ($domain_uuid === '' || $user_uuid === '') {
		yeyofone_reply(401, ['error' => 'not_signed_in']);
	}

//the extensions assigned to the signed-in user
	function yeyofone_extensions(string $domain_uuid, string $user_uuid): array {
		$database = database::new();
		$sql = "select e.extension from v_extension_users eu ";
		$sql .= "join v_extensions e on e.extension_uuid = eu.extension_uuid ";
		$sql .= "where eu.domain_uuid = :domain_uuid and eu.user_uuid = :user_uuid and e.enabled = 'true' ";
		$rows = $database->select($sql, ['domain_uuid' => $domain_uuid, 'user_uuid' => $user_uuid], 'all');
		return array_values(array_filter(array_map(fn($r) => (string)$r['extension'], is_array($rows) ? $rows : []),
			fn($e) => preg_match('/^[0-9A-Za-z*#+._-]{1,32}$/', $e)));
	}

//voicemail messages in the user's own mailboxes, optionally one message
	function yeyofone_messages(string $domain_uuid, array $extensions, ?string $message_uuid = null): array {
		if (empty($extensions)) {
			return [];
		}
		$database = database::new();
		$parameters = ['domain_uuid' => $domain_uuid];
		$names = [];
		foreach (array_values($extensions) as $i => $extension) {
			$names[] = ':ext' . $i;
			$parameters['ext' . $i] = $extension;
		}
		$sql = "select v.voicemail_id, m.voicemail_message_uuid, m.created_epoch, m.caller_id_name, ";
		$sql .= "m.caller_id_number, m.message_length, m.message_status ";
		$sql .= "from v_voicemail_messages m join v_voicemails v on v.voicemail_uuid = m.voicemail_uuid ";
		$sql .= "where m.domain_uuid = :domain_uuid and v.voicemail_id in (" . implode(', ', $names) . ") ";
		if ($message_uuid !== null) {
			$sql .= "and m.voicemail_message_uuid = :message_uuid ";
			$parameters['message_uuid'] = $message_uuid;
		}
		$sql .= "order by m.created_epoch desc limit 200 ";
		$rows = $database->select($sql, $parameters, 'all');
		return is_array($rows) ? $rows : [];
	}

//a FusionPBX flag as a bool: PostgreSQL booleans arrive as 't' / 'f', text columns as 'true' / 'false'
	function yeyofone_flag($value, bool $default = false): bool {
		if ($value === null || $value === '') {
			return $default;
		}
		return $value === true || in_array(strtolower((string)$value), ['t', 'true', '1'], true);
	}

//the video meeting server (LiveKit) set up for this PBX, or null when there is none
	function yeyofone_livekit(): ?array {
		$file = '/etc/yeyofone/livekit.conf';
		$config = is_readable($file) ? parse_ini_file($file, false, INI_SCANNER_RAW) : false;
		if (!is_array($config) || !preg_match('#^(wss://|ws://(127\.0\.0\.1|localhost)[:/])[^\s]*$#', (string)($config['url'] ?? ''))
			|| ($config['api_key'] ?? '') === '' || strlen((string)($config['api_secret'] ?? '')) < 32) {
			return null;
		}
		return $config;
	}

//a LiveKit access token: an HS256 JWT that admits one identity to one room
	function yeyofone_meeting_jwt(array $config, string $room, string $identity, string $name, int $now): string {
		$encode = fn(string $bytes) => rtrim(strtr(base64_encode($bytes), '+/', '-_'), '=');
		$claims = [
			'iss' => $config['api_key'],
			'sub' => $identity,
			'name' => $name,
			'nbf' => $now - 30,
			'exp' => $now + 600,
			'video' => ['roomJoin' => true, 'room' => $room, 'canPublish' => true, 'canSubscribe' => true, 'canPublishData' => true],
		];
		$body = $encode(json_encode(['alg' => 'HS256', 'typ' => 'JWT'])) . '.' . $encode(json_encode($claims, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE));
		return $body . '.' . $encode(hash_hmac('sha256', $body, $config['api_secret'], true));
	}

//a uuid, or a 400
	function yeyofone_uuid_param(string $name): string {
		$value = (string)($_POST[$name] ?? '');
		if (!is_uuid($value)) {
			yeyofone_reply(400, ['error' => 'invalid_uuid']);
		}
		return $value;
	}

//a permission, or a 403
	function yeyofone_require(string $permission): void {
		if (!permission_exists($permission)) {
			yeyofone_reply(403, ['error' => 'permission']);
		}
	}

//the switch's storage folder (voicemail, fax)
	function yeyofone_storage(string $domain_uuid, string $user_uuid): string {
		$settings = new settings(['domain_uuid' => $domain_uuid, 'user_uuid' => $user_uuid]);
		$storage = (string)$settings->get('switch', 'storage', '/var/lib/freeswitch/storage');
		return rtrim($storage, '/');
	}

//scheduled meetings: one small JSON file per domain in the switch's storage folder
	function yeyofone_meetings_file(string $domain_uuid, string $domain_name, string $user_uuid): ?string {
		$dir = yeyofone_storage($domain_uuid, $user_uuid) . '/yeyofone-meetings';
		if (!is_dir($dir) && !@mkdir($dir, 0750, true)) {
			return null;
		}
		return $dir . '/' . preg_replace('/[^0-9A-Za-z.-]/', '_', $domain_name) . '.json';
	}

//changes the list under a lock; $change gets the list and returns the new one
	function yeyofone_meetings_update(string $file, callable $change): ?array {
		$handle = @fopen($file, 'c+');
		if (!$handle || !flock($handle, LOCK_EX)) {
			return null;
		}
		$list = json_decode((string)stream_get_contents($handle), true);
		$list = is_array($list) ? $list : [];
		$now = time();
		//meetings that ended more than a day ago are dropped
		$list = array_values(array_filter($list, fn($m) => ((int)($m['start'] ?? 0) ?: (int)($m['created'] ?? 0)) > $now - 86400));
		$list = $change($list);
		ftruncate($handle, 0);
		rewind($handle);
		fwrite($handle, json_encode($list, JSON_UNESCAPED_UNICODE));
		fflush($handle);
		flock($handle, LOCK_UN);
		fclose($handle);
		return $list;
	}

	function yeyofone_clean_list(string $raw, callable $valid, int $max): array {
		$out = [];
		foreach (explode(',', $raw) as $item) {
			$item = trim($item);
			if ($item !== '' && $valid($item) && !in_array($item, $out, true)) {
				$out[] = $item;
			}
		}
		return array_slice($out, 0, $max);
	}

//the fax boxes the signed-in user is linked to (or every box in the domain with fax_extension_view_domain)
	function yeyofone_faxes(string $domain_uuid, string $user_uuid, ?string $fax_uuid = null): array {
		$database = database::new();
		$parameters = ['domain_uuid' => $domain_uuid];
		$sql = "select f.fax_uuid, f.fax_name, f.fax_extension, f.fax_destination_number, f.fax_email from v_fax f ";
		$sql .= "where f.domain_uuid = :domain_uuid ";
		if (!permission_exists('fax_extension_view_domain') && !permission_exists('fax_extension_view_all')) {
			$sql .= "and f.fax_uuid in (select fax_uuid from v_fax_users where domain_uuid = :domain_uuid and user_uuid = :user_uuid) ";
			$parameters['user_uuid'] = $user_uuid;
		}
		if ($fax_uuid !== null) {
			$sql .= "and f.fax_uuid = :fax_uuid ";
			$parameters['fax_uuid'] = $fax_uuid;
		}
		$sql .= "order by f.fax_extension asc limit 100 ";
		$rows = $database->select($sql, $parameters, 'all');
		return is_array($rows) ? $rows : [];
	}

	//Queue one uploaded document using the same fax queue consumed by FusionPBX.
	//The phone never talks to FreeSWITCH directly; the PBX owns routing, retries and T.38/G.711.
	function yeyofone_queue_fax(string $domain_uuid, string $domain_name, string $user_uuid, string $fax_uuid, string $number): array {
		yeyofone_require('fax_send');
		//spacing and punctuation are dropped, so only dial digits reach the switch
		$fax_number = preg_match('/^[0-9*#+(). -]{1,64}$/', $number) ? preg_replace('/[(). -]/', '', $number) : '';
		if (!preg_match('/^\+?[0-9*#]{1,32}$/', $fax_number)) {
			yeyofone_reply(400, ['error' => 'invalid_number']);
		}
		$fax = yeyofone_faxes($domain_uuid, $user_uuid, $fax_uuid);
		if (count($fax) !== 1) {
			yeyofone_reply(404, ['error' => 'not_found']);
		}
		if (in_array($_FILES['file']['error'] ?? null, [UPLOAD_ERR_INI_SIZE, UPLOAD_ERR_FORM_SIZE], true)) {
			yeyofone_reply(413, ['error' => 'file_too_large']);
		}
		if (!isset($_FILES['file']) || !is_array($_FILES['file']) || ($_FILES['file']['error'] ?? UPLOAD_ERR_NO_FILE) !== UPLOAD_ERR_OK) {
			yeyofone_reply(400, ['error' => 'file_required']);
		}
		$upload = $_FILES['file'];
		if ((int)($upload['size'] ?? 0) <= 0 || (int)$upload['size'] > 20 * 1024 * 1024 || !is_uploaded_file($upload['tmp_name'])) {
			yeyofone_reply(413, ['error' => 'file_too_large']);
		}
		$extension = strtolower(pathinfo((string)($upload['name'] ?? ''), PATHINFO_EXTENSION));
		if ($extension === 'tiff') { $extension = 'tif'; }
		if (!in_array($extension, ['pdf', 'tif'], true)) {
			yeyofone_reply(400, ['error' => 'unsupported_file']);
		}
		$settings = new settings(['domain_uuid' => $domain_uuid, 'user_uuid' => $user_uuid]);
		$storage = rtrim((string)$settings->get('switch', 'storage', '/var/lib/freeswitch/storage'), '/');
		$fax_dir = $storage . '/fax/' . $domain_name . '/' . $fax[0]['fax_extension'];
		$sent_dir = $fax_dir . '/sent';
		$temp_dir = $fax_dir . '/temp';
		foreach ([$fax_dir, $sent_dir, $temp_dir] as $dir) {
			if (!is_dir($dir) && !@mkdir($dir, 0770, true)) {
				yeyofone_reply(503, ['error' => 'storage_unavailable']);
			}
		}
		$instance_uuid = uuid();
		$temp_input = $temp_dir . '/' . $instance_uuid . '.' . $extension;
		$tif_file = $sent_dir . '/' . $instance_uuid . '.tif';
		$pdf_file = $sent_dir . '/' . $instance_uuid . '.pdf';
		if (!move_uploaded_file($upload['tmp_name'], $temp_input)) {
			yeyofone_reply(503, ['error' => 'upload_failed']);
		}
		//The PDF is the sent-fax copy and the source of what is transmitted; a TIFF is made into one first.
		if ($extension === 'pdf') {
			$exit_code = @copy($temp_input, $pdf_file) ? 0 : 1;
		} else {
			exec('tiff2pdf -o ' . escapeshellarg($pdf_file) . ' ' . escapeshellarg($temp_input), $unused, $exit_code);
		}
		@unlink($temp_input);
		//Fax pages are 1728 pixels wide: each page is scaled to fit the domain's fax page size.
		$heights = ['a4' => 2292, 'letter' => 2156, 'legal' => 2744];
		$height = $heights[strtolower((string)$settings->get('fax', 'page_size', 'letter'))] ?? $heights['letter'];
		if ($exit_code === 0) {
			exec('gs -q -sDEVICE=tiffg32d -r204x196 -g1728x' . $height . ' -dPDFFitPage -dSAFER -dBATCH -dNOPAUSE -sOutputFile='
				. escapeshellarg($tif_file) . ' ' . escapeshellarg($pdf_file), $unused, $exit_code);
		}
		if ($exit_code !== 0 || !is_file($tif_file)) {
			@unlink($tif_file);
			@unlink($pdf_file);
			yeyofone_reply(422, ['error' => 'conversion_failed']);
		}

		$database = database::new();
		$row = $database->select('select fax_caller_id_name, fax_caller_id_number, fax_toll_allow, accountcode, fax_prefix, fax_email_confirmation from v_fax where fax_uuid = :fax_uuid and domain_uuid = :domain_uuid', ['fax_uuid' => $fax_uuid, 'domain_uuid' => $domain_uuid], 'row');
		if (!is_array($row) || empty($row)) {
			@unlink($tif_file); @unlink($pdf_file);
			yeyofone_reply(404, ['error' => 'not_found']);
		}
		//delivery reports go to the sender and the fax box's confirmation addresses, as in FusionPBX's own page
		$user = $database->select('select user_email from v_users where user_uuid = :user_uuid', ['user_uuid' => $user_uuid], 'row');
		$emails = array_merge([(string)($user['user_email'] ?? '')], explode(',', (string)($row['fax_email_confirmation'] ?? '')));
		$emails = implode(',', array_unique(array_filter(array_map('trim', $emails))));
		$queue_uuid = uuid();
		$channel_variables = ['toll_allow' => $row['fax_toll_allow'] ?? null];
		$route_array = outbound_route_to_bridge($domain_uuid, ($row['fax_prefix'] ?? '') . $fax_number, $channel_variables);
		if (empty($route_array)) {
			$fax_uri = 'user/' . $fax_number . '@' . $domain_name;
			$fax_variables = '';
		} else {
			$bridges = [];
			foreach ($route_array as $bridge) { $bridges[] = preg_replace('/\$\{[^}]+\}/', '', (string)$bridge); }
			$fax_uri = implode('|', $bridges);
			$fax_variables = '';
			foreach ((array)$settings->get('fax', 'variable') as $variable) { $fax_variables .= $variable . ','; }
		}
		$caller_name = (string)($row['fax_caller_id_name'] ?? '');
		$caller_number = (string)($row['fax_caller_id_number'] ?? '');
		$dial = 'fax_queue_uuid=' . $queue_uuid . ',fax_uuid=' . $fax_uuid . ',domain_uuid=' . $domain_uuid . ',domain_name=' . $domain_name . ',';
		$dial .= 'origination_caller_id_name=' . escapeshellarg($caller_name) . ',origination_caller_id_number=' . escapeshellarg($caller_number) . ',fax_ident=' . escapeshellarg($caller_number) . ',';
		$dial .= 'fax_file=' . escapeshellarg($tif_file) . ',' . $fax_variables . 'fax_use_ecm=off,hangup_after_bridge=true,continue_on_fail=true,api_hangup_hook=' . escapeshellarg('lua app/fax/resources/scripts/hangup_tx.lua');
		$dial_string = '{' . $dial . '}' . $fax_uri . " &txfax('" . $tif_file . "')";
		$array['fax_queue'][0] = [
			'fax_queue_uuid' => $queue_uuid, 'domain_uuid' => $domain_uuid, 'fax_uuid' => $fax_uuid,
			'fax_date' => 'now()', 'hostname' => gethostname(),
			'fax_caller_id_name' => $caller_name, 'fax_caller_id_number' => $caller_number,
			'fax_number' => $fax_number, 'fax_prefix' => (string)($row['fax_prefix'] ?? ''), 'fax_email_address' => $emails, 'fax_status' => 'waiting', 'fax_retry_count' => 0,
			'fax_accountcode' => (string)($row['accountcode'] ?? ''), 'fax_file' => $tif_file,
			'fax_command' => 'originate ' . $dial_string,
		];
		$permissions = permissions::new();
		$permissions->add('fax_queue_add', 'temp');
		$database->save($array);
		$permissions->delete('fax_queue_add', 'temp');
		return ['uuid' => $queue_uuid, 'status' => 'queued'];
	}

//a FreeSWITCH callcenter_config command, as text
	function yeyofone_callcenter(string $command): string {
		$event_socket = event_socket::create();
		if (!$event_socket->is_connected()) {
			yeyofone_reply(503, ['error' => 'switch_unavailable']);
		}
		return trim((string)event_socket::api($command));
	}

//one of the signed-in user's extensions, with its follow-me record; null when it isn't theirs
	function yeyofone_own_extension(string $domain_uuid, string $user_uuid, string $extension): ?array {
		if (!in_array($extension, yeyofone_extensions($domain_uuid, $user_uuid), true)) {
			return null;
		}
		$row = database::new()->select("select extension_uuid, extension, follow_me_uuid, follow_me_enabled from v_extensions where domain_uuid = :domain_uuid and extension = :extension and enabled = 'true'",
			['domain_uuid' => $domain_uuid, 'extension' => $extension], 'row');
		return (is_array($row) && !empty($row)) ? $row : null;
	}

//the forwarding rules of one of the signed-in user's own extensions; null when it isn't theirs
	function yeyofone_forwarding_row(string $domain_uuid, string $user_uuid, string $extension): ?array {
		if (!in_array($extension, yeyofone_extensions($domain_uuid, $user_uuid), true)) {
			return null;
		}
		$sql = "select extension_uuid, extension, number_alias, call_timeout, do_not_disturb, follow_me_uuid, follow_me_enabled, ";
		$sql .= "forward_all_enabled, forward_all_destination, forward_busy_enabled, forward_busy_destination, ";
		$sql .= "forward_no_answer_enabled, forward_no_answer_destination, ";
		$sql .= "forward_user_not_registered_enabled, forward_user_not_registered_destination ";
		$sql .= "from v_extensions where domain_uuid = :domain_uuid and extension = :extension and enabled = 'true'";
		$row = database::new()->select($sql, ['domain_uuid' => $domain_uuid, 'extension' => $extension], 'row');
		return (is_array($row) && !empty($row)) ? $row : null;
	}

//one rule as the app sees it: on only when it has somewhere to go
	function yeyofone_forward_rule(array $row, string $kind): array {
		$destination = (string)($row['forward_' . $kind . '_destination'] ?? '');
		return ['enabled' => yeyofone_flag($row['forward_' . $kind . '_enabled'] ?? null) && $destination !== '', 'destination' => $destination];
	}

//where an extension's calls also ring (FusionPBX follow-me destinations), in order
	function yeyofone_desk_destinations(string $domain_uuid, ?string $follow_me_uuid): array {
		if (empty($follow_me_uuid) || !is_uuid($follow_me_uuid)) {
			return [];
		}
		$rows = database::new()->select("select follow_me_destination, follow_me_delay, follow_me_timeout from v_follow_me_destinations where domain_uuid = :domain_uuid and follow_me_uuid = :follow_me_uuid order by follow_me_order asc limit 10",
			['domain_uuid' => $domain_uuid, 'follow_me_uuid' => $follow_me_uuid], 'all');
		$result = [];
		foreach ((is_array($rows) ? $rows : []) as $row) {
			$result[] = ['number' => (string)$row['follow_me_destination'], 'delay' => (int)$row['follow_me_delay'], 'timeout' => (int)$row['follow_me_timeout']];
		}
		return $result;
	}

//saves an extension's follow-me the way FusionPBX's call forward page does; no destination means off
	function yeyofone_save_follow_me(string $domain_uuid, string $domain_name, array $ext, ?string $destination, int $timeout): void {
		$database = database::new();
		$follow_me_uuid = (!empty($ext['follow_me_uuid']) && is_uuid($ext['follow_me_uuid'])) ? $ext['follow_me_uuid'] : uuid();
		$enabled = $destination !== null ? 'true' : 'false';
		$array['extensions'][0]['domain_uuid'] = $domain_uuid;
		$array['extensions'][0]['extension_uuid'] = $ext['extension_uuid'];
		$array['extensions'][0]['follow_me_uuid'] = $follow_me_uuid;
		$array['extensions'][0]['follow_me_enabled'] = $enabled;
		$array['follow_me'][0]['domain_uuid'] = $domain_uuid;
		$array['follow_me'][0]['follow_me_uuid'] = $follow_me_uuid;
		$array['follow_me'][0]['follow_me_enabled'] = $enabled;
		if ($destination !== null) {
			$array['follow_me'][0]['follow_me_destinations'][0]['domain_uuid'] = $domain_uuid;
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_uuid'] = $follow_me_uuid;
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_destination_uuid'] = uuid();
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_destination'] = $destination;
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_delay'] = 0;
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_prompt'] = '';
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_timeout'] = $timeout;
			$array['follow_me'][0]['follow_me_destinations'][0]['follow_me_order'] = 0;
		}
		//a sign-in replaces any earlier desk: drop the old destinations first
		$old = $database->select("select follow_me_destination_uuid from v_follow_me_destinations where follow_me_uuid = :follow_me_uuid and domain_uuid = :domain_uuid",
			['follow_me_uuid' => $follow_me_uuid, 'domain_uuid' => $domain_uuid], 'all');
		$delete = [];
		foreach ((is_array($old) ? $old : []) as $row) {
			$delete['follow_me_destinations'][]['follow_me_destination_uuid'] = $row['follow_me_destination_uuid'];
		}
		if (!empty($delete)) {
			$p = permissions::new();
			$p->add('follow_me_destination_delete', 'temp');
			$database->delete($delete);
			$p->delete('follow_me_destination_delete', 'temp');
		}
		$p = permissions::new();
		foreach (['extension_edit', 'follow_me_add', 'follow_me_edit', 'follow_me_destination_add'] as $permission) {
			$p->add($permission, 'temp');
		}
		$database->save($array);
		foreach (['extension_edit', 'follow_me_add', 'follow_me_edit', 'follow_me_destination_add'] as $permission) {
			$p->delete($permission, 'temp');
		}
		//FusionPBX caches each extension's directory entry
		$cache = new cache;
		$cache->delete("directory:" . $ext['extension'] . "@" . $domain_name);
	}

	$action = $_POST['action'] ?? '';
	switch ($action) {
		case 'me':
			yeyofone_reply(200, [
				'domain' => $domain_name,
				'extensions' => yeyofone_extensions($domain_uuid, $user_uuid),
				'liveCalls' => permission_exists('call_active_view'),
				'voicemail' => permission_exists('voicemail_message_view'),
				'voicemailDelete' => permission_exists('voicemail_message_delete'),
				'ringGroups' => permission_exists('ring_group_view'),
				'ringGroupEdit' => permission_exists('ring_group_edit'),
				'queues' => permission_exists('call_center_queue_view'),
				'fax' => permission_exists('fax_extension_view'),
				'faxSend' => permission_exists('fax_send'),
				'hotDesk' => permission_exists('follow_me'),
				'forwarding' => permission_exists('call_forward'),
				'meetings' => yeyofone_livekit() !== null && !empty(yeyofone_extensions($domain_uuid, $user_uuid)),
			]);

		case 'live_calls':
			if (!permission_exists('call_active_view')) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			$event_socket = event_socket::create();
			if (!$event_socket->is_connected()) {
				yeyofone_reply(503, ['error' => 'switch_unavailable']);
			}
			$results = json_decode(trim(event_socket::api('show channels as json')), true);
			$calls = [];
			foreach (($results['rows'] ?? []) as $row) {
				//the channel's domain, as FusionPBX's Active Calls page works it out
				$context = (string)($row['context'] ?? '');
				$presence = (string)($row['presence_id'] ?? '');
				$row_domain = '';
				if ($context !== '' && $context !== 'public' && $context !== 'default') {
					$row_domain = strpos($context, '@') !== false ? explode('@', $context)[1] : $context;
				}
				elseif (strpos($presence, '@') !== false) {
					$row_domain = explode('@', $presence)[1];
				}
				if ($row_domain !== $domain_name || strpos($presence, '@') === false) {
					continue;
				}
				$calls[] = [
					'uuid' => (string)($row['uuid'] ?? ''),
					'callUuid' => (string)($row['call_uuid'] ?? ''),
					'extension' => explode('@', $presence)[0],
					'direction' => (string)($row['direction'] ?? ''),
					'state' => (string)($row['callstate'] ?? ''),
					'createdEpoch' => (int)($row['created_epoch'] ?? 0),
					'callerName' => (string)($row['cid_name'] ?? ''),
					'callerNumber' => (string)($row['cid_num'] ?? ''),
					'destination' => (string)($row['dest'] ?? ''),
					'calleeName' => (string)($row['callee_name'] ?? ''),
					'calleeNumber' => (string)($row['callee_num'] ?? ''),
				];
			}
			yeyofone_reply(200, $calls);

		case 'voicemails':
			if (!permission_exists('voicemail_message_view')) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			$messages = [];
			foreach (yeyofone_messages($domain_uuid, yeyofone_extensions($domain_uuid, $user_uuid)) as $row) {
				$messages[] = [
					'uuid' => (string)$row['voicemail_message_uuid'],
					'mailbox' => (string)$row['voicemail_id'],
					'createdEpoch' => (int)$row['created_epoch'],
					'callerName' => (string)($row['caller_id_name'] ?? ''),
					'callerNumber' => (string)($row['caller_id_number'] ?? ''),
					'seconds' => (int)($row['message_length'] ?? 0),
					'status' => (string)($row['message_status'] ?? ''),
				];
			}
			yeyofone_reply(200, $messages);

		case 'voicemail_audio':
			if (!permission_exists('voicemail_message_view')) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			$uuid = (string)($_POST['uuid'] ?? '');
			if (!is_uuid($uuid)) {
				yeyofone_reply(400, ['error' => 'invalid_uuid']);
			}
			$rows = yeyofone_messages($domain_uuid, yeyofone_extensions($domain_uuid, $user_uuid), $uuid);
			if (count($rows) !== 1) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$settings = new settings(['domain_uuid' => $domain_uuid, 'user_uuid' => $user_uuid]);
			$base = $settings->get('switch', 'voicemail', '/var/lib/freeswitch/storage/voicemail');
			$path = $base . '/default/' . $domain_name . '/' . $rows[0]['voicemail_id'] . '/msg_' . $uuid;
			foreach (['wav' => 'audio/wav', 'mp3' => 'audio/mpeg'] as $extension => $type) {
				$file = $path . '.' . $extension;
				if (is_file($file) && filesize($file) <= 50 * 1024 * 1024) {
					http_response_code(200);
					header('Content-Type: ' . $type);
					header('Content-Length: ' . filesize($file));
					header('Cache-Control: no-store');
					header('X-Content-Type-Options: nosniff');
					readfile($file);
					exit;
				}
			}
			yeyofone_reply(404, ['error' => 'audio_missing']);

		case 'voicemail_mark':
			yeyofone_require('voicemail_message_view');
			$uuid = yeyofone_uuid_param('uuid');
			$status = (string)($_POST['status'] ?? '');
			if ($status !== 'new' && $status !== 'saved') {
				yeyofone_reply(400, ['error' => 'invalid_status']);
			}
			if (count(yeyofone_messages($domain_uuid, yeyofone_extensions($domain_uuid, $user_uuid), $uuid)) !== 1) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$database = database::new();
			$database->execute("update v_voicemail_messages set message_status = :status where voicemail_message_uuid = :uuid and domain_uuid = :domain_uuid",
				['status' => $status === 'saved' ? 'saved' : '', 'uuid' => $uuid, 'domain_uuid' => $domain_uuid]);
			yeyofone_reply(200, ['uuid' => $uuid, 'status' => $status === 'saved' ? 'saved' : '']);

		case 'voicemail_delete':
			yeyofone_require('voicemail_message_delete');
			$uuid = yeyofone_uuid_param('uuid');
			$rows = yeyofone_messages($domain_uuid, yeyofone_extensions($domain_uuid, $user_uuid), $uuid);
			if (count($rows) !== 1) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$database = database::new();
			$database->execute("delete from v_voicemail_messages where voicemail_message_uuid = :uuid and domain_uuid = :domain_uuid",
				['uuid' => $uuid, 'domain_uuid' => $domain_uuid]);
			$settings = new settings(['domain_uuid' => $domain_uuid, 'user_uuid' => $user_uuid]);
			$base = $settings->get('switch', 'voicemail', '/var/lib/freeswitch/storage/voicemail');
			foreach (['wav', 'mp3'] as $extension) {
				$file = $base . '/default/' . $domain_name . '/' . $rows[0]['voicemail_id'] . '/msg_' . $uuid . '.' . $extension;
				if (is_file($file)) {
					@unlink($file);
				}
			}
			yeyofone_reply(200, ['uuid' => $uuid]);

		case 'ring_groups':
			yeyofone_require('ring_group_view');
			$database = database::new();
			$groups = $database->select("select ring_group_uuid, ring_group_name, ring_group_extension, ring_group_strategy, ring_group_timeout_app, ring_group_enabled, ring_group_description from v_ring_groups where domain_uuid = :domain_uuid order by ring_group_extension asc limit 200",
				['domain_uuid' => $domain_uuid], 'all');
			$destinations = $database->select("select ring_group_uuid, destination_number, destination_delay, destination_timeout, destination_enabled from v_ring_group_destinations where domain_uuid = :domain_uuid order by destination_delay asc, destination_number asc limit 2000",
				['domain_uuid' => $domain_uuid], 'all');
			$by_group = [];
			foreach ((is_array($destinations) ? $destinations : []) as $row) {
				$by_group[$row['ring_group_uuid']][] = [
					'number' => (string)$row['destination_number'],
					'delay' => (int)$row['destination_delay'],
					'timeout' => (int)$row['destination_timeout'],
					'enabled' => yeyofone_flag($row['destination_enabled'] ?? null, true),
				];
			}
			$result = [];
			foreach ((is_array($groups) ? $groups : []) as $row) {
				$result[] = [
					'uuid' => (string)$row['ring_group_uuid'],
					'name' => (string)$row['ring_group_name'],
					'extension' => (string)$row['ring_group_extension'],
					'strategy' => (string)$row['ring_group_strategy'],
					'timeoutApp' => (string)($row['ring_group_timeout_app'] ?? ''),
					'enabled' => yeyofone_flag($row['ring_group_enabled'] ?? null, true),
					'description' => (string)($row['ring_group_description'] ?? ''),
					'destinations' => $by_group[$row['ring_group_uuid']] ?? [],
				];
			}
			yeyofone_reply(200, $result);

		case 'ring_group_toggle':
			yeyofone_require('ring_group_edit');
			$uuid = yeyofone_uuid_param('uuid');
			$enabled = (($_POST['enabled'] ?? '') === 'true') ? 'true' : 'false';
			$database = database::new();
			$row = $database->select("select dialplan_uuid from v_ring_groups where ring_group_uuid = :uuid and domain_uuid = :domain_uuid",
				['uuid' => $uuid, 'domain_uuid' => $domain_uuid], 'row');
			if (!is_array($row) || empty($row)) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$database->execute("update v_ring_groups set ring_group_enabled = :enabled where ring_group_uuid = :uuid and domain_uuid = :domain_uuid",
				['enabled' => $enabled, 'uuid' => $uuid, 'domain_uuid' => $domain_uuid]);
			if (!empty($row['dialplan_uuid']) && is_uuid($row['dialplan_uuid'])) {
				$database->execute("update v_dialplans set dialplan_enabled = :enabled where dialplan_uuid = :dialplan_uuid and domain_uuid = :domain_uuid",
					['enabled' => $enabled, 'dialplan_uuid' => $row['dialplan_uuid'], 'domain_uuid' => $domain_uuid]);
			}
			//FusionPBX caches the dialplan per domain
			$cache = new cache;
			$cache->delete("dialplan:" . $domain_name);
			yeyofone_reply(200, ['uuid' => $uuid, 'enabled' => $enabled === 'true']);

		case 'ring_group_save':
			yeyofone_require('ring_group_edit');
			$uuid = yeyofone_uuid_param('uuid');
			$strategy = (string)($_POST['strategy'] ?? '');
			if (!in_array($strategy, ['simultaneous', 'sequence', 'enterprise', 'rollover', 'random'], true)) {
				yeyofone_reply(400, ['error' => 'invalid_strategy']);
			}
			//each destination is number:delay:timeout:enabled, joined by commas
			$wanted = [];
			$seen = [];
			foreach (array_filter(explode(',', (string)($_POST['destinations'] ?? '')), 'strlen') as $item) {
				$part = explode(':', $item);
				if (count($part) !== 4 || !preg_match('/^[0-9*#+]{1,32}$/', $part[0])
					|| !preg_match('/^[0-9]{1,3}$/', $part[1]) || !preg_match('/^[0-9]{1,3}$/', $part[2])
					|| !in_array($part[3], ['true', 'false'], true)) {
					yeyofone_reply(400, ['error' => 'invalid_destination']);
				}
				$delay = (int)$part[1];
				$timeout = (int)$part[2];
				if ($delay > 300 || $timeout < 5 || $timeout > 300 || isset($seen[$part[0]])) {
					yeyofone_reply(400, ['error' => 'invalid_destination']);
				}
				$seen[$part[0]] = true;
				$wanted[] = ['number' => $part[0], 'delay' => $delay, 'timeout' => $timeout, 'enabled' => $part[3]];
			}
			if (count($wanted) > 30) {
				yeyofone_reply(400, ['error' => 'too_many']);
			}
			$database = database::new();
			$row = $database->select("select ring_group_uuid from v_ring_groups where ring_group_uuid = :uuid and domain_uuid = :domain_uuid",
				['uuid' => $uuid, 'domain_uuid' => $domain_uuid], 'row');
			if (!is_array($row) || empty($row)) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$old = $database->select("select ring_group_destination_uuid from v_ring_group_destinations where ring_group_uuid = :uuid and domain_uuid = :domain_uuid",
				['uuid' => $uuid, 'domain_uuid' => $domain_uuid], 'all');
			//the new list goes in before the old one comes out, so a failed save never leaves the group empty
			$array = [];
			if ($wanted) {
				foreach ($wanted as $i => $d) {
					$array['ring_group_destinations'][$i] = [
						'ring_group_destination_uuid' => uuid(),
						'ring_group_uuid' => $uuid,
						'domain_uuid' => $domain_uuid,
						'destination_number' => $d['number'],
						'destination_delay' => $d['delay'],
						'destination_timeout' => $d['timeout'],
						'destination_enabled' => $d['enabled'],
					];
				}
				$p = permissions::new();
				foreach (['ring_group_destination_add', 'ring_group_destination_edit'] as $permission) {
					$p->add($permission, 'temp');
				}
				$saved = $database->save($array);
				foreach (['ring_group_destination_add', 'ring_group_destination_edit'] as $permission) {
					$p->delete($permission, 'temp');
				}
				if ($saved === false) {
					yeyofone_reply(500, ['error' => 'save_failed']);
				}
			}
			$keep = [];
			foreach ($array['ring_group_destinations'] ?? [] as $d) {
				$keep[$d['ring_group_destination_uuid']] = true;
			}
			foreach ((is_array($old) ? $old : []) as $o) {
				if (!isset($keep[$o['ring_group_destination_uuid']]) && is_uuid($o['ring_group_destination_uuid'])) {
					$database->execute("delete from v_ring_group_destinations where ring_group_destination_uuid = :id and ring_group_uuid = :uuid and domain_uuid = :domain_uuid",
						['id' => $o['ring_group_destination_uuid'], 'uuid' => $uuid, 'domain_uuid' => $domain_uuid]);
				}
			}
			$database->execute("update v_ring_groups set ring_group_strategy = :strategy where ring_group_uuid = :uuid and domain_uuid = :domain_uuid",
				['strategy' => $strategy, 'uuid' => $uuid, 'domain_uuid' => $domain_uuid]);
			//FusionPBX caches the dialplan per domain
			$cache = new cache;
			$cache->delete("dialplan:" . $domain_name);
			yeyofone_reply(200, ['uuid' => $uuid, 'strategy' => $strategy, 'destinations' => count($wanted)]);

		case 'queues':
			yeyofone_require('call_center_queue_view');
			$database = database::new();
			$queues = $database->select("select call_center_queue_uuid, queue_name, queue_extension, queue_strategy, queue_max_wait_time, queue_description from v_call_center_queues where domain_uuid = :domain_uuid order by queue_extension asc limit 100",
				['domain_uuid' => $domain_uuid], 'all');
			$agents = $database->select("select a.call_center_agent_uuid, a.agent_name, a.agent_id, a.agent_status, a.user_uuid, t.call_center_queue_uuid, t.tier_level, t.tier_position from v_call_center_tiers t join v_call_center_agents a on a.call_center_agent_uuid = t.call_center_agent_uuid where t.domain_uuid = :domain_uuid order by t.tier_level asc, t.tier_position asc limit 2000",
				['domain_uuid' => $domain_uuid], 'all');
			$extensions = yeyofone_extensions($domain_uuid, $user_uuid);
			$by_queue = [];
			foreach ((is_array($agents) ? $agents : []) as $row) {
				$by_queue[$row['call_center_queue_uuid']][] = [
					'uuid' => (string)$row['call_center_agent_uuid'],
					'name' => (string)$row['agent_name'],
					'id' => (string)$row['agent_id'],
					'status' => (string)$row['agent_status'],
					'level' => (int)$row['tier_level'],
					'position' => (int)$row['tier_position'],
					//only the signed-in user's own agent can be changed from here
					'mine' => ($row['user_uuid'] ?? '') === $user_uuid || in_array((string)$row['agent_id'], $extensions, true),
				];
			}
			$result = [];
			foreach ((is_array($queues) ? $queues : []) as $row) {
				$name = $row['queue_extension'] . '@' . $domain_name;
				$waiting = null;
				if (preg_match('/^[0-9A-Za-z*#+._-]{1,32}@[0-9A-Za-z._-]{1,253}$/', $name)) {
					$count = yeyofone_callcenter('callcenter_config queue count members ' . $name);
					$waiting = ctype_digit($count) ? (int)$count : null;
				}
				$result[] = [
					'uuid' => (string)$row['call_center_queue_uuid'],
					'name' => (string)$row['queue_name'],
					'extension' => (string)$row['queue_extension'],
					'strategy' => (string)$row['queue_strategy'],
					'maxWaitSeconds' => (int)$row['queue_max_wait_time'],
					'waiting' => $waiting,
					'agents' => $by_queue[$row['call_center_queue_uuid']] ?? [],
				];
			}
			yeyofone_reply(200, $result);

		case 'agent_status':
			yeyofone_require('call_center_agent_view');
			$uuid = yeyofone_uuid_param('uuid');
			$status = (string)($_POST['status'] ?? '');
			if (!in_array($status, ['Available', 'On Break', 'Logged Out'], true)) {
				yeyofone_reply(400, ['error' => 'invalid_status']);
			}
			$database = database::new();
			$row = $database->select("select agent_id, user_uuid from v_call_center_agents where call_center_agent_uuid = :uuid and domain_uuid = :domain_uuid",
				['uuid' => $uuid, 'domain_uuid' => $domain_uuid], 'row');
			$mine = is_array($row) && !empty($row)
				&& (($row['user_uuid'] ?? '') === $user_uuid || in_array((string)$row['agent_id'], yeyofone_extensions($domain_uuid, $user_uuid), true));
			if (!$mine) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$database->execute("update v_call_center_agents set agent_status = :status where call_center_agent_uuid = :uuid and domain_uuid = :domain_uuid",
				['status' => $status, 'uuid' => $uuid, 'domain_uuid' => $domain_uuid]);
			//the same command FusionPBX's own agent page sends
			yeyofone_callcenter("callcenter_config agent set status " . $uuid . " '" . $status . "'");
			yeyofone_reply(200, ['uuid' => $uuid, 'status' => $status]);

		case 'faxes':
			yeyofone_require('fax_extension_view');
			$database = database::new();
			$result = [];
			foreach (yeyofone_faxes($domain_uuid, $user_uuid) as $fax) {
				$files = [];
				if (permission_exists('fax_inbox_view') || permission_exists('fax_sent_view')) {
					$rows = $database->select("select fax_file_uuid, fax_mode, fax_file_type, fax_caller_id_name, fax_caller_id_number, fax_destination, fax_epoch, read_date from v_fax_files where fax_uuid = :fax_uuid and domain_uuid = :domain_uuid order by fax_epoch desc limit 100",
						['fax_uuid' => $fax['fax_uuid'], 'domain_uuid' => $domain_uuid], 'all');
					foreach ((is_array($rows) ? $rows : []) as $file) {
						$received = $file['fax_mode'] === 'rx';
						if ($received ? !permission_exists('fax_inbox_view') : !permission_exists('fax_sent_view')) {
							continue;
						}
						$files[] = [
							'uuid' => (string)$file['fax_file_uuid'],
							'direction' => $received ? 'received' : 'sent',
							'type' => (string)$file['fax_file_type'],
							'remote' => $received ? trim($file['fax_caller_id_name'] . ' ' . $file['fax_caller_id_number']) : (string)$file['fax_destination'],
							'epoch' => (int)$file['fax_epoch'],
							'read' => !empty($file['read_date']),
						];
					}
				}
				$result[] = [
					'uuid' => (string)$fax['fax_uuid'],
					'name' => (string)$fax['fax_name'],
					'extension' => (string)$fax['fax_extension'],
					'number' => (string)($fax['fax_destination_number'] ?? ''),
					'email' => (string)($fax['fax_email'] ?? ''),
					'files' => $files,
				];
			}
			yeyofone_reply(200, $result);

		case 'fax_file':
			yeyofone_require('fax_extension_view');
			$uuid = yeyofone_uuid_param('uuid');
			$database = database::new();
			$file = $database->select("select fax_uuid, fax_mode, fax_file_type, fax_file_path from v_fax_files where fax_file_uuid = :uuid and domain_uuid = :domain_uuid",
				['uuid' => $uuid, 'domain_uuid' => $domain_uuid], 'row');
			if (!is_array($file) || empty($file) || count(yeyofone_faxes($domain_uuid, $user_uuid, $file['fax_uuid'])) !== 1) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			if ($file['fax_mode'] === 'rx' ? !permission_exists('fax_inbox_view') : !permission_exists('fax_sent_view')) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			//only a file under the domain's fax folder is ever read
			$root = realpath(yeyofone_storage($domain_uuid, $user_uuid) . '/fax/' . $domain_name);
			$path = realpath((string)$file['fax_file_path']);
			$types = ['pdf' => 'application/pdf', 'tif' => 'image/tiff'];
			$type = strtolower((string)$file['fax_file_type']);
			if ($root === false || $path === false || strpos($path, $root . '/') !== 0 || !is_file($path)
				|| !isset($types[$type]) || strtolower(pathinfo($path, PATHINFO_EXTENSION)) !== $type) {
				yeyofone_reply(404, ['error' => 'audio_missing']);
			}
			if (filesize($path) > 50 * 1024 * 1024) {
				yeyofone_reply(413, ['error' => 'too_large']);
			}
			http_response_code(200);
			header('Content-Type: ' . $types[$type]);
			header('Content-Length: ' . filesize($path));
			header('Cache-Control: no-store');
			header('X-Content-Type-Options: nosniff');
			readfile($path);
			exit;

		case 'fax_send':
			$fax_uuid = yeyofone_uuid_param('fax_uuid');
			$number = trim((string)($_POST['number'] ?? ''));
			yeyofone_reply(200, yeyofone_queue_fax($domain_uuid, $domain_name, $user_uuid, $fax_uuid, $number));

		case 'hot_desk':
			yeyofone_require('follow_me');
			$result = [];
			foreach (yeyofone_extensions($domain_uuid, $user_uuid) as $extension) {
				$ext = yeyofone_own_extension($domain_uuid, $user_uuid, $extension);
				if ($ext === null) {
					continue;
				}
				$destinations = yeyofone_desk_destinations($domain_uuid, $ext['follow_me_uuid'] ?? null);
				$result[] = [
					'extension' => (string)$ext['extension'],
					'signedIn' => yeyofone_flag($ext['follow_me_enabled'] ?? null) && !empty($destinations),
					'destinations' => $destinations,
				];
			}
			yeyofone_reply(200, $result);

		case 'hot_desk_sign_in':
			yeyofone_require('follow_me');
			$extension = (string)($_POST['extension'] ?? '');
			$desk = (string)($_POST['desk'] ?? '');
			$timeout = (int)($_POST['timeout'] ?? 30);
			//a desk is an extension or phone number: digits, and * for feature codes
			if (!preg_match('/^[*0-9]{2,32}$/', $desk) || $desk === $extension || $timeout < 5 || $timeout > 120) {
				yeyofone_reply(400, ['error' => 'invalid_desk']);
			}
			$ext = yeyofone_own_extension($domain_uuid, $user_uuid, $extension);
			if ($ext === null) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			yeyofone_save_follow_me($domain_uuid, $domain_name, $ext, $desk, $timeout);
			yeyofone_reply(200, ['extension' => $extension, 'desk' => $desk]);

		case 'hot_desk_sign_out':
			yeyofone_require('follow_me');
			$extension = (string)($_POST['extension'] ?? '');
			$ext = yeyofone_own_extension($domain_uuid, $user_uuid, $extension);
			if ($ext === null) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			yeyofone_save_follow_me($domain_uuid, $domain_name, $ext, null, 30);
			yeyofone_reply(200, ['extension' => $extension]);

		case 'forwarding':
			yeyofone_require('call_forward');
			$result = [];
			foreach (yeyofone_extensions($domain_uuid, $user_uuid) as $extension) {
				$row = yeyofone_forwarding_row($domain_uuid, $user_uuid, $extension);
				if ($row === null) {
					continue;
				}
				$result[] = [
					'extension' => (string)$row['extension'],
					'all' => yeyofone_forward_rule($row, 'all'),
					'busy' => yeyofone_forward_rule($row, 'busy'),
					'noAnswer' => yeyofone_forward_rule($row, 'no_answer') + ['ringSeconds' => (int)($row['call_timeout'] ?? 30)],
					'unreachable' => yeyofone_forward_rule($row, 'user_not_registered'),
					'doNotDisturb' => yeyofone_flag($row['do_not_disturb'] ?? null),
					'followMe' => yeyofone_flag($row['follow_me_enabled'] ?? null),
				];
			}
			yeyofone_reply(200, $result);

		case 'forwarding_set':
			yeyofone_require('call_forward');
			$extension = (string)($_POST['extension'] ?? '');
			$kinds = ['all' => 'all', 'busy' => 'busy', 'no_answer' => 'no_answer', 'unreachable' => 'user_not_registered'];
			$kind = (string)($_POST['kind'] ?? '');
			if (!isset($kinds[$kind])) {
				yeyofone_reply(400, ['error' => 'invalid_kind']);
			}
			//no destination switches the rule off; a destination is a number, an extension or a feature code
			$destination = trim((string)($_POST['destination'] ?? ''));
			if ($destination !== '' && (!preg_match('/^\+?[0-9*]{2,32}$/', $destination) || $destination === $extension)) {
				yeyofone_reply(400, ['error' => 'invalid_destination']);
			}
			$ring = isset($_POST['ring_seconds']) ? (int)$_POST['ring_seconds'] : null;
			if ($ring !== null && ($kind !== 'no_answer' || $ring < 5 || $ring > 120)) {
				yeyofone_reply(400, ['error' => 'invalid_ring_seconds']);
			}
			$row = yeyofone_forwarding_row($domain_uuid, $user_uuid, $extension);
			if ($row === null) {
				yeyofone_reply(404, ['error' => 'not_found']);
			}
			$field = 'forward_' . $kinds[$kind];
			$array['extensions'][0]['extension_uuid'] = $row['extension_uuid'];
			$array['extensions'][0][$field . '_destination'] = $destination !== '' ? $destination : null;
			$array['extensions'][0][$field . '_enabled'] = $destination !== '' ? 'true' : 'false';
			if ($ring !== null) {
				$array['extensions'][0]['call_timeout'] = $ring;
			}
			//like FusionPBX's own call forward page: forwarding everything replaces do not disturb and follow-me
			$follow_me_off = $kind === 'all' && $destination !== '' && is_uuid($row['follow_me_uuid'] ?? '');
			if ($kind === 'all' && $destination !== '') {
				$array['extensions'][0]['do_not_disturb'] = 'false';
				$array['extensions'][0]['follow_me_enabled'] = 'false';
				if ($follow_me_off) {
					$array['follow_me'][0]['follow_me_uuid'] = $row['follow_me_uuid'];
					$array['follow_me'][0]['follow_me_enabled'] = 'false';
				}
			}
			$database = database::new();
			$p = permissions::new();
			foreach (['extension_add', 'extension_edit', 'follow_me_edit'] as $permission) {
				$p->add($permission, 'temp');
			}
			$database->save($array);
			foreach (['extension_add', 'extension_edit', 'follow_me_edit'] as $permission) {
				$p->delete($permission, 'temp');
			}
			//FusionPBX caches each extension's directory entry
			$cache = new cache;
			$cache->delete("directory:" . $row['extension'] . "@" . $domain_name);
			if (!empty($row['number_alias'])) {
				$cache->delete("directory:" . $row['number_alias'] . "@" . $domain_name);
			}
			yeyofone_reply(200, ['extension' => $extension, 'kind' => $kind, 'destination' => $destination]);

		case 'meeting_token':
			$config = yeyofone_livekit();
			if ($config === null) {
				yeyofone_reply(404, ['error' => 'meetings_not_set_up']);
			}
			$extensions = yeyofone_extensions($domain_uuid, $user_uuid);
			if (empty($extensions)) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			$room = strtolower(trim((string)($_POST['room'] ?? '')));
			if (!preg_match('/^[\p{L}\p{N}][\p{L}\p{N} _-]{0,39}$/u', $room)) {
				yeyofone_reply(400, ['error' => 'invalid_room']);
			}
			//one identity per device, so a second device does not push the first one out
			$device = (string)($_POST['device'] ?? '');
			if (!preg_match('/^[0-9A-Za-z-]{8,64}$/', $device)) {
				yeyofone_reply(400, ['error' => 'invalid_device']);
			}
			$name = (string)($_SESSION['username'] ?? $extensions[0]) . ' · ' . $extensions[0];
			//rooms are private to the domain
			$token = yeyofone_meeting_jwt($config, $domain_uuid . '/' . $room, $user_uuid . '/' . $device, $name, time());
			yeyofone_reply(200, ['url' => $config['url'], 'token' => $token, 'room' => $room, 'name' => $name]);

		case 'colleagues':
			$extensions = yeyofone_extensions($domain_uuid, $user_uuid);
			if (empty($extensions)) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			$database = database::new();
			$sql = "select extension, effective_caller_id_name, description from v_extensions ";
			$sql .= "where domain_uuid = :domain_uuid and enabled = 'true' order by extension asc limit 300 ";
			$rows = $database->select($sql, ['domain_uuid' => $domain_uuid], 'all');
			$people = [];
			foreach (is_array($rows) ? $rows : [] as $row) {
				$number = (string)$row['extension'];
				if (in_array($number, $extensions, true) || !preg_match('/^[0-9A-Za-z*#+._-]{1,32}$/', $number)) {
					continue;
				}
				$label = trim((string)($row['effective_caller_id_name'] ?? ''));
				if ($label === '') {
					$label = trim((string)($row['description'] ?? ''));
				}
				$people[] = ['extension' => $number, 'name' => mb_substr($label, 0, 60)];
			}
			yeyofone_reply(200, $people);

		case 'meetings':
		case 'meeting_save':
		case 'meeting_delete':
			$extensions = yeyofone_extensions($domain_uuid, $user_uuid);
			if (empty($extensions)) {
				yeyofone_reply(403, ['error' => 'permission']);
			}
			$file = yeyofone_meetings_file($domain_uuid, $domain_name, $user_uuid);
			if ($file === null) {
				yeyofone_reply(500, ['error' => 'storage']);
			}
			$host_name = (string)($_SESSION['username'] ?? $extensions[0]);
			$id = (string)($_POST['id'] ?? '');
			if ($action === 'meeting_save') {
				$title = trim(mb_substr(trim((string)($_POST['title'] ?? '')), 0, 60));
				$room = strtolower(trim((string)($_POST['room'] ?? '')));
				$start = (int)($_POST['start'] ?? 0);
				if ($title === '' || !preg_match('/^[\p{L}\p{N}][\p{L}\p{N} _-]{0,39}$/u', $room) || $start < 0 || $start > time() + 366 * 86400) {
					yeyofone_reply(400, ['error' => 'invalid_meeting']);
				}
				$invited = yeyofone_clean_list((string)($_POST['invited'] ?? ''), fn($e) => (bool)preg_match('/^[0-9A-Za-z*#+._-]{1,32}$/', $e), 30);
				$guests = yeyofone_clean_list((string)($_POST['guests'] ?? ''), fn($e) => strlen($e) <= 80 && filter_var($e, FILTER_VALIDATE_EMAIL) !== false, 20);
				if ($id !== '' && !preg_match('/^[0-9a-f]{16}$/', $id)) {
					yeyofone_reply(400, ['error' => 'invalid_meeting']);
				}
				$saved = null;
				$list = yeyofone_meetings_update($file, function ($list) use ($id, $title, $room, $start, $invited, $guests, $user_uuid, $host_name, $extensions, &$saved) {
					$entry = [
						'id' => $id !== '' ? $id : bin2hex(random_bytes(8)),
						'title' => $title, 'room' => $room, 'start' => $start,
						'invited' => $invited, 'guests' => $guests,
						'host' => $host_name, 'hostExtension' => $extensions[0], 'hostUser' => $user_uuid,
						'created' => time(),
					];
					if ($id !== '') {
						foreach ($list as $i => $m) {
							if (($m['id'] ?? '') === $id) {
								if (($m['hostUser'] ?? '') !== $user_uuid) {
									return $list;
								}
								$entry['created'] = (int)($m['created'] ?? time());
								$list[$i] = $entry;
								$saved = $entry;
								return $list;
							}
						}
						return $list;
					}
					$list[] = $entry;
					$saved = $entry;
					return array_slice($list, -300);
				});
				if ($list === null) {
					yeyofone_reply(500, ['error' => 'storage']);
				}
				if ($saved === null) {
					yeyofone_reply(403, ['error' => 'permission']);
				}
				unset($saved['hostUser']);
				yeyofone_reply(200, $saved);
			}
			if ($action === 'meeting_delete') {
				if (!preg_match('/^[0-9a-f]{16}$/', $id)) {
					yeyofone_reply(400, ['error' => 'invalid_meeting']);
				}
				$removed = false;
				$list = yeyofone_meetings_update($file, function ($list) use ($id, $user_uuid, &$removed) {
					return array_values(array_filter($list, function ($m) use ($id, $user_uuid, &$removed) {
						if (($m['id'] ?? '') === $id && ($m['hostUser'] ?? '') === $user_uuid) {
							$removed = true;
							return false;
						}
						return true;
					}));
				});
				if ($list === null) {
					yeyofone_reply(500, ['error' => 'storage']);
				}
				yeyofone_reply($removed ? 200 : 403, $removed ? ['deleted' => $id] : ['error' => 'permission']);
			}
			//the list: meetings the user hosts, or is invited to by extension
			$list = yeyofone_meetings_update($file, fn($list) => $list);
			if ($list === null) {
				yeyofone_reply(500, ['error' => 'storage']);
			}
			$mine = [];
			foreach ($list as $m) {
				$hosting = ($m['hostUser'] ?? '') === $user_uuid;
				if ($hosting || array_intersect($extensions, (array)($m['invited'] ?? []))) {
					unset($m['hostUser']);
					$m['mine'] = $hosting;
					$mine[] = $m;
				}
			}
			yeyofone_reply(200, $mine);

		default:
			yeyofone_reply(400, ['error' => 'unknown_action']);
	}
