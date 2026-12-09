# Implementation Plan: Camera2 correctness, RAW performance, and release readiness

## Overview

This iteration preserves CrudoCam's single-exposure RAW/YUV provenance contract while fixing
screen-flash lifecycle and causal precapture, separating mirrored front preview from saved output,
removing measured RAW hot-path allocations and transform buffers, improving capture UX, and
finishing reproducible diagnostics, CI, and release documentation.

## Architecture decisions

- Keep `CameraViewport` as the stable bottom layer and render screen flash as a top-level white
  overlay; acknowledge two rendered UI frames with a defensive timeout.
- Model acquisition and screen-flash restoration as separate outcomes so a valid captured payload
  survives a restoration acknowledgement failure.
- Establish the AE/AWB convergence boundary from the tagged precapture request completion, never
  from a preview snapshot sampled before that request.
- Mirror every usable front preview in `TextureView`; mirror saved pixels only from
  `mirrorSavedSelfies`, in the app-owned RAW/YUV conversion.
- Preserve the reference RAW implementation as a test oracle while the production implementation
  writes directly to final oriented RGB storage with primitive channel math and a specialized
  sample reader.
- Add deterministic generated fixtures and correctness/performance reports; do not enforce wall
  clock thresholds in CI.

## Task list

### Phase 1: Baseline and contracts

- [x] Task 1: Record repository, documentation, module flow, baseline verification, ADB availability,
  and the existing RAW allocation/pass map.
- [x] Task 2: Add explicit screen-flash restore/cancellation results and causal precapture models
  with JVM sequence tests.

### Checkpoint: Correctness contracts

- [x] Targeted app/camera tests pass.
- [x] Camera2 request/result and cancellation ownership are explicit.

### Phase 2: Camera and UI correctness

- [x] Task 3: Keep preview mounted through screen flash, acknowledge presentation, and make restore
  non-destructive.
- [x] Task 4: Apply and confirm AE mode, tag precapture, gate convergence after its completion, and
  extend flash diagnostics.
- [x] Task 5: Mirror front preview independently of saved output and validate the orientation matrix.
- [x] Task 6: Replace text glyph controls with icons, make left-handed layout effective, improve
  flash feedback and queue/job states.

### Checkpoint: Capture experience

- [x] App and camera unit tests pass.
- [x] Dev debug compiles and preview attachment policy is covered.

### Phase 3: Measured RAW pipeline

- [x] Task 7: Add stage/allocation/memory instrumentation and deterministic fixture benchmark JSON.
- [x] Task 8: Fuse RAW RGB emission with rotation/mirror, specialize readers, hoist constants, and
  remove per-pixel objects while retaining a byte-exact reference path.
- [x] Task 9: Measure serial/parallel, pow/LUT, and bounded buffer reuse; enable only improvements
  supported by local benchmark evidence.

### Checkpoint: Equivalence and performance

- [x] Golden SHA and reference/optimized comparisons pass for CFA, crop, shading, scale, rotation,
  mirror, and packed RAW cases.
- [x] Benchmark records warmup, iterations, p50, p90, peak heap estimate, and output SHA.

### Phase 4: Release gate

- [x] Task 10: Expand dev diagnostics, documentation, and CI release build/golden smoke coverage.
- [x] Task 11: Run full tests, prod lint, all requested builds, available physical validation, and
  review the final diff for generated files or secrets.

Physical validation was unavailable because `adb devices -l` reported no connected device; the
exact commands and remaining hardware matrix are recorded in `docs/DEVICE_VALIDATION.md`.

## Risks and mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| HALs report nullable or non-standard 3A states | High | Bounded state machine with causal boundary, timeout, diagnostics, and null-state tests |
| Lifecycle cancellation loses an acquired frame | High | Separate acquired payload from UI restore outcome and finalize every accepted job |
| RAW optimization changes pixels | High | Retain reference oracle and require byte-for-byte SHA equivalence |
| Pooling retains very large images | High | Only adopt bounded leases after measured benefit; trim on memory/config changes |
| Parallel RAW workers starve Camera2/JPEG | Medium | Keep one photo in pipeline and cap injected internal bands at four only if faster |
| No connected RAW-capable device | High | Clearly separate fixture/JVM evidence from physical validation |

## Open questions resolved by measurement

- Internal band parallelism remains disabled pending representative Android contention evidence.
- The exact-threshold sRGB lookup is byte-identical over the exhaustive 16-bit input test and faster.
- A bounded large-buffer pool remains disabled because retaining 36-144 MB is unjustified for the
  single-heavy-job queue without physical GC evidence.
