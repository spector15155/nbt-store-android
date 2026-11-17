# Android UX audit

Date: 2026-11-17. App: 0.14.48-dev. Method: UI UX Designer heuristic audit, source review and eight source assertions. No app code or HU files were changed.

Scope: Store, Settings, ENET connection, ZIP selection, installation, Bluetooth session and recovery from errors. No phone, emulator or HU interaction was performed. Runtime outcomes below are test scenarios, not observed hardware failures. This is not a firmware safety certification.

## Task navigation redesign ? 0.14.51-dev

Settings now has distinct Connection settings, Manage store and Diagnostics destinations. The Connect/Install step rail and duplicated package selection in Settings are removed. Store setup keeps its destination during connection and exposes one primary action: connect, choose a valid package, review a pending operation, install/update, check existing files, or done. No screen navigation authorizes installation.

Opening ENET tools does not disconnect Bluetooth. The process-local ENET workspace is owned by session/view tokens; returning to Settings and configuration replacement keep it alive. The last owner leaving closes it. A reclaimed parent does not close a child-owned session. Network validation remains mandatory on every operation and during foreground status checks; lost access never reconnects or retries automatically. Host-key and vehicle confirmations remain.

The displayed installed kit reference is read from the fixed bootstrap path with a 32 KiB budget. It is labelled as a reference, not verified installation or startup. Unknown/missing references are explicit. Completed results belong to one SSH generation. Selected local ZIP source and original archive survive screen changes and saved-state restoration.

Validation: 22 host presentation/ownership cases and the existing 30 retained-operation/package cases passed. The installer and read-only reconciliation regressions are retained. An Android-only navigation/synthetic-state test was added; it never clicks Connect or a native operation. Its runtime/visual execution remains pending because the isolated emulator stayed ADB-unauthorized. The temporary emulator was stopped. Phone, large-text and TalkBack validation remain pending. Native HU assets are unchanged.

## Fix status — 0.14.49-dev

All nine findings have code changes. The original findings below describe 0.14.48. Android visual, TalkBack and actual lifecycle behavior still require device checks; host tests do not replace those checks.

| Finding | Change |
| --- | --- |
| UX-01 | Retained session owns worker and connection; screen replacement reattaches without replaying work or confirmations. Private source identity and navigation restore separately after process recreation. Process death is handled through the durable operation gate, not a claim of guaranteed background execution. |
| UX-02 | Durable phase is saved before native execution and Bluetooth commit. Unknown or malformed state blocks new mutations across transports. Review checks the original target and package. File confirmation preserves launch uncertainty and permits only a separate explicit native-guarded start. No journal reset or automatic replay. |
| UX-03 | ZIP qualification against the APK pin happens locally before selection/readiness. Native checks remain. |
| UX-04 | Installed rows render during catalog loading; catalog errors and incomplete inventory have distinct states. |
| UX-05 | Lease expiry is checked and scheduled while disconnected, including on resume. |
| UX-06 | Completed and already-installed results show Done; already-installed exposes the separate start action. |
| UX-07 | Vehicle confirmation makes Use existing access primary and Enable SSH explicit; discovery still precedes activation. |
| UX-08 | Rejection identifies the previous selection. Supported payloads and identical ZIPs are deduplicated; temporary failures are removed and original ZIP storage is bounded. |
| UX-09 | Wrap-content settings rows, compact short-screen layout, named controls, focus/press feedback, polite status regions, restored search/filter/navigation, cancellable byte-progress downloads, and a visible interrupted-operation review action. |

Regression tests cover retained-job replacement, duplicate starts, failed replies, fail-closed receipts, cross-operation exclusion, exact original ZIP preservation, unsupported/corrupt selection cleanup, cached selection reuse, cancellation, and refusing native execution when saving the phone journal fails. Native HU assets are unchanged.

## Assessment

| Area | Assessment |
| --- | --- |
| Normal installation | Clearer: two steps, bundled default, automatic transition after SSH connects |
| Prevention | Useful protections: explicit activation/key/projection confirmation, pinned kit, native transaction guards, no automatic retry |
| Interrupted operations | Needs work: screen lifetime owns the transport; unknown results do not control the next action |
| Offline use | Partial: catalog work is separate, but its loading screen can hide installed inventory |
| State accuracy | Needs work: expired disconnected Bluetooth leases and package qualification are not represented accurately enough |
| Layout and accessibility | Needs phone checks for large text, short screens, keyboard and TalkBack |

Major means the task can be interrupted, misleading or difficult to recover. Minor means avoidable friction or a presentation defect. No critical HU corruption case was established by this review.

## Findings

### UX-01 — Activity recreation interrupts the connection

**Major. Effort: medium.**

Scenario: rotate the phone, change a configuration that recreates the Activity, or return after Android reclaims the process during transfer or installation.

`MainActivity.onDestroy()` closes SSH and shuts down its worker. MainActivity has no explicit saved operation/package/page restoration. The manifest does not handle configuration changes. CompanionActivity also closes Bluetooth and its executors when destroyed. Back-button blocking does not cover these lifecycle events.

Fix: move active operations and transport ownership out of the Activity. A retained controller can cover configuration recreation; use a foreground service only if background execution is required. Persist operation identity, source digest, target and last confirmed stage before mutations. After process death, restore a read-only reconciliation screen. Never repeat a commit automatically. Holding an orientation alone is not sufficient.

Evidence: `MainActivity.java:49`, `MainActivity.java:922`, `CompanionActivity.java:553`, `AndroidManifest.xml`.

### UX-02 — Unknown installation outcome still offers another install

**Major. Effort: medium.**

Scenario: lose ENET after native execution starts, then reconnect or reopen the installer from Settings.

An error ends the busy state. Install is enabled again from only connection and kit readiness. The persisted `store_install_receipt` is displayed only by `loadBundledStore()`. The normal Settings route passes an archive to `loadCompanionArchive()`, bypassing that notice. The receipt is not used as a UI mutation gate. Native checks still apply, but the UI invites a repeat instead of guiding reconciliation.

Fix: represent `not_started`, `in_progress`, `complete`, `already_installed`, `failed_before_commit` and `outcome_unknown` separately. For an unknown outcome, show **Check previous operation** and **Save log**; disable further mutations until a read-only check resolves the exact operation. Do not clear native journals or backups to make the button available.

Evidence: `MainActivity.java:152`, `MainActivity.java:467`, `MainActivity.java:481`, `MainActivity.java:660`, `WorkbenchUi.java:214`.

### UX-03 — A valid ZIP is presented before installation support is known

**Major. Effort: low.**

Scenario: select a structurally valid store kit from another build.

The phone labels it `Local ZIP · verified` after archive and payload checks. Install can become enabled. The exact supported digest is checked later inside StoreInstaller, where an unsupported kit is refused before payload upload. The native restriction is useful; the late UI refusal is unnecessary.

Fix: compare the imported manifest digest with the APK's pinned kit locally, before showing readiness. Use **Package checked** and a separate **Supported by this installer** status. Show unsupported-build errors beside the package and disable Install with a reason. Preserve the original archive and native checks.

Evidence: `CompanionActivity.java:330`, `WorkbenchUi.java:214`, `StoreInstaller.java:17`.

### UX-04 — Catalog loading hides a confirmed installed list

**Major. Effort: low.**

Scenario: connect to the HU with a complete inventory but no phone Internet, or refresh an empty catalog while viewing Installed.

`renderRows()` returns its catalog loading screen before building inventory-only installed rows when the release list is empty. Installed plugins disappear behind a remote catalog request even though the HU has already reported them. Separate background executors do not prevent this display dependency.

Fix: render Installed entirely from the current HU snapshot. Load catalog enrichment independently. Keep confirmed names and versions visible, with **Update availability unavailable offline** where appropriate. A catalog failure must not imply no installed apps or no updates.

Evidence: `CompanionScreen.java:122`, `CompanionScreen.java:124`, `CompanionActivity.java:104`.

### UX-05 — A disconnected Bluetooth lease can look valid after expiry

**Major. Effort: low.**

Scenario: receive a valid lease, stay disconnected, and leave the screen open until the lease expires.

`checkConnectionFreshness()` returns when the Bluetooth object is null, before checking lease expiry and before scheduling its next tick. The displayed lease and Connect Bluetooth action can remain stale. Pressing Connect eventually checks expiry, but redirects the user into setup after showing a connection as available.

Fix: evaluate lease expiry independently of connection presence, on resume and on an expiry timer. Show **Session expired — start over ENET**. Do not automatically upload another agent or restart the HU.

Evidence: `CompanionActivity.java:509`, `CompanionScreen.java:107`.

### UX-06 — An installed result has no matching primary action

**Minor. Effort: low.**

Scenario: installation succeeds, or the installer reports the exact version already installed.

The main action returns to Install / update. `StoreInstaller.Result.installed()` is not used to change the screen. For already-installed, the message points to Start installed store once, but that action remains hidden under Already installed?.

Fix: show a result card. After installation, offer **Done** and the iDrive opening instruction. After already-installed, expand the explicit start option or link directly to it. Retain projection confirmation and the native one-attempt restriction. A launch acknowledgement must not be labelled verified UI health.

Evidence: `MainActivity.java:166`, `WorkbenchUi.java:208`, `StoreInstaller.java:47`.

### UX-07 — Existing SSH access is secondary to activation

**Minor. Effort: low to medium.**

Scenario: reopen the installer with SSH already enabled and no manually populated host.

Connect starts vehicle discovery and shows the enable-SSH dialog. Existing SSH is a neutral action in that dialog or a troubleshooting button. It is not necessary to activate again, but that distinction is easy to miss.

Fix: after vehicle identification, clearly distinguish **Use existing access** from **Enable SSH**. Reuse only a target and trust record associated with the verified vehicle/network. Do not scan arbitrary hosts, assume an old address is the same HU, or activate automatically.

Evidence: `MainActivity.java:216`, `MainActivity.java:582`.

### UX-08 — Failed ZIP selection leaves the previous package active

**Minor. Effort: low.**

Scenario: choose a valid local ZIP, then choose an invalid ZIP.

CompanionActivity replaces the selected bundle only after successful import, so the previous package remains active after failure. Keeping a known package is reasonable, but the generic error does not explicitly say which package is still selected. Private copies and extracted directories can also accumulate across repeated selections/restoration.

Fix: state **ZIP rejected. Previous package remains selected: [name/version/digest]** or enter a clear selection-required state. Show a short digest for local kits. Clean only unreferenced private temporary package files; preserve active transfers, receipts and all HU backups.

Evidence: `CompanionActivity.java:330`, `CompanionActivity.java:345`, `CompanionActivity.java:468`.

### UX-09 — Secondary UI states need device validation

**Minor. Effort: low to medium.**

- Settings rows put two lines of text in a fixed 64 dp height. At large font scales, wrapping can clip text. Use wrap-content with a minimum touch height.
- Status and error text have no explicitly configured accessibility live region. Verify TalkBack announcements without moving focus away from the user's action.
- A three-line truncated notice can hide the next recovery instruction. Keep the action outside truncated prose.
- The connection-settings action in an empty list is disabled during catalog loading even though navigation does not need the catalog. Disable only actions that depend on that operation.
- Download verification blocks all task-dependent settings and has no cancel control or byte progress. Offer cancellation before any vehicle mutation, independently from non-cancellable commit stages.
- Search, filter, expanded sections and downloaded badges are not fully restored with the screen. Recover navigation state without implying stale inventory is current.

Evidence: `CompanionScreen.java:46`, `CompanionScreen.java:135`, `CompanionScreen.java:146`, `CompanionActivity.java:292`, `CompanionActivity.java:557`.

## First five quick improvements

1. Decouple Installed rendering from catalog loading.
2. Expire disconnected leases accurately.
3. Check ZIP qualification locally and explain unsupported packages before Install.
4. Replace the repeated install CTA with an explicit result and next action.
5. Keep recovery actions visible beside short messages; explain which package remains selected after an import error.

Address UX-01 and UX-02 before further real installation testing: they require operation-state work, not just copy changes.

## Device scenarios

Run visual and lifecycle checks on an emulator or a fake transport first. Do not interrupt a real HU write just to reproduce a UI defect.

| Test | Expected result |
| --- | --- |
| No Ethernet | Connect explains the missing link; Ethernet settings remain accessible |
| Ethernet, no identified car | Clear discovery result; no guessed target or automatic activation |
| Existing SSH | Direct use of existing access without requiring activation |
| New or changed SSH key | First-use confirmation; changed-key refusal remains explicit |
| Unsupported or corrupt ZIP | Local explanation, exact selected package shown, Install unavailable |
| No Internet, complete HU inventory | Installed list remains visible; update status is unknown |
| Catalog HTTP error or long response | Other navigation works; retry is specific to the catalog |
| Lease expires while disconnected | Bluetooth action changes to setup; no implicit agent upload |
| Double tap Install | One transaction and one explicit confirmation path |
| Simulated ENET loss before/after commit | Distinct safe-failure versus unknown-outcome screens; no replay |
| Rotation or simulated process recreation | Operation identity retained; no duplicate mutation; read-only reconciliation when needed |
| Already installed | No reinstall or automatic launch; explicit permitted one-time-start path |
| Font scale 200%, short screen, landscape | Primary action and result remain reachable; text is not clipped |
| TalkBack and keyboard | Named controls, visible focus, meaningful status announcements |
| Repeated ZIP choices, low phone storage | Clear error, previous selection identified, bounded temporary storage |

Only after these checks should ordinary installation be tested on the parked vehicle with stable power and projection disabled. Existing HU restrictions and native journals remain authoritative.

Build validation for 0.14.51: debug APK and both instrumentation runners compiled; lint reported zero errors and 28 warnings; APK v2 signature verified and all 26 assets matched. Host results: 22 task/ownership cases, 30 retained-operation cases, 13 installer tests, read-only reconciliation and three bundled-asset cases passed. Native assets were not rebuilt. APK SHA-256: `ae038bc6b021817ba36901e8736e4d098058892fa3e8b6a4ad444108b36b3fe2`. No staging, commits or HU operations.

## Supplied log 133510 ? 0.14.52-dev correction

`nbt-session-20261117-133510.log.txt` confirms ENET sign-in to 10.89.71.231 and a previous 0.1.4 kit reference. The historical operation used 10.89.71.164. The 0.14.51 review rejected a target mismatch before collecting any evidence, while the same unresolved store state disabled temporary Bluetooth setup. This created a navigation dead end; no install or agent attempt occurs in the new session.

Review now supports an IP change with the same key, or an explicit same-vehicle association for a different entry/key. It still requires full read-only evidence before updating the phone phase. The original target/state is archived with a review timestamp; HU journals are retained. A missing/corrupt receipt still allows a report. Only the exact old migration placeholder can recover a strictly parsed legacy operation/package, while remaining MAY_HAVE_RUN. Arbitrary corrupt state is not replaced using a stale legacy receipt.

Temporary Bluetooth setup is independent of store reconciliation, retains its own RAM/service/lease checks and remains explicit. Bluetooth store commits, live unload, cleanup and native installation guards are unchanged. The agent is accessible directly on Connection, outside collapsed SSH troubleshooting. More store actions provides a visible guarded installation entry even when the primary action is Check installation or Review.

Host regressions cover the supplied operation/kit receipt format, address/key changes, explicit cross-entry association, malformed/duplicate fields, original-state retention, failed persistence and stale-review rejection. Android instrumentation now asserts that an unresolved store receipt still exposes temporary diagnostics and a safe review entry. Physical agent behavior and that Android runtime test remain unverified.

0.14.52 validation: 41 retained-operation/identity/persistence cases, 22 task/ownership cases and the read-only reconciliation test passed. Debug and instrumentation APKs compiled; lint: zero errors, 26 warnings. APK v2 signature and all 26 embedded assets verified. Android runtime/physical HU behavior remains unverified. APK SHA-256: `63f9e9e69463967bc284f427db16fec63404c2d3d6c827cd5ae888388b88c910`. No commit or staging.
