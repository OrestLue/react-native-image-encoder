import { useState } from 'react';
import {
  Image,
  Pressable,
  StyleSheet,
  Text,
  View,
  type ImageSourcePropType,
} from 'react-native';
import ImageResizer from '@bam.tech/react-native-image-resizer';
import { Image as Compressor } from 'react-native-compressor';
import { prepareJpeg } from 'react-native-image-encoder';

// Results are posted to a small server on the host (scripts/benchmark/server.py), which also
// samples the app's memory while each call runs. See CONTRIBUTING.md.
const REPORT_URL = 'http://localhost:8765/event';
const MAX_SIDE = 2560;
const RUNS = 5;
const PAUSE_MS = 700;

// Inputs are read from the app's Documents/bench-input folder, not from the app bundle. React
// Native loads bundle images with UIImage imageNamed (RCTLocalAssetImageLoader), which caches the
// decoded image, so @bam.tech/react-native-image-resizer would skip decoding after the warm-up.
// CONTRIBUTING.md shows how to copy the files.
type Input = { name: string; file: string };

const INPUTS: Input[] = [
  { name: '12 MP JPEG', file: 'photo-12mp.jpg' },
  { name: '12 MP HEIC', file: 'photo-12mp.heic' },
  { name: '48 MP JPEG', file: 'photo-48mp.jpg' },
];

const PROBE: ImageSourcePropType = require('./assets/photo-small.jpg');

type Encode = (uri: string, quality: number) => Promise<string>;

const LIBRARIES: { name: string; encode: Encode }[] = [
  {
    name: 'react-native-image-encoder',
    encode: async (uri, quality) =>
      (await prepareJpeg({ uri, quality, maxSide: MAX_SIDE })).uri,
  },
  {
    name: 'react-native-compressor',
    encode: (uri, quality) =>
      Compressor.compress(uri, {
        compressionMethod: 'manual',
        maxWidth: MAX_SIDE,
        maxHeight: MAX_SIDE,
        quality: quality / 100,
        output: 'jpg',
        returnableOutputType: 'uri',
      }),
  },
  {
    name: '@bam.tech/react-native-image-resizer',
    encode: async (uri, quality) =>
      (
        await ImageResizer.createResizedImage(
          uri,
          MAX_SIDE,
          MAX_SIDE,
          'JPEG',
          quality,
          0,
          undefined,
          false,
          { mode: 'contain', onlyScaleDown: true }
        )
      ).uri,
  },
];

const SWEEP_QUALITIES = [50, 80, 92];
const SWEEP_LIBRARIES = LIBRARIES.slice(0, 2);

const sleep = (ms: number) =>
  new Promise<void>((resolve) => setTimeout(resolve, ms));

const report = async (event: Record<string, unknown>): Promise<void> => {
  await fetch(REPORT_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(event),
  });
};

// The app's data folder, taken from where the encoder writes its output (<container>/tmp/).
const findInputFolder = async (): Promise<string> => {
  const probe = Image.resolveAssetSource(PROBE)?.uri;
  if (!probe) {
    throw new Error('No probe asset');
  }
  const { path } = await prepareJpeg({ uri: probe, maxSide: 64 });
  return `file://${path.slice(0, path.lastIndexOf('/tmp/'))}/Documents/bench-input`;
};

const measure = async (
  kind: string,
  library: { name: string; encode: Encode },
  input: Input,
  folder: string,
  quality: number,
  run: number
): Promise<void> => {
  const base = { kind, library: library.name, input: input.name, quality, run };
  await report({ ...base, event: 'start' });
  const started = Date.now();
  try {
    const uri = await library.encode(`${folder}/${input.file}`, quality);
    await report({ ...base, event: 'end', ms: Date.now() - started, uri });
  } catch (error) {
    await report({ ...base, event: 'error', error: String(error) });
  }
  await sleep(PAUSE_MS);
};

export default function Benchmark() {
  const [status, setStatus] = useState('Idle');

  const run = async () => {
    try {
      const folder = await findInputFolder();
      await report({ event: 'begin', folder });
      for (const input of INPUTS) {
        for (const library of LIBRARIES) {
          setStatus(`${library.name}, ${input.name}`);
          for (let i = 0; i <= RUNS; i++) {
            await measure('speed', library, input, folder, 80, i);
          }
        }
      }
      for (const input of INPUTS.slice(0, 2)) {
        for (const library of SWEEP_LIBRARIES) {
          for (const quality of SWEEP_QUALITIES) {
            setStatus(`quality ${quality}, ${library.name}, ${input.name}`);
            await measure('quality', library, input, folder, quality, 0);
          }
        }
      }
      await report({ event: 'done' });
      setStatus('Done');
    } catch (error) {
      setStatus(`Failed: ${String(error)}`);
    }
  };

  return (
    <View style={styles.container}>
      <Text style={styles.text}>
        Runs each library {RUNS} times (after one warm-up) on each input,
        longest side {MAX_SIDE}, quality 80, then a quality sweep. Start the
        host server first.
      </Text>
      <Pressable
        testID="run-benchmark"
        accessibilityRole="button"
        onPress={run}
        style={styles.button}
      >
        <Text style={styles.text}>Run benchmark</Text>
      </Pressable>
      <Text style={styles.text} testID="benchmark-status">
        {status}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { gap: 12 },
  button: {
    alignSelf: 'flex-start',
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 8,
    backgroundColor: '#ddd',
  },
  text: { fontSize: 14 },
});
