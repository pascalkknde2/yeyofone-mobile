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
print("ok")
