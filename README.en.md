# CrudoCam

[Español](README.md)

An experimental Android camera: it captures a single RAW exposure and develops it with its own pipeline. When the device exposes no usable RAW format, it captures `YUV_420_888` after the vendor ISP and surfaces that as `ISP` mode in both the interface and the metadata.

Every image keeps its provenance explicit. The project does not implement HDR, multiframe capture, its own noise reduction, sharpening, filters, beauty mode, or AI enhancements. In other words, it skips what modern Android cameras usually do.

## Status

Technical prototype. The YUV fallback was tested on a Motorola moto g24. The `RAW_SENSOR`, `RAW10`, `RAW12`, and `RAW14` paths have implementations and automated tests, but they have not been validated end to end on a phone with usable RAW support.

There is no signed build and no store release. APKs from this repository are development builds. Read [the verified status](docs/VERIFIED_STATUS.md) before treating an automated test as real hardware support.

## What it does

- Opens the main rear camera at roughly 1× and can switch to a regular RGB front camera.
- Prefers `RAW_SENSOR`, `RAW10`, `RAW12`, and `RAW14`, in that order.
- Falls back to `YUV_420_888` and labels it `ISP`.
- Saves one final exposure per shutter press; precapture only meters AE/AWB.
- Reuses one Camera2 session for several captures.
- Develops and saves JPEG to `Pictures/CrudoCam` through MediaStore.
- Includes a gallery, zoom viewer, share, and delete.
- Configures grid, level, volume buttons, resolution, JPEG quality, sound, vibration, gallery order, geolocation, and accessibility options.

## Requirements

- Android 10 or later (`minSdk 29`).
- At least one usable camera and camera permission.
- Enough memory to copy and process a full capture.

RAW access depends on what each device's Camera2 HAL publishes. Installing the app does not guarantee a RAW path.

## Build

Requires JDK 17 and Android SDK Platform 37, with `local.properties` or `ANDROID_HOME` configured.

```bash
./gradlew test
./gradlew :app:lintProdDebug
./gradlew :app:assembleDevDebug :app:assembleProdDebug
```

On Windows use `gradlew.bat`. APKs land in `app/build/outputs/apk/`.

There is no release signing configuration. Distributing your own APK requires a key outside the repository.

## Test on hardware

JVM tests do not exercise the HAL, the sensor, or the ISP. Use the `dev` variant and follow the [physical validation protocol](docs/DEVICE_VALIDATION.md). A path is not hardware-validated just because fixture tests pass.

## Architecture

`:core-model` (frames, metadata, provenance), `:camera` (Camera2, endpoint selection, 3A), `:pipeline` (RAW/YUV to RGB8), `:storage` (JPEG, EXIF, MediaStore), `:app` (Compose UI), and `:tools:device-probe`. Details in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Known limits

- RAW has not been validated physically end to end.
- Color depends on metadata that some vendors omit.
- No DNG output for packed RAW formats.
- No HDR, night mode, multiframe capture, or NDK processing.
- No reproducible or signed release builds.
- Real compatibility must be checked per phone model.

## Privacy

No internet permission, accounts, cloud, ads, or telemetry. Preferences, catalog, and diagnostics stay in the app's private storage; final JPEGs go to `Pictures/CrudoCam`. Geolocation is off by default and, when enabled, writes EXIF coordinates into the JPEG.

## License

Copyright 2026 Gabriel Romero. [Apache License 2.0](LICENSE).
