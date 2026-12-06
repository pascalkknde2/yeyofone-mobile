# YeyoFone call features — 6 December 2026

This folder collects the YeyoFone-branded Free/PRO feature matrix and the repository review of what is implemented and what remains.

## Contents

- [Feature list](feature-list.md) — the supplied Zoiper 5 comparison, organized under YeyoFone branding.
- [Implementation gap assessment](implementation-gap-assessment.md) — code and documentation findings against that matrix.

## Review basis

The repository was fast-forwarded to `origin/main` at commit `6f4bd09` before the review. The pre-pull workspace snapshot remains in `stash@{0}`; some local files overlap with the pulled desktop tree, and three Android files with conflicts were restored from the pulled commit. The assessment identifies local draft files separately and does not count them as shipped features. No tests were run; this was a read-only implementation review.

## Evidence links

- Android: [call feature audit](../yeyofone-android/CALL-FEATURES-AUDIT.md), [PJSIP source manifest](../yeyofone-android/core/voip-pjsip/third_party/pjproject/SOURCE.md), [Android architecture](../yeyofone-android/docs/architecture.md)
- iOS: [PJSIP build and platform limitations](../yeyofone-ios/docs/pjsip-build.md)
- Desktop: [README](../yeyofone-desktop/README.md), [native PJSIP profile](../yeyofone-desktop/docs/pjsip-build.md), [incoming-call report](../yeyofone-desktop/docs/PHASE-09-REPORT.md), [AI notes](../yeyofone-desktop/docs/ai-notes.md)
- Product scope and plans: [MAIN-IDEA.md](../MAIN-IDEA.md), [MONETIZATION-PLAN.md](../MONETIZATION-PLAN.md)
- SIP provider setup notes: [setup-sip-trunk.md](../documentation/setup-sip-trunk.md)

Application code and platform-owned documentation remain at their project paths; this folder links to that evidence so it can stay authoritative there.
