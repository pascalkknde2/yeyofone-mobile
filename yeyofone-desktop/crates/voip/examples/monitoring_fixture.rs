//! Live check of manager monitoring (Listen, Whisper, Barge) against a real PBX. Three endpoints,
//! each its own process, follow one shared clock:
//!
//!   agent   dials the callee, and speaks in its slots
//!   callee  answers, and speaks in its slots (the monitored extension)
//!   manager dials *33<callee>, keys the PIN, then moves through Listen, Whisper, Barge, Listen,
//!           and leaves; the agent and callee keep talking
//!
//! Only one party speaks at a time, each as a steady tone sent in place of the microphone, so
//! the peak level an endpoint hears in a slot says who can hear whom. Every endpoint records its call; `pbx/check-monitoring.py` reads the
//! "them" track of each (what that endpoint received) and compares it with the slots.
//! Not part of the test suite (needs a server and three staging extensions).
//!
//!   YF_SIP_PASSWORD=... [YF_EAVESDROP_PIN=...] cargo run -p yeyofone-voip \
//!     --example monitoring_fixture -- <host> <port> <username> <agent|callee|manager> \
//!     <epoch-unix-ms> <callee-extension>
//!
//! Secrets are read from the environment so they never appear in a command line or log.
use std::{
    thread,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use yeyofone_application::accounts::Account;
use yeyofone_domain::SipCredentials;
use yeyofone_voip::PjsipEngine;

/// (name, start ms after the epoch, end ms, who speaks, tone in Hz).
const SLOTS: &[(&str, u64, u64, &str, u32)] = &[
    ("listen-agent-speaks", 16_000, 19_000, "agent", 440),
    ("listen-callee-speaks", 20_000, 23_000, "callee", 880),
    ("listen-manager-speaks", 24_000, 27_000, "manager", 300),
    ("whisper-manager-speaks", 30_000, 33_000, "manager", 300),
    ("barge-manager-speaks", 36_000, 39_000, "manager", 300),
    (
        "listen-again-manager-speaks",
        42_000,
        45_000,
        "manager",
        300,
    ),
    ("after-leave-agent-speaks", 49_000, 52_000, "agent", 440),
    ("after-leave-callee-speaks", 53_000, 56_000, "callee", 880),
];

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64)
}

fn wait_until(epoch: u64, rel_ms: u64) {
    let target = epoch + rel_ms;
    while now_ms() < target {
        thread::sleep(Duration::from_millis(20));
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 7 {
        eprintln!("usage: <host> <port> <username> <agent|callee|manager> <epoch-ms> <callee>");
        std::process::exit(2);
    }
    let role = args[4].clone();
    let epoch: u64 = args[5].parse().expect("epoch");
    let callee = args[6].clone();
    let password = std::env::var("YF_SIP_PASSWORD").expect("set YF_SIP_PASSWORD");
    let account = Account {
        id: "fixture".into(),
        label: "Fixture".into(),
        username: args[3].clone(),
        host: args[1].clone(),
        port: args[2].parse().expect("port"),
        transport: "tls".into(),
        enabled: true,
        stun_server: None,
        ice: false,
        turn_server: None,
        turn_username: None,
        // YF_REQUIRE_SRTP=0 for the callee: the PBX offers plain audio on the leg it bridges.
        require_srtp: std::env::var("YF_REQUIRE_SRTP").map_or(true, |v| v != "0"),
    };
    let engine = PjsipEngine::new().expect("engine");
    engine.start_engine().expect("start");
    engine
        .configure_account_with_turn(
            account,
            SipCredentials::new(password.into_bytes()).expect("credentials"),
            None,
        )
        .expect("configure");
    let started = now_ms();
    loop {
        let rows = engine.registrations().expect("registrations");
        if rows.iter().any(|r| r.state == "registered") {
            break;
        }
        if now_ms() > started + 30_000 {
            println!("FAIL {role} did not register");
            std::process::exit(1);
        }
        thread::sleep(Duration::from_millis(100));
    }
    println!("READY {role}");

    // Each call is recorded; the "them" track is what this endpoint received from the far end.
    let rec_dir = std::env::var("YF_REC_DIR").expect("set YF_REC_DIR");
    let record = |id: &str| {
        let path = format!("{rec_dir}/{role}.wav");
        match engine.start_recording(id, &path) {
            Ok(_) => println!("RECSTART {role} {}", now_ms().saturating_sub(epoch)),
            Err(e) => println!("FAIL {role}: recording did not start {e:?}"),
        }
    };
    let tone_for = |name: &str| SLOTS.iter().find(|s| s.3 == name).map_or(440, |s| s.4);
    let speak = |id: &str, on: bool| {
        let _ = engine.mute(id, !on);
    };
    // Connects the call's audio source: a tone, muted until this role's slot.
    let arm = |id: &str| {
        match engine.send_test_tone(id, tone_for(&role)) {
            Ok(_) => println!("TONE {role} armed at {} Hz", tone_for(&role)),
            Err(e) => println!("TONE {role} FAILED {e:?}"),
        }
        speak(id, false);
    };
    let state_of = |id: &str| {
        engine
            .calls()
            .ok()
            .and_then(|rows| rows.into_iter().find(|c| c.id == id))
            .map_or(String::new(), |c| c.state)
    };
    let wait_connected = |id: &str, secs: u64| {
        let until = now_ms() + secs * 1000;
        while now_ms() < until {
            if state_of(id) == "connected" {
                return true;
            }
            thread::sleep(Duration::from_millis(50));
        }
        false
    };

    match role.as_str() {
        "agent" => {
            wait_until(epoch, 0);
            engine.dial("agent", "fixture", &callee).expect("dial");
            if !wait_connected("agent", 20) {
                println!("FAIL agent: the call to {callee} did not connect");
                std::process::exit(1);
            }
            arm("agent");
            record("agent");
            for (_, from, to, who, _) in SLOTS {
                if who == &"agent" {
                    wait_until(epoch, *from);
                    speak("agent", true);
                    wait_until(epoch, *to);
                    speak("agent", false);
                }
            }
            wait_until(epoch, 58_000);
            let _ = engine.hangup("agent");
        }
        "callee" => {
            // Answer the first incoming call.
            let until = now_ms() + 60_000;
            let mut id = None;
            while now_ms() < until {
                if let Ok(rows) = engine.calls()
                    && let Some(c) = rows
                        .iter()
                        .find(|c| c.direction == "incoming" && c.state == "incoming")
                {
                    id = Some(c.id.clone());
                    break;
                }
                thread::sleep(Duration::from_millis(50));
            }
            let Some(id) = id else {
                println!("FAIL callee: nothing rang");
                std::process::exit(1);
            };
            engine.answer(&id).expect("answer");
            if !wait_connected(&id, 10) {
                println!("FAIL callee: did not connect");
                std::process::exit(1);
            }
            arm(&id);
            record(&id);
            for (_, from, to, who, _) in SLOTS {
                if who == &"callee" {
                    wait_until(epoch, *from);
                    speak(&id, true);
                    wait_until(epoch, *to);
                    speak(&id, false);
                }
            }
            wait_until(epoch, 58_000);
            let _ = engine.hangup(&id);
        }
        _ => {
            let pin = std::env::var("YF_EAVESDROP_PIN").expect("set YF_EAVESDROP_PIN");
            wait_until(epoch, 6_000);
            engine
                .dial("manager", "fixture", &format!("*33{callee}"))
                .expect("dial");
            if !wait_connected("manager", 20) {
                println!("FAIL manager: the eavesdrop call did not connect");
                std::process::exit(1);
            }
            arm("manager");
            record("manager");
            // Like the app: give the PIN prompt a moment, then key the PIN and a #.
            thread::sleep(Duration::from_millis(1500));
            for digit in pin.chars().chain(std::iter::once('#')) {
                let _ = engine.send_dtmf("manager", digit);
                thread::sleep(Duration::from_millis(250));
            }
            let slot = |name: &str| SLOTS.iter().find(|s| s.0 == name).copied().unwrap();
            let change = |at_ms: u64, digit: Option<char>, note: &str| {
                wait_until(epoch, at_ms);
                if let Some(d) = digit {
                    let _ = engine.send_dtmf("manager", d);
                }
                println!("MODE {note} at +{at_ms} ms");
            };
            for (name, mode_at, digit, note) in [
                ("listen-manager-speaks", 0, None, "listen"),
                ("whisper-manager-speaks", 27_500, Some('2'), "whisper"),
                ("barge-manager-speaks", 33_500, Some('3'), "barge"),
                ("listen-again-manager-speaks", 39_500, Some('0'), "listen"),
            ] {
                let (_, from, to, _, _) = slot(name);
                if mode_at > 0 {
                    change(mode_at, digit, note);
                }
                wait_until(epoch, from);
                speak("manager", true);
                wait_until(epoch, to);
                speak("manager", false);
            }
            wait_until(epoch, 47_000);
            let _ = engine.hangup("manager");
            println!("MODE left at +47000 ms");
        }
    }
    wait_until(epoch, 59_000);
    let _ = engine.shutdown();
    println!("DONE {role}");
}
