# Follow-up: display projection separation (11 December 2026)

Base: Codex verified 372d66b70de2faf83ad676c186dd3072fd7a44ac. Its 109 JVM/Robolectric tests and lint evidence were not rerun on an unchanged tree.

## Consumer map

* Mixed LibraryIndex.display: MediaLoaderApp's mixed read model, audio browse/queue and appItems used by visual duplicate reports; mixed refs also remain in collection, history, OCR, alias reconciliation and administrative paths. These consumers keep their original inputs. Do not remove mixed index or weaken guards.
* VisualCatalogQueries.display: ordinary Gallery APP/PHONE rows, references and device buckets, with the existing visibility/access/archive filters in GalleryVisualState. The mixed index no longer builds visual lists/buckets; the visual worker no longer eagerly builds the mixed display. Empty archive reuses the admitted references.
* GalleryAlbumSnapshotCache: GalleryReadModel restore/build/persist via GalleryBrowseInventory; AppAudioIdentityCacheTest exercises exact source, receipt, cover rebinding and warm delta. Its stored counts/positions and warm album delta are not equivalent to VisualProviderCatalog's provider metadata rows. Retained until actual measurement demonstrates redundancy.
* GalleryStartupCatalog: existing APP preview and its durable proof. PHONE uses VisualProviderCatalog and a guarded read-only preview; do not infer APP preview eligibility from the PHONE path.
* Mixed collections, audio, duplicate reports, history, OCR and service operations still have independent access validation. No real files or history deleted. No permission/visibility/recovery gate changed.

## Evidence

Local Kotlin harness compared exact previous LibraryDisplayInventory source and the new source (blob 4ee3eb77511374c8aa19bdb16c80a9b121d96147), actual UnifiedMediaLibrary and GalleryLibraryState from QA-264, with Room annotations stripped from data-only declarations. 3,072 APP/PHONE/scope/selection comparisons passed across subsets, reversed order, external assignments, hidden scopes, albums, cover, favorites and video rows. Mixed display parity also passed. Synthetic fixture, not device/provider measurement; this does not prove Compose lifecycle or Android access revocation. Expanded existing LibraryDisplayInventoryTest and LibraryReadModelMaterializationTest to assert parity on actual access-filtered generations; execute in next targeted CI. No Android compile, Lint, emulator or APK executed in this follow-up environment.

Remaining: integrate separately prepared user fixes, verify targeted CI on combined tree, then explicit build/signing authorization and Xiaomi QA (three cold and three warm runs, COUNT compatibility, delta=true, visibility and viewer regressions). APP preview is not claimed to be independent of all legacy admission conditions.
