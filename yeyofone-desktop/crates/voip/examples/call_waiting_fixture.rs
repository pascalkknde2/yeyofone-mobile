//! Live check of call waiting against a real PBX. Registers a TLS account, answers a first
//! incoming call, then reports what happens when a second and a third caller ring. It prints a
//! marker line when it is ready for each next caller; the script that starts the PBX calls waits
//! for those markers. Not part of the test suite (needs a server).
//!
//!   YF_SIP_PASSWORD=... cargo run -p yeyofone-voip --example call_waiting_fixture \
//!       -- <host> <port> <username> <mode>
//!
//! Modes: `hold` (answer the second call, swap, resume), `decline` (reject the second call),
//! `off` (call waiting turned off: the second caller must get busy).
//! The password is read from the environment so it never appears in a command line or log.
use std::{
    thread,
    time::{Duration, Instant},
};
use yeyofone_application::{accounts::Account, calls::CallStatus};
use yeyofone_domain::SipCredentials;
use yeyofone_voip::PjsipEngine;

fn rows(engine: &PjsipEngine) -> Vec<CallStatus> {
    engine.calls().expect("calls")
}

fn find(engine: &PjsipEngine, id: &str) -> Option<CallStatus> {
    rows(engine).into_iter().find(|c| c.id == id)
}

/// Waits up to `secs` for a call matching `want`.
fn wait_for(
    engine: &PjsipEngine,
    secs: u64,
    want: impl Fn(&[CallStatus]) -> Option<CallStatus>,
) -> Option<CallStatus> {
    let until = Instant::now() + Duration::from_secs(secs);
    while Instant::now() < until {
        if let Some(call) = want(&rows(engine)) {
            return Some(call);
        }
        thread::sleep(Duration::from_millis(50));
    }
    None
}

/// The loudest audio received from a call over `secs` (0 is silence).
fn heard(engine: &PjsipEngine, id: &str, secs: u64) -> i32 {
    let until = Instant::now() + Duration::from_secs(secs);
    let mut peak = 0;
    while Instant::now() < until {
        if let Ok(levels) = engine.levels(&[id.to_string()]) {
            for (who, level) in levels {
                if who == id {
                    peak = peak.max(level);
                }
            }
        }
        thread::sleep(Duration::from_millis(100));
    }
    peak
}

fn describe(label: &str, call: &CallStatus) {
    println!(
        "  {label}: id={} caller={:?} state={} held={} encrypted={:?}",
        call.id, call.caller, call.state, call.held, call.media_encrypted
    );
}

fn check(ok: bool, what: &str) -> bool {
    println!("{} {what}", if ok { "PASS" } else { "FAIL" });
    ok
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 5 {
        eprintln!("usage: <host> <port> <username> <hold|decline|off>");
        std::process::exit(2);
    }
    let mode = args[4].as_str();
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
        // YF_REQUIRE_SRTP=0 accepts plain audio, for calls the PBX starts itself (forwarding tests).
        require_srtp: std::env::var("YF_REQUIRE_SRTP").map_or(true, |v| v != "0"),
    };
    let engine = PjsipEngine::new().expect("engine");
    if mode == "off" {
        engine.set_call_waiting(false).expect("call waiting off");
    }
    engine.start_engine().expect("start");
    engine
        .configure_account_with_turn(
            account,
            SipCredentials::new(password.into_bytes()).expect("credentials"),
            None,
        )
        .expect("configure");
    let until = Instant::now() + Duration::from_secs(30);
    loop {
        let status = &engine.registrations().expect("registrations")[0];
        if status.state == "registered" {
            println!("registered (mode {mode})");
            break;
        }
        if status.failure.is_some() || Instant::now() >= until {
            println!("registration did not complete: {:?}", status.failure);
            std::process::exit(1);
        }
        thread::sleep(Duration::from_millis(100));
    }

    let mut all_ok = true;
    println!("READY-FOR-A");
    let ringing = |rows: &[CallStatus]| {
        rows.iter()
            .find(|c| c.direction == "incoming" && c.state == "incoming")
            .cloned()
    };
    let Some(first) = wait_for(&engine, 60, ringing) else {
        println!("FAIL no first call arrived");
        std::process::exit(1);
    };
    engine.answer(&first.id).expect("answer first");
    let Some(first) = wait_for(&engine, 10, |r| {
        r.iter()
            .find(|c| c.id == first.id && c.state == "connected")
            .cloned()
    }) else {
        println!("FAIL the first call did not connect");
        std::process::exit(1);
    };
    describe("A (first call)", &first);
    all_ok &= check(
        heard(&engine, &first.id, 2) > 0,
        "A: audio received before the second call",
    );
    println!("READY-FOR-B");

    let second = wait_for(&engine, if mode == "off" { 8 } else { 30 }, ringing);
    if mode == "off" {
        all_ok &= check(
            second.is_none(),
            "call waiting off: the second caller never rang here (it got busy)",
        );
        all_ok &= check(
            find(&engine, &first.id).is_some_and(|c| c.state == "connected" && !c.held),
            "call waiting off: the first call was not disturbed",
        );
        engine.hangup(&first.id).ok();
        thread::sleep(Duration::from_secs(1));
        engine.shutdown().ok();
        println!("{}", if all_ok { "ALL-PASS" } else { "SOME-FAILED" });
        std::process::exit(if all_ok { 0 } else { 1 });
    }
    let Some(second) = second else {
        println!("FAIL the second call never rang during the first");
        std::process::exit(1);
    };
    describe("B (waiting call)", &second);
    all_ok &= check(
        find(&engine, &first.id).is_some_and(|c| c.state == "connected" && !c.held),
        "A is still talking while B rings",
    );

    if mode == "decline" {
        engine.reject(&second.id).expect("reject");
        let ended = wait_for(&engine, 10, |r| {
            r.iter()
                .find(|c| c.id == second.id && c.state == "ended")
                .cloned()
        });
        all_ok &= check(ended.is_some(), "B declined and ended");
        all_ok &= check(
            find(&engine, &first.id).is_some_and(|c| c.state == "connected" && !c.held),
            "A is untouched after declining B",
        );
        all_ok &= check(
            heard(&engine, &first.id, 2) > 0,
            "A: audio still received after declining B",
        );
        engine.hangup(&first.id).ok();
        thread::sleep(Duration::from_secs(1));
        engine.shutdown().ok();
        println!("{}", if all_ok { "ALL-PASS" } else { "SOME-FAILED" });
        std::process::exit(if all_ok { 0 } else { 1 });
    }

    // Hold and answer.
    engine.answer(&second.id).expect("answer second");
    let second = wait_for(&engine, 10, |r| {
        r.iter()
            .find(|c| c.id == second.id && c.state == "connected")
            .cloned()
    })
    .expect("B connected");
    thread::sleep(Duration::from_millis(500));
    let a = find(&engine, &first.id).expect("A");
    describe("A after answering B", &a);
    describe("B after answering", &second);
    all_ok &= check(a.held, "answering B put A on hold");
    all_ok &= check(!second.held, "B is talking");
    all_ok &= check(
        heard(&engine, &second.id, 2) > 0,
        "B: audio received after hold-and-answer",
    );
    println!("READY-FOR-C");

    let third = wait_for(&engine, 8, ringing);
    if let Some(third) = &third {
        describe("C (unexpected)", third);
    }
    all_ok &= check(
        third.is_none(),
        "a third caller never rang here (it got busy)",
    );

    for call in rows(&engine) {
        describe("before swap", &call);
    }
    // Swap: A comes back, B is held.
    engine
        .call_control(&first.id, "swap", "", "")
        .expect("swap to A");
    thread::sleep(Duration::from_millis(500));
    let a = find(&engine, &first.id).expect("A");
    let b = find(&engine, &second.id).expect("B");
    describe("A after swap", &a);
    describe("B after swap", &b);
    all_ok &= check(!a.held && b.held, "swap: A talking, B on hold");
    all_ok &= check(
        heard(&engine, &first.id, 2) > 0,
        "A: audio received after the swap",
    );
    // Swapping a call that is not on hold is refused.
    all_ok &= check(
        engine.call_control(&first.id, "swap", "", "").is_err(),
        "swap on the call already talking is refused",
    );

    // Swap back, then end the talking call: the held one stays held until resumed.
    engine
        .call_control(&second.id, "swap", "", "")
        .expect("swap to B");
    thread::sleep(Duration::from_millis(500));
    let a = find(&engine, &first.id).expect("A");
    let b = find(&engine, &second.id).expect("B");
    all_ok &= check(a.held && !b.held, "swap back: B talking, A on hold");
    engine.hangup(&second.id).expect("hang up B");
    let ended = wait_for(&engine, 10, |r| {
        r.iter()
            .find(|c| c.id == second.id && c.state == "ended")
            .cloned()
    });
    all_ok &= check(ended.is_some(), "B ended");
    all_ok &= check(
        find(&engine, &first.id).is_some_and(|c| c.state == "connected" && c.held),
        "A is still on hold after B ended",
    );
    engine.call_control(&first.id, "resume", "", "").ok();
    thread::sleep(Duration::from_millis(500));
    all_ok &= check(
        find(&engine, &first.id).is_some_and(|c| !c.held),
        "A resumed",
    );
    all_ok &= check(
        heard(&engine, &first.id, 2) > 0,
        "A: audio received after resuming",
    );
    engine.hangup(&first.id).ok();
    thread::sleep(Duration::from_secs(1));
    engine.shutdown().ok();
    println!("{}", if all_ok { "ALL-PASS" } else { "SOME-FAILED" });
    std::process::exit(if all_ok { 0 } else { 1 });
}
