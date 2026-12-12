# D12 Cloud recording recovery

**Scope** — Desktop + recording service. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Define personal audio backup versus fresh-device recovery. Exercise restore and pending deletion with test recordings. Implement a metadata index only if full recovery is selected.

## Finding and acceptance criteria

R2 backup can restore a missing local recording while its local mapping exists. The service uses a private owner token, has a 100 MiB per-recording limit and lacks a cross-device history index. Define the recovery promise. For whole-device restore, add an authenticated metadata index and test on a fresh installation. For personal backup, document the local database and configuration needed for recovery.

## Source entry points

- [R2-SETUP.md](../../../yeyofone-desktop/docs/R2-SETUP.md)
- [recording_cloud.rs](../../../yeyofone-desktop/src-tauri/src/recording_cloud.rs)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update D12 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
