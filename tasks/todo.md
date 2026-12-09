# Camera2 / RAW release iteration

- [x] Record baseline tests, lint, builds, benchmark availability, ADB, and module flow.
- [x] Fix screen-flash preview composition, presentation acknowledgement, restore outcome, and
  cancellation finalization; add tests.
- [x] Fix AE mode application and tagged precapture causal boundary; add sequence tests and
  diagnostics.
- [x] Separate front preview mirroring from saved-output mirroring; test orientation and gallery
  behavior.
- [x] Replace glyph controls, implement left-handed ordering, improve flash feedback, queue/job
  labels, accessibility, and responsive layout.
- [x] Instrument capture/RAW timing and memory in dev-only diagnostics.
- [x] Add deterministic golden fixtures and a warmup/iteration/p50/p90 JSON benchmark.
- [x] Fuse RAW orientation/mirror and eliminate hot-path allocations/read dispatch while preserving
  byte-exact output.
- [x] Measure and decide parallel bands, sRGB LUT, and bounded buffer pooling.
- [x] Update README, architecture, verified status, device validation, contributing, and CI.
- [x] Run the complete requested verification matrix and review the final diff.

Hardware-only validation remains pending because no Android device was visible to ADB.
