# react-native-image-encoder

[![npm version](https://img.shields.io/npm/v/react-native-image-encoder.svg)](https://www.npmjs.com/package/react-native-image-encoder)
[![license](https://img.shields.io/npm/l/react-native-image-encoder.svg)](https://github.com/OrestLue/react-native-image-encoder/blob/main/LICENSE)
[![platforms](https://img.shields.io/badge/platforms-iOS%20%7C%20Android-lightgrey.svg)](#requirements)
[![New Architecture](https://img.shields.io/badge/New%20Architecture-required-blue.svg)](#requirements)

Turn a photo (JPEG, HEIC, PNG, WebP and other formats the platform can decode) into a resized JPEG that is ready to upload. Large images are scaled down while they are decoded, so a 48 MP photo is never held in memory at full size.

## Features

- Downsample on decode: `CGImageSourceCreateThumbnailAtIndex` on iOS, `ImageDecoder.setTargetSize` on Android 9+, `inSampleSize` on older Android.
- EXIF orientation is applied to the pixels on both platforms.
- Output is sRGB. Display P3 and other wide-gamut sources are converted. Transparent areas are filled with white.
- iOS `ph://` assets are streamed to a file with `PHAssetResourceManager`, downloading from iCloud when needed. A download that makes no progress for 60 seconds fails instead of hanging.
- Optional pass-through for JPEGs that need no resize (`keepJpeg`): the original file is returned, with GPS removed.
- Location removal by default (`stripLocation`): GPS is removed, and a JPEG with any metadata the library cannot check is re-encoded instead of copied.
- Android: fixes mirrored HEIC photos that the system decoder leaves unmirrored, and drops the Ultra HDR gain map (Android 14+).
- Output files older than 24 hours in the default directory are removed when the module starts.
- No JavaScript dependencies. Native code is a TurboModule in Objective-C++ and Kotlin; Android uses `androidx.exifinterface`.

## Requirements

| | Minimum |
| --- | --- |
| React Native | New Architecture enabled. Developed and tested with 0.88. |
| iOS | The minimum of your React Native version (15.1 for 0.88). |
| Android | minSdk 24 (Android 7.0). HEIC needs Android 9. |

## Installation

```sh
npm install react-native-image-encoder
# or
yarn add react-native-image-encoder
```

iOS:

```sh
cd ios && pod install
```

Android needs no extra steps.

The library links `ImageIO`, `Photos` and `UniformTypeIdentifiers` on iOS. To read `ph://` assets your app must already have photo library access.

## Usage

```ts
import {
  prepareJpeg,
  ImageEncoderErrorCodes,
  type ImageEncoderError,
} from 'react-native-image-encoder';

async function prepareForUpload(uri: string) {
  try {
    const image = await prepareJpeg({ uri, quality: 80, maxSide: 2560 });
    // image.uri is a JPEG, image.width x image.height after orientation.
    // When image.temporary is true, delete image.path after the upload.
    return image;
  } catch (error) {
    const { code } = error as ImageEncoderError;
    if (code === ImageEncoderErrorCodes.ENCODE_FAILED) {
      // For example HEIC on Android 8: upload the original file instead.
    }
    throw error;
  }
}
```

Keep JPEGs that are already small enough instead of re-encoding them:

```ts
const image = await prepareJpeg({ uri, quality: 92, maxSide: 0, keepJpeg: true });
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

#### Errors

The promise rejects with an error whose `code` is one of `ImageEncoderErrorCodes`:

| Code | When |
| --- | --- |
| `SOURCE_UNAVAILABLE` | The file, `ph://` asset or `content://` URI cannot be opened, or the iCloud download stalled. |
| `UNREADABLE` | The file opened but has no readable image dimensions. |
| `ENCODE_FAILED` | Decoding or writing failed, or the format is not supported on this device (HEIC below Android 9). |
| `INVALID_OPTIONS` | An option failed validation in JavaScript. Thrown as `ImageEncoderError` before the native call. |

### Location data

With `stripLocation: true` (default):

- A re-encoded image has no GPS, XMP or IPTC data.
- A JPEG is returned as-is (with `keepJpeg`, or when re-encoding would make it larger) only when every segment of the file is on an allowlist: JFIF, ICC profile, one EXIF block, the empty IPTC block that Apple's ImageIO adds to every JPEG it saves, and the image data itself. GPS is then removed from the EXIF block and the copy is checked again.
- Anything else re-encodes the image: XMP, MPF (Ultra HDR and multi-picture files), other APPn segments, comments, data after the end of the image, a second EXIF block, an EXIF block the platform cannot parse, or a file that cannot be read to its end. Many camera JPEGs have such segments, so `keepJpeg` often re-encodes them.
- On iOS, a JPEG copied without GPS gets a small XMP block written by ImageIO with image size and orientation only.

With `stripLocation: false`:

- A JPEG that is kept is returned untouched, with all of its metadata.
- A re-encoded image keeps the GPS tags of the source in its EXIF block. Other metadata (camera, dates, XMP, IPTC) is not copied.
- On Android the GPS tags are copied after encoding with `ExifInterface`. If that fails the image is returned without GPS.

## Comparison

Only things we checked in the other libraries' code or docs are listed. "Not checked" means we did not verify it, not that it is missing. Versions looked at: react-native-compressor 2.0.6 (1.16.0 for the measurement), @bam.tech/react-native-image-resizer 3.0.11, expo-image-manipulator 58.0.16, react-native-nitro-image 0.15.2.

| | react-native-image-encoder | react-native-compressor | @bam.tech/react-native-image-resizer | expo-image-manipulator | react-native-nitro-image |
| --- | --- | --- | --- | --- | --- |
| Extra runtime needed | none | none | none | Expo modules (`expo` peer dependency) | `react-native-nitro-modules` |
| Quality option applied on iOS | yes | no. Measured by us on 1.16.0: one HEIC at quality 0.5 / 0.8 / 0.92 gave 2.16 / 3.20 / 3.20 MB. In 2.0.6 `copyExifInfo` still writes the image a second time without a quality value. | not checked | not checked | not checked |
| EXIF orientation applied on iOS | yes | not checked | no, per their README (issue #402) | not checked | not checked |
| Large photo decoded at target size on iOS | yes | no, `loadImage` builds a full-size `UIImage` first | not checked | not checked | not checked |

## Limitations

- Output is always JPEG.
- Tested on the iOS simulator. The Android example builds, but has not been run on a device or emulator from this repository.
- Android 7 to 8.1 use a `BitmapFactory` fallback that has not been tested.
- `content://` sources on Android have not been tested.
- The iOS `ph://` path, including the stall timeout, has not been tested in this repository.
- On iOS, images that are still above 24 MP after scaling are not redrawn into sRGB; they rely on ImageIO's `kCGImageDestinationOptimizeColorForSharing`.
- JPEG output at the same quality is smaller on Android than on iOS, because the platform encoders differ.

## Example app

`example/` encodes bundled sample images (12 MP JPEG and HEIC with EXIF orientation and GPS, a small JPEG, and a small JPEG with an XMP location) with several option sets, and shows output size, dimensions and time. A switch toggles `stripLocation`.

```sh
yarn
yarn example ios
yarn example android
```

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for the development workflow and [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).

## License

MIT
