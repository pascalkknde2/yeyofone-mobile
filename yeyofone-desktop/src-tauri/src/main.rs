#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
use tauri::{Emitter, Manager};
mod ai;
mod lifecycle;
mod meeting_recording;
mod pbx;
mod recording_cloud;
mod screen_share;
use recording_cloud::recording_cloud_command;

struct Runtime {
    #[cfg(feature = "native-voip")]
    engine: yeyofone_voip::PjsipEngine,
    #[cfg(feature = "native-voip")]
    incoming_watch: std::sync::Arc<std::sync::atomic::AtomicBool>,
    /// Texts taken from the engine by the watch thread, until the window collects them.
    #[cfg(feature = "native-voip")]
    texts: std::sync::Arc<std::sync::Mutex<Vec<yeyofone_voip::TextEvent>>>,
}
impl Runtime {
    fn new() -> Result<Self, Box<dyn std::error::Error>> {
        #[cfg(feature = "native-voip")]
        {
            let engine = yeyofone_voip::PjsipEngine::new()?;
            engine.start_engine()?;
            Ok(Self {
                engine,
                incoming_watch: std::sync::Arc::new(std::sync::atomic::AtomicBool::new(true)),
                texts: Default::default(),
            })
        }
        #[cfg(not(feature = "native-voip"))]
        {
            Ok(Self {})
        }
    }
}

#[tauri::command]
async fn runtime_status(
    request: serde_json::Value,
    _runtime: tauri::State<'_, Runtime>,
) -> Result<yeyofone_ipc::Response<yeyofone_ipc::RuntimeStatus>, yeyofone_ipc::IpcError> {
    let request = yeyofone_ipc::validate_request(request)?;
    #[cfg(feature = "native-voip")]
    {
        let engine = _runtime.engine.clone();
        let snapshot = tauri::async_runtime::spawn_blocking(move || engine.snapshot())
            .await
            .ok()
            .and_then(Result::ok)
            .ok_or_else(|| yeyofone_ipc::engine_unavailable(request.request_id.clone()))?;
        let running = snapshot.state == yeyofone_domain::EngineState::Running;
        let mut response =
            yeyofone_ipc::status_response(request, snapshot.state, snapshot.sequence);
        response.data.calling_available = running;
        Ok(response)
    }
    #[cfg(not(feature = "native-voip"))]
    {
        yeyofone_ipc::runtime_status(
            serde_json::json!({"schemaVersion":request.schema_version,"requestId":request.request_id}),
        )
    }
}

/// Takes new texts from the engine here rather than from the window, whose timers macOS slows
/// while it is hidden, so a notification is not late.
#[cfg(feature = "native-voip")]
fn collect_texts(app: &tauri::AppHandle) {
    const KEEP: usize = 500;
    let runtime = app.state::<Runtime>();
    let Ok(events) = runtime.engine.text_inbox() else {
        return;
    };
    if events.is_empty() {
        return;
    }
    let in_front = app.get_webview_window("main").is_some_and(|window| {
        window.is_visible().unwrap_or(false)
            && !window.is_minimized().unwrap_or(false)
            && window.is_focused().unwrap_or(false)
    });
    // Kind 1 is a text; the others are answers about texts sent from here.
    if !in_front {
        for event in events.iter().filter(|event| event.kind == 1) {
            lifecycle::notify_message(app, &event.user, &event.body);
        }
    }
    if let Ok(mut texts) = runtime.texts.lock() {
        texts.extend(events);
        let excess = texts.len().saturating_sub(KEEP);
        texts.drain(..excess);
    }
}

fn main() {
    let runtime = Runtime::new().expect("Native runtime initialization failed");
    let app = tauri::Builder::default()
        // Must come first: a second launch brings the running app forward instead of starting
        // another copy that would fight over the microphone and the registration.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            lifecycle::show_main(app);
        }))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            Some(vec![lifecycle::BACKGROUND_FLAG]),
        ))
        .manage(runtime)
        .manage(lifecycle::Lifecycle::default())
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event
                && window.label() == "main"
            {
                let tray = window
                    .app_handle()
                    .state::<lifecycle::Lifecycle>()
                    .tray
                    .load(std::sync::atomic::Ordering::Relaxed);
                if lifecycle::on_window_close(tray) == lifecycle::WindowClose::Hide {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .setup(|app| {
            let tray = lifecycle::install_tray(app.handle());
            app.state::<lifecycle::Lifecycle>()
                .tray
                .store(tray, std::sync::atomic::Ordering::Relaxed);
            let args: Vec<String> = std::env::args().collect();
            if lifecycle::start_hidden(&args, tray)
                && let Some(window) = app.get_webview_window("main")
            {
                let _ = window.hide();
            }
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            std::fs::create_dir_all(dir.join("call-recordings"))?;
            let repo =
                yeyofone_platform::accounts::SqliteAccounts::open(&dir.join("accounts.sqlite3"))
                    .map_err(|_| std::io::Error::other("Account storage unavailable"))?;
            let mut service = yeyofone_application::accounts::AccountService::new(
                repo,
                yeyofone_platform::accounts::OsVault,
            );
            let _ = service.cleanup();
            let service = std::sync::Arc::new(std::sync::Mutex::new(service));
            app.manage(service.clone());
            let history = std::sync::Arc::new(std::sync::Mutex::new(
                yeyofone_platform::call_history::SqliteCallHistory::open(
                    &dir.join("call-history.sqlite3"),
                )
                .map_err(|_| std::io::Error::other("Call history storage unavailable"))?,
            ));
            app.manage(history.clone());
            let cloud = std::sync::Arc::new(std::sync::Mutex::new(
                recording_cloud::Cloud::open(dir.clone()).map_err(std::io::Error::other)?,
            ));
            app.manage(cloud.clone());
            recording_cloud::start_backup_loop(app.handle(), cloud, history.clone());
            let ai = std::sync::Arc::new(std::sync::Mutex::new(ai::Ai::open(dir.clone())));
            app.manage(ai.clone());
            let pbx = std::sync::Arc::new(std::sync::Mutex::new(pbx::Pbx::open(dir.clone())));
            app.manage(pbx.clone());
            ai::start_worker(app.handle(), ai, history.clone(), pbx);
            #[cfg(feature = "native-voip")]
            {
                let app_handle = app.handle().clone();
                let watch = app.state::<Runtime>().incoming_watch.clone();
                let history_store = history.clone();
                std::thread::spawn(move || {
                    let mut previous = std::collections::BTreeMap::<String, String>::new();
                    while watch.load(std::sync::atomic::Ordering::Relaxed) {
                        if let Ok(rows) = app_handle.state::<Runtime>().engine.calls() {
                            if let Ok(mut store) = history_store.lock() {
                                let updated_at_ms = epoch_millis();
                                for call in &rows {
                                    let _ = store.record(call, updated_at_ms);
                                }
                            }
                            let mut current = std::collections::BTreeMap::new();
                            for call in rows.iter().filter(|c| c.direction == "incoming") {
                                current.insert(call.id.clone(), call.state.clone());
                                if previous.get(&call.id) != Some(&call.state) {
                                    if lifecycle::is_missed_call(
                                        &call.direction,
                                        &call.state,
                                        call.reason.as_deref(),
                                    ) {
                                        lifecycle::notify_missed(
                                            &app_handle,
                                            call.caller.as_deref().unwrap_or(""),
                                        );
                                    }
                                    if call.state == "incoming"
                                        && let Some(window) = app_handle.get_webview_window("main")
                                    {
                                        if lifecycle::should_notify_incoming(
                                            window.is_visible().unwrap_or(false)
                                                && !window.is_minimized().unwrap_or(false),
                                            window.is_focused().unwrap_or(false),
                                        ) {
                                            lifecycle::notify_incoming(
                                                &app_handle,
                                                call.caller.as_deref().unwrap_or(""),
                                            );
                                        }
                                        let _ = window.unminimize();
                                        let _ = window.show();
                                        let _ = window.set_focus();
                                    }
                                    let _ = app_handle.emit_to("main", "call-state", call);
                                }
                            }
                            previous = current;
                        }
                        collect_texts(&app_handle);
                        std::thread::sleep(std::time::Duration::from_millis(250));
                    }
                });
                let engine = app.state::<Runtime>().engine.clone();
                tauri::async_runtime::spawn_blocking(move || {
                    if let Ok(service) = service.lock()
                        && let Ok(accounts) = service.list()
                    {
                        for account in accounts {
                            if account.enabled {
                                synchronize_account(&service, &account.id, &engine);
                            }
                        }
                    }
                });
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            runtime_status,
            accounts_command,
            registration_command,
            validate_destination,
            calls_command,
            handoff_command,
            conference_command,
            audio_command,
            call_history_command,
            recording_file_command,
            recording_cloud_command,
            ai::ai_command,
            ai::ai_transcribe,
            ai::ai_export,
            pbx_command,
            take_pending_meeting,
            quit_app,
            launch_at_login_status,
            launch_at_login_set,
            screen_share::screen_capture_access,
            screen_share::screen_capture_frame,
            meeting_recording::meeting_recording_open,
            meeting_recording::meeting_recording_chunk,
            meeting_recording::meeting_recording_close
        ])
        .build(tauri::generate_context!())
        .expect("Desktop runtime failed");
    app.run(|_handle, event| {
        match &event {
            tauri::RunEvent::ExitRequested { api, .. } => {
                let state = _handle.state::<lifecycle::Lifecycle>();
                let confirmed = state
                    .quit_confirmed
                    .load(std::sync::atomic::Ordering::Relaxed);
                if lifecycle::on_exit_request(confirmed, calls_in_progress(_handle))
                    == lifecycle::ExitChoice::AskFirst
                {
                    api.prevent_exit();
                    lifecycle::request_quit(_handle);
                }
            }
            #[cfg(target_os = "macos")]
            tauri::RunEvent::Reopen { .. } => lifecycle::show_main(_handle),
            // A tapped yeyofone://meeting/<room> link: bring the app forward and join that room.
            #[cfg(target_os = "macos")]
            tauri::RunEvent::Opened { urls } => {
                if let Some(room) = urls
                    .iter()
                    .find_map(|u| pbx::meeting_room_from_url(u.as_str()))
                {
                    if let Ok(mut slot) = _handle.state::<PendingMeeting>().0.lock() {
                        *slot = Some(room.clone());
                    }
                    lifecycle::show_main(_handle);
                    let _ = tauri::Emitter::emit(_handle, "meeting-link", room);
                }
            }
            _ => {}
        }
        #[cfg(feature = "native-voip")]
        if matches!(event, tauri::RunEvent::Exit) {
            let runtime = _handle.state::<Runtime>();
            runtime
                .incoming_watch
                .store(false, std::sync::atomic::Ordering::Relaxed);
            if let Ok(rows) = runtime.engine.calls()
                && let Ok(mut history) = _handle
                    .state::<std::sync::Arc<
                        std::sync::Mutex<yeyofone_platform::call_history::SqliteCallHistory>,
                    >>()
                    .lock()
            {
                let updated_at_ms = epoch_millis();
                for call in &rows {
                    let _ = history.record(call, updated_at_ms);
                }
            }
            if runtime.engine.shutdown().is_err() {
                eprintln!("Native shutdown failed");
            }
        }
        #[cfg(not(feature = "native-voip"))]
        let _ = event;
    });
}

/// True while any call is ringing or on, because quitting would drop it.
fn calls_in_progress(_handle: &tauri::AppHandle) -> bool {
    #[cfg(feature = "native-voip")]
    {
        if let Ok(rows) = _handle.state::<Runtime>().engine.calls() {
            let states: Vec<&str> = rows.iter().map(|c| c.state.as_str()).collect();
            return lifecycle::call_in_progress(&states);
        }
    }
    false
}

/// Whether the operating system will open YeyoFone when the user signs in. The system is the
/// source of truth, so a login item removed in System Settings is reported as off.
#[tauri::command]
fn launch_at_login_status(app: tauri::AppHandle) -> bool {
    use tauri_plugin_autostart::ManagerExt;
    app.autolaunch().is_enabled().unwrap_or(false)
}

/// Turn the login item on or off. Off by default; only changes when the user asks.
#[tauri::command]
fn launch_at_login_set(app: tauri::AppHandle, enabled: bool) -> Result<(), String> {
    use tauri_plugin_autostart::ManagerExt;
    let manager = app.autolaunch();
    let current = manager.is_enabled().map_err(|e| e.to_string())?;
    if current == enabled {
        return Ok(());
    }
    if enabled {
        manager.enable()
    } else {
        manager.disable()
    }
    .map_err(|e| e.to_string())
}

/// Quit after the user confirmed it in the window, ending any call.
#[tauri::command]
fn quit_app(app: tauri::AppHandle) {
    app.state::<lifecycle::Lifecycle>()
        .quit_confirmed
        .store(true, std::sync::atomic::Ordering::Relaxed);
    app.exit(0);
}

fn epoch_millis() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis()
        .min(i64::MAX as u128) as i64
}

type Accounts = yeyofone_application::accounts::AccountService<
    yeyofone_platform::accounts::SqliteAccounts,
    yeyofone_platform::accounts::OsVault,
>;
#[tauri::command]
async fn accounts_command(
    request: serde_json::Value,
    service: tauri::State<'_, std::sync::Arc<std::sync::Mutex<Accounts>>>,
    _runtime: tauri::State<'_, Runtime>,
) -> Result<yeyofone_ipc::Response<Vec<yeyofone_application::accounts::Account>>, &'static str> {
    let mut req =
        yeyofone_ipc::validate_accounts_request(request).map_err(|_| "invalid_request")?;
    let header = yeyofone_ipc::validate_request(
        serde_json::json!({"schemaVersion":req.schema_version,"requestId":req.request_id}),
    )
    .map_err(|_| "invalid_request")?;
    let password = req.password.take().map(zeroize::Zeroizing::new);
    let turn = req.turn_password.take().map(zeroize::Zeroizing::new);
    let affected = req
        .account
        .as_ref()
        .map(|a| a.id.clone())
        .or_else(|| req.id.clone());
    #[cfg(feature = "native-voip")]
    let engine = _runtime.engine.clone();
    let handle = service.inner().clone();
    tauri::async_runtime::spawn_blocking(move || {
        // Vault and SQLite operations are serialized off the WebView thread.
        let mut service = handle.lock().map_err(|_| "storage_unavailable")?;
        #[cfg(feature = "native-voip")]
        if req.action != "list"
            && affected.as_ref().is_some_and(|id| {
                engine.calls().is_ok_and(|rows| {
                    rows.iter()
                        .any(|c| &c.account_id == id && c.state != "ended")
                })
            })
        {
            return Err("account_in_call");
        }
        let result = match req.action.as_str() {
            "list"
                if req.account.is_none()
                    && req.id.is_none()
                    && password.is_none()
                    && turn.is_none() =>
            {
                Ok(())
            }
            "save" if req.id.is_none() => service.save(
                req.account.ok_or("invalid_request")?,
                password,
                turn,
                &uuid::Uuid::new_v4().to_string(),
            ),
            "delete" if req.account.is_none() && password.is_none() && turn.is_none() => {
                let id = req.id.ok_or("invalid_request")?;
                #[cfg(feature = "native-voip")]
                engine
                    .remove_account(&id)
                    .map_err(|_| "engine_unavailable")?;
                service.delete(&id)
            }
            _ => return Err("invalid_request"),
        };
        result.map_err(|e| match e {
            yeyofone_application::accounts::AccountError::InvalidInput => "invalid_request",
            yeyofone_application::accounts::AccountError::VaultUnavailable => "vault_unavailable",
            yeyofone_application::accounts::AccountError::NotFound => "not_found",
            yeyofone_application::accounts::AccountError::Capacity => "account_limit",
            _ => "storage_unavailable",
        })?;
        #[cfg(feature = "native-voip")]
        if req.action == "save"
            && let Some(id) = affected
        {
            synchronize_account(&service, &id, &engine);
        }
        #[cfg(not(feature = "native-voip"))]
        let _ = affected;
        Ok(yeyofone_ipc::Response {
            schema_version: 1,
            request_id: header.request_id,
            sequence: 0,
            data: service.list().map_err(|_| "storage_unavailable")?,
        })
    })
    .await
    .map_err(|_| "storage_unavailable")?
}

#[cfg(feature = "native-voip")]
fn synchronize_account(service: &Accounts, id: &str, engine: &yeyofone_voip::PjsipEngine) {
    use yeyofone_application::registration::RegistrationFailure;
    if service
        .list()
        .ok()
        .is_some_and(|accounts| accounts.iter().any(|a| a.id == id && !a.enabled))
    {
        let _ = engine.remove_account(id);
        return;
    }
    match service.registration_account_with_turn(id) {
        Ok((account, credentials, turn)) => {
            if engine
                .configure_account_with_turn(account, credentials, turn)
                .is_err()
            {
                let _ = engine.account_failure(id, RegistrationFailure::EngineUnavailable);
            }
        }
        Err(_) => {
            let _ = engine.remove_account(id);
            let _ = engine.account_failure(id, RegistrationFailure::VaultUnavailable);
        }
    }
}
#[tauri::command]
async fn registration_command(
    request: serde_json::Value,
    _service: tauri::State<'_, std::sync::Arc<std::sync::Mutex<Accounts>>>,
    _runtime: tauri::State<'_, Runtime>,
) -> Result<
    yeyofone_ipc::Response<Vec<yeyofone_application::registration::RegistrationStatus>>,
    yeyofone_ipc::IpcError,
> {
    let req = yeyofone_ipc::validate_registration_request(request)?;
    #[cfg(feature = "native-voip")]
    {
        let engine = _runtime.engine.clone();
        let service = _service.inner().clone();
        let request_id = req.request_id.clone();
        let data=tauri::async_runtime::spawn_blocking(move ||{
   use yeyofone_ipc::{RegistrationAction,ErrorCode,registration_error};
   if req.action==RegistrationAction::Status{return engine.registrations().map_err(|_|registration_error(req.request_id,ErrorCode::EngineUnavailable));}
   let id=req.id.as_deref().ok_or_else(||registration_error(req.request_id.clone(),ErrorCode::InvalidRequest))?;
   let store=service.lock().map_err(|_|registration_error(req.request_id.clone(),ErrorCode::AccountUnavailable))?;
   let account=store.list().map_err(|_|registration_error(req.request_id.clone(),ErrorCode::AccountUnavailable))?.into_iter().find(|a|a.id==id).ok_or_else(||registration_error(req.request_id.clone(),ErrorCode::AccountUnavailable))?;
   if !account.enabled {return Err(registration_error(req.request_id,ErrorCode::AccountUnavailable));}
   let status=engine.registrations().map_err(|_|registration_error(req.request_id.clone(),ErrorCode::EngineUnavailable))?;
   if req.action!=RegistrationAction::Unregister && !status.iter().any(|s|s.account_id==id && !matches!(s.failure,Some(yeyofone_application::registration::RegistrationFailure::VaultUnavailable|yeyofone_application::registration::RegistrationFailure::EngineUnavailable|yeyofone_application::registration::RegistrationFailure::Capacity))) {
    synchronize_account(&store,id,&engine);
    return engine.registrations().map_err(|_|registration_error(req.request_id,ErrorCode::EngineUnavailable));
   }
   let result=if req.action==RegistrationAction::Unregister {engine.unregister_account(id)} else {engine.register_account(id)};
   result.map_err(|_|registration_error(req.request_id,ErrorCode::EngineUnavailable))
  }).await.map_err(|_|yeyofone_ipc::registration_error(request_id.clone(),yeyofone_ipc::ErrorCode::EngineUnavailable))??;
        Ok(yeyofone_ipc::Response {
            schema_version: 1,
            request_id,
            sequence: 0,
            data,
        })
    }
    #[cfg(not(feature = "native-voip"))]
    {
        Err(yeyofone_ipc::engine_unavailable(req.request_id))
    }
}

#[tauri::command]
fn validate_destination(
    request: serde_json::Value,
) -> Result<yeyofone_ipc::Response<yeyofone_ipc::DestinationResult>, yeyofone_ipc::IpcError> {
    yeyofone_ipc::destination_response(request)
}

#[tauri::command]
async fn calls_command(
    request: serde_json::Value,
    _service: tauri::State<'_, std::sync::Arc<std::sync::Mutex<Accounts>>>,
    _runtime: tauri::State<'_, Runtime>,
    app: tauri::AppHandle,
) -> Result<
    yeyofone_ipc::Response<Vec<yeyofone_application::calls::CallStatus>>,
    yeyofone_ipc::IpcError,
> {
    let req = yeyofone_ipc::validate_call_request(request)?;
    #[cfg(feature = "native-voip")]
    {
        let engine = _runtime.engine.clone();
        let service = _service.inner().clone();
        let request_id = req.request_id.clone();
        let recording_dir = app
            .path()
            .app_data_dir()
            .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?
            .join("call-recordings");
        let data = tauri::async_runtime::spawn_blocking(move || {
            use yeyofone_ipc::{CallAction, ErrorCode, registration_error};
            // Dial and account mutation share the same store guard so an enabled
            // account cannot be disabled/reconfigured between validation and INVITE.
            let guard = if req.action == CallAction::Dial {
                let store = service.lock().map_err(|_| {
                    registration_error(req.request_id.clone(), ErrorCode::AccountUnavailable)
                })?;
                if !store
                    .list()
                    .map_err(|_| {
                        registration_error(req.request_id.clone(), ErrorCode::AccountUnavailable)
                    })?
                    .iter()
                    .any(|a| a.enabled && Some(&a.id) == req.account_id.as_ref())
                {
                    return Err(registration_error(
                        req.request_id,
                        ErrorCode::AccountUnavailable,
                    ));
                }
                Some(store)
            } else {
                None
            };
            let result = match req.action {
                CallAction::SetCallWaiting => engine
                    .set_call_waiting(req.enabled.unwrap_or(true))
                    .and_then(|()| engine.calls()),
                CallAction::Hold
                | CallAction::Resume
                | CallAction::Swap
                | CallAction::Transfer
                | CallAction::ConsultStart
                | CallAction::ConsultComplete
                | CallAction::ConsultCancel
                | CallAction::ConsultMerge => engine.call_control(
                    req.id.as_deref().unwrap_or_default(),
                    match req.action {
                        CallAction::Hold => "hold",
                        CallAction::Resume => "resume",
                        CallAction::Swap => "swap",
                        CallAction::Transfer => "transfer",
                        CallAction::ConsultStart => "consult_start",
                        CallAction::ConsultComplete => "consult_complete",
                        CallAction::ConsultMerge => "consult_merge",
                        _ => "consult_cancel",
                    },
                    req.destination.as_deref().unwrap_or_default(),
                    req.consult_id.as_deref().unwrap_or_default(),
                ),
                CallAction::Status => engine.calls(),
                CallAction::Dial => engine.dial(
                    req.id.as_deref().unwrap_or_default(),
                    req.account_id.as_deref().unwrap_or_default(),
                    req.destination.as_deref().unwrap_or_default(),
                ),
                CallAction::Hangup => engine.hangup(req.id.as_deref().unwrap_or_default()),
                CallAction::Answer => engine.answer(req.id.as_deref().unwrap_or_default()),
                CallAction::Reject => engine.reject(req.id.as_deref().unwrap_or_default()),
                CallAction::Mute => engine.mute(
                    req.id.as_deref().unwrap_or_default(),
                    req.muted.unwrap_or(false),
                ),
                CallAction::RecordStart => {
                    let id = req.id.as_deref().unwrap_or_default();
                    engine.calls().and_then(|rows| {
                        let call = rows
                            .iter()
                            .find(|call| call.id == id && call.state == "connected")
                            .ok_or(yeyofone_voip::EngineError::InvalidTransition)?;
                        if call.started_at_ms < 0 {
                            return Err(yeyofone_voip::EngineError::InvalidTransition);
                        }
                        let path = recording_dir.join(format!("{id}-{}.wav", call.started_at_ms));
                        engine.start_recording(id, &path.to_string_lossy())
                    })
                }
                CallAction::RecordStop => {
                    engine.stop_recording(req.id.as_deref().unwrap_or_default())
                }
                CallAction::Dtmf => engine.send_dtmf(
                    req.id.as_deref().unwrap_or_default(),
                    req.digits
                        .as_deref()
                        .and_then(|s| s.chars().next())
                        .unwrap_or('\0'),
                ),
            };
            drop(guard);
            result.map_err(|error| {
                registration_error(
                    req.request_id,
                    match error {
                        yeyofone_voip::EngineError::Busy => ErrorCode::Busy,
                        yeyofone_voip::EngineError::Native(-6) => ErrorCode::InvalidRequest,
                        _ => ErrorCode::CallUnavailable,
                    },
                )
            })
        })
        .await
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))??;
        Ok(yeyofone_ipc::Response {
            schema_version: 1,
            request_id,
            sequence: 0,
            data,
        })
    }
    #[cfg(not(feature = "native-voip"))]
    {
        Err(yeyofone_ipc::engine_unavailable(req.request_id))
    }
}

/// Calls on the account's other devices that can be continued here, and taking one over.
#[tauri::command]
async fn handoff_command(
    request: serde_json::Value,
    _runtime: tauri::State<'_, Runtime>,
) -> Result<
    yeyofone_ipc::Response<Vec<yeyofone_application::handoff::HandoffOffer>>,
    yeyofone_ipc::IpcError,
> {
    let req = yeyofone_ipc::validate_handoff_request(request)?;
    #[cfg(feature = "native-voip")]
    {
        let engine = _runtime.engine.clone();
        let request_id = req.request_id.clone();
        let data = tauri::async_runtime::spawn_blocking(move || {
            use yeyofone_ipc::{ErrorCode, HandoffAction, registration_error};
            let result = match req.action {
                HandoffAction::List => engine.handoffs(),
                HandoffAction::TakeOver => engine
                    .take_over(
                        req.offer_id.as_deref().unwrap_or_default(),
                        req.id.as_deref().unwrap_or_default(),
                    )
                    .and_then(|_| engine.handoffs()),
            };
            result.map_err(|error| {
                registration_error(
                    req.request_id,
                    match error {
                        yeyofone_voip::EngineError::Busy => ErrorCode::Busy,
                        yeyofone_voip::EngineError::Native(-6) => ErrorCode::InvalidRequest,
                        _ => ErrorCode::CallUnavailable,
                    },
                )
            })
        })
        .await
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))??;
        Ok(yeyofone_ipc::Response {
            schema_version: 1,
            request_id,
            sequence: 0,
            data,
        })
    }
    #[cfg(not(feature = "native-voip"))]
    {
        Err(yeyofone_ipc::engine_unavailable(req.request_id))
    }
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct ConferenceRequest {
    schema_version: u8,
    request_id: String,
    action: String,
    account_id: Option<String>,
    user: Option<String>,
    body: Option<String>,
    ids: Option<Vec<String>>,
}

/// Conference support: sending and receiving roster messages with the other people on a
/// conference, text chat, and reading who is talking and each call's audio quality. The roster and
/// chat history logic live in the frontend.
#[tauri::command]
async fn conference_command(
    request: serde_json::Value,
    _runtime: tauri::State<'_, Runtime>,
) -> Result<serde_json::Value, yeyofone_ipc::IpcError> {
    let req: ConferenceRequest = serde_json::from_value(request).map_err(|_| {
        yeyofone_ipc::registration_error(String::new(), yeyofone_ipc::ErrorCode::InvalidRequest)
    })?;
    let invalid = |id: &str| {
        yeyofone_ipc::registration_error(id.to_string(), yeyofone_ipc::ErrorCode::InvalidRequest)
    };
    if req.schema_version != 1
        || req.request_id.is_empty()
        || req.request_id.len() > 64
        || req
            .ids
            .as_ref()
            .is_some_and(|ids| ids.len() > 8 || ids.iter().any(|id| id.is_empty() || id.len() > 64))
    {
        return Err(invalid(&req.request_id));
    }
    #[cfg(feature = "native-voip")]
    {
        let engine = _runtime.engine.clone();
        let texts = _runtime.texts.clone();
        let request_id = req.request_id.clone();
        let data = tauri::async_runtime::spawn_blocking(move || {
            use yeyofone_ipc::{ErrorCode, registration_error};
            let fail = |_| registration_error(req.request_id.clone(), ErrorCode::CallUnavailable);
            match req.action.as_str() {
                "send" => {
                    let (Some(account), Some(user), Some(body)) = (
                        req.account_id.as_deref(),
                        req.user.as_deref(),
                        req.body.as_deref(),
                    ) else {
                        return Err(invalid(&req.request_id));
                    };
                    engine.peer_send(account, user, body).map_err(fail)?;
                    Ok(serde_json::json!([]))
                }
                "inbox" => {
                    let messages = engine.peer_inbox().map_err(fail)?;
                    Ok(serde_json::json!(
                        messages
                            .into_iter()
                            .map(|m| serde_json::json!({
                                "accountId": m.account_id,
                                "from": m.from,
                                "body": m.body,
                            }))
                            .collect::<Vec<_>>()
                    ))
                }
                "levels" => {
                    let levels = engine
                        .levels(req.ids.as_deref().unwrap_or_default())
                        .map_err(fail)?;
                    Ok(serde_json::json!(
                        levels
                            .into_iter()
                            .map(|(id, level)| serde_json::json!({"id": id, "level": level}))
                            .collect::<Vec<_>>()
                    ))
                }
                "text_send" | "text_receipt" => {
                    let (Some(account), Some(user), Some(body)) = (
                        req.account_id.as_deref(),
                        req.user.as_deref(),
                        req.body.as_deref(),
                    ) else {
                        return Err(invalid(&req.request_id));
                    };
                    engine
                        .text_send(account, user, body, req.action == "text_receipt")
                        .map_err(fail)?;
                    Ok(serde_json::json!([]))
                }
                "text_inbox" => {
                    let taken = texts.lock().map(|mut texts| std::mem::take(&mut *texts));
                    Ok(serde_json::json!(taken.unwrap_or_default()))
                }
                "quality" => {
                    let quality = engine
                        .quality(req.ids.as_deref().unwrap_or_default())
                        .map_err(fail)?;
                    Ok(serde_json::json!(quality))
                }
                _ => Err(invalid(&req.request_id)),
            }
        })
        .await
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))??;
        Ok(serde_json::json!({
            "schemaVersion": 1,
            "requestId": request_id,
            "sequence": 0,
            "data": data,
        }))
    }
    #[cfg(not(feature = "native-voip"))]
    {
        Err(yeyofone_ipc::engine_unavailable(req.request_id))
    }
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct AudioRequest {
    schema_version: u8,
    request_id: String,
    action: String,
    input: Option<String>,
    output: Option<String>,
}

/// The microphone and speaker used for calls.
#[tauri::command]
async fn audio_command(
    request: serde_json::Value,
    _runtime: tauri::State<'_, Runtime>,
) -> Result<serde_json::Value, yeyofone_ipc::IpcError> {
    let invalid =
        |id: String| yeyofone_ipc::registration_error(id, yeyofone_ipc::ErrorCode::InvalidRequest);
    let req: AudioRequest = serde_json::from_value(request).map_err(|_| invalid(String::new()))?;
    if req.schema_version != 1
        || req.request_id.is_empty()
        || req.request_id.len() > 64
        || [&req.input, &req.output]
            .iter()
            .any(|name| name.as_ref().is_some_and(|name| name.len() > 127))
    {
        return Err(invalid(req.request_id));
    }
    #[cfg(feature = "native-voip")]
    {
        let engine = _runtime.engine.clone();
        let request_id = req.request_id.clone();
        let data = tauri::async_runtime::spawn_blocking(move || {
            let fail = |_| yeyofone_ipc::engine_unavailable(req.request_id.clone());
            match req.action.as_str() {
                "list" => Ok(serde_json::json!(engine.audio_devices().map_err(fail)?)),
                "select" => {
                    engine
                        .select_audio(
                            req.input.as_deref().unwrap_or_default(),
                            req.output.as_deref().unwrap_or_default(),
                        )
                        .map_err(fail)?;
                    Ok(serde_json::json!([]))
                }
                _ => Err(invalid(req.request_id.clone())),
            }
        })
        .await
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))??;
        Ok(serde_json::json!({
            "schemaVersion": 1,
            "requestId": request_id,
            "sequence": 0,
            "data": data,
        }))
    }
    #[cfg(not(feature = "native-voip"))]
    {
        Err(yeyofone_ipc::engine_unavailable(req.request_id))
    }
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct RecordingFileRequest {
    schema_version: u8,
    request_id: String,
    id: String,
}

#[tauri::command]
async fn recording_file_command(
    request: serde_json::Value,
    app: tauri::AppHandle,
    history: tauri::State<
        '_,
        std::sync::Arc<std::sync::Mutex<yeyofone_platform::call_history::SqliteCallHistory>>,
    >,
) -> Result<yeyofone_ipc::Response<String>, yeyofone_ipc::IpcError> {
    if request.to_string().len() > 512 {
        return Err(yeyofone_ipc::registration_error(
            String::new(),
            yeyofone_ipc::ErrorCode::InvalidRequest,
        ));
    }
    let req: RecordingFileRequest = serde_json::from_value(request).map_err(|_| {
        yeyofone_ipc::registration_error(String::new(), yeyofone_ipc::ErrorCode::InvalidRequest)
    })?;
    let validated = yeyofone_ipc::validate_request(serde_json::json!({
        "schemaVersion": req.schema_version, "requestId": req.request_id
    }))?;
    let request_id = validated.request_id;
    if req.id.is_empty()
        || req.id.len() > 96
        || !req
            .id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b':')
    {
        return Err(yeyofone_ipc::registration_error(
            request_id,
            yeyofone_ipc::ErrorCode::InvalidRequest,
        ));
    }
    let history_id = req.id;
    let storage = history
        .lock()
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?
        .storage(&history_id)
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?;
    if storage.deleted || storage.deleting {
        return Err(yeyofone_ipc::engine_unavailable(request_id));
    }
    let store = history.inner().clone();
    let task_request_id = request_id.clone();
    let recording_id = tauri::async_runtime::spawn_blocking(move || {
        store
            .lock()
            .map_err(|_| {
                yeyofone_ipc::registration_error(
                    task_request_id.clone(),
                    yeyofone_ipc::ErrorCode::CallUnavailable,
                )
            })?
            .recording_id(&history_id)
            .map_err(|_| {
                yeyofone_ipc::registration_error(
                    task_request_id,
                    yeyofone_ipc::ErrorCode::CallUnavailable,
                )
            })
    })
    .await
    .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))??
    .ok_or_else(|| {
        yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::CallUnavailable,
        )
    })?;
    if !recording_id
        .bytes()
        .all(|b| b.is_ascii_alphanumeric() || b == b'-')
    {
        return Err(yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::InvalidRequest,
        ));
    }
    let path = app
        .path()
        .app_data_dir()
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?
        .join("call-recordings")
        .join(format!("{recording_id}.wav"));
    let metadata = std::fs::symlink_metadata(&path).map_err(|_| {
        yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::CallUnavailable,
        )
    })?;
    if !metadata.file_type().is_file() || metadata.len() < 44 {
        return Err(yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::CallUnavailable,
        ));
    }
    let webview = app.get_webview_window("main").ok_or_else(|| {
        yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::CallUnavailable,
        )
    })?;
    let url = webview.convert_file_src(path, None).map_err(|_| {
        yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::CallUnavailable,
        )
    })?;
    Ok(yeyofone_ipc::Response {
        schema_version: 1,
        request_id,
        sequence: 0,
        data: url,
    })
}

#[tauri::command]
async fn call_history_command(
    request: serde_json::Value,
    app: tauri::AppHandle,
    history: tauri::State<
        '_,
        std::sync::Arc<std::sync::Mutex<yeyofone_platform::call_history::SqliteCallHistory>>,
    >,
) -> Result<
    yeyofone_ipc::Response<Vec<yeyofone_application::calls::CallHistoryEntry>>,
    yeyofone_ipc::IpcError,
> {
    let req = yeyofone_ipc::validate_request(request)?;
    let request_id = req.request_id.clone();
    let task_request_id = request_id.clone();
    let store = history.inner().clone();
    let mut data = tauri::async_runtime::spawn_blocking(move || {
        store
            .lock()
            .map_err(|_| {
                yeyofone_ipc::registration_error(
                    task_request_id.clone(),
                    yeyofone_ipc::ErrorCode::CallUnavailable,
                )
            })?
            .recent(500)
            .map_err(|_| {
                yeyofone_ipc::registration_error(
                    task_request_id,
                    yeyofone_ipc::ErrorCode::CallUnavailable,
                )
            })
    })
    .await
    .map_err(|_| {
        yeyofone_ipc::registration_error(
            request_id.clone(),
            yeyofone_ipc::ErrorCode::CallUnavailable,
        )
    })??;
    let recording_dir = app
        .path()
        .app_data_dir()
        .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?
        .join("call-recordings");
    for entry in &mut data {
        let storage = history
            .lock()
            .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?
            .storage(&entry.id)
            .map_err(|_| yeyofone_ipc::engine_unavailable(request_id.clone()))?;
        entry.recording_cloud = storage.verified;
        entry.recording_deleted = storage.deleted;
        entry.recording_pending_delete = storage.deleting;
        entry.recording_available = !entry.recording_deleted
            && !entry.recording_pending_delete
            && entry.state == "ended"
            && (entry.recording_cloud
                || recording_dir
                    .join(format!("{}.wav", entry.recording_id))
                    .is_file());
    }
    Ok(yeyofone_ipc::Response {
        schema_version: 1,
        request_id,
        sequence: 0,
        data,
    })
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct PbxRequest {
    schema_version: u8,
    request_id: String,
    action: String,
    url: Option<String>,
    key: Option<String>,
    pin: Option<String>,
    id: Option<String>,
    uuid: Option<String>,
    value: Option<String>,
    extension: Option<String>,
    desk: Option<String>,
    kind: Option<String>,
    destination: Option<String>,
    ring_seconds: Option<u32>,
    room: Option<String>,
    device: Option<String>,
    title: Option<String>,
    start: Option<i64>,
    invited: Option<Vec<String>>,
    guests: Option<Vec<String>>,
    strategy: Option<String>,
    destinations: Option<Vec<pbx::RingDestination>>,
}

/// The PBX add-on: connection settings, the eavesdrop PIN, live calls and voicemail. `sendPin`
/// keys the stored eavesdrop PIN into a Listen / Whisper / Barge call, so the PIN never reaches
/// the WebView.
/// A meeting room from a tapped link that the window has not picked up yet.
#[derive(Default)]
struct PendingMeeting(std::sync::Mutex<Option<String>>);

/// The room the app was opened on by a meeting link, once.
#[tauri::command]
fn take_pending_meeting(pending: tauri::State<'_, PendingMeeting>) -> Option<String> {
    pending.0.lock().ok()?.take()
}

#[tauri::command]
async fn pbx_command(
    request: serde_json::Value,
    app: tauri::AppHandle,
    pbx: tauri::State<'_, pbx::PbxState>,
) -> Result<yeyofone_ipc::Response<serde_json::Value>, String> {
    if request.to_string().len() > 8192 {
        return Err("Invalid PBX request.".into());
    }
    let mut req: PbxRequest =
        serde_json::from_value(request).map_err(|_| "Invalid PBX request.")?;
    yeyofone_ipc::validate_request(
        serde_json::json!({"schemaVersion": req.schema_version, "requestId": req.request_id}),
    )
    .map_err(|_| "Invalid request version or ID.")?;
    let key = req.key.take().map(zeroize::Zeroizing::new);
    let pin = req.pin.take().map(zeroize::Zeroizing::new);
    let pbx = pbx.inner().clone();
    let request_id = req.request_id.clone();
    let data =
        tauri::async_runtime::spawn_blocking(move || -> Result<serde_json::Value, String> {
            let lock = || {
                pbx.lock()
                    .map_err(|_| "PBX settings unavailable.".to_string())
            };
            match req.action.as_str() {
                "status" => Ok(lock()?.status()),
                "refresh" => {
                    let mut p = lock()?;
                    let result = p.refresh_me();
                    p.set_error(result.err());
                    Ok(p.status())
                }
                "connect" => {
                    let mut p = lock()?;
                    p.connect(
                        req.url.as_deref().unwrap_or_default(),
                        key.as_deref().map(String::as_str).unwrap_or_default(),
                    )?;
                    Ok(p.status())
                }
                "disconnect" => {
                    let mut p = lock()?;
                    p.disconnect()?;
                    Ok(p.status())
                }
                "setPin" => {
                    let p = lock()?;
                    p.set_pin(Some(pin.as_deref().map(String::as_str).unwrap_or_default()))?;
                    Ok(p.status())
                }
                "clearPin" => {
                    let p = lock()?;
                    p.set_pin(None)?;
                    Ok(p.status())
                }
                "liveCalls" => lock()?.live_calls(),
                "voicemails" => Ok(serde_json::json!(lock()?.voicemails()?)),
                "ringGroups" | "ringGroupToggle" | "queues" | "agentStatus" | "faxes"
                | "faxFile" | "voicemailMark" | "voicemailDelete" | "hotDesk" | "hotDeskSignIn"
                | "hotDeskSignOut" | "forwarding" => {
                    let action = match req.action.as_str() {
                        "ringGroups" => "ring_groups",
                        "ringGroupToggle" => "ring_group_toggle",
                        "queues" => "queues",
                        "agentStatus" => "agent_status",
                        "faxes" => "faxes",
                        "faxFile" => "fax_file",
                        "voicemailMark" => "voicemail_mark",
                        "hotDesk" => "hot_desk",
                        "hotDeskSignIn" => "hot_desk_sign_in",
                        "hotDeskSignOut" => "hot_desk_sign_out",
                        "forwarding" => "forwarding",
                        _ => "voicemail_delete",
                    };
                    lock()?.feature(
                        action,
                        req.uuid.as_deref(),
                        req.value.as_deref(),
                        req.extension.as_deref(),
                        req.desk.as_deref(),
                    )
                }
                "meetingToken" => lock()?.meeting_token(
                    req.room.as_deref().unwrap_or_default(),
                    req.device.as_deref().unwrap_or_default(),
                ),
                "colleagues" => lock()?.colleagues(),
                "meetings" => lock()?.meetings(),
                "meetingSave" => lock()?.meeting_save(&pbx::MeetingDraft {
                    id: req.id.clone(),
                    title: req.title.clone().unwrap_or_default(),
                    room: req.room.clone().unwrap_or_default(),
                    start: req.start.unwrap_or(0),
                    invited: req.invited.clone().unwrap_or_default(),
                    guests: req.guests.clone().unwrap_or_default(),
                }),
                "meetingDelete" => lock()?.meeting_delete(req.id.as_deref().unwrap_or_default()),
                "ringGroupSave" => lock()?.ring_group_save(
                    req.uuid.as_deref().unwrap_or_default(),
                    req.strategy.as_deref().unwrap_or_default(),
                    req.destinations.as_deref().unwrap_or_default(),
                ),
                "forwardingSet" => lock()?.forwarding_set(
                    req.extension.as_deref().unwrap_or_default(),
                    req.kind.as_deref().unwrap_or_default(),
                    req.destination.as_deref().unwrap_or_default(),
                    req.ring_seconds,
                ),
                "sendPin" => {
                    let id = req.id.unwrap_or_default();
                    if id.is_empty()
                        || id.len() > 64
                        || !id
                            .bytes()
                            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
                    {
                        return Err("Invalid call.".into());
                    }
                    #[cfg(feature = "native-voip")]
                    {
                        let pin = pbx::eavesdrop_pin()?;
                        let engine = app.state::<Runtime>().engine.clone();
                        for digit in pin.chars().chain(std::iter::once('#')) {
                            engine
                                .send_dtmf(&id, digit)
                                .map_err(|_| "Couldn't send the PIN to the call.".to_string())?;
                            std::thread::sleep(std::time::Duration::from_millis(250));
                        }
                        Ok(serde_json::Value::Null)
                    }
                    #[cfg(not(feature = "native-voip"))]
                    {
                        let _ = (&app, id);
                        Err("Calling isn't available in this build.".into())
                    }
                }
                _ => Err("Unknown PBX action.".into()),
            }
        })
        .await
        .map_err(|_| "PBX task failed.")??;
    Ok(yeyofone_ipc::Response {
        schema_version: 1,
        request_id,
        sequence: 0,
        data,
    })
}
