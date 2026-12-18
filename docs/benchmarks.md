# Benchmarks

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="benchmark-dark.svg">
  <img alt="Time and peak memory per image for react-native-image-encoder, react-native-compressor and @bam.tech/react-native-image-resizer" src="benchmark-light.svg">
</picture>

## Setup

- iPhone 17 simulator, iOS 26.5, on an Apple M4 Mac (macOS 27.2, Xcode 27.0). Not a real device: absolute times and memory on a phone will differ.
- Example app built in Release (`example/src/Benchmark.tsx`).
- Libraries: react-native-image-encoder 0.1.0, react-native-compressor 2.0.6 (with react-native-nitro-modules 0.37.2, which it requires), @bam.tech/react-native-image-resizer 3.0.11.
- expo-image-manipulator and react-native-nitro-image are not included, because they need an extra runtime (Expo modules, Nitro).
- Inputs, bundled with the example and made by `scripts/generate-samples.swift`. All are landscape images stored with EXIF orientation 6, so they must come out portrait:
  - 12 MP JPEG, 4032x3024, 6.2 MB
  - 12 MP HEIC, 4032x3024, 6.3 MB
  - 48 MP JPEG, 8064x6048, 10.2 MB
- Same target for every library: longest side 2560, quality 80 (0.8 for react-native-compressor).

| Library | Call |
| --- | --- |
| react-native-image-encoder | `prepareJpeg({ uri, quality: 80, maxSide: 2560 })` |
| react-native-compressor | `Image.compress(uri, { compressionMethod: 'manual', maxWidth: 2560, maxHeight: 2560, quality: 0.8, output: 'jpg', returnableOutputType: 'uri' })` |
| @bam.tech/react-native-image-resizer | `createResizedImage(uri, 2560, 2560, 'JPEG', 80, 0, undefined, false, { mode: 'contain', onlyScaleDown: true })` |

## Method

- Each library runs once as a warm-up, then 5 times per input, one call at a time, with a 700 ms pause between calls. The table shows the median of the 5 runs.
- Time is measured in JavaScript from the call to the resolved promise.
- Memory: `scripts/benchmark/footprint.c` reads the app's physical footprint (`ri_phys_footprint` from `proc_pid_rusage`, the value Xcode shows as "Memory") from the host every 2 ms. The app posts the start and end of each call to `scripts/benchmark/server.py`. "Peak memory" is the highest footprint during the call minus the median footprint in the 300 ms before it.
- Output size, dimensions, EXIF orientation and GPS are read from the output files with exiftool (`scripts/benchmark/analyze.py`). "Orientation correct" means the image displays portrait. The pixels were also checked: the marker in the stored top-left corner ends up top-right in every output.
- Quality sweep: one run per quality on the 12 MP inputs, react-native-image-encoder and react-native-compressor only.

## Results

| Input | Library | Time, ms | Peak memory, MB | Output | Size | Orientation | GPS in output |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 12 MP JPEG | react-native-image-encoder | 206 | 79 | 1920x2560 | 1380 KB | correct | removed |
| 12 MP JPEG | react-native-compressor | 260 | 147 | 1920x2560 | 1486 KB | correct | kept |
| 12 MP JPEG | @bam.tech/react-native-image-resizer | 97 | 84 | 1920x2560 | 1379 KB | correct | removed |
| 12 MP HEIC | react-native-image-encoder | 329 | 86 | 1920x2560 | 1343 KB | correct | removed |
| 12 MP HEIC | react-native-compressor | 325 | 147 | 1920x2560 | 1468 KB | correct | kept |
| 12 MP HEIC | @bam.tech/react-native-image-resizer | 403 | 97 | 1920x2560 | 1343 KB | correct | removed |
| 48 MP JPEG | react-native-image-encoder | 428 | 80 | 1920x2560 | 355 KB | correct | removed |
| 48 MP JPEG | react-native-compressor | 1237 | 569 | 1920x2560 | 346 KB | correct | kept |
| 48 MP JPEG | @bam.tech/react-native-image-resizer | 157 | 42 | 1920x2560 | 331 KB | correct | removed |

All 5 runs, time in ms and peak memory in MB:

| Input | Library | Time | Peak memory |
| --- | --- | --- | --- |
| 12 MP JPEG | react-native-image-encoder | 253, 206, 205, 205, 216 | 79.5, 79.5, 79.4, 79.5, 79.5 |
| 12 MP JPEG | react-native-compressor | 254, 273, 263, 260, 260 | 147.4 (all 5) |
| 12 MP JPEG | @bam.tech/react-native-image-resizer | 99, 74, 83, 97, 99 | 84.1, 84.1, 84.0, 84.0, 84.1 |
| 12 MP HEIC | react-native-image-encoder | 279, 285, 329, 364, 359 | 75.8, 75.6, 93.4, 85.7, 90.8 |
| 12 MP HEIC | react-native-compressor | 297, 338, 299, 325, 337 | 147.5 (all 5) |
| 12 MP HEIC | @bam.tech/react-native-image-resizer | 399, 421, 450, 390, 403 | 97.8, 100.2, 97.2, 86.8, 95.7 |
| 48 MP JPEG | react-native-image-encoder | 382, 505, 475, 428, 411 | 79.6, 79.6, 80.1, 79.6, 79.6 |
| 48 MP JPEG | react-native-compressor | 1025, 1073, 1237, 1307, 1269 | 568.6, 568.1, 568.7, 568.7, 568.7 |
| 48 MP JPEG | @bam.tech/react-native-image-resizer | 136, 143, 157, 162, 179 | 42.0, 42.2, 42.1, 42.2, 42.0 |

### Quality sweep

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="benchmark-quality-dark.svg">
  <img alt="Output size at quality 50, 80 and 92 for react-native-image-encoder and react-native-compressor" src="benchmark-quality-light.svg">
</picture>

| Input | Library | q50 | q80 | q92 |
| --- | --- | --- | --- | --- |
| 12 MP JPEG | react-native-image-encoder | 467 KB | 1380 KB | 1827 KB |
| 12 MP JPEG | react-native-compressor | 778 KB | 1486 KB | 1544 KB |
| 12 MP HEIC | react-native-image-encoder | 484 KB | 1343 KB | 1783 KB |
| 12 MP HEIC | react-native-compressor | 761 KB | 1468 KB | 1530 KB |

## Reading the numbers

- react-native-image-encoder uses about the same memory for a 12 MP and a 48 MP photo (79 and 80 MB), because it decodes straight to the output size.
- react-native-compressor decodes the full image first: 147 MB for 12 MP and 569 MB for 48 MP. Its output size changes with quality, but less than the quality value suggests (1486 KB at 80, 1544 KB at 92). It keeps the source GPS in the output.
- @bam.tech/react-native-image-resizer was the fastest on both JPEGs and used the least memory on the 48 MP JPEG. On HEIC it was the slowest. It applied the EXIF orientation correctly in this test, although its README lists orientation on iOS as a known issue (#402). Its output has only basic EXIF tags (orientation, resolution, size) and no color profile.
- Output sizes at quality 80 are close for all three libraries.

Raw data: [benchmark-results.json](benchmark-results.json). Charts are drawn from that file by `scripts/benchmark/charts.py`.

## Reproduce

See "Benchmark" in [CONTRIBUTING.md](../CONTRIBUTING.md).
