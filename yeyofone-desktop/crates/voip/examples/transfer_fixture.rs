//! Live check of call transfer and three-way merge against a real PBX. Three endpoints, each its
//! own process, follow one shared clock and one scenario:
//!
//!   blind     A calls B, then transfers B to C in one step
//!   attended  A calls B, consults C (B on hold), then completes the transfer
//!   declined  A calls B, consults C, C declines; A goes back to B
//!   merge     A calls B, consults C, merges all three, then C leaves
//!
//! Only one party speaks at a time, each as a steady tone sent in place of the microphone, and
//! every endpoint records what it received. `pbx/check-transfers.py` compares the recordings with
//! who should have heard whom. Not part of the test suite (needs a server and three staging
//! extensions). Keep the timelines below in step with that script.
//!
//!   YF_SIP_PASSWORD=... YF_REC_DIR=<dir> cargo run -p yeyofone-voip --example transfer_fixture \
//!     -- <host> <port> <username> <A|B|C> <scenario> <epoch-unix-ms> <B-ext> <C-ext>
use std::{
    collections::HashSet,
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    thread,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use yeyofone_application::accounts::Account;
use yeyofone_domain::SipCredentials;
use yeyofone_voip::PjsipEngine;

/// What A does at a time: (ms after the epoch, action, destination, consultation call id).
type Step = (u64, &'static str, &'static str, &'static str);
/// Who speaks when: (from ms, to ms, role).
type Slot = (u64, u64, char);

struct Plan {
    steps: &'static [Step],
    slots: &'static [Slot],
    /// C hangs up everything at this time (merge only).
    c_leaves_at: Option<u64>,
    /// C declines the first call instead of answering it.
    c_declines: bool,
    end_ms: u64,
}

fn plan(name: &str) -> Plan {
    match name {
        "blind" => Plan {
            steps: &[(12_000, "transfer", "C", "")],
            slots: &[
                (8_000, 11_000, 'A'),
                (18_000, 21_000, 'B'),
                (22_000, 25_000, 'C'),
            ],
            c_leaves_at: None,
            c_declines: false,
            end_ms: 30_000,
        },
        "attended" => Plan {
            steps: &[
                (12_000, "consult_start", "C", "a2"),
                (24_000, "consult_complete", "", "a2"),
            ],
            slots: &[
                (8_000, 11_000, 'A'),
                (16_000, 19_000, 'A'),
                (20_000, 23_000, 'C'),
                (28_000, 31_000, 'B'),
                (32_000, 35_000, 'C'),
            ],
            c_leaves_at: None,
            c_declines: false,
            end_ms: 38_000,
        },
        // C declines; the PBX sends A's consult call on to C's voicemail, so A cancels it.
        "declined" => Plan {
            steps: &[
                (12_000, "consult_start", "C", "a2"),
                (18_000, "consult_cancel", "", "a2"),
            ],
            slots: &[
                (8_000, 11_000, 'A'),
                (24_000, 27_000, 'A'),
                (28_000, 31_000, 'B'),
            ],
            c_leaves_at: None,
            c_declines: true,
            end_ms: 36_000,
        },
        "merge" => Plan {
            steps: &[
                (12_000, "consult_start", "C", "a2"),
                (22_000, "consult_merge", "", "a2"),
            ],
            slots: &[
                (8_000, 11_000, 'A'),
                (16_000, 19_000, 'A'),
                (26_000, 29_000, 'A'),
                (30_000, 33_000, 'B'),
                (34_000, 37_000, 'C'),
                (42_000, 45_000, 'A'),
                (46_000, 49_000, 'B'),
            ],
            c_leaves_at: Some(38_000),
            c_declines: false,
            end_ms: 54_000,
        },
        _ => {
            eprintln!("scenario: blind | attended | declined | merge");
            std::process::exit(2);
        }
    }
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64)
}

fn wait_until(epoch: u64, rel_ms: u64) {
    while now_ms() < epoch + rel_ms {
        thread::sleep(Duration::from_millis(20));
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 9 {
        eprintln!("usage: <host> <port> <username> <A|B|C> <scenario> <epoch-ms> <B-ext> <C-ext>");
        std::process::exit(2);
    }
    let role = args[4].chars().next().expect("role");
    let plan = plan(&args[5]);
    let epoch: u64 = args[6].parse().expect("epoch");
    let (b_ext, c_ext) = (args[7].clone(), args[8].clone());
    let password = std::env::var("YF_SIP_PASSWORD").expect("set YF_SIP_PASSWORD");
    let rec_dir = std::env::var("YF_REC_DIR").expect("set YF_REC_DIR");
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
        // YF_REQUIRE_SRTP=0 for B and C: the PBX offers plain audio on the legs it bridges.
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
    while !engine
        .registrations()
        .map(|r| r.iter().any(|s| s.state == "registered"))
        .unwrap_or(false)
    {
        if now_ms() > started + 30_000 {
            println!("FAIL {role} did not register");
            std::process::exit(1);
        }
        thread::sleep(Duration::from_millis(100));
    }
    println!("READY {role}");

    let hz = match role {
        'A' => 440,
        'B' => 880,
        _ => 300,
    };
    let speaking = Arc::new(AtomicBool::new(false));
    let stop = Arc::new(AtomicBool::new(false));
    let armed: Arc<Mutex<HashSet<String>>> = Arc::new(Mutex::new(HashSet::new()));
    // Every connected call gets the tone source and a recording; the tone is heard only while
    // this endpoint is "speaking" (otherwise the call is muted).
    let pump = {
        let (engine, speaking, stop, armed, rec_dir) = (
            engine.clone(),
            speaking.clone(),
            stop.clone(),
            armed.clone(),
            rec_dir.clone(),
        );
        thread::spawn(move || {
            let mut applied: std::collections::HashMap<String, bool> = Default::default();
            while !stop.load(Ordering::Relaxed) {
                if let Ok(rows) = engine.calls() {
                    for call in rows.iter().filter(|c| c.state == "connected") {
                        let want = speaking.load(Ordering::Relaxed);
                        if armed.lock().unwrap().insert(call.id.clone()) {
                            let _ = engine.send_test_tone(&call.id, hz);
                            let path = format!("{rec_dir}/{role}-{}.wav", call.id);
                            match engine.start_recording(&call.id, &path) {
                                Ok(_) => println!(
                                    "RECSTART {role} {} {}",
                                    call.id,
                                    now_ms().saturating_sub(epoch)
                                ),
                                Err(e) => println!("NOREC {role} {} {e:?}", call.id),
                            }
                            let _ = engine.mute(&call.id, !want);
                            applied.insert(call.id.clone(), want);
                        } else if applied.get(&call.id) != Some(&want) {
                            let _ = engine.mute(&call.id, !want);
                            applied.insert(call.id.clone(), want);
                        }
                    }
                }
                thread::sleep(Duration::from_millis(100));
            }
        })
    };
    let note =
        |text: String| println!("EVENT {role} +{} ms {text}", now_ms().saturating_sub(epoch));
    let calls_line = || {
        engine
            .calls()
            .map_or("calls unavailable".to_string(), |rows| {
                rows.iter()
                    .map(|c| {
                        format!(
                            "{}:{}{}{}",
                            c.id,
                            c.state,
                            if c.held { "+held" } else { "" },
                            c.merged_with
                                .as_ref()
                                .map_or(String::new(), |m| format!("+merged-with-{m}"))
                        )
                    })
                    .collect::<Vec<_>>()
                    .join(" ")
            })
    };

    // Speaking follows the plan's slots; A also performs its steps, in time order.
    let mut events: Vec<(u64, String)> = Vec::new();
    for (from, to, who) in plan.slots {
        if *who == role {
            events.push((*from, "on".into()));
            events.push((*to, "off".into()));
        }
    }
    if role == 'A' {
        for (i, step) in plan.steps.iter().enumerate() {
            events.push((step.0, format!("step{i}")));
        }
    }
    if role == 'C'
        && let Some(at) = plan.c_leaves_at
    {
        events.push((at, "leave".into()));
    }
    events.sort();

    match role {
        'A' => {
            wait_until(epoch, 0);
            engine.dial("a1", "fixture", &b_ext).expect("dial");
        }
        _ => {
            // B and C answer incoming calls as they come (C may decline the first).
            let (engine, stop, c_declines) = (engine.clone(), stop.clone(), plan.c_declines);
            thread::spawn(move || {
                let mut handled: HashSet<String> = HashSet::new();
                let mut declined = false;
                while !stop.load(Ordering::Relaxed) {
                    if let Ok(rows) = engine.calls() {
                        for c in rows
                            .iter()
                            .filter(|c| c.direction == "incoming" && c.state == "incoming")
                        {
                            if handled.insert(c.id.clone()) {
                                if role == 'C' && c_declines && !declined {
                                    declined = true;
                                    println!("EVENT C declines {}", c.id);
                                    let _ = engine.reject(&c.id);
                                } else {
                                    let _ = engine.answer(&c.id);
                                }
                            }
                        }
                    }
                    thread::sleep(Duration::from_millis(50));
                }
            });
        }
    }
    for (at, what) in events {
        wait_until(epoch, at);
        match what.as_str() {
            "on" => speaking.store(true, Ordering::Relaxed),
            "off" => speaking.store(false, Ordering::Relaxed),
            "leave" => {
                if let Ok(rows) = engine.calls() {
                    for c in rows {
                        let _ = engine.hangup(&c.id);
                    }
                }
                note("hung up".into());
            }
            step => {
                let (_, action, dest, child) = plan.steps[step[4..].parse::<usize>().unwrap()];
                let dest = match dest {
                    "C" => c_ext.as_str(),
                    d => d,
                };
                let target = "a1";
                let result = engine.call_control(target, action, dest, child);
                note(format!(
                    "{action} {dest} -> {}",
                    result.map_or_else(|e| format!("ERROR {e:?}"), |_| "ok".into())
                ));
            }
        }
    }
    for before_end in [4_000, 2_000] {
        wait_until(epoch, plan.end_ms - before_end);
        note(format!("calls: {}", calls_line()));
    }
    wait_until(epoch, plan.end_ms);
    if let Ok(rows) = engine.calls() {
        for c in rows {
            let _ = engine.hangup(&c.id);
        }
    }
    thread::sleep(Duration::from_secs(1));
    stop.store(true, Ordering::Relaxed);
    let _ = pump.join();
    let _ = engine.shutdown();
    println!("DONE {role}");
}
