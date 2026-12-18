# react-native-image-encoder

Turns a photo into a JPEG that is ready to upload. It reads JPEG, HEIC/HEIF, PNG, WebP and the other formats the platform decoder supports, scales the image down while decoding, applies the EXIF orientation, converts to sRGB and writes a JPEG at the quality you ask for.

iOS and Android, New Architecture (TurboModule) only.

## What it does

- **Downsample on decode.** The image is decoded straight to the target size (`CGImageSourceCreateThumbnailAtIndex` on iOS, `ImageDecoder.setTargetSize` on Android 9+, `inSampleSize` below that). A 48 MP photo is never held in memory at full size when you ask for 2560 px.
- **iCloud photos on iOS.** A `ph://` asset is streamed to a file with `PHAssetResourceManager.writeData`, which downloads it from iCloud when needed. If the download makes no progress for `fetchTimeout` seconds (60 by default), the call fails with `SOURCE_UNAVAILABLE` instead of hanging.
- **JPEGs that need no resize can be kept as they are.** With `keepJpeg: true` a JPEG that is already small enough is returned without re-encoding. If it has GPS tags, a copy without them is returned. The same happens after encoding when the re-encoded file would be larger than the source.
- **No location left on the keep path.** A JPEG is only kept when every segment of the file is on an allowlist: JFIF (APP0), ICC profile (APP2), one EXIF block (APP1, GPS removed), the empty IPTC block that Apple's ImageIO writes into every JPEG it saves (APP13), and the image tables and scans. Anything else (XMP, MPF as used by Ultra HDR and multi-picture files, other APPn, comments, data after the end marker, a second EXIF block) or a file that cannot be walked to its end marker is re-encoded instead. The same happens when the file has an EXIF block that the platform could not parse. After GPS is removed the copy is checked again and re-encoded if GPS is still there. Re-encoded files carry no GPS, XMP or IPTC data. In practice many camera JPEGs have extra segments (for example Apple's APP10 or MPF), so `keepJpeg` will re-encode them.
- **Android HEIC mirror fix.** Android applies the rotation of a HEIC file but ignores its mirror flag, so mirrored photos (orientations 2, 4, 5, 7) come out unmirrored. The library reads the HEIF boxes and adds the missing mirror. A small built-in probe image checks once whether the device decoder already does this, so the fix is skipped where it is not needed.
- **Ultra HDR gain map dropped** (Android 14+), so the output is a plain SDR JPEG.
- **sRGB output.** Display P3 and other wide-gamut sources are converted to sRGB. On iOS images above 24 MP after scaling are not redrawn and rely on ImageIO's `kCGImageDestinationOptimizeColorForSharing` instead. Transparent areas are filled with white.
- **Leftover cleanup.** Output files older than 24 hours in the default directory are deleted when the module starts, in case the app was killed before it could delete them.

## Install

```sh
npm install react-native-image-encoder
# or
yarn add react-native-image-encoder
```

iOS: run `pod install` in your `ios` folder. Android needs no extra steps.

Requires the New Architecture. iOS links `ImageIO`, `Photos` and `UniformTypeIdentifiers`. Reading `ph://` assets needs photo library permission, which your app has to request.

## Usage

```ts
import { prepareJpeg, ImageEncoderErrorCodes } from 'react-native-image-encoder';

try {
  const result = await prepareJpeg({
    uri: 'file:///path/to/IMG_0001.HEIC',
    quality: 80,
    maxSide: 2560,
  });
  // Upload result.uri, then delete result.path if result.temporary is true.
} catch (error) {
  if ((error as { code?: string }).code === ImageEncoderErrorCodes.ENCODE_FAILED) {
    // For example HEIC on Android 8: upload the original instead.
  }
}
```

## API

### `prepareJpeg(options): Promise<PreparedJpeg>`

Also available as `ImageEncoder.prepareJpeg`.

| Option            | Type      | Default | Description |
| ----------------- | --------- | ------- | ----------- |
| `uri`             | `string`  | required | `file://` URI or absolute path. iOS also accepts `ph://<localIdentifier>`. Android also accepts `content://` URIs. |
| `quality`         | `number`  | `80`    | JPEG quality from 0 to 100. |
| `maxSide`         | `number`  | `2560`  | Longest side of the output in pixels, after orientation. `0` keeps the original size. Images are never scaled up. Whole numbers only. |
| `keepJpeg`        | `boolean` | `false` | Return a JPEG that needs no resize as it is (GPS removed) instead of re-encoding it. See "What it does". |
| `outputDirectory` | `string`  | temporary directory (iOS), cache directory (Android) | Where output files are written. Created if missing. A `file://` URI is accepted. Files in a custom directory are not part of the 24-hour cleanup. |
| `fetchTimeout`    | `number`  | `60`    | iOS `ph://` only. Seconds without download progress before the fetch is abandoned. Checked every 5 seconds. |

Invalid options reject with an `ImageEncoderError` whose `code` is `INVALID_OPTIONS`, before the native module is called. `DEFAULT_OPTIONS` holds the defaults.

### `PreparedJpeg`

| Field       | Type      | Description |
| ----------- | --------- | ----------- |
| `uri`       | `string`  | `file://` URI of the result. |
| `path`      | `string`  | File system path of the result. |
| `size`      | `number`  | Size in bytes. |
| `width`     | `number`  | Width in pixels, after orientation. |
| `height`    | `number`  | Height in pixels, after orientation. |
| `encoded`   | `boolean` | `true` when the image was re-encoded, `false` when the original JPEG (or a copy without GPS) was returned. |
| `temporary` | `boolean` | `true` when this call created the file and you should delete it after use. `false` means `path` is your own source file: do not delete it. |

### Error codes

`ImageEncoderErrorCodes` lists the `code` values of a rejected promise:

| Code                 | Meaning |
| -------------------- | ------- |
| `SOURCE_UNAVAILABLE` | The file, `ph://` asset or `content://` URI could not be opened, or the iCloud download stalled. |
| `UNREADABLE`         | The file opened but has no readable image dimensions. |
| `ENCODE_FAILED`      | Decoding or writing failed, or the format is not supported on this device (for example HEIC below Android 9). |
| `INVALID_OPTIONS`    | Options failed validation in JavaScript. |

## Comparison

Only facts we could check in the other libraries' code or docs are listed. "Not checked" means we did not verify it, not that it is missing. Versions looked at: react-native-compressor 2.0.6 (and 1.16.0 for the measurement), @bam.tech/react-native-image-resizer 3.0.11, expo-image-manipulator 58.0.16, react-native-nitro-image 0.15.2.

|  | react-native-image-encoder | react-native-compressor | @bam.tech/react-native-image-resizer | expo-image-manipulator | react-native-nitro-image |
| --- | --- | --- | --- | --- | --- |
| Extra runtime needed | none | none | none | Expo modules (`expo` peer dependency) | `react-native-nitro-modules` |
| Quality option applied on iOS | yes | no. Measured by us on 1.16.0: one HEIC at quality 0.5 / 0.8 / 0.92 gave 2.16 / 3.20 / 3.20 MB. In 2.0.6 `copyExifInfo` still writes the image a second time without a quality value. | not checked | not checked | not checked |
| EXIF orientation applied on iOS | yes | not checked | no, per their README (issue #402) | not checked | not checked |
| Large photo decoded at target size on iOS | yes | no, `loadImage` builds a full-size `UIImage` first | not checked | not checked | not checked |

## Platform support and known gaps

- iOS: the minimum iOS version of your React Native release. Tested on the iOS simulator only.
- Android: minSdk 24. The example compiles, but this repository has not run it on a device or emulator. Android 9+ uses `ImageDecoder`. Android 7 to 8.1 use the `BitmapFactory` path, which has **not been tested**.
- `content://` sources on Android have **not been tested**.
- The iOS `ph://` path, including the iCloud stall timeout, has not been tested in this repository's example.
- HEIC on Android needs Android 9 or later; below that the call fails with `ENCODE_FAILED`.
- JPEG output at the same quality is smaller on Android than on iOS, because the platform encoders differ.

## Example app

`example/` has one screen that encodes bundled sample images (12 MP JPEG and HEIC with EXIF orientation 6 and GPS, a small JPEG with GPS, and the same small JPEG with an XMP location) with several option sets, and shows output size, dimensions and time.

```sh
yarn
yarn example ios       # or: yarn example android
```

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

MIT
