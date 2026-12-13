# QA-263 follow-up — gallery and player regression candidate

Scope: follow-up to 1.7.263 (323), without changing version or signing. This is a candidate, not a stable release.

## Changes
- Keep the selected video renderer outside the lazy pager. The exact admitted media identity and engine generation own the PlayerView; queue refreshes do not detach it. Preserve pause, aspect, seek, navigation and first-frame state. Diagnostics: PLAYER_VIEW_CREATED/RELEASED, PLAYER_VIDEO_SIZE, PLAYER_POSITION_DISCONTINUITY.
- Retain an exact completed OCR generation and its retry budget through temporary catalogue waits. Access, privacy and manual retry remain distinct fences.
- Suspend inactive gallery projection work; reuse exact completed inputs, never a removal-only bridge. Stop observing the separate audio analytics catalogue when there is no Music/collection/viewer demand.
- SQLite startup catalogue: exact verified source generation, full album summaries, bounded pages for all ordinary albums, All/Videos/Favorites; ordinary Archive membership participates in the durable fence. Never expose a row in ordinary Archive. Media actions remain gated by the canonical authorized inventory.
- Keep existing per-row fingerprint reuse, coalesced observer notifications, incremental identity/album caches and transactional SQLite delta reconciliation. Bound newly required physical checks to four workers per batch; reject failed collection queries rather than publishing an incomplete generation as complete.
- Reuse the immutable visibility denial set and avoid unnecessary empty-Archive filtering.
- Report reasons for startup proof/cache misses, writes, and player lifetime changes.

## Limits
No speculative gallery is shown on unknown permission/privacy, a changed provider stamp, an unverified journal, legacy hidden/restored locators, or an incompatible cache. The first launch after the fence schema update rebuilds the derived cache. Full provider enumeration is still required on cache misses; a verified snapshot does not imply a provider-side delta query. The canonical mixed-kind identity safety check and exact-address validation remain authoritative for actions. The SQLite presentation route is independent for verified warm starts, not a replacement for every canonical cold-start action.

## Acceptance
- CI: lint, Core, App, UI on the same SHA. Do not automatically build/sign/release.
- Real device: compare cold/warm first frame and complete album count against 1.7.263; all 62 accessible albums (or the current actual count) appear, no empty flash on routine refresh. Verify startup logs and real timings, not just test green.
- Play several local videos from Gallery and Downloader; pause for at least 30s during a catalog update, then seek/resume/switch. One PlayerView per exact selection, no unexplained discontinuity, no stretching. Explicit retry/source change may replace the view.
- Check privacy and archive transitions, deletion and permission revocation; no cached hidden media exposed. Check OCR unchanged catalog does not rerun and manual retry works.

No device timings or compile success claimed before evidence.
