# RepoVault

RepoVault is a read-only Git repository browser for Android 11 and newer. Clone a repository over HTTPS, browse local folders offline, read Markdown, source, images and PDFs, and share files through the Android chooser. The app has no edit, commit or push commands.

## Build and install

Use JDK 21. The wrapper downloads Gradle 9.9.4 and verifies its checksum. The project compiles against Android 37.2 and targets API 37. Android Studio can open the repository root.

For this prepared Windows workspace, run PowerShell from the project root.

```powershell
$env:JAVA_HOME = "$PWD\.tools\java"
$env:ANDROID_HOME = "$PWD\.tools\sdk"
.\gradlew.bat assembleDebug
.\gradlew.bat lint
.\gradlew.bat test
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r .\app\build\outputs\apk\debug\app-debug.apk
```

For a fresh Windows checkout, install [JDK 21](https://aws.amazon.com/corretto/) and the [Android SDK command-line tools](https://developer.android.com/studio#command-tools) or use Android Studio's SDK Manager. Set JAVA_HOME to the JDK directory. With the command-line tools under the default SDK location, run the following before building.

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$sdkmanager = "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat"
& $sdkmanager --licenses
& $sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0"
.\gradlew.bat assembleDebug lint test
```

On macOS or Linux, set JAVA_HOME and ANDROID_HOME, install the same SDK packages and run `./gradlew assembleDebug lint test`. The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Enable USB debugging and authorize the workstation on the phone for ADB installation.

### Signed releases and updates

On the configured Windows account, keep `dev.repovault` as the application ID and increase `versionCode` in `app/build.gradle.kts` for each update. Set `versionName` to the display version. Run these commands from the project root with the JDK and SDK set as above.

```powershell
.\gradlew.bat assembleRelease --no-configuration-cache
& "$env:ANDROID_HOME\build-tools\37.0.0\apksigner.bat" verify --verbose --print-certs .\app\build\outputs\apk\release\app-release.apk
```

Install `app/build/outputs/apk/release/app-release.apk` on Android 11 or newer. Verify the signer certificate SHA-256 is `66639898fd23df0fffc17028065fbb6116b333f75dbe7a08856b8561c4f7d26c`. A debug installation uses a different certificate. Save any app-only clones before uninstalling it. Uninstalling clears app storage, settings and saved credentials. Install subsequent signed releases over the existing release.

Gradle reads the PKCS12 key and Windows DPAPI-protected password from `%LOCALAPPDATA%\RepoVault\Signing`. It checks the certificate before signing. Without the directory, a checkout produces an unsigned release. An incomplete directory or unexpected certificate stops configuration.

#### Back up the signing key

The Windows password file depends on this account and computer. Before replacing either, export a portable encrypted copy to a private offline drive. Replace `E:` with its drive letter. Keep the new backup password separately in a password manager. Anyone with both can sign updates.

```powershell
.\scripts\Backup-ReleaseKey.ps1 -Destination 'E:\repovault-release.p12'
```

To restore on a fresh Windows account, use the following with that backup and password. The directory creation fails if a signing directory already exists. Resolve any existing installation before restoring.

```powershell
& {
    $ErrorActionPreference = 'Stop'
    $dir = Join-Path $env:LOCALAPPDATA 'RepoVault\Signing'
    New-Item -ItemType Directory -Path $dir | Out-Null
    Copy-Item -LiteralPath 'E:\repovault-release.p12' -Destination $dir
    Read-Host 'Backup password' -AsSecureString | ConvertFrom-SecureString |
        Set-Content -LiteralPath "$dir\password.dpapi" -Encoding ASCII
}
```

Rebuild and check the fingerprint as above. Keep the original backup. A new key cannot update installations signed with the original certificate.

### Local Android 15 emulator

This workspace has a project-local Google APIs x86_64 AVD named `RepoVaultQA`. Its SDK, system image and device data stay under the ignored `.tools` directory. To start it from PowerShell when it is stopped, run the following from the project root.

```powershell
$env:ANDROID_HOME = "$PWD\.tools\sdk"
$env:ANDROID_AVD_HOME = "$PWD\.tools\avd"
& "$env:ANDROID_HOME\emulator\emulator.exe" -avd RepoVaultQA -port 5562 -no-snapshot -gpu software
```

With the emulator running, use `adb -s emulator-5562` to target it explicitly. The [emulator QA report](docs/EMULATOR-QA.md) records the tested scenarios and limitations.

### Tests

Unit tests cover URL handling, classification, the NUL-byte sniff boundary, containment and traversal, Markdown links and parsing, repo scanning, launcher inheritance and large text. The symlink test requires permission to create a filesystem link. The network test is opt-in and clones the public [Hello-World repository](https://github.com/octocat/Hello-World) twice into temporary directories to check both full history and depth one.

```powershell
$env:REPOVAULT_NETWORK_TEST = "1"
.\gradlew.bat testDebugUnitTest --tests dev.repovault.GitTransferTest --rerun-tasks
Remove-Item Env:REPOVAULT_NETWORK_TEST
```

Reports appear under `app/build/reports/tests/testDebugUnitTest/` and `app/build/reports/lint-results-debug.html`.

## Access and privacy

JGit needs real filesystem paths. All files access allows RepoVault to use a folder on primary shared storage, initially `/storage/emulated/0/RepoVault/` for the primary Android user. Grant this only if you want shared folders. With app storage, clones live under the app's external files directory and are removed on uninstall. The banner lets you grant access later. Storage access can also be revoked in Android Settings.

Shared clones include the working tree, Git metadata and history. Other apps with sufficient storage access can read them. Private repositories may be better kept in app storage. A long press and confirmation deletes the entire local directory, including any changes made outside RepoVault.

Use a clean HTTPS clone URL, and enter private credentials in Advanced options. A saved token is encrypted with the device Keystore and scoped to the HTTPS host and port. Remove it under Settings → Saved tokens. Notification permission is optional on Android 13 and later. The in-app progress and Cancel controls remain available if it is denied. Remote Markdown images contact external HTTPS hosts when loaded. Sharing grants the selected app read access to the full file.

## Manual device QA

Use a disposable test repository with multiple branches and commits, nested folders, hidden files, and a README with a wide table, SVG badge, nested tasks, fenced code, local relative images, links, headings, front matter and HTML. Include a multipage PDF, an EXIF-rotated JPEG, a large photo, PNG, WebP, animated GIF, BMP, ICO, SVG, a file over 2 MiB, an unusually long line and a binary blob. Use a second private test repository for authentication.

1. **Clone and permissions.** Test fresh installs with access granted and denied. Paste HTTPS URLs with and without .git and a trailing slash. Create and select a directory, change the default, and test both prompt modes. Verify remote HEAD, named branch, shallow history, private retry, saved-token removal and duplicate-name handling. Background a clone, cancel via notification, deny notifications and cancel in-app. Check interruption recovery, offline, bad URL and low-space errors.
2. **Markdown.** Switch Rendered and Raw. Check all fixture elements, emphasis, strikethrough, rules, quotes, autolinks, inline code and syntax colors. Scroll a wide table. Open a local image from a nested README, a sibling file, a heading anchor and a web link. Verify traversal is blocked and external links open a browser tab. Check centered images, foldable details and front matter.
3. **PDF.** Scroll quickly in both directions and pinch at different points. Verify page numbers, rotation, memory use and the error state for a damaged or locked PDF.
4. **Images.** Check all formats against known originals. Confirm orientation, transparency against black, GIF animation, aspect ratio, zoom, pan and double tap. Repeat with a very large image on a low-memory device.
5. **Other files.** Check line numbers, copying, horizontal scroll, wrapping, default wrap, continuation rows, source colors, capped previews and binary metadata.
6. **Library and browser.** Place an existing repository under the default folder. Refresh and verify URL, branch, modification time and size. Check custom clones after restart, folder ordering, breadcrumbs, Back, hidden files, rotation and empty states. Cancel deletion once, then delete only the disposable clone.
7. **Dark UI.** Check both system themes, large fonts, TalkBack, gesture and three-button navigation, system bar contrast, touch targets and landscape while a dialog or viewer is open.
8. **Share.** Share from every viewer and a file overflow menu to a receiver. Check the MIME type, `content://` URI, readable original bytes and absence of a write grant.

See [engineering decisions](docs/DECISIONS.md) for library choices, limits and compatibility notes.
