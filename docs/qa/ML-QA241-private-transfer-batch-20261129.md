# QA241: fast private transfer and compact progress

Owner approved the progress mockup, removed its bottom explanatory note, and prioritized transfer speed. Baseline f0239f5c0053024e5740bded471aebfbfddb712e, PR200 draft, no merge or new version/APK.

## Confirmed cause and bounded change

The240 log had17PRIVATE_MOVE retention events and17MUSIC PRIVACY_CHANGE scan starts during a private batch;16finished scans total37625ms (overlapping file work), max7578ms, about1195audio each. Private-key changes previously invalidated and immediately rescanned both loaded provider modes per file. This is avoidable IO/CPU during copying, not proof that all observed wall time was caused by scanning.

The repository now owns a reference-counted private-move batch. Single-file public calls use the same hold; the session owns the hold across its entire distinct selection, including errors and cancellation. LibraryViewModel immediately cancels in-flight provider work, advances access epochs and clears old rows/identities/fingerprints. Only provider scanning is deferred. Explicit refresh, permission changes and MediaStore callbacks also respect the hold; queued callbacks are retained. On release each queued mode requests fresh validation. A new overlapping batch cannot consume or lose another owner's deferred work.

Late scans cannot publish across the active batch or a changed access epoch. A post-batch scan first reads committed private IDs from Room and waits until the existing private-key StateFlow contains those IDs. This closes the Room/Flow delivery gap, including failed public-source cleanup. Privacy changes cancel and rebind a stale wait; permission denial remains fail-closed. Unrelated external changes after the batch can legitimately require another reconciliation; do not claim exactly one scan under arbitrary concurrent mutations.

Verified copy/hash/fsync/readback, private-row commit, retryable public-source cleanup and per-file duplicate/report privacy proof are retained. No cached physical-independence certificate, shortcut deletion, parallel copies, version change or background completion guarantee was added. Reusing an unrelated-report proof without fresh physical identity verification was deliberately avoided.

## Progress without slowing the root screen

Phase/count progress has a separate StateFlow. The whole app still observes only busy/result/revision; phase updates are collected in the dialog itself. It shows processed/total, the current file/phase, actual error count and expandable stage details. No bottom explanatory paragraph, ETA, filenames, thumbnails or public TaskCenter records for private selections.

The visual card and dimming appear after300ms; the file operation never waits for this delay. A transparent modal input shield exists immediately, preserving the old prevention of concurrent taps. Completed batches do not flash a late card. Each run owns a fresh delay. Window attributes change only on visibility changes, not on every phase emission.

One privacy-safe BATCH log records counts and monotonic aggregate waiting/identity/copy/verify/privacy/commit/delete milliseconds, without IDs or paths. This separates copy/verification from report/cache cleanup in a future device log; it is not an existing Xiaomi runtime measurement.

## Verification

- Kotlin2.0.21 / coroutines1.9.0 / JUnit4.13.2 portable checks:11/11PASS. New gate/batch/privacy-barrier/session checks were first observed failing for missing behavior, then passed. Actual production Kotlin and FileBatch execute locally; the unused Android public-task reporting boundary throws if reached. No Android/device timing is claimed from these tests.
- New Android/JVM checks cover delayed/no-flash progress, per-run delay, final completion hiding, typed phone snapshot revocation, late publication and corruption during the verification phase preserving the original and rejecting a same-length damaged private copy.
- CI v2 quick-privacy selected:1022requiredIDs,0isolated; full Lint and androidTest compilation mandatory for this profile. Inventory adds12real checks; no previous assertion, timeout or skip is weakened. Full qualify/all-tests/old workflows are not requested.

CI338 /46270915658 on26dd98a04aa2901c2c1ca34b7b5aa34108f79e53:1022/1022unique JVM XML PASS,0fail/error/skip; androidTest compilation PASS. JVM ZIP SHA2567c1fae477f0809484b36fbac8a7c78324ae0a051f28ceefa8a496b5553f71754. Full Lint FAILED with one ProduceStateDoesNotAssignValue error in the earlier ArtistTracksSheet (123warnings). This is not a green gate.

The artist list now uses the existing project's explicit remembered-state/LaunchedEffect pattern. Worker dispatcher, cancellation on request change and synchronous identity fence remain. No Lint suppression or dependency change. Privacy quick now explicitly includes ArtistTracksSheetTest: this verifies that artist queue/playlist actions exclude newly private tracks, and adds one real check without broad isolated suites. Required1023,0isolated; full Lint and androidTest compilation remain mandatory. CI339 /46272924553 on exactc2ed7c36209b9b24ec0c473e34e68ffbd5bea731 /tree d4dfe05fdab3b9bef690240f47b8ef46d154af2a: terminalSUCCESS.1023/1023uniqueXML PASS,0fail/error/skip,0isolated/1freshworker; compile includingandroidTest PASS. FullAndroidLint0errors/123warnings/35information. Both artifact SHA256/ZIPCRC and original gate.validate_cases/coverage/worker markers independently verified. All16selected private-transfer/artist cases PASS. Label removed only after terminal. ARM64/perf/qualification not requested; no APK/signing/delivery/version bump/device timings. Compact receipts: docs/qa/evidence/ML-QA241-ci338-privacy.json and ML-QA241-ci339-privacy.json. The final checkpoint changes documentation only; app/build/test inputs remain identical to the tested SHA. Last delivery remains240(300);241 is not delivered, NOT_STABLE / DEVICE_QA_PENDING. Previous artist, navigation, waveform/backoff, source/recognition and other fixes remain. Lyrics research stays inactive. Actual device speed and existing duration/index/665-track issues remain unverified.
