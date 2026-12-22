package com.yeyofone.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject

class PbxModelsTest {
    private val id = "42bbb3e9-fb79-4959-b270-eabc8b78661a"

    @Test
    fun `address must be https and point at the add-on`() {
        assertEquals("https://pbx.example.com/app/yeyofone/api.php", pbxEndpoint("https://pbx.example.com")?.toString())
        assertEquals("https://pbx.example.com:8443/app/yeyofone/api.php", pbxEndpoint(" https://pbx.example.com:8443/app/yeyofone/api.php ")?.toString())
        listOf("http://pbx.example.com", "https://u:p@pbx.example.com", "https://pbx.example.com/other", "https://pbx.example.com/?key=1", "not a url")
            .forEach { assertNull(pbxEndpoint(it), it) }
    }

    @Test
    fun `api keys follow FusionPBX's length rule`() {
        assertTrue(validPbxKey("a".repeat(40)))
        assertFalse(validPbxKey("a".repeat(30)))
        assertFalse(validPbxKey("abc def ghi jkl mno pqr stu vwx yz012"))
    }

    @Test
    fun `replies and errors are told apart`() {
        assertIs<PbxReply.Ok>(parsePbxReply(200, """{"version":1,"data":[]}"""))
        assertEquals(PbxError.KeyRejected, (parsePbxReply(200, "<html>login</html>") as PbxReply.Err).error)
        assertEquals(PbxError.NotInstalled, (parsePbxReply(404, "<html/>") as PbxReply.Err).error)
        assertEquals(PbxError.Permission, (parsePbxReply(403, """{"version":1,"data":{"error":"permission"}}""") as PbxReply.Err).error)
        assertEquals(PbxError.SwitchDown, (parsePbxReply(503, """{"version":1,"data":{"error":"switch_unavailable"}}""") as PbxReply.Err).error)
        assertEquals(PbxError.Failed, (parsePbxReply(200, """{"version":2,"data":{}}""") as PbxReply.Err).error)
    }

    @Test
    fun `fax numbers are reduced to dial digits`() {
        assertEquals("+442079460000", faxDialString("+44 (20) 7946-0000"))
        assertEquals("*9178", faxDialString("*9178"))
        for (bad in listOf("", "   ", "1001,1002", "12+34", "call me", "1".repeat(33))) assertEquals(null, faxDialString(bad), bad)
    }

    @Test
    fun `fax uploads carry the extension the PBX expects`() {
        assertEquals("My_scan.PDF", faxFileName("My scan.PDF", null))
        assertEquals("scan.pdf", faxFileName("scan", "application/pdf"))
        assertEquals("fax.tif", faxFileName(null, "image/tiff"))
        assertEquals(null, faxFileName("photo.jpg", "image/jpeg"))
    }

    @Test
    fun `fax refusals keep their reason`() {
        fun reason(code: String) = (parsePbxReply(400, """{"version":1,"data":{"error":"$code"}}""") as PbxReply.Err).error
        assertEquals(PbxError.InvalidNumber, reason("invalid_number"))
        assertEquals(PbxError.UnsupportedFile, reason("unsupported_file"))
        assertEquals(PbxError.FileTooLarge, reason("file_too_large"))
        assertEquals(PbxError.ConversionFailed, reason("conversion_failed"))
    }

    @Test
    fun `voicemails drop bad ids and strip control characters`() {
        val list = parseVoicemails(JSONArray("""[{"uuid":"$id","mailbox":"1005","createdEpoch":5,"callerName":"N\u0000oah","seconds":12,"status":"saved"},{"uuid":"../etc"}]"""))
        assertEquals(1, list.size)
        assertEquals("Noah", list[0].callerName)
        assertTrue(list[0].heard)
    }

    @Test
    fun `ring groups queues and faxes tolerate missing fields`() {
        val groups = parseRingGroups(JSONArray("""[{"uuid":"g","name":"Sales","enabled":false,"destinations":[{"number":"1001"}]},"junk"]"""))
        assertEquals(1, groups.size)
        assertFalse(groups[0].enabled)
        assertTrue(groups[0].destinations[0].enabled)

        val queues = parseQueues(JSONArray("""[{"uuid":"q","name":"Support","waiting":2,"agents":[{"uuid":"a","status":"Available","mine":true}]},{"uuid":"r","waiting":null}]"""))
        assertEquals(2, queues[0].waiting)
        assertTrue(queues[0].agents[0].mine)
        assertNull(queues[1].waiting)

        val faxes = parseFaxes(JSONArray("""[{"uuid":"f","files":[{"uuid":"x","direction":"sent","type":"pdf"},{"uuid":"y"}]}]"""))
        assertEquals(listOf(true, false), faxes[0].files.map { it.sent })
        assertEquals(PbxMe(), parsePbxMe(JSONObject("{}")))
    }

    @Test
    fun `hot desk state and desk numbers are checked`() {
        val rows = parseHotDesk(JSONArray("""[{"extension":"1005","signedIn":true,"destinations":[{"number":"1001"},{}]},{"extension":"1006"},"junk"]"""))
        assertEquals(listOf(PbxHotDesk("1005", true, listOf("1001")), PbxHotDesk("1006", false, emptyList())), rows)
        assertTrue(validDesk("1001", "1005") && validDesk("*97"))
        assertFalse(validDesk("1005", "1005"))
        listOf("1", "10a1", "", "1".repeat(33)).forEach { assertFalse(validDesk(it), it) }
    }

    @Test
    fun `a meeting pass must use TLS and a room name follows the PBX rule`() {
        fun pass(url: String, token: String = "a.b.c") = parsePbxMeetingPass(org.json.JSONObject().put("url", url).put("token", token))
        org.junit.Assert.assertNotNull(pass("wss://meet.example.com"))
        org.junit.Assert.assertNull(pass("ws://meet.example.com"))
        org.junit.Assert.assertNull(pass("wss://meet.example.com", "nope"))
        org.junit.Assert.assertTrue(validRoomName(" Équipe 2 "))
        listOf("", "-x", "a/b", "a".repeat(41)).forEach { org.junit.Assert.assertFalse(it, validRoomName(it)) }
    }

    @Test
    fun `meeting avatars and the clock`() {
        org.junit.Assert.assertEquals("Sam", meetingBaseName("Sam · 1005"))
        org.junit.Assert.assertEquals("SN", meetingInitials("Sarah Ndion · 1005"))
        org.junit.Assert.assertEquals("ME", meetingInitials("meet1005 · 1005"))
        org.junit.Assert.assertEquals("?", meetingInitials(""))
        org.junit.Assert.assertEquals("00:00", meetingClock(0))
        org.junit.Assert.assertEquals("04:25", meetingClock(265))
        org.junit.Assert.assertEquals("1:02:03", meetingClock(3723))
        org.junit.Assert.assertEquals("00:00", meetingClock(-5))
    }

    @Test
    fun `meeting chat text`() {
        assertEquals("hello", meetingChatText("  hello  "))
        assertNull(meetingChatText("   "))
        assertEquals(MEETING_CHAT_MAX, meetingChatText("a".repeat(MEETING_CHAT_MAX + 50))?.length)
        assertEquals(MEETING_CHAT_MAX, meetingChatText("😀".repeat(MEETING_CHAT_MAX + 1))?.codePointCount(0, MEETING_CHAT_MAX * 2))
        assertEquals("hi", meetingChatReceived(" hi ".toByteArray()))
        assertNull(meetingChatReceived(byteArrayOf(-1, -2, -3)))
        assertNull(meetingChatReceived(ByteArray(0)))
    }

    @Test
    fun `meeting hand channel`() {
        assertEquals(true, meetingHandReceived("1".toByteArray()))
        assertEquals(false, meetingHandReceived("0".toByteArray()))
        assertNull(meetingHandReceived("2".toByteArray()))
        assertNull(meetingHandReceived("11".toByteArray()))
        assertNull(meetingHandReceived(ByteArray(0)))
    }

    @Test
    fun `meeting announced names`() {
        assertEquals("Sarah Ndion · 1005", meetingNameText("  Sarah Ndion · 1005 "))
        assertNull(meetingNameText("   "))
        assertEquals(MEETING_NAME_MAX, meetingNameText("é".repeat(MEETING_NAME_MAX + 5))!!.length)
        assertEquals("Sam", meetingNameReceived(" Sam ".toByteArray()))
        assertNull(meetingNameReceived(byteArrayOf(0xff.toByte(), 0xfe.toByte())))
        assertNull(meetingNameReceived(ByteArray(0)))
        assertEquals("Sarah Ndion", meetingShownName("Sarah Ndion · 1005", "meet1005"))
        assertEquals("meet1005", meetingShownName(null, "meet1005"))
        assertEquals("Sam", meetingShownName("  ", "Sam · 1002"))
    }

    @Test
    fun `meeting notes are kept per room and cut to a limit`() {
        assertEquals(meetingNotesKey(" Weekly Sync "), meetingNotesKey("weekly sync"))
        assertFalse(meetingNotesKey("a") == meetingNotesKey("b"))
        assertEquals(MEETING_NOTES_MAX, meetingClipNotes("a".repeat(MEETING_NOTES_MAX + 10)).length)
        assertEquals("short", meetingClipNotes("short"))
    }
}

class MeetingSetupTest {
    private fun meeting(id: String, start: Long, created: Long = 0) = PbxScheduledMeeting(id, "t", "r", start, created, emptyList(), emptyList(), "", "", false)

    @Test
    fun `a link round-trips to its room and a plain name works too`() {
        org.junit.Assert.assertEquals("yeyofone://meeting/sales%20team", meetingLink(" Sales Team "))
        org.junit.Assert.assertEquals("sales team", meetingRoomFromLink(meetingLink("Sales Team")))
        org.junit.Assert.assertEquals("standup-1", meetingRoomFromLink("  Standup-1 "))
        org.junit.Assert.assertEquals("ok", meetingRoomFromLink("yeyofone://meeting/ok?x=1"))
        for (bad in listOf("", "yeyofone://meeting/", "yeyofone://meeting/%E0%A4%A", "a/b", "https://x.test/y")) {
            org.junit.Assert.assertNull(bad, meetingRoomFromLink(bad))
        }
    }

    @Test
    fun `the link is a web page on the PBX once its address is known, and plain until then`() {
        org.junit.Assert.assertEquals("https://pbx.example.com/app/yeyofone/meet.php", meetingPageFrom("https://pbx.example.com/app/yeyofone/api.php"))
        org.junit.Assert.assertEquals("https://pbx.example.com:8443/x/meet.php", meetingPageFrom("https://pbx.example.com:8443/x/api.php"))
        for (bad in listOf("", "not a url", "http://pbx.example.com/app/yeyofone/api.php", "https://pbx.example.com/app/yeyofone/other.php")) {
            org.junit.Assert.assertEquals(bad, "", meetingPageFrom(bad))
        }
        try {
            MeetingPage.set("https://pbx.example.com/app/yeyofone/api.php")
            val link = meetingLink(" Sales Team ")
            org.junit.Assert.assertEquals("https://pbx.example.com/app/yeyofone/meet.php?room=sales%20team", link)
            org.junit.Assert.assertEquals("sales team", meetingRoomFromLink(link))
            org.junit.Assert.assertTrue(meetingInvitationText("Sync", "sync-ab12", 0, "Pat", "").contains("https://pbx.example.com/app/yeyofone/meet.php?room=sync-ab12"))
            // The old yeyofone:// link still works when pasted or tapped.
            org.junit.Assert.assertEquals("sales team", meetingRoomFromLink("yeyofone://meeting/sales%20team"))
        } finally {
            MeetingPage.set("")
        }
        org.junit.Assert.assertEquals("yeyofone://meeting/sync-ab12", meetingLink("Sync-ab12"))
    }

    @Test
    fun `a pasted page link must be the meeting page and carry a usable room`() {
        for (bad in listOf(
            "https://pbx.example.com/app/yeyofone/meet.php",
            "https://pbx.example.com/app/yeyofone/meet.php?room=",
            "https://pbx.example.com/app/yeyofone/meet.php?room=-x",
            "https://pbx.example.com/app/yeyofone/api.php?room=ok",
            "https://",
        )) {
            org.junit.Assert.assertNull(bad, meetingRoomFromLink(bad))
        }
        org.junit.Assert.assertEquals("sync-1", meetingRoomFromLink("HTTPS://pbx.example.com/a/meet.php?room=Sync-1&x=2"))
    }

    @Test
    fun `a new room is valid and readable`() {
        val room = newMeetingRoom("Weekly sync — Q1!", java.util.Random(1))
        org.junit.Assert.assertTrue(room, Regex("^weekly-sync-q1-[a-z2-9]{4}$").matches(room))
        org.junit.Assert.assertTrue(validRoomName(room))
        org.junit.Assert.assertTrue(newMeetingRoom("", java.util.Random(1)).startsWith("meeting-"))
        org.junit.Assert.assertTrue(validRoomName(newMeetingRoom("é".repeat(80))))
    }

    @Test
    fun `email addresses are checked simply`() {
        for (ok in listOf("a@b.co", "tim.martin+x@mail.example.org")) org.junit.Assert.assertTrue(ok, validMeetingEmail(ok))
        for (bad in listOf("", "a@b", "@b.co", "a b@c.co", "a@b.co,c@d.co", "<a@b.co>", "a@b.")) org.junit.Assert.assertFalse(bad, validMeetingEmail(bad))
    }

    @Test
    fun `colleagues and meetings from the PBX drop anything malformed`() {
        val people = parsePbxColleagues(
            org.json.JSONArray("""[{"extension":"1001","name":"Sam · 1001"},{"extension":"bad one"},5,null]"""),
        )
        org.junit.Assert.assertEquals(listOf(PbxColleague("1001", "Sam")), people)
        org.junit.Assert.assertEquals(emptyList<PbxColleague>(), parsePbxColleagues("nope"))
        val ok = """{"id":"0123456789abcdef","title":"Sync","room":"sync-ab12","start":5,"created":1,"invited":["1001"],"guests":[],"host":"Pat · 1002","hostExtension":"1002","mine":true}"""
        val list = parsePbxMeetings(org.json.JSONArray("[$ok,${ok.replace("0123456789abcdef", "short")},${ok.replace("sync-ab12", "-x")}]"))
        org.junit.Assert.assertEquals(1, list.size)
        org.junit.Assert.assertEquals("Pat", list[0].host)
        org.junit.Assert.assertTrue(list[0].mine)
    }

    @Test
    fun `the list shows live and coming meetings soonest first`() {
        val now = 1_000_000L
        val list = listOf(
            meeting("a", now + 7200), meeting("b", now + 60), meeting("c", 0, now - 600),
            meeting("d", 0, now - 4 * 3600), meeting("e", now - 2 * 3600),
        )
        org.junit.Assert.assertEquals(listOf("c", "b", "a"), upcomingMeetings(list, now).map { it.id })
    }

    @Test
    fun `the invitation names the link and the room`() {
        val text = meetingInvitationText("Sync", "sync-ab12", 0, "Pat", "")
        org.junit.Assert.assertTrue(text.contains("Pat invites you to: Sync"))
        org.junit.Assert.assertTrue(text.contains("yeyofone://meeting/sync-ab12"))
        org.junit.Assert.assertTrue(meetingInvitationText("Sync", "r", 5, "", "Mon 22 Dec, 15:30").contains("Mon 22 Dec, 15:30"))
    }
}
