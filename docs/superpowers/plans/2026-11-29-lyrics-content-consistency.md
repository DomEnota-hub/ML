# Lyrics provider content consistency

> **For agentic workers:** Execute inline using superpowers:executing-plans; review the final diff independently.

**Goal:** Prevent automatic selection of a timed supplier version when the same record supplies a different ordinary text.

**Architecture:** Keep metadata matching and both original selectable versions. After a unique metadata match, compare the supplied ordinary and timed text when both exist. Conflicting words require the existing explicit selection path; background lookup skips ambiguity.

**Tech stack:** Existing Kotlin/JVM, Java Normalizer, existing provider tests; no added app dependency.

**Spec:** Exact ordered word agreement after NFC, locale-independent lowercase, ё/е folding and punctuation/whitespace separation. Word boundaries remain significant. Comparison never rewrites stored/displayed text or timestamps. Missing ordinary text preserves existing timed-only behavior. Instrumental and metadata ambiguity handling are unchanged.

## Global constraints

- Existing working branch and technical PR; no merge, version bump, signing or APK delivery.
- No owner text, audio or private research payload in the source commit.
- No learned-model, alignment-gate, cache, permission or transport changes.
- Existing manual variant selection and timed blank pauses remain intact.

## Review focus

- Metadata uniqueness cannot override conflicting words in one supplier record.
- Case, punctuation, line breaks and ё/е differences allow equivalent words without altering originals.
- Concatenating two words must not make them equivalent to one word.
- Timed-only and plain-only responses continue to work.
- Rejecting automatic selection must preserve both manual variants.

## Task 1 — regression and minimal policy fix

Files: LrclibLyricsProvider.kt, LrclibLyricsProviderTest.kt, required-jvm-tests.json.

- [x] Add regressions for contradictory supplier fields, equivalent formatting, word boundaries and missing alternative fields.
- [x] Run the real provider/parser/matcher and test bodies locally with the pinned Kotlin compiler; observe the contradictory-fields regression fail before implementation.
- [x] Add the content agreement guard after unique metadata matching, using a private bounded normalizer.
- [x] Run all provider test bodies locally and reconcile exact JVM inventory.

## Task 2 — verification and retention

- [x] Independently review the generic source/test diff.
- [ ] Publish only generic source/test/plan changes from the verified live parent, excluding prior private research documentation.
- [ ] Run one CI v2 quick-playback on the exact new source and wait for terminal result; fix any actual failure.
- [ ] Retain proof and update the existing working summary/comment. Keep the release hold and research limits explicit.

## Ledger

Ruling: A conflict blocks automatic choice rather than silently preferring either text — metadata cannot resolve a contradiction in content; existing manual selection already handles ambiguity.

Ruling: Local JVM reproduction uses the actual Kotlin provider/parser/matcher and existing JUnit test bodies with supplied clocks; Android runner annotations are removed only in a scratch test copy. This is not Android QA; the unchanged CI v2 profile remains required.

Verification: local Kotlin2.0.21/JUnit4.13.2 observed 2 assertion failures before the fix, then15/15PASS afterwards. One existing JDK URL-constructor deprecation warning remains unchanged. Static independent review approved the diff and exact10provider+5parser/matcher identities. CI812-case playback remains pending.
