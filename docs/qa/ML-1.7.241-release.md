# MediaLoader 1.7.241 (301) — QA candidate

29.11.2026: owner authorized release limited to four feedback items. Base 22b527cb2b1454502a99177c27aed30a6139874e, PR 200 remains draft; never merge.

- Music statistics: preserve chart offset independently of empty loading projection and retain list state for period/detail return.
- Now playing: two-line title slot and one-line artist slot; truncated title can be expanded/collapsed by tapping; new track starts collapsed.
- Shazam: five-second shared post-response spacing; adaptive 429/Retry-After and cancellation unchanged.
- Photo viewer: toggle full-sensor orientation for photos, restore prior mode on second tap or exit, leave video behavior and originals untouched. Xiaomi physical rotation requires device QA.

QA v2 playback profile covers affected player, stats and recognition throttle/retry tests. No stable claim; original DomEnota signature and verified Drive delivery required before marking QA_DELIVERED. Device acceptance pending.
