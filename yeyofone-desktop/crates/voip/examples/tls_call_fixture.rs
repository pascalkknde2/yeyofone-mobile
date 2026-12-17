//! Live check of a TLS account against a real PBX: registers, places one call, and prints each
//! call state with the negotiated media protection. Not part of the test suite (needs a server).
//!
//!   YF_SIP_PASSWORD=... cargo run -p yeyofone-voip --example tls_call_fixture \
//!       -- <host> <port> <username> <require_srtp 0|1> <destination> [transport]
//!
//! The password is read from the environment so it never appears in a command line or log.
use std::{
    thread,
    time::{Duration, Instant},
};
use yeyofone_application::accounts::Account;
use yeyofone_domain::SipCredentials;
use yeyofone_voip::PjsipEngine;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 6 {
        eprintln!("usage: <host> <port> <username> <require_srtp 0|1> <destination> [transport]");
        std::process::exit(2);
    }
    let password = std::env::var("YF_SIP_PASSWORD").expect("set YF_SIP_PASSWORD");
    let transport = args.get(6).cloned().unwrap_or_else(|| "tls".into());
    let account = Account {
        id: "fixture".into(),
        label: "Fixture".into(),
        username: args[3].clone(),
        host: args[1].clone(),
        port: args[2].parse().expect("port"),
        transport,
        enabled: true,
        // Optional NAT settings: YF_STUN, YF_ICE=1, YF_TURN, YF_TURN_USER and YF_TURN_PASSWORD.
        stun_server: std::env::var("YF_STUN").ok().filter(|v| !v.is_empty()),
        ice: std::env::var("YF_ICE").is_ok_and(|v| v == "1"),
        turn_server: std::env::var("YF_TURN").ok().filter(|v| !v.is_empty()),
        turn_username: std::env::var("YF_TURN_USER").ok().filter(|v| !v.is_empty()),
        require_srtp: args[4] == "1",
    };
    let turn_password = std::env::var("YF_TURN_PASSWORD")
        .ok()
        .filter(|v| !v.is_empty())
        .map(|v| SipCredentials::new(v.into_bytes()).expect("turn password"));
    println!(
        "account transport={} require_srtp={} stun={:?} ice={} turn={:?}",
        account.transport,
        account.require_srtp,
        account.stun_server,
        account.ice,
        account.turn_server
    );
    let engine = PjsipEngine::new().expect("engine");
    engine.start_engine().expect("start");
    engine
        .configure_account_with_turn(
            account,
            SipCredentials::new(password.into_bytes()).expect("credentials"),
            turn_password,
        )
        .expect("configure");

    let until = Instant::now() + Duration::from_secs(30);
    loop {
        let status = &engine.registrations().expect("registrations")[0];
        if status.state == "registered" {
            println!("registered");
            break;
        }
        if status.failure.is_some() || Instant::now() >= until {
            println!(
                "registration did not complete: state={} failure={:?} sip={:?}",
                status.state, status.failure, status.sip_code
            );
            engine.shutdown().ok();
            std::process::exit(1);
        }
        thread::sleep(Duration::from_millis(100));
    }

    // "incoming" waits for a call from the PBX instead of dialling, and answers it.
    let incoming = args[5] == "incoming";
    let mut id = "fixture-call".to_string();
    if incoming {
        println!("waiting for an incoming call (60 s)");
    } else if let Err(error) = engine.dial(&id, "fixture", &args[5]) {
        println!("dial refused: {error:?}");
        engine.shutdown().ok();
        std::process::exit(1);
    }
    let hold: u64 = std::env::var("YF_HOLD_SECS")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(4);
    let started = Instant::now();
    let mut answered = false;
    let mut peak_level = 0;
    let mut last = String::new();
    let mut connected_at: Option<Instant> = None;
    let mut outcome = "timed out".to_string();
    let limit = Duration::from_secs(if incoming { 60 } else { 25 });
    while started.elapsed() < limit {
        for call in engine.calls().expect("calls") {
            if incoming && !answered && call.direction == "incoming" && call.state != "ended" {
                id = call.id.clone();
                answered = engine.answer(&id).is_ok();
                println!(
                    "incoming call from {:?}; answer sent: {answered}",
                    call.caller
                );
            }
            let line = format!(
                "state={} sip={:?} reason={:?} audio_active={} media_encrypted={:?}",
                call.state, call.sip_code, call.reason, call.audio_active, call.media_encrypted
            );
            if line != last {
                println!("t={:>5}ms {line}", started.elapsed().as_millis());
                last = line;
            }
            if call.state == "connected" && connected_at.is_none() {
                connected_at = Some(Instant::now());
            }
            if call.state == "connected" {
                // Level of the audio received from the other end (0 is silence).
                if let Ok(levels) = engine.levels(std::slice::from_ref(&call.id)) {
                    for (_, level) in levels {
                        peak_level = peak_level.max(level);
                    }
                }
            }
            if call.state == "ended" {
                outcome = format!(
                    "ended reason={:?} sip={:?} after_connected_ms={:?}",
                    call.reason,
                    call.sip_code,
                    connected_at.map(|t| t.elapsed().as_millis())
                );
            }
        }
        if outcome != "timed out" {
            break;
        }
        if connected_at.is_some_and(|t| t.elapsed() > Duration::from_secs(hold)) {
            outcome = format!("held for {hold} s");
            break;
        }
        thread::sleep(Duration::from_millis(100));
    }
    println!("peak received audio level: {peak_level}");
    println!("outcome: {outcome}");
    engine.hangup(&id).ok();
    thread::sleep(Duration::from_millis(500));
    engine.shutdown().ok();
}
