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
- Inputs, made by `scripts/generate-samples.swift` and copied into the app's `Documents/bench-input` folder. They are not read from the app bundle: React Native loads bundle images with `UIImage imageNamed` (`RCTLocalAssetImageLoader`), which caches the decoded image, so @bam.tech/react-native-image-resizer would skip decoding after the warm-up. All inputs are landscape images stored with EXIF orientation 6, so they must come out portrait:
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
| 12 MP JPEG | react-native-image-encoder | 196 | 79 | 1920x2560 | 1380 KB | correct | removed |
| 12 MP JPEG | react-native-compressor | 254 | 147 | 1920x2560 | 1486 KB | correct | kept |
| 12 MP JPEG | @bam.tech/react-native-image-resizer | 204 | 85 | 1920x2560 | 1380 KB | correct | removed |
| 12 MP HEIC | react-native-image-encoder | 271 | 88 | 1920x2560 | 1343 KB | correct | removed |
| 12 MP HEIC | react-native-compressor | 280 | 147 | 1920x2560 | 1468 KB | correct | kept |
| 12 MP HEIC | @bam.tech/react-native-image-resizer | 263 | 94 | 1920x2560 | 1343 KB | correct | removed |
| 48 MP JPEG | react-native-image-encoder | 284 | 79 | 1920x2560 | 355 KB | correct | removed |
| 48 MP JPEG | react-native-compressor | 735 | 568 | 1920x2560 | 346 KB | correct | kept |
| 48 MP JPEG | @bam.tech/react-native-image-resizer | 255 | 89 | 1920x2560 | 355 KB | correct | removed |

All 5 runs, time in ms and peak memory in MB:

| Input | Library | Time | Peak memory |
| --- | --- | --- | --- |
| 12 MP JPEG | react-native-image-encoder | 198, 196, 192, 195, 197 | 79.5, 79.9, 79.4, 80.2, 79.5 |
| 12 MP JPEG | react-native-compressor | 257, 254, 248, 251, 257 | 147.4, 147.4, 147.4, 147.4, 147.3 |
| 12 MP JPEG | @bam.tech/react-native-image-resizer | 202, 203, 216, 204, 218 | 85.4, 85.4, 85.4, 85.7, 85.4 |
| 12 MP HEIC | react-native-image-encoder | 264, 266, 276, 271, 271 | 91.4, 87.9, 90.2, 75.6, 85.7 |
| 12 MP HEIC | react-native-compressor | 261, 281, 330, 258, 280 | 147.5, 147.4, 147.4, 147.4, 147.4 |
| 12 MP HEIC | @bam.tech/react-native-image-resizer | 257, 257, 266, 263, 279 | 93.5, 94.3, 81.5, 94.2, 80.3 |
| 48 MP JPEG | react-native-image-encoder | 270, 279, 284, 309, 284 | 79.4 (all 5) |
| 48 MP JPEG | react-native-compressor | 751, 719, 788, 728, 735 | 568.5, 568.5, 568.3, 567.8, 568.5 |
| 48 MP JPEG | @bam.tech/react-native-image-resizer | 255, 256, 255, 255, 263 | 89.4, 89.2, 89.2, 89.2, 89.2 |

### Where the time goes

Stage times of react-native-image-encoder for the runs above, measured with temporary logging in `ios/ImageEncoder.mm` (not in the released code):

| Input | Open and read properties | Decode at target size | sRGB redraw | Write JPEG |
| --- | --- | --- | --- | --- |
| 12 MP JPEG | 1 ms | 150-165 ms | 13 ms | 25 ms |
| 12 MP HEIC | 1-2 ms | 100-145 ms | 110-130 ms | 24 ms |
| 48 MP JPEG | 1 ms | 245-270 ms | 13 ms | 12 ms |

Decoding dominates. On the simulator the HEIC redraw takes 110-130 ms, while the same code on macOS takes about 18 ms for that step. We have not found out why.

### Earlier numbers

- Before the color change in `f0f701d` (redraw to sRGB and a second conversion in the JPEG writer), with the same method: react-native-image-encoder took 215 / 276 / 271 ms and 79 / 76 / 79 MB for the three inputs. The write step dropped from about 31 to 25 ms (12 MP) and from 17 to 12 ms (48 MP); output pixels are identical.
- The first version of this benchmark read the inputs from the app bundle. That gave @bam.tech/react-native-image-resizer 97 / 403 / 157 ms and 84 / 97 / 42 MB because of the `imageNamed` cache described above, so those numbers are not comparable.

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

- react-native-image-encoder and @bam.tech/react-native-image-resizer are close on time: within 11% of each other on every input.
- react-native-image-encoder used the least memory on every input, and about the same for a 12 MP and a 48 MP JPEG (79 MB).
- react-native-compressor decodes the full image first: 147 MB for 12 MP and 568 MB for 48 MP, and 2.6 times the time of the others on the 48 MP JPEG. Its output size changes with quality, but less than the quality value suggests (1486 KB at 80, 1544 KB at 92). It keeps the source GPS in the output.
- All three applied the EXIF orientation correctly. @bam.tech/react-native-image-resizer's README lists orientation on iOS as a known issue (#402), but it was correct in this test. Its output has only basic EXIF tags (orientation, resolution, size) and no color profile.
- Output sizes at quality 80 are close for all three libraries.

Raw data: [benchmark-results.json](benchmark-results.json). Charts are drawn from that file by `scripts/benchmark/charts.py`.

## Reproduce

See "Benchmark" in [CONTRIBUTING.md](../CONTRIBUTING.md).
