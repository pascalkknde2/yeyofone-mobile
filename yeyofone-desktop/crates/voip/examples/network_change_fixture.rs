//! Live check of recovery after a network change, against a real PBX. Registers a TLS account,
//! calls the PBX's tone extension (*9197, a steady tone), then tells the engine the network
//! changed in the middle of the call and again while idle. It reports whether the registration
//! and the call come back and whether the tone is still heard. Not part of the test suite
//! (needs a server).
//!
//!   YF_SIP_PASSWORD=... cargo run -p yeyofone-voip --example network_change_fixture \
//!       -- <host> <port> <username>
//!
//! The password is read from the environment so it never appears in a command line or log.
use std::{
    thread,
    time::{Duration, Instant},
};
use yeyofone_application::accounts::Account;
use yeyofone_domain::SipCredentials;
use yeyofone_voip::PjsipEngine;

fn check(ok: bool, what: &str) -> bool {
    println!("{} {what}", if ok { "PASS" } else { "FAIL" });
    ok
}

fn registered(engine: &PjsipEngine) -> bool {
    engine
        .registrations()
        .map(|r| r.iter().any(|s| s.state == "registered"))
        .unwrap_or(false)
}

fn wait_registered(engine: &PjsipEngine, secs: u64) -> Option<Duration> {
    let started = Instant::now();
    while started.elapsed() < Duration::from_secs(secs) {
        if registered(engine) {
            return Some(started.elapsed());
        }
        thread::sleep(Duration::from_millis(50));
    }
    None
}

fn state_of(engine: &PjsipEngine, id: &str) -> String {
    engine
        .calls()
        .ok()
        .and_then(|rows| rows.into_iter().find(|c| c.id == id))
        .map_or("missing".into(), |c| c.state)
}

/// The loudest audio received from the call over `secs` (0 is silence).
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

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 4 {
        eprintln!("usage: <host> <port> <username>");
        std::process::exit(2);
    }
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
        require_srtp: true,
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
    let mut ok = true;
    ok &= check(
        wait_registered(&engine, 30).is_some(),
        "registered at the start",
    );

    // 1. Idle: a network change must leave (or put) the account registered.
    engine.network_changed().expect("network change (idle)");
    let back = wait_registered(&engine, 30);
    println!("  idle: registered again after {:?}", back);
    ok &= check(
        back.is_some(),
        "registered after a network change while idle",
    );

    // 2. In a call.
    engine.dial("tone", "fixture", "*9197").expect("dial");
    let until = Instant::now() + Duration::from_secs(15);
    while state_of(&engine, "tone") != "connected" && Instant::now() < until {
        thread::sleep(Duration::from_millis(100));
    }
    ok &= check(
        state_of(&engine, "tone") == "connected",
        "tone call connected",
    );
    let before = heard(&engine, "tone", 3);
    println!("  tone level before: {before}");
    ok &= check(before > 0, "tone heard before the change");

    let started = Instant::now();
    engine.network_changed().expect("network change (call)");
    let mut worst = String::new();
    let mut gap_until = Instant::now() + Duration::from_secs(20);
    // Watch the call and registration for a while after the change.
    let mut last = String::new();
    while Instant::now() < gap_until {
        let line = format!(
            "call={} registered={}",
            state_of(&engine, "tone"),
            registered(&engine)
        );
        if line != last {
            println!("  +{:>5} ms {line}", started.elapsed().as_millis());
            last = line.clone();
        }
        worst = line;
        if started.elapsed() > Duration::from_secs(6) && registered(&engine) {
            gap_until = Instant::now();
        }
        thread::sleep(Duration::from_millis(100));
    }
    let _ = worst;
    ok &= check(
        state_of(&engine, "tone") == "connected",
        "call still connected after the change",
    );
    ok &= check(registered(&engine), "registered after the change, mid-call");
    let after = heard(&engine, "tone", 4);
    println!("  tone level after: {after}");
    ok &= check(after > 0, "tone still heard after the change");

    let _ = engine.hangup("tone");
    thread::sleep(Duration::from_secs(1));
    let _ = engine.shutdown();
    println!("{}", if ok { "ALL PASS" } else { "SOME FAILED" });
    std::process::exit(if ok { 0 } else { 1 });
}
