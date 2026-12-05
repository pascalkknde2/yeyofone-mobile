# YeyoFone Google Play testing and rollout

This guide is for the first Play Store release of `com.yeyofone.app`.

## 1. Confirm which account rules apply

Google's 12-tester / 14-day production-access requirement applies to personal Play Console accounts created after November 13, 2023. It does not apply to organization accounts or older personal accounts. Because the previous developer account is closed, check the creation date and type of the replacement account; the old account's age does not establish the replacement account's eligibility.

The replacement account must be active and verified before creating the Play Console app. Create the listing with package name `com.yeyofone.app`; once an artifact is uploaded, Play Console fixes the package name for that app.

## 2. Prepare the app before recruiting testers

- Finish the Play Console app setup and store listing so a closed test can be created.
- Enroll in Play App Signing and let Google manage the app signing key. Sign uploaded bundles with the separate upload key.
- Prepare valid test PBX/SIP accounts and server access. Testers need these to exercise registration and calling. Do not distribute production credentials.
- Provide Play Console with valid reviewer access instructions and test credentials if the app requires sign-in.
- Complete the declarations and listing details Play Console requests, including privacy, Data safety, content rating, target audience, and any permission or foreground-service declarations applicable to the submitted bundle.
- Confirm the upload key is backed up. Keep `app/yeyofone-upload.jks` and its password private; the keystore path is ignored by Git.

## 3. Optional internal test

Use an internal test first with a small group. It is useful for catching install, startup, and account-configuration issues before the formal closed test. Internal testing is optional and does not replace the closed test for a qualifying personal account.

In Play Console, open the app and go to **Test and release → Testing → Internal testing**. Create a release, upload the signed `.aab`, add a tester email list, add a feedback contact, then save and roll out the release. Share the opt-in link with the testers.

## 4. Run the closed test

For a qualifying new personal account, recruit at least 12 testers. Recruit 15 or more to leave room for people who cannot participate. Use testers who resemble YeyoFone's intended users and can access a test PBX/SIP account.

1. In Play Console, open **Test and release → Testing → Closed testing** and create a track.
2. Add a tester email list or Google Group. Add a feedback email or URL.
3. Create a closed-test release and upload the signed `.aab`.
4. Review and roll out the release, then share the opt-in link.
5. Ask each tester to join using the Google account they use on their Android device, install from Google Play, and remain opted in continuously for 14 days.
6. Keep at least 12 testers opted in for the full period. If someone opts out and rejoins, their consecutive 14-day period starts over. Keep a few additional testers opted in as a buffer.
7. Collect feedback, track defects, and publish fixes to the closed track as needed. Keep notes of the release versions, opt-in counts, tester activity, feedback, and fixes.

## 5. Suggested YeyoFone tester checklist

Ask testers to report device model, Android version, app version, steps, expected behavior, actual behavior, and whether the issue repeats. They should not include passwords, phone numbers, or private call content in reports.

- Install from the Play opt-in link, open the app, and complete first-run permission prompts.
- Add or select the supplied test account; check registration state and whether it recovers after changing networks or restarting the app.
- Place a test call and check call connection, microphone, speaker, mute, keypad, and call end behavior.
- Receive a test call with the app visible and in the background; check notification, answer, reject, and return-to-call behavior.
- Check audio route changes with speaker and Bluetooth where available.
- Try chat and team room features only where the test backend supports them; confirm camera permission and local preview behavior.
- Review settings, language, notification, and account-removal flows.
- Report crashes, freezes, broken navigation, permission surprises, or confusing setup steps.

## 6. Production access application

After the qualifying test period, use **Apply for production** from the Play Console dashboard. Answer accurately about tester recruitment, engagement, feature coverage, feedback, changes made, target users, and how you decided the app was ready. Google may ask for more testing if the opt-in count or engagement is insufficient.

Open testing is available after production access. Production publication still requires Play Console review and completion of the app's policy and store-listing requirements.

## Closed-test tracking sheet

Record the release start date when the closed track is rolled out. Check the Console opt-in count regularly and record material feedback and fixes.

| Day | Date | Opted-in testers | Release/version | Feedback or action |
|---:|---|---:|---|---|
| 1 | | | | |
| 2 | | | | |
| 3 | | | | |
| 4 | | | | |
| 5 | | | | |
| 6 | | | | |
| 7 | | | | |
| 8 | | | | |
| 9 | | | | |
| 10 | | | | |
| 11 | | | | |
| 12 | | | | |
| 13 | | | | |
| 14 | | | | |
