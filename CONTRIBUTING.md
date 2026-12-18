# Contributing

Bug reports and pull requests are welcome at https://github.com/OrestLue/react-native-image-encoder. Please read the [code of conduct](./CODE_OF_CONDUCT.md) first.

## Development workflow

This project is a monorepo managed using [Yarn workspaces](https://yarnpkg.com/features/workspaces). It contains the following packages:

- The library package in the root directory.
- An example app in the `example/` directory.

To get started with the project, make sure you have the correct version of [Node.js](https://nodejs.org/) installed. See the [`.nvmrc`](./.nvmrc) file for the version used in this project.

Run `yarn` in the root directory to install the required dependencies for each package:

```sh
yarn
```

> Since the project relies on Yarn workspaces, you cannot use [`npm`](https://github.com/npm/cli) for development without manually migrating.

The [example app](/example/) is a single screen that encodes bundled sample images: a 12 MP JPEG and a 12 MP HEIC with EXIF orientation 6 and GPS, a small JPEG with GPS, and the same small JPEG with an XMP location. Pick a sample and it runs four option sets (defaults, `quality: 92, maxSide: 0, keepJpeg: true`, `quality: 50`, `quality: 70, maxSide: 1280`) and shows output size, dimensions and time. A switch toggles `stripLocation`. Output files are written to the app's temporary folder, so you can check their metadata with `exiftool`. On the iOS simulator the folder is `$(xcrun simctl get_app_container booted imageencoder.example data)/tmp`.

For realistic timings build the example in Release:

```sh
cd example/ios && bundle install && bundle exec pod install && cd ../..
yarn example ios --mode Release
```

### Benchmark

The example app also has a "Benchmark" switch. It runs react-native-image-encoder, react-native-compressor and @bam.tech/react-native-image-resizer on the bundled 12 MP JPEG, 12 MP HEIC and 48 MP JPEG, and posts each call to a small server on your Mac, which also samples the app's memory. Results and method: [docs/benchmarks.md](docs/benchmarks.md). It needs the iOS simulator (the app posts to `localhost`) and `exiftool`.

1. Build and start the example in Release on a simulator (see above), then copy the inputs into the app's Documents folder. The benchmark does not read them from the app bundle, because React Native caches bundle images.

   ```sh
   DATA=$(xcrun simctl get_app_container booted imageencoder.example data)
   mkdir -p "$DATA/Documents/bench-input"
   cp example/src/assets/photo-12mp.jpg example/src/assets/photo-12mp.heic example/src/assets/photo-48mp.jpg "$DATA/Documents/bench-input/"
   ```

2. Build the memory sampler and start the server:

   ```sh
   mkdir -p /tmp/bench
   clang -O2 scripts/benchmark/footprint.c -o /tmp/bench/footprint
   python3 scripts/benchmark/server.py /tmp/bench &
   /tmp/bench/footprint $(pgrep -f ImageEncoderExample.app/ImageEncoderExample) > /tmp/bench/samples.txt &
   ```

3. In the app turn on "Benchmark" and tap "Run benchmark". Wait until it shows "Done" (about two minutes).
4. Stop the server and the sampler, then analyze and redraw the charts:

   ```sh
   kill %1 %2
   python3 scripts/benchmark/analyze.py /tmp/bench
   cp /tmp/bench/results.json docs/benchmark-results.json
   python3 scripts/benchmark/charts.py
   ```

   Update the device and versions in `scripts/benchmark/charts.py` and `docs/benchmarks.md` if they changed.

The sample images are made by `scripts/generate-samples.swift`.

The example app demonstrates usage of the library. You need to run it to test any changes you make.

It is configured to use the local version of the library, so any changes you make to the library's source code will be reflected in the example app. Changes to the library's JavaScript code will be reflected in the example app without a rebuild, but native code changes will require a rebuild of the example app.

If you want to use Android Studio or Xcode to edit the native code, you can open the `example/android` or `example/ios` directories respectively in those editors. To edit the Objective-C or Swift files, open `example/ios/ImageEncoderExample.xcworkspace` in Xcode and find the source files at `Pods > Development Pods > react-native-image-encoder`.

To edit the Java or Kotlin files, open `example/android` in Android studio and find the source files at `react-native-image-encoder` under `Android`.

You can use various commands from the root directory to work with the project.

To start the packager:

```sh
yarn example start
```

To run the example app on Android:

```sh
yarn example android
```

To run the example app on iOS:

```sh
yarn example ios
```

Make sure your code passes TypeScript:

```sh
yarn typecheck
```

To check for linting errors, run the following:

```sh
yarn lint
```

To fix formatting errors, run the following:

```sh
yarn lint --fix
```

Run the JavaScript unit tests:

```sh
yarn test
```

Run the Android unit tests (JPEG segment scanner):

```sh
cd example/android && ./gradlew :react-native-image-encoder:testDebugUnitTest
```

When you change how files are read or written, run the example app on both platforms with the bundled samples and check the output metadata, for example with `exiftool`.

### Scripts

The `package.json` file contains various scripts for common tasks:

- `yarn`: setup project by installing dependencies.
- `yarn typecheck`: type-check files with TypeScript.
- `yarn lint`: lint files with [ESLint](https://eslint.org/).
- `yarn test`: run the Jest unit tests.
- `yarn example start`: start the Metro server for the example app.
- `yarn example android`: run the example app on Android.
- `yarn example ios`: run the example app on iOS.

### Sending a pull request

When you're sending a pull request:

- Prefer small pull requests focused on one change.
- Verify that linters and tests are passing.
- Update `README.md` and `CHANGELOG.md` when behaviour or the API changes.
- For pull requests that change the API or implementation, discuss with maintainers first by opening an issue.
