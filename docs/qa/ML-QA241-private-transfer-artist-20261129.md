# QA241: transfer investigation and artist browser

Baseline reviewed: f6941aa1e498a5d5fba472b9129e3a0f1fdcff8d, PR200 draft. Last delivered APK remains 1.7.240(300). No merge, version change, signing or delivery in this work.

## CI

- 331 / 46254714559, c8e78e2b: SUCCESS, quick/JVM/ARM64/QA qualification; lint/perf skipped.
- 332 / 46256959337, 54952c22: FAILURE.
- 333 / 46257637732, f6941aa1: FAILURE. Both failures: LibraryModeScreensTest.playlistOpeningAndOverviewAddressSurviveColdProjectionAndLateTopRequest, ComposeTimeoutException at line90, 1101 bulk tests / one failure. Compilation succeeded. Do not label this a flaky test without evidence or reuse331 as current-head approval. Terminal333 label removed.

## Private transfer: observed, not an on-device speed benchmark

Owner log: 1.7.240(300), Xiaomi24116RACCG / Android16, exported29Nov14:28:52MSK. During14:27–14:28: 17 PRIVATE_MOVE retention markers and17 MUSIC PRIVACY_CHANGE scan starts; 16 finished scans total37,625ms, max7,578ms, about1195 audio rows each. These timings overlap file work: do not subtract them from wall time or call them per-file copy timings. No comparable before/after benchmark or per-stage file/byte timings exists.

Confirmed code path: PrivateMoveSession runs sequential runFileBatch. Each file does verified copy (SHA-256, fsync, second read), DuplicatePrivacyGuard.revoke, Room commit and public-source deletion, then another commit. Private keys change causes LibraryViewModel to invalidate/re-scan BOTH previously loaded modes even on Downloads. DuplicatePrivacyRetention also reads report shards and captures physical identities of report members for each file; computed caches and derived projections are invalidated each time. This is repeatable extra work by inspection, but its contribution to total transfer time has not been measured. No encryption is performed by PrivateFileStore; do not call its verification encryption.

Safe optimization direction: immediate per-file privacy exclusion must remain synchronous; aggregate/defer only expensive rebuilding and cache/report work after a proven batch privacy boundary. Never postpone blocking private identities, skip byte verification, or delete the source before the verified copy is committed. Need per-phase diagnostics to separate waiting for mutation gate / identity proof / copy / verify / privacy cleanup / commit / source deletion.

UI proposal only: compact dialog, completed-file count and real progress by committed files, current-file phase, expandable three-stage details (copy / verify / remove public original). No fabricated ETA, file names/thumbnails in public progress, background completion guarantee or unsafe cancellation. Preview values are examples. UI is not connected until owner accepts it.

## Artist browser implementation

Tap the performer credit in the modern public audio player to show available compositions from its full public metadata catalog. Collaboration credits can be selected independently. Whole-credit normalization uses case folding, Unicode normalization and deterministic Cyrillic transliteration: ЛСП/LSP and МУККА/MUKKA match; LSPX does not. No network lookups, fuzzy identity claims or changes to original metadata. Other stage-name translations/aliases cannot all be inferred by transliteration.

The sheet can append the complete current selection to the service queue and create a named playlist through existing root validation. It filters hidden/private/incomplete/non-audio rows, blocked URI aliases and duplicate saved URIs. Library generations are addressed before showing async results; privacy/access changes and root callbacks revalidate the actual rows at action time. Existing playback continues; opening the artist list does not replace its queue. No feature is exposed in private/trash/visibility-scoped viewers.

Ordinary conjunctions remain part of band credits (Король и Шут / Korol i Shut); searching for Шут alone must not match that band. The browser uses the supplied full public metadata catalog, never the player's fallback queue. The artist action remains unavailable while that catalog is empty; an old queue cannot silently become the full artist selection.

New checks cover transliteration/collaborations, substring rejection, revoked/hidden/private/missing files, deduplication, artist tap, enqueue/create callbacks and revocation disabling both actions. Existing failing playlist test also explicitly asserts the Back action really left the playlist before attempting to scroll its overview; no existing assertion or timeout was removed/relaxed.

The existing tracks-return regression waits through a semantics read, whereas the failing playlist predicate only reads LazyListState under a paused Robolectric looper. Align the synchronization (semantics read before checking both exact index0 and offset0); preserve every navigation/position/visibility assertion and10s timeout. This is a test-scheduling hypothesis until validated; no new production navigation fix is claimed.

CI334 /46259035997 was inadvertently triggered on the old f6941aa event snapshot while PR metadata caught up with the published ref. Its checkout and1140-ID plan were verified; it does not validate the artist feature. No signing/delivery or reuse of this stale run is permitted. The feature tree has1144 selected library IDs.

CI335 /46259658861 on5fc7bb0c: compilation PASS,1105bulk tests/one failure. The previously failing playlist regression and artist policy/tap/enqueue checks passed. ArtistTracksSheetTest failed with AppNotIdleException at the naming confirmation, after opening a second modal AlertDialog over the existing sheet; no save callback assertion was reached. Move naming into the same sheet (no second window), retaining every test assertion, timeout and worker arrangement. This tests the modal-root hypothesis rather than suppressing idling or increasing a timeout. No Android freeze is claimed from a Robolectric failure.

CI336 /46260662229 on753cf2be: terminal SUCCESS. Downloaded artifact15310850467 SHA25659e88679af5ad041110b78e0c9dfb7e2b0022d995ae635354fb2b5d48f43bbae, ZIP CRC valid, original gate.validate_cases verified1144/1144 unique XML,0failure/error/skip,39isolated/40workers. Artist list enqueue/create/revocation UI, artist tap/policy, playlist navigation and favorites Back all pass. The same-window naming fix passes with the unchanged test; no idling bypass/isolation/timeout change. No Lint/ARM64/APK in this quick run.

Final bounded audit changes only ordinary-conjunction parsing (with assertions for Король и Шут / Korol i Shut, rejecting Шут alone) and the artist browser's input catalog (no fallback to a possibly incomplete playback queue). The library/navigation production source and tests validated by336 are unchanged. These profile counts overlap and must not be added.

CI337 /46261896217 on82793ee20c139ee9ec0d892fbec429d467bc870f: terminal SUCCESS. Downloaded artifact15310317468 SHA256fa3ddefa7da2a6598227ae04a2af804bb50b98b22c245d3167273433434668a5, ZIP CRC valid, original gate.validate_cases verified845/845 unique XML,0failure/error/skip,15isolated/16workers. All4new artist cases passed, including the additional band-name assertions. Terminal label removed. This is focused quick validation, no Lint/ARM64/QA_ONLY or APK. Final documentation/evidence-only checkpoint does not change app/build/test inputs; do not rerun Gradle for it or reuse these quick results as an APK release receipt.

Outcome: artist browser implemented and checked; transfer slowdown investigated and UI proposal prepared. Private-transfer optimization/UI are not implemented. Earlier duration/waveform/index diagnostics and Xiaomi validation remain open. Last delivered240(300),241 not delivered, NOT_STABLE, lyrics research inactive. No Android device measurements available locally.
