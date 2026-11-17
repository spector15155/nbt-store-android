# Session review — 2026-11-17

Source: `nbt-companion-session.log.txt`, APK 0.14.49-dev, exported 10:20:16 UTC. SHA-256: `6d10463bf7d7502bb128581bb78b2452ad62c4e367be0acd6b4a448a27fb4f31`.

Both the workspace and Downloads copies have this digest. The complete file was read and split into 283 events. The initial review changed no app, installer or HU files. The implementation below changes local code only; no vehicle connection or HU mutation was performed.

## Outcome

SSH activation and subsequent ENET sign-in worked. The store update was refused during native preflight because `/fs/sda1/opt/nbtpm/store-unload-attempt` exists. The reply reports `files_installed=0`, `load_requests=0`, `unload_requests=0`, `trial_renewed=0` and `journal_written=0`. The native source checks that marker before its publication/archive steps. Ten RAM uploads have ten confirmed cleanup replies.

The log does not show a new OOM or an acknowledged store launch. The sampled HMI PID remains 262200. PID presence alone does not prove UI responsiveness or unchanged process start identity. System snapshots report FreeMem 2565/4096 MB and 2564/4096 MB before execution; these are not measurements of every HMI heap or graphics pool.

The installed files remain the previous build: the library is 63,340 bytes and XML is 45,600 bytes. The selected 0.1.5 kit contains a 65,010-byte library and 5,372-byte XML. The sizes are consistent with the older UI; exact old-kit identity still requires hashes. The old build's saved reader log records a successful inventory response for NbtAad, but that is not proof of a fresh storefront opening during this session.

## Timeline

| UTC | Event |
| --- | --- |
| 10:16:27 | Companion starts; bundled 0.1.5 verifies; catalog accepts zero releases |
| 10:16:30–43 | Adapter initially has only IPv6; usable Ethernet/IPv4 appears later |
| 10:16:48–53 | Diagnostic vehicle identification succeeds |
| 10:16:54–10:17:10 | Existing-SSH scan finishes; its result text is missing from the export |
| 10:17:18–19 | Relay activation through the saved local proxy reports success |
| 10:17:39 | SSH sign-in succeeds and Install opens |
| 10:18:04–21 | Upload, native preflight refusal and confirmed RAM cleanup |
| 10:18:24–29 | First reconciliation check; XML read exceeds the selected file-size limit |
| 10:19:31 | Reconnection succeeds |
| 10:19:35, 49 | Bluetooth bootstrap is blocked by the unresolved phone operation |
| 10:19:40, 56 | Two more reconciliation checks repeat the same XML limit failure |

## Findings

### 1. Persistent unload-test marker prevents the upgrade

**Blocking condition, confirmed.** Log lines 1620–1707.

The native rejection is `PM029: Unresolved installation state: /fs/sda1/opt/nbtpm/store-unload-attempt`. This is a deliberately retained marker from the live-unload experiment. A normal HU restart does not constitute review of that experiment.

Required next evidence: read the attempt, acknowledgement and result files with metadata; correlate their firmware/kit/library identity and recorded HMI start identity. The current export contains none of their contents. Do not delete or ignore the marker to force installation. Any later recovery adapter must preserve it and require positive evidence for its exact case.

Source: `nbt-plugin-manager/src/store_install.hpp`, `nbt-plugin-manager/src/store_unload.hpp`.

### 2. A confirmed native preflight refusal becomes an unknown-outcome phone lock

**Major application defect.** Log lines 1883–1900 and 2536–2544.

The phone saves MAY_HAVE_RUN before native execution. A validated refusal with all action counters at zero still throws; the catch only marks PREPARING as failed-before-execution. Consequently this known refusal is treated like a lost reply. The new lock also blocks Bluetooth bootstrap.

Fix: distinguish a strictly validated rejection before any native mutation from unknown completion. Use a dedicated correlated read-only precheck for definite no-mutation refusals. Zero action/publication/trial counters in an installation reply are insufficient: native preparation can archive records before those counters advance. Such execution failures require the exact baseline/artifact reconciliation; an incomplete reply stays unknown. This would reconcile the phone's failed operation; it must not clear the independent native unload-test marker.

Source: `StoreInstaller.java:52`, `MainActivity.java:180`, `StoreOperationState.java`.

### 3. Reconciliation does not collect the marker that actually blocked installation

**Major application defect.** Log STATES frames at 2358, 2997 and 3535.

STATES includes pending transaction, volume uncertainty and bootstrap lock, but omits `store-unload-attempt`, `store-unload-ack`, `store-unload-result` and the install-specific history. A check can report the familiar recovery flags absent without examining the actual refusal. It is therefore unable to explain or resolve this case.

Fix: bounded read-only collection of the relevant exact journals and their identities, with a separate state for a historical unresolved unload experiment. Do not equate absent generic markers with permission to mutate.

Source: `QnxReadCommands.STATES`, `StoreVerification.collect()`.

### 4. Reconciliation demands new files after an update that was refused

**Major workflow dead end.** Log file metadata at 2056–2080, followed by three repeated checks.

`filesConfirmed()` requires all nine installed files to match the selected new kit. This cannot become true for the intact old kit after a refusal before publication. The workflow offers the same check again without collecting the old/new transition evidence needed to classify the result.

Fix: identify exact approved old, new, mixed or unknown file sets and correlate the operation journal. A positively identified old set plus an authenticated pre-mutation rejection can explain the failed update. File equality alone must not certify a launch or remove native guards.

### 5. An older, larger XML file is classified as unreadable

**Major diagnostic defect.** Log lines 1947–1953, 2586–2592 and 3124–3130.

The installed XML is 45,600 bytes. The selected XML is 5,372 bytes. Verification allows only `expectedSize + 1`, so SSH aborts at 5,373 bytes and reports `SSH output limit reached`. This is an expected upgrade-size difference, not proof of transport failure.

Fix: check bounded metadata first and report a size mismatch explicitly; use a separate hard read budget when hashing an approved older version. Preserve output limits.

Source: `StoreVerification.java:67`.

### 6. Known persistent blockers are found after uploading the entire kit

**Major efficiency/reliability issue.** Log lines 866–1083 precede the refusal at 1707.

Nine payloads and the launcher are transferred and read back before the native helper discovers the persistent unload marker. RAM cleanup succeeds, but these transfers were unnecessary for this already-visible blocker.

Fix: a fixed read-only precheck before store-payload RAM upload, followed by the authoritative native checks again at execution. The early check is advisory and cannot replace native race checks.

### 7. Bluetooth bootstrap appears available while its handler refuses it

**Major UX issue.** Log lines 2536–2544 and 3071–3077.

The user presses Start temporary Bluetooth agent twice. Both actions are redirected to Install because the phone operation remains unresolved. No agent launch, Bluetooth service registration or phone Bluetooth connection attempt occurs. This log cannot determine physical Bluetooth compatibility.

Fix: make the button's enabled state and explanation agree with the operation gate, and guide directly to the relevant review. Resolve the incorrect phone rejection classification rather than bypassing the gate.

### 8. Final results and failed-operation records are missing from the log

**Major observability regression.** The log has 17 Started records, 15 Completed records, two ERROR records and zero Failed records.

Final result strings are rendered directly by `renderTask()` without `SessionLog.record()`. The export lacks the SSH search outcome and all three check summaries, including matched-file counts. New UI messages can be visible on the phone yet absent from the file requested for debugging.

Fix: record every terminal outcome once, with a correlated operation ID and typed completion state. Record a bounded redacted check summary/report reference. Preserve Started/Completed/Failed pairing across view replacement.

Source: `MainActivity.run()`, `MainActivity.renderTask()`, `CompanionActivity.renderTask()`, `RetainedTask`.

### 9. Memory dumps consume most of the bounded session export

**Minor observability issue.** HMI-memory event bodies account for about 114,208 of 169,754 bytes, roughly 67%. Installer memory is duplicated through the SSH observer and INSTALLATION recorder. The export says one older entry was discarded; its contents are not known from this file.

Fix: record one compact memory summary per stage, retain full optional dumps separately and avoid duplicate observer entries. Do not infer physical RAM use by adding virtual `/dev/mem` mapping rows.

### 10. Initial adapter readiness is presented as an operation exception

**Minor UX issue.** Log lines 48–75, then 106–115.

Initially eth0 has only an IPv6 link-local address and Android exposes no usable Ethernet Network. Later the app sees IPv4 10.89.71.20/24. The first Connect action fails immediately instead of presenting a waiting-for-link state.

Fix: distinguish adapter present, Android Network available and IPv4 ready. Explain the current requirement beside Connect and wait/recheck within a bounded readiness step. No fallback to an unrelated network.

### 11. Limited broadcast fails repeatedly without useful error details

**Minor diagnostic issue.** Log lines 98, 139, 172 and 2498.

Sending to 255.255.255.255 reports only IOException. Later vehicle identification succeeds, so this warning does not establish that all discovery paths failed. The export does not show errno/message or distinguish the other broadcast/unicast outcomes.

Fix: record a bounded redacted cause and selected network/interface, identify which fallback succeeded, and keep a single failed broadcast from looking like a total connection failure.

### 12. Reconnection repeats slow discovery without reusing a qualified hint

**Minor UX issue.** Existing-SSH scans take about 16 seconds; post-activation discovery takes about 17 seconds. Vehicle discovery adds about five seconds. Both successful sign-ins use the same observed HU address, and authentication itself takes about 0.6 seconds.

Fix: prioritize a previously verified address associated with the identified vehicle/link and verify its saved key. Use the bounded subnet scan as fallback. Never select an unrelated saved host or silently accept a changed key. Log candidate counts and final results.

### 13. Empty catalog has insufficient explanation

**Product limitation / diagnostic gap.** Log line 18 reports `0 parsable stable app releases`.

This proves zero accepted entries, not that GitHub has no releases at all. There is no total/skipped count or skip reason in the export. Installed NbtAad is independently present on the HU.

Fix: distinguish no published entries from releases rejected by schema/tag/asset rules. Keep installed inventory separate. No relaxation of package verification is required.

### 14. Missing status file is presented as possible missing installation

**Minor wording issue.** Log lines 2415–2421, 3054–3060 and 3592–3598.

`Manager status: absent (may not be installed yet)` refers to one status file. Plugin files, the helper and saved reader output are present. The message conflates file absence with installation absence.

Fix: report that no operation-status file has been produced, while displaying independently checked installation state.

### 15. Old setup receipts appear as current startup warnings

**Minor UX issue.** Log lines 24–37 and 2444–2457.

Historical HELPER ONLY and STARTUP BLOCKED receipts are shown again beside the newer 0.1.5 selection. Their old kit digest differs from the selected digest. Preserving history is useful; presenting it without a clear historical/current distinction is confusing.

Fix: retain these records in dated History, show their kit identity and reserve the primary warning for the current unresolved operation.

### 16. Strict loader-symlink diagnostics can be mistaken for corruption

**Diagnostic limitation.** Saved LOGS frames label `/usr/lib/ldqnx.so.2` as `unsafe_symlink`. The helper and installed reader have nevertheless executed successfully. This label does not prove the stock loader is broken or malicious.

Fix: describe an un-followed symlink as such. Where needed, collect bounded read-only link/target metadata under an explicit reviewed policy. Do not weaken path checks globally or change loader files.

### 17. Lifecycle logging cannot validate the rotation fix

**Minor observability issue.** Log lines 2438–2442 and 3609.

The destroyed message describes both possible behaviors instead of recording the branch taken. It omits Activity type, isChangingConfigurations, isFinishing, busy state and connection generation. A close/reopen and a configuration replacement cannot be distinguished reliably from these entries.

Fix: log those concrete fields and a session/controller ID. No replay is justified by lifecycle events.

### 18. Failed installation lacks an after-cleanup memory snapshot

**Minor diagnostic gap.** The installer records memory before upload and before execution. `StoreInstaller` takes its after-result snapshot only when `completed` is true, so the confirmed cleanup of this failed attempt has no matching after snapshot.

Fix: when transport remains usable and execution/cleanup completion is confirmed, take a bounded post-cleanup snapshot for a refused attempt too. Preserve uncertainty if the helper may still be running.

## Next work

1. Restore complete terminal-result logging and add read-only unload-journal export.
2. Identify the exact installed old/new kit and correlate the historical unload attempt, acknowledgement and result.
3. Classify validated no-mutation native rejections separately from missing replies.
4. Make reconciliation handle an intact approved baseline without pretending an upgrade already happened.
5. Add an early blocker check and accurate disabled-action reasons.
6. Test these cases with host fixtures before another car installation attempt.

No recommendation here is to delete `store-unload-attempt`, clear phone data, reset trial markers or keep pressing Install. The present native refusal prevented publication and launch; recovery must preserve that evidence.

## Implemented in APK 0.14.50

| Findings | Change | Remaining evidence |
| --- | --- | --- |
| 1, 3 | Bounded journal collection and strict native historical-unload qualification; all original records stay intact. | Target marker contents and a later positively unmapped HMI must pass checks. |
| 2, 4, 5 | Read-only refusals have their own phone phase. Reconciliation recognizes the exact predecessor and correlates operation-specific artifacts. Independent bounded reads hash the real 45,600-byte predecessor XML. | Native execution failures still remain unknown: zero protocol counters cannot exclude preparation archival writes. |
| 6 | RAM checker runs before the nine store payloads; blocked precheck transfers only the checker. Transaction checks repeat later. | Runtime QNX qualification remains pending. |
| 7, 10 | Bluetooth availability agrees with the operation gate and explains the blocker. Connect waits for an Android Ethernet network and IPv4. | Real phone network transitions and Bluetooth registration remain unqualified. |
| 8, 17 | Terminal results and failures are logged once with operation/controller IDs and actual lifecycle fields. | Configuration-change behavior still needs phone validation. |
| 9, 18 | One compact observed memory summary per stage, no duplicate full dumps; confirmed failure cleanup also gets an after snapshot. | No claim about graphics pools or the cause of the earlier scanner fault. |
| 11, 12 | Bounded discovery causes, candidate counts, durations and final outcomes; verified vehicle-associated endpoint hint precedes subnet fallback. | Host-key changes still refuse connection. |
| 13 | Total release records, visible entries and rejection categories are logged and reflected in empty state. | Valid packages must actually be published; validation is not relaxed. |
| 14, 15, 16 | Status-file absence, historical receipts and an un-followed stock-loader symlink receive accurate descriptions. | No loader/link edits or history deletion. |

No automatic retry, HMI restart, autostart enablement or journal deletion was added. This resolves the identified application defects; actual HU/UI health, successful upgrade and Bluetooth support require target evidence.

## Local validation

- Native POSIX installer, session-start and unload suites: 40 tests passed. Cases include retained valid unload evidence, same/newer HMI refusal, active mapping, orphan/malformed records, wrong identity, unsafe permissions/links and no-payload read-only review.
- Android broad discovery ran 257 tests. It exposed a stale status-copy assertion, a missing host-compile dependency, an import of a CLI-only fixture and restricted WSL access. The assertion/dependency and CLI import behavior were corrected; affected suites passed on rerun. The two TLS cases passed with local WSL access. CLI publication ran separately: four passed. Two Windows shell symlink cases remain skipped; native POSIX link tests passed.
- Focused collector/review cases include the actual 45,600-byte predecessor XML, malformed frames, bounds, changed connections, mixed files and mismatched operation artifacts. The 30 UX state cases and 18 catalog cases passed.
- Debug APK, instrumentation APK and Android Lint built. Final lint: zero errors, 31 warnings. APK v2 signature verified; all 26 packaged assets matched local inputs.
- APK SHA-256: `a71296754ceb2087a82bcb926e92e29a070e74cc630b18bf66af59d959aa2ae8`.

No physical phone, TalkBack, target Bluetooth registration, new HU installation or recovery qualification was performed. No files were staged or committed.
