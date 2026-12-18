# Changelog

All notable changes to this project are documented in this file. The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project follows [Semantic Versioning](https://semver.org/).

## [0.1.3] - 2026-12-18

### Changed

- Peer dependencies narrowed from `*` to `react` >= 19.0.0 and `react-native` >= 0.80.0.

## [0.1.2] - 2026-12-18

### Fixed

- README: the benchmark chart and links now work on npm.

## [0.1.1] - 2026-12-18

### Changed

- iOS: colors are converted to sRGB once instead of twice, and not at all when the decoded image is already sRGB. Output is unchanged; writing a 12 MP photo takes about 6 ms less.

## [0.1.0] - 2026-12-18

First release.

### Added

- `prepareJpeg(options)` TurboModule for iOS and Android (New Architecture only).
- Downsample on decode, EXIF orientation, sRGB output, alpha flattened on white.
- Options `quality` (80), `maxSide` (2560), `keepJpeg` (false), `stripLocation` (true), `outputDirectory`, `fetchTimeout` (60 s, iOS `ph://`).
- iOS `ph://` assets streamed to disk with `PHAssetResourceManager`, with a stall timeout.
- Location removal: GPS removed from kept JPEGs; a JPEG is kept only when every segment is on an allowlist, otherwise it is re-encoded.
- Android: mirror fix for HEIC photos, Ultra HDR gain map dropped on Android 14+.
- Cleanup of output files older than 24 hours in the default directory.
- Error codes `SOURCE_UNAVAILABLE`, `UNREADABLE`, `ENCODE_FAILED`, `INVALID_OPTIONS`.

[0.1.3]: https://github.com/OrestLue/react-native-image-encoder/releases/tag/v0.1.3
[0.1.2]: https://github.com/OrestLue/react-native-image-encoder/releases/tag/v0.1.2
[0.1.1]: https://github.com/OrestLue/react-native-image-encoder/releases/tag/v0.1.1
[0.1.0]: https://github.com/OrestLue/react-native-image-encoder/releases/tag/v0.1.0
