// Standalone check of PbxParse (no Xcode test target exists). Run:
//   swiftc -O Yeyofone/Engine/PbxClient.swift Tests/PbxParseCheck/main.swift -o /tmp/pbxcheck && /tmp/pbxcheck
import Foundation
func check(_ c: Bool, _ m: String) { if !c { print("FAIL: \(m)"); exit(1) } }
check(PbxParse.endpoint("https://pbx.example.com")?.absoluteString == "https://pbx.example.com/app/yeyofone/api.php", "endpoint")
check(PbxParse.endpoint(" https://pbx.example.com:8443/app/yeyofone/api.php ")?.absoluteString == "https://pbx.example.com:8443/app/yeyofone/api.php", "port")
for bad in ["http://pbx.example.com", "https://u:p@pbx.example.com", "https://pbx.example.com/other", "https://pbx.example.com/?key=1", "not a url"] { check(PbxParse.endpoint(bad) == nil, bad) }
check(PbxParse.validKey(String(repeating: "a", count: 40)) && !PbxParse.validKey(String(repeating: "a", count: 30)), "key")
func r(_ s: Int, _ b: String) -> Result<Any, PbxError> { PbxParse.reply(status: s, body: Data(b.utf8)) }
if case .success = r(200, #"{"version":1,"data":[]}"#) {} else { check(false, "ok") }
check({ if case .failure(.keyRejected) = r(200, "<html>") { return true }; return false }(), "login")
check({ if case .failure(.notInstalled) = r(404, "<html>") { return true }; return false }(), "404")
check({ if case .failure(.permission) = r(403, #"{"version":1,"data":{"error":"permission"}}"#) { return true }; return false }(), "perm")
let id = "42bbb3e9-fb79-4959-b270-eabc8b78661a"
let vm = PbxParse.voicemails(try! JSONSerialization.jsonObject(with: Data(#"[{"uuid":"\#(id)","callerName":"N\u0000oah","seconds":12,"status":"saved"},{"uuid":"../etc"}]"#.utf8)))
check(vm.count == 1 && vm[0].callerName == "Noah" && vm[0].heard, "voicemails")
let q = PbxParse.queues(try! JSONSerialization.jsonObject(with: Data(#"[{"uuid":"q","waiting":2,"agents":[{"uuid":"a","mine":true}]},{"uuid":"r","waiting":null}]"#.utf8)))
check(q[0].waiting == 2 && q[0].agents[0].mine && q[1].waiting == nil, "queues")
let g = PbxParse.ringGroups(try! JSONSerialization.jsonObject(with: Data(#"[{"uuid":"g","enabled":false,"destinations":[{"number":"1001"}]},"junk"]"#.utf8)))
check(g.count == 1 && !g[0].enabled && g[0].destinations[0].enabled, "groups")
let f = PbxParse.faxes(try! JSONSerialization.jsonObject(with: Data(#"[{"uuid":"f","files":[{"uuid":"x","direction":"sent"},{"uuid":"y"}]}]"#.utf8)))
check(f[0].files.map(\.sent) == [true, false], "faxes")
let hd = PbxParse.hotDesk(try! JSONSerialization.jsonObject(with: Data(#"[{"extension":"1005","signedIn":true,"destinations":[{"number":"1001"},{}]},{"extension":"1006"},"junk"]"#.utf8)))
check(hd.count == 2 && hd[0].signedIn && hd[0].desks == ["1001"] && !hd[1].signedIn && hd[1].desks.isEmpty, "hot desk")
check(PbxParse.validDesk("1001", own: "1005") && PbxParse.validDesk("*97") && !PbxParse.validDesk("1005", own: "1005") && !PbxParse.validDesk("10a1") && !PbxParse.validDesk("1"), "desk numbers")
check(PbxParse.meetingBaseName("Sam · 1005") == "Sam" && PbxParse.meetingInitials("Sarah Ndion · 1005") == "SN" && PbxParse.meetingInitials("meet1005 · 1005") == "ME" && PbxParse.meetingInitials("") == "?", "meeting names")
check(PbxParse.meetingClock(0) == "00:00" && PbxParse.meetingClock(265) == "04:25" && PbxParse.meetingClock(3723) == "1:02:03" && PbxParse.meetingClock(-5) == "00:00", "meeting clock")
check(PbxParse.chatText("  hello  ") == "hello" && PbxParse.chatText("   ") == nil && PbxParse.chatText("a" + String(repeating: "b", count: 600))?.count == PbxParse.chatMax, "chat text")
check(PbxParse.chatReceived(Data(" hi ".utf8)) == "hi" && PbxParse.chatReceived(Data([0xff, 0xfe, 0xfd])) == nil && PbxParse.chatReceived(Data()) == nil, "chat received")
check(PbxParse.handReceived(Data("1".utf8)) == true && PbxParse.handReceived(Data("0".utf8)) == false && PbxParse.handReceived(Data("2".utf8)) == nil && PbxParse.handReceived(Data("11".utf8)) == nil && PbxParse.handReceived(Data()) == nil, "hand channel")
check(PbxParse.nameText("  Sarah Ndion · 1005 ") == "Sarah Ndion · 1005" && PbxParse.nameText("   ") == nil && PbxParse.nameText(String(repeating: "é", count: 70))?.count == PbxParse.nameMax, "name text")
check(PbxParse.nameReceived(Data(" Sam ".utf8)) == "Sam" && PbxParse.nameReceived(Data([0xff, 0xfe])) == nil && PbxParse.nameReceived(Data()) == nil, "name received")
check(PbxParse.shownName("Sarah Ndion · 1005", own: "meet1005") == "Sarah Ndion" && PbxParse.shownName(nil, own: "meet1005") == "meet1005" && PbxParse.shownName("  ", own: "Sam · 1002") == "Sam", "shown name")
check(PbxParse.notesKey(" Weekly Sync ") == PbxParse.notesKey("weekly sync") && PbxParse.notesKey("a") != PbxParse.notesKey("b") && PbxParse.clipNotes(String(repeating: "a", count: PbxParse.notesMax + 10)).count == PbxParse.notesMax && PbxParse.clipNotes("short") == "short", "notes")
check(PbxParse.meetingLink(" Sales Team ") == "yeyofone://meeting/sales%20team" && PbxParse.roomFromLink(PbxParse.meetingLink("Sales Team")) == "sales team" && PbxParse.roomFromLink("  Standup-1 ") == "standup-1" && PbxParse.roomFromLink("yeyofone://meeting/ok?x=1") == "ok", "meeting link")
for bad in ["", "yeyofone://meeting/", "yeyofone://meeting/%E0%A4%A", "a/b", "https://x.test/y"] { check(PbxParse.roomFromLink(bad) == nil, "link " + bad) }
let room = PbxParse.newRoom("Weekly sync — Q1!", random: { 0.5 })
check(room.range(of: "^weekly-sync-q1-[a-z2-9]{4}$", options: .regularExpression) != nil && PbxParse.validRoom(room) && PbxParse.newRoom("", random: { 0 }).hasPrefix("meeting-") && PbxParse.validRoom(PbxParse.newRoom(String(repeating: "é", count: 80))), "new room")
for ok in ["a@b.co", "tim.martin+x@mail.example.org"] { check(PbxParse.validEmail(ok), "email " + ok) }
for bad in ["", "a@b", "@b.co", "a b@c.co", "a@b.co,c@d.co", "<a@b.co>", "a@b."] { check(!PbxParse.validEmail(bad), "email " + bad) }
let people = PbxParse.colleagues(try! JSONSerialization.jsonObject(with: Data(#"[{"extension":"1001","name":"Sam · 1001"},{"extension":"bad one"},"junk"]"#.utf8)))
check(people.count == 1 && people[0].extension_ == "1001" && people[0].name == "Sam" && PbxParse.colleagues("nope").isEmpty, "colleagues")
let ok = #"{"id":"0123456789abcdef","title":"Sync","room":"sync-ab12","start":5,"created":1,"invited":["1001",7],"guests":[],"host":"Pat · 1002","hostExtension":"1002","mine":true}"#
let ms = PbxParse.meetings(try! JSONSerialization.jsonObject(with: Data("[\(ok),\(ok.replacingOccurrences(of: "0123456789abcdef", with: "short")),\(ok.replacingOccurrences(of: "sync-ab12", with: "-x"))]".utf8)))
check(ms.count == 1 && ms[0].host == "Pat" && ms[0].mine && ms[0].invited == ["1001"], "meetings")
func meeting(_ id: String, _ start: Double, _ created: Double = 0) -> PbxScheduledMeeting { PbxScheduledMeeting(id: id, title: "t", room: "r", start: start, created: created, invited: [], guests: [], host: "", hostExtension: "", mine: false) }
check(PbxParse.upcoming([meeting("a", 1_007_200), meeting("b", 1_000_060), meeting("c", 0, 999_400), meeting("d", 0, 985_600), meeting("e", 992_800)], now: 1_000_000).map(\.id) == ["c", "b", "a"], "upcoming")
let invite = PbxParse.invitationText(title: "Sync", room: "sync-ab12", start: 0, host: "Pat", when: "")
check(invite.contains("Pat invites you to: Sync") && invite.contains("yeyofone://meeting/sync-ab12") && PbxParse.invitationText(title: "Sync", room: "r", start: 5, host: "", when: "Mon 22 Dec, 15:30").contains("Mon 22 Dec, 15:30"), "invitation")
check(PbxParse.meetingPageFrom("https://pbx.example.com/app/yeyofone/api.php") == "https://pbx.example.com/app/yeyofone/meet.php" && PbxParse.meetingPageFrom("https://pbx.example.com:8443/x/api.php") == "https://pbx.example.com:8443/x/meet.php", "meeting page")
for bad in ["", "not a url", "http://pbx.example.com/app/yeyofone/api.php", "https://pbx.example.com/app/yeyofone/other.php"] { check(PbxParse.meetingPageFrom(bad) == "", "page " + bad) }
let pbxAddOn = "https://pbx.example.com/app/yeyofone/api.php"
let pageLink = PbxParse.meetingLink(" Sales Team ", addOn: pbxAddOn)
check(pageLink == "https://pbx.example.com/app/yeyofone/meet.php?room=sales%20team" && PbxParse.roomFromLink(pageLink) == "sales team" && PbxParse.roomFromLink("yeyofone://meeting/sales%20team") == "sales team", "page link")
check(PbxParse.meetingLink("Sync-ab12", addOn: "") == "yeyofone://meeting/sync-ab12", "plain link until the PBX is known")
check(PbxParse.invitationText(title: "Sync", room: "sync-ab12", start: 0, host: "Pat", when: "", addOn: pbxAddOn).contains("https://pbx.example.com/app/yeyofone/meet.php?room=sync-ab12"), "invitation uses the page")
for bad in ["https://pbx.example.com/app/yeyofone/meet.php", "https://pbx.example.com/app/yeyofone/meet.php?room=", "https://pbx.example.com/app/yeyofone/meet.php?room=-x", "https://pbx.example.com/app/yeyofone/api.php?room=ok", "https://"] { check(PbxParse.roomFromLink(bad) == nil, "pasted page " + bad) }
check(PbxParse.roomFromLink("HTTPS://pbx.example.com/a/meet.php?room=Sync-1&x=2") == "sync-1", "pasted page case")
print("ok")
