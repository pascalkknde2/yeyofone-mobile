fn main() {
    tauri_build::try_build(tauri_build::Attributes::new().app_manifest(
        tauri_build::AppManifest::new().commands(&[
            "runtime_status",
            "accounts_command",
            "registration_command",
            "validate_destination",
            "calls_command",
            "handoff_command",
            "conference_command",
            "call_history_command",
            "recording_file_command",
            "recording_cloud_command",
            "ai_command",
            "ai_transcribe",
            "ai_export",
            "pbx_command",
            "quit_app",
            "launch_at_login_status",
            "launch_at_login_set",
            "screen_capture_access",
            "screen_capture_frame",
        ]),
    ))
    .expect("Tauri build configuration failed");
}
