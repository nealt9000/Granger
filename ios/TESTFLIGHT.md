# Trying Granger on your iPhone

Granger is an offline library: Wikipedia, classic books and more, kept on your phone. This is a test version, so
things may go wrong. Telling us when they do is the whole point.

**You need:** an iPhone with iOS 26 or later (Settings › General › About shows it), a few gigabytes of free space,
and Wi-Fi for the downloads.

## Install

1. Get **TestFlight**, Apple's app for test versions, from the App Store.
2. On your iPhone, open the invitation email and tap **View in TestFlight** (or open the link we sent you).
3. In TestFlight, tap **Accept**, then **Install**.

A test version stops working 90 days after it was uploaded. TestFlight shows how long is left and offers updates.

## First run, with a Wikipedia download

1. Open Granger. Tap **Outfit for offline**.
2. Pick the smallest start that suits you. Check that a Wikipedia pack is in its list. Tap **Review**, then **Start**.
3. Leave Granger open on Wi-Fi until the download says it's on this iPhone. Large packs take a while.
4. Turn on Airplane Mode, then search for something and open the article. It should work with no signal. Turn
   Airplane Mode off afterwards.

If the start you picked had no Wikipedia: **Library** › **Get more**, choose a small Wikipedia pack and download it.

## What to try

- Search for "first aid" and open an article. Try its contents list and change the text size.
- Tap the star in an article, then find it again under History (the clock on Home).
- In an article, tap **Listen** and let it read to you. Pause and resume.
- **Home** › **Choose a plan**: pick a reading plan, open today's reading, mark it done.
- Add a Granger widget: touch and hold an empty spot on your Home Screen › **Edit** › **Add Widget** › **Granger**.
- Lock the phone during a download, then come back. Did it keep going?

There is a longer list of checks in [DEVICE-CHECKS.md](DEVICE-CHECKS.md) (with Spanish), if you have the patience.
Its first step, **Settings** (the gear on Home) › **About** › **Device check**, helps us a lot and takes two minutes.

## Send feedback

Say what you did, what you expected and what happened. Any of these works:

- In Granger: **Settings** › **Send feedback**. It opens an email; you send it.
- Email **feedback@opengranger.org**.
- In TestFlight: tap **Granger**, then **Send Beta Feedback**. Or take a screenshot inside Granger and share it as
  beta feedback.

---

## For maintainers: one external tester

Steps in [App Store Connect](https://appstoreconnect.apple.com) (Account Holder, Admin or App Manager), after
`sh tools/ios/archive.sh --config Friends --upload` and once the build has finished processing.

**The tester can't install until Apple's TestFlight App Review has approved the build.** The first build added to an
external group is reviewed; later builds may not need a full review.

1. **Apps** › Granger › **TestFlight** › **Test Information**. Fill in:
   - **Beta App Description** (required):
     > Granger is an offline library: Wikipedia, classic books, textbooks and guides that you download and keep, with
     > read-aloud and search that work with no signal. Free and open source.
   - **Feedback Email:** feedback@opengranger.org (testers see it, and replies to the invitation go there).
   - The contact name, email and phone for App Review. There is no account, so leave sign-in off.
   - Review notes:
     > No account or sign-in. Tap "Start reading now" to read online, or "Outfit for offline" to download a pack.
     > After downloading a Wikipedia pack, search works in Airplane Mode.
2. Apple only offers an external group once an internal group exists. If there is none: **+** beside
   **Internal Testing**, name it, **Create**.
3. **+** beside **External Testing**, name the group (for example `Family`), **Create**.
4. In that group: **Add Builds**, pick the Friends build, and fill in **What to Test**:
   > Please go through the first run with a Wikipedia download, then search and read with Airplane Mode on. Try
   > Listen, a reading plan and the widget. Send anything wrong or confusing to feedback@opengranger.org.

   Then **Submit Review**.
5. In the group, **+** beside **Testers** › add the tester by email address. One named tester needs no public link.
6. When the review passes, check the tester was notified (**Notify Testers** on the build if not), and send them the
   top half of this page.

**Export compliance:** nothing to fill in. The build declares `ITSAppUsesNonExemptEncryption = NO` (Granger uses
HTTPS through iOS, and signature checks), so App Store Connect shouldn't ask. If it does, check that answer before
accepting it.

**After the upload:** read Apple's email about the build. Fix anything it lists, such as a privacy manifest problem
(ITMS-91053), before inviting anyone.

Apple's pages: [TestFlight overview](https://developer.apple.com/help/app-store-connect/test-a-beta-version/testflight-overview),
[test information](https://developer.apple.com/help/app-store-connect/test-a-beta-version/provide-test-information),
[inviting external testers](https://developer.apple.com/help/app-store-connect/test-a-beta-version/invite-external-testers),
[export compliance](https://developer.apple.com/help/app-store-connect/manage-app-information/overview-of-export-compliance).
