<?php
/*
	YeyoFone meeting link page. A person who taps an invitation link lands here; the page opens the
	YeyoFone app on that meeting, and says what to do if the app is not installed.

	Install as /var/www/fusionpbx/app/yeyofone/meet.php (see ../install-yeyofone-api.sh).
	It needs no login and reads nothing from FusionPBX: the only thing it uses is the room name in the
	link, which it checks and escapes. Anyone with the link sees the room name and nothing else; joining
	still needs the app and a pass from the add-on.
*/

	$room = $_GET['room'] ?? '';
	$room = is_string($room) ? trim($room) : '';
	//the same rule the add-on applies: starts with a letter or number, up to 40 characters
	$valid = $room !== '' && strlen($room) <= 160 && preg_match('/^[\p{L}\p{N}][\p{L}\p{N} _-]{0,39}$/u', $room) === 1;
	$link = $valid ? 'yeyofone://meeting/' . rawurlencode(mb_strtolower($room, 'UTF-8')) : '';
	$nonce = base64_encode(random_bytes(16));

	header('Content-Type: text/html; charset=utf-8');
	header('Cache-Control: no-store');
	header('X-Content-Type-Options: nosniff');
	header('X-Frame-Options: DENY');
	header('Referrer-Policy: no-referrer');
	header("Content-Security-Policy: default-src 'none'; style-src 'nonce-$nonce'; script-src 'nonce-$nonce'; base-uri 'none'; form-action 'none'");
	if (!$valid) {
		http_response_code(400);
	}
	function yeyofone_h(string $text): string {
		return htmlspecialchars($text, ENT_QUOTES | ENT_SUBSTITUTE, 'UTF-8');
	}
?>
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>YeyoFone meeting</title>
<style nonce="<?= yeyofone_h($nonce) ?>">
	body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #12296b; font-family: -apple-system, system-ui, "Segoe UI", sans-serif; color: #0f172a; }
	main { width: min(92vw, 420px); background: #fff; border-radius: 28px; padding: 32px 28px; text-align: center; box-shadow: 0 20px 50px #0006; }
	h1 { margin: 0 0 6px; font-size: 22px; }
	p { margin: 8px 0; color: #55657a; line-height: 1.5; }
	.room { display: inline-block; margin: 10px 0 18px; padding: 8px 16px; border-radius: 999px; background: #eff6ff; color: #1d4ed8; font-weight: 600; word-break: break-all; }
	a.open { display: block; padding: 14px 20px; border-radius: 999px; background: #2563eb; color: #fff; font-weight: 600; text-decoration: none; }
	small { display: block; margin-top: 18px; color: #64748b; }
</style>
</head>
<body>
<main>
<?php if ($valid) { ?>
	<h1>Join the meeting</h1>
	<span class="room"><?= yeyofone_h($room) ?></span>
	<a class="open" href="<?= yeyofone_h($link) ?>">Open YeyoFone</a>
	<small>Nothing opened? Install YeyoFone on this device and sign in, then open Video meeting and type the room name above.</small>
	<script nonce="<?= yeyofone_h($nonce) ?>">
		setTimeout(function () { location.href = <?= json_encode($link, JSON_UNESCAPED_SLASHES | JSON_HEX_TAG | JSON_HEX_AMP) ?>; }, 400);
	</script>
<?php } else { ?>
	<h1>This meeting link is not valid</h1>
	<p>Ask the person who invited you to send the link again.</p>
<?php } ?>
</main>
</body>
</html>
