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
