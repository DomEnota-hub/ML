# Android stage 13 experimental acceptance

Baseline: 1.7.275 / 335, 4a50968e2e0f05794078d93cb7ed898c1e57a1c8, CI65 116/116 and CI66 build. Owner approved device pilot before independent timing corpus is available. Keep developer opt-in and ordinary LRC unchanged. No general timing acceptance claimed.

## Provenance and boundaries
- Stage 13 handoff: Lyrics_Alignment_Lab_stage13.zip, 46990 bytes, SHA-256 3d875e891cc7be21510a54241838f8722bd0eee72579f4a86b24036f35944d90. Exact archive restored via owner Drive; local byte SHA-256 verified. 18 entries, includes predict.py, engine/run_tifa.py, engine/uvr_native.py, engine/ort_g2p.py, ResearchPartialAligner.java.
- Pinned GigaAM v3 INT8: ceb61454e2e1a2dec5872cbac1de0fe0a4271d1148f6b26b5bda53ff30a12acd (224721181 bytes).
- UVR MDXNET 9482: 9d78f8566fa8198065214ab628be1de966a500c57786695aa4b13e2b27a7727d (29704738 bytes).
- TIFA Russian archive: 8104b1dd1f3b2fa563bd2f83a5f0c1be04e6537762c46587f816d970be09e531 (156865807 bytes). Archive includes dictionary and G2P. Drive metadata confirms these three pins, not local inference or distribution rights.
- Reference comparator: GigaAM original mix anchors, local windows +/-1000ms constrained by adjacent anchors, length 1–25s, AP between words and edges, then TIFA on mix and optionally UVR vocal. VED excluded. Preserve source text; unsupported symbols/words reject. All resulting intervals remain drafts until independently validated. Never mark forced path as authoritative LRC. No user audio/text upload.

## Work order
1. Preserve the existing experimental developer gate and coordinator admission/cancellation/cache guarantees. Add phase timing/process-wide memory observations and draft/trusted/missing counts to the existing GigaAM executor, explicitly label old engine QA4. No inference algorithm changes in this checkpoint.
2. Restore exact stage13 archive, audit model licenses and original input/output preprocessing. Determine mobile-compatible TIFA export or equivalent runtime against the reference scripts, not a substitute model. Validate tensor/phoneme and timing parity on held reference inputs.
3. Implement bounded stereo PCM and UVR separation with preserved playback clock, overlap/stitching parity, memory/cancellation limits; retain GigaAM original-mix anchors. Add exact local windows, G2P/AP and TIFA refinement with fail-closed boundaries. Separate revision and experimental draft cache; no ordinary LRC overwrite. Sequential sessions and bounded temporary buffers. Verify no work when developer gate disabled.
4. Add diagnostics for each model, stage durations, resource samples and line coverage (not accuracy). Verify targeted tests and lint/build once port is complete. Deliver separately identified experimental APK for phone. Check known songs, long tracks, repeats, instrumental gaps, wrong text, cancellation, restart, memory and playback. No gallery edits. Independent timed corpus remains needed for numeric timing accuracy.

Current state: SOURCE_RESTORED / LOCAL_AP_CORE_PORTED / TIFA_EXPORT_PENDING / NOT_INTEGRATED / CI_NOT_RUN.

## Restored-source checkpoint
- TIFA archive verified locally; contains 158588423-byte model.pt (PyTorch state dict), vocabulary, 20.5 MB dictionary, ONNX encoder/decoder G2P. The reference uses 8 JEBF joint-attention layers with 8 heads, 64 dimensions, 48 kHz mono, FFT2048/hop480, Slaney mel80, reflect pad784. Its 523-weight functional implementation must be exported or otherwise faithfully ported and validated against native reference; model.pt cannot run in ORT Android as-is. Python onnx package absent; attempted install failed. No export claimed. UVR model locally verified against pin. UVR reference uses 44.1 kHz stereo, N4096/H1024/T256/F2048, 4 real/imag planes, periodic Hann, reflect padded STFT, zero Nyquist, normalized overlap-add, 257024-sample core, exact output length. No model redistribution or new runtime introduced.
- Stage13LocalAp ports local window bounds, AP insertion, float32 gap/token DP, tie order, traceback with cancellation and allocation limits. Additional fail-closed invalid anchor checks. Not yet connected to inference. Seven targeted JVM tests added but not executed; CI inventory registration is still needed before the combined run. No change to gallery, developer toggle, playback, authoritative LRC or version.
