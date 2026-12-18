# react-native-image-encoder

Resize and encode photos to JPEG before upload, without decoding them at full size.

[![npm version](https://img.shields.io/npm/v/react-native-image-encoder.svg)](https://www.npmjs.com/package/react-native-image-encoder)
[![license](https://img.shields.io/npm/l/react-native-image-encoder.svg)](https://github.com/OrestLue/react-native-image-encoder/blob/main/LICENSE)
[![platforms](https://img.shields.io/badge/platforms-iOS%20%7C%20Android-lightgrey.svg)](#installation)
[![New Architecture](https://img.shields.io/badge/New%20Architecture-required-blue.svg)](#installation)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/OrestLue/react-native-image-encoder/main/docs/benchmark-dark.svg">
  <img alt="Time and peak memory per image for react-native-image-encoder, react-native-compressor and @bam.tech/react-native-image-resizer" src="https://raw.githubusercontent.com/OrestLue/react-native-image-encoder/main/docs/benchmark.png">
</picture>

Measured on the iOS simulator. Method, raw numbers and how to run it: [docs/benchmarks.md](https://github.com/OrestLue/react-native-image-encoder/blob/main/docs/benchmarks.md).

## Why

- The image is decoded straight to the target size (`CGImageSourceCreateThumbnailAtIndex` on iOS, `ImageDecoder.setTargetSize` on Android), so a 48 MP photo is never held in memory at full size. In the benchmark the added memory was 79 MB for both a 12 MP and a 48 MP JPEG, the lowest of the libraries measured.
- The quality you pass is the quality you get, on iOS and Android.
- EXIF orientation is applied to the pixels and the output is sRGB, so the JPEG looks the same in every viewer.
- iCloud photos (`ph://`) are streamed to disk, and a download that stops making progress fails instead of hanging.
- Location data is removed by default, and a JPEG is only passed through untouched when every part of its metadata has been checked.

## Installation

```sh
npm install react-native-image-encoder
# or
yarn add react-native-image-encoder
```

Then run `pod install` in `ios/`. Android needs no extra step.

| | Minimum |
| --- | --- |
| React Native | 0.80 or newer, New Architecture. Tested with 0.88. |
| iOS | The minimum of your React Native version (15.1 for 0.88). |
| Android | minSdk 24. HEIC needs Android 9. |

To read `ph://` assets your app must already have photo library access.

## Usage

```ts
import { prepareJpeg, ImageEncoderErrorCodes } from 'react-native-image-encoder';

async function prepareForUpload(uri: string) {
  try {
    // uri: file://, absolute path, ph:// (iOS) or content:// (Android)
    const image = await prepareJpeg({ uri, maxSide: 2560, quality: 80 });
    // Upload image.uri. Delete image.path afterwards if image.temporary is true.
    return image;
  } catch (error) {
    if ((error as { code?: string }).code === ImageEncoderErrorCodes.ENCODE_FAILED) {
      // The format is not supported on this device (HEIC below Android 9).
      // Upload the original file instead.
    }
    throw error;
  }
}
```

## API

### `prepareJpeg(options: PrepareJpegOptions): Promise<PreparedJpeg>`

Also available as `ImageEncoder.prepareJpeg`. Calls run one at a time on a background queue.

#### `PrepareJpegOptions`

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `uri` | `string` | required | `file://` URI or absolute path. iOS also accepts `ph://<localIdentifier>`, Android also accepts `content://`. |
| `quality` | `number` | `80` | JPEG quality, 0 to 100. |
| `maxSide` | `number` | `2560` | Longest side of the output in pixels, after orientation. `0` keeps the original size. Images are never scaled up. Whole numbers only. |
| `keepJpeg` | `boolean` | `false` | When the source is a JPEG that needs no resize, return it without re-encoding. See [Location data](#location-data). |
| `stripLocation` | `boolean` | `true` | Remove location data. See [Location data](#location-data). |
| `outputDirectory` | `string` | iOS temporary directory, Android cache directory | Where output files are written. Created if missing. Accepts a path or a `file://` URI. Files here are not part of the 24-hour cleanup. |
| `fetchTimeout` | `number` | `60` | iOS `ph://` only. Seconds without download progress before the fetch fails. Checked every 5 seconds. |

`DEFAULT_OPTIONS` holds the defaults.

#### `PreparedJpeg`

| Field | Type | Description |
| --- | --- | --- |
| `uri` | `string` | `file://` URI of the result. |
| `path` | `string` | File system path of the result. |
| `size` | `number` | Size in bytes. |
| `width` | `number` | Width in pixels, after orientation. |
| `height` | `number` | Height in pixels, after orientation. |
| `encoded` | `boolean` | `true` when the image was re-encoded, `false` when the source JPEG (or a copy of it without GPS) was returned. |
| `temporary` | `boolean` | `true` when this call created the file and you should delete it. `false` means `path` is your own source file: do not delete it. |

Output files older than 24 hours in the default directory are deleted when the module starts.

#### Errors

The promise rejects with an error whose `code` is one of `ImageEncoderErrorCodes`:

| Code | When |
| --- | --- |
| `SOURCE_UNAVAILABLE` | The file, `ph://` asset or `content://` URI cannot be opened, or the iCloud download stalled. |
| `UNREADABLE` | The file opened but has no readable image dimensions. |
| `ENCODE_FAILED` | Decoding or writing failed, or the format is not supported on this device (HEIC below Android 9). |
| `INVALID_OPTIONS` | An option failed validation in JavaScript. Thrown as `ImageEncoderError` before the native call. |

### Location data

`stripLocation: true` (default):

- Re-encoded images have no GPS, XMP or IPTC data.
- A JPEG is passed through (with `keepJpeg`, or when re-encoding would make it larger) only if every segment is JFIF, ICC profile, one EXIF block, the empty IPTC block ImageIO adds, or image data. GPS is then removed and the copy is checked again.
- Anything else, such as XMP, MPF (Ultra HDR), other APPn segments, comments, trailing data or EXIF the platform cannot parse, makes the image re-encode. Many camera JPEGs have such segments, so `keepJpeg` often re-encodes them.

`stripLocation: false`:

- A passed-through JPEG is returned untouched.
- A re-encoded image keeps the source's EXIF GPS tags. No other metadata is copied. On Android, if writing the tags fails, the image is returned without them.

## Comparison

Versions: react-native-compressor 2.0.6 (1.16.0 for one measurement), @bam.tech/react-native-image-resizer 3.0.11, expo-image-manipulator 58.0.16, react-native-nitro-image 0.15.2. Measured rows come from the [benchmark](https://github.com/OrestLue/react-native-image-encoder/blob/main/docs/benchmarks.md) on the iOS simulator.

| | react-native-image-encoder | react-native-compressor | @bam.tech/react-native-image-resizer | expo-image-manipulator | react-native-nitro-image |
| --- | --- | --- | --- | --- | --- |
| Extra runtime needed | none | `react-native-nitro-modules` (2.x) | none | Expo modules (`expo` peer dependency) | `react-native-nitro-modules` |
| Time, 12 MP JPEG / 12 MP HEIC / 48 MP JPEG (measured) | 196 / 271 / 284 ms | 254 / 280 / 735 ms | 204 / 263 / 255 ms | - | - |
| Peak memory, same inputs (measured) | 79 / 88 / 79 MB | 147 / 147 / 568 MB | 85 / 94 / 89 MB | - | - |
| Output size at quality 50 / 80 / 92, 12 MP JPEG (measured) | 467 / 1380 / 1827 KB | 778 / 1486 / 1544 KB. On 1.16.0 one HEIC at 0.5 / 0.8 / 0.92 gave 2.16 / 3.20 / 3.20 MB. | - | - | - |
| EXIF orientation 6 applied on iOS (measured) | yes | yes | yes. Their README lists orientation on iOS as a known issue (#402). | - | - |
| GPS in output with default options (measured) | removed | kept | removed | - | - |
| Decodes at target size on iOS | yes | no, `loadImage` builds a full-size `UIImage` first | - | - | - |

\- : not covered in this comparison.

## Limitations

- Output is always JPEG.
- Tested on the iOS simulator. Android builds, but has not been run on a device from this repository. The Android 7 to 8.1 fallback, `content://` sources and the iOS `ph://` path have not been tested here.
- On iOS, images still above 24 MP after scaling are not redrawn into sRGB and rely on ImageIO's `kCGImageDestinationOptimizeColorForSharing`.
- At the same quality, Android produces smaller files than iOS because the platform encoders differ.

## Contributing

See [CONTRIBUTING.md](https://github.com/OrestLue/react-native-image-encoder/blob/main/CONTRIBUTING.md) for the example app and the development workflow, and [CODE_OF_CONDUCT.md](https://github.com/OrestLue/react-native-image-encoder/blob/main/CODE_OF_CONDUCT.md).

## License

MIT
