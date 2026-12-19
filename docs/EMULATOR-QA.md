# RepoVault emulator QA

Tested on 19 December 2026 using the Android 15 / API 35 Google APIs x86_64 image, emulator 37.3.10, Windows Hypervisor Platform, software graphics, 800 × 1600 at 320 dpi. The main run used 3 GiB of RAM and a 192 MiB app heap. I drove the installed UI with ADB and UI Automator, inspected screenshots, and checked the filesystem, notifications, logs and receiving app.

## Checklist results

1. **Clones and permissions.** Both fresh-install outcomes worked. With storage and notification permissions denied, a full clone of `octocat/Hello-World` opened in app storage. With access granted, shared repositories appeared. Verified paste, invalid SSH input, HTTPS variants, remote HEAD, the named `test` branch at depth one, both duplicate-folder choices, folder creation, changing the default, both prompt modes, and persistence of a custom clone after restart. The shallow boundary matched the advertised branch tip.

   An isolated local Git server required HTTP authentication, returned a 404 for a missing repo, and delayed a transfer to allow cancellation. I used a temporary debug resource overlay that trusted the fixture certificate only for the emulator's host address. I verified the 401 prompt, retry, saved-token reuse and removal. I cancelled from the notification after backgrounding, cancelled in the app with notifications denied, and force-stopped during a transfer. Each left no partial repo after recovery. Disabling both network connections produced the offline message.

   The original build failed on a 320 MiB packed file even with ample space. Android closed the inflater before JGit attempted to reset it. With the cursor fix, a clone with about 205 MiB free showed the storage-full message and cleaned up. After freeing space, Retry produced the complete 335,544,320-byte file. Keep this case in the Android regression checklist because the desktop JVM does not reproduce it.

2. **Markdown.** Verified headings, emphasis, strikethrough, nested task lists, blockquote, inline and highlighted fenced code, rules, autolinks, raw view, YAML, details, centered HTML image width, a relative image, a remote SVG badge and horizontal scrolling to the last table column. Tested sibling source and image links, blocked traversal and heading navigation. After the fix, unrelated details stayed collapsed and the badge fit inline. The browser link launched Chrome's first-run screen. Viewing the resulting Custom Tab remains unverified because Chrome requires accepting its terms.

3. **PDF.** Scrolled a 12-page document in both directions, checked the indicator, pinched at different positions and rotated while zoomed. A broken PDF displayed an error. The process stayed alive throughout.

4. **Images.** Checked PNG, JPEG with EXIF rotation, WebP, GIF, BMP, ICO and SVG. Compared orientation, transparency and aspect ratios with the fixtures. Sampled alternating red and blue frames to verify animation. Tested pinch, pan, double tap and a 12,000 × 8,000 JPEG. Zoomed content now stays clear of the gesture bar. The large image opened again after a cold boot with 2.5 GiB of RAM. The emulator raised the requested 1.5 GiB to its minimum of 2.5 GiB, so a low-RAM handset still needs separate coverage.

5. **Text and binary.** Verified numbered lines, highlighting, horizontal scroll, wrapping and default wrap, selected and copied text, continuation rows on a 12,000-character line, the 2 MiB cap notice on a 2.8 MB file and metadata on a NUL-containing file.

6. **Library.** Verified scanning of an existing repository, pull-to-refresh, remote, branch, timestamp, background size, empty state, order, breadcrumbs, Back, hidden entries and directory retention on rotation. Cancelled a deletion, then confirmed deletion of a disposable clone and checked the sibling directory remained.

7. **UI and accessibility.** Inspected light and dark system modes, 1.55 font scale, gesture and three-button navigation, landscape dialogs and viewers, system bars and accessibility bounds. Enabled TalkBack and checked focus on controls and confirmation text. The emulator ran without audio, so spoken output was not assessed. The Clone action now exposes a label and a 48 dp or larger touch target.

8. **Share.** Sent Markdown, PDF, image, binary and Kotlin source from their viewers and the capped text file from the overflow menu. A separate test app checked ACTION_SEND, MIME type, content URI, original length, CRC32 and denied write permission for all six. Sharing the large file delivered its full contents.

## Build and scope

- Debug and unsigned release builds passed. Lint reported zero errors and three dependency warnings. The existing activity lint exception remains scoped to the launcher.
- Fourteen JVM tests passed with live Git enabled. Windows skipped one symlink test due to local privileges. A separate Android runtime check invoked the packaged path and deletion functions against a real symlink. Link resolution and containment blocked the escape, and deletion preserved the external target.
- The final install used the ordinary debug APK. The APK signature verified, the installed file matched the local SHA-256 digest, and the packaged network configuration contained no QA certificate or domain override.
- The test server was stopped, the share receiver was uninstalled, and the temporary TLS key and resource overlay were removed. No physical handset or other Android API level was tested.

## Signed release update

On a separate Android 15 emulator, installed the signed, minified 1.0 APK (version code 1), chose app storage, cloned `octocat/Hello-World` over HTTPS and read its README. Built a temporary version code 2 with the same signer and installed it with `adb install -r`. Both APKs passed signature and alignment checks. Android retained the first install time, storage choice and clone. The README still opened with the expected text after the update. The test version override was local to the test build.
