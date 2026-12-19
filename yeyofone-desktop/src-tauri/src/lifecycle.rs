//! Window, tray and quit behavior.
//!
//! Closing the window hides it and the app keeps running in the tray (menu bar on macOS), so the
//! phone stays registered and can ring. The app only ends when the user chooses Quit. Quitting
//! while a call is on is held back until the user confirms it in the window.

use std::sync::atomic::AtomicBool;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager};

/// Shared flags. `tray` says the tray icon exists, so hiding the window is safe: with no icon the
/// user could never get a hidden window back. `quit_confirmed` lets one exit through.
#[derive(Default)]
pub struct Lifecycle {
    pub tray: AtomicBool,
    pub quit_confirmed: AtomicBool,
}

#[derive(Debug, PartialEq, Eq)]
pub enum WindowClose {
    Hide,
    Quit,
}

#[derive(Debug, PartialEq, Eq)]
pub enum ExitChoice {
    Exit,
    AskFirst,
}

/// A call that has not ended, including one that is still ringing, is lost if the app quits.
pub fn call_in_progress(states: &[&str]) -> bool {
    states.iter().any(|s| *s != "ended")
}

pub fn on_window_close(tray_available: bool) -> WindowClose {
    if tray_available {
        WindowClose::Hide
    } else {
        WindowClose::Quit
    }
}

pub fn on_exit_request(confirmed: bool, call_active: bool) -> ExitChoice {
    if confirmed || !call_active {
        ExitChoice::Exit
    } else {
        ExitChoice::AskFirst
    }
}

/// A call that rings while the window is hidden, minimized or behind another app would
/// otherwise go unnoticed, so it gets a system notification. A window in front needs none.
pub fn should_notify_incoming(window_visible: bool, window_focused: bool) -> bool {
    !(window_visible && window_focused)
}

pub fn notify_incoming(app: &AppHandle, caller: &str) {
    use tauri_plugin_notification::NotificationExt;
    let body = if caller.is_empty() {
        "Incoming call".to_string()
    } else {
        format!("Incoming call from {caller}")
    };
    if let Err(error) = app
        .notification()
        .builder()
        .title("YeyoFone")
        .body(body)
        .show()
    {
        eprintln!("Call notification failed: {error}");
    }
}

/// Marker the login item passes so the app starts in the tray instead of opening a window.
pub const BACKGROUND_FLAG: &str = "--background";

/// Start without showing the window only when launched at login and the tray can bring it back.
pub fn start_hidden(args: &[String], tray_available: bool) -> bool {
    tray_available && args.iter().any(|a| a == BACKGROUND_FLAG)
}

pub fn show_main(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

/// Ask the window to confirm quitting while a call is on.
pub fn request_quit(app: &AppHandle) {
    show_main(app);
    let _ = app.emit_to("main", "quit-requested", ());
}

pub fn install_tray(app: &AppHandle) -> bool {
    let build = || -> tauri::Result<()> {
        let open = MenuItem::with_id(app, "open", "Open YeyoFone", true, None::<&str>)?;
        let quit = MenuItem::with_id(app, "quit", "Quit YeyoFone", true, None::<&str>)?;
        let menu = Menu::with_items(app, &[&open, &quit])?;
        let mut tray = TrayIconBuilder::with_id("main")
            .tooltip("YeyoFone")
            .menu(&menu)
            .show_menu_on_left_click(false)
            .on_menu_event(|app, event| match event.id().as_ref() {
                "open" => show_main(app),
                "quit" => app.exit(0),
                _ => {}
            })
            .on_tray_icon_event(|tray, event| {
                if let TrayIconEvent::Click {
                    button: MouseButton::Left,
                    button_state: MouseButtonState::Up,
                    ..
                } = event
                {
                    show_main(tray.app_handle());
                }
            });
        if let Some(icon) = app.default_window_icon() {
            tray = tray.icon(icon.clone());
        }
        tray.build(app)?;
        Ok(())
    };
    match build() {
        Ok(()) => true,
        Err(error) => {
            eprintln!("Tray icon unavailable: {error}");
            false
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_ringing_or_connected_call_counts_as_in_progress() {
        assert!(call_in_progress(&["incoming"]));
        assert!(call_in_progress(&["ended", "connected"]));
        assert!(call_in_progress(&["calling", "ended"]));
    }

    #[test]
    fn only_ended_calls_or_none_means_nothing_in_progress() {
        assert!(!call_in_progress(&[]));
        assert!(!call_in_progress(&["ended", "ended"]));
    }

    #[test]
    fn a_call_notification_is_sent_unless_the_window_is_visible_and_in_front() {
        assert!(should_notify_incoming(false, false)); // hidden in the tray
        assert!(should_notify_incoming(true, false)); // behind another app
        assert!(should_notify_incoming(false, true)); // minimized
        assert!(!should_notify_incoming(true, true));
    }

    #[test]
    fn only_a_login_launch_with_a_tray_starts_hidden() {
        let login = vec!["app".to_string(), BACKGROUND_FLAG.to_string()];
        let manual = vec!["app".to_string()];
        assert!(start_hidden(&login, true));
        assert!(!start_hidden(&login, false)); // no tray: a hidden window could not be reopened
        assert!(!start_hidden(&manual, true));
    }

    #[test]
    fn closing_the_window_hides_it_only_when_the_tray_can_bring_it_back() {
        assert_eq!(on_window_close(true), WindowClose::Hide);
        assert_eq!(on_window_close(false), WindowClose::Quit);
    }

    #[test]
    fn quit_waits_for_confirmation_only_while_a_call_is_on() {
        assert_eq!(on_exit_request(false, false), ExitChoice::Exit);
        assert_eq!(on_exit_request(false, true), ExitChoice::AskFirst);
        assert_eq!(on_exit_request(true, true), ExitChoice::Exit);
    }
}
