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
