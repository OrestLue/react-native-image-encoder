import { useCallback, useState } from 'react';
import {
  Image,
  Pressable,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  View,
  type ImageSourcePropType,
} from 'react-native';
import {
  prepareJpeg,
  type PrepareJpegOptions,
  type PreparedJpeg,
} from 'react-native-image-encoder';
import Benchmark from './Benchmark';

type Sample = { name: string; source: ImageSourcePropType };

const SAMPLES: Sample[] = [
  { name: '12 MP JPEG', source: require('./assets/photo-12mp.jpg') },
  { name: '12 MP HEIC', source: require('./assets/photo-12mp.heic') },
  { name: 'Small JPEG', source: require('./assets/photo-small.jpg') },
  {
    name: 'Small JPEG, XMP location',
    source: require('./assets/photo-xmp-location.jpg'),
  },
];

type Preset = { name: string; options: Omit<PrepareJpegOptions, 'uri'> };

const PRESETS: Preset[] = [
  { name: 'defaults (q80, 2560)', options: {} },
  {
    name: 'q92, no cap, keepJpeg',
    options: { quality: 92, maxSide: 0, keepJpeg: true },
  },
  { name: 'q50, 2560', options: { quality: 50 } },
  { name: 'q70, 1280', options: { quality: 70, maxSide: 1280 } },
];

type Input = { uri: string; size: number; width: number; height: number };

type Row = {
  preset: string;
  output?: PreparedJpeg;
  ms?: number;
  error?: string;
};

const formatBytes = (bytes: number): string =>
  bytes >= 1024 * 1024
    ? `${(bytes / 1024 / 1024).toFixed(2)} MB`
    : `${(bytes / 1024).toFixed(0)} KB`;

const withTimeout = <T,>(promise: Promise<T>, ms: number): Promise<T | null> =>
  Promise.race([
    promise,
    new Promise<null>((resolve) => setTimeout(() => resolve(null), ms)),
  ]);

const readSize = (uri: string): Promise<number> =>
  new Promise((resolve, reject) => {
    const request = new XMLHttpRequest();
    request.open('GET', uri);
    request.responseType = 'blob';
    request.onload = () =>
      resolve((request.response as Blob | null)?.size ?? 0);
    request.onerror = () => reject(new Error(`Could not read ${uri}`));
    request.send();
  });

const readInput = async (sample: Sample): Promise<Input> => {
  const uri = Image.resolveAssetSource(sample.source)?.uri;
  if (!uri) {
    throw new Error(`No asset URI for ${sample.name}`);
  }
  const size = await withTimeout(readSize(uri), 5000);
  const dimensions = await withTimeout(Image.getSize(uri), 5000);
  return {
    uri,
    size: size ?? 0,
    width: dimensions?.width ?? 0,
    height: dimensions?.height ?? 0,
  };
};

export default function App() {
  const [selected, setSelected] = useState<Sample | null>(null);
  const [input, setInput] = useState<Input | null>(null);
  const [rows, setRows] = useState<Row[]>([]);
  const [running, setRunning] = useState(false);
  const [stripLocation, setStripLocation] = useState(true);
  const [benchmark, setBenchmark] = useState(false);

  const run = useCallback(
    async (sample: Sample) => {
      setSelected(sample);
      setRunning(true);
      setInput(null);
      setRows([]);
      try {
        const source = await readInput(sample);
        setInput(source);
        const results: Row[] = [];
        for (const preset of PRESETS) {
          const started = Date.now();
          try {
            const output = await prepareJpeg({
              uri: source.uri,
              stripLocation,
              ...preset.options,
            });
            results.push({
              preset: preset.name,
              output,
              ms: Date.now() - started,
            });
          } catch (error) {
            results.push({ preset: preset.name, error: String(error) });
          }
          setRows([...results]);
        }
      } catch (error) {
        setRows([{ preset: 'input', error: String(error) }]);
      } finally {
        setRunning(false);
      }
    },
    [stripLocation]
  );

  const preview = rows.find((row) => row.output)?.output;

  return (
    <ScrollView style={styles.container} contentContainerStyle={styles.content}>
      <Text style={styles.title}>Image encoder</Text>
      <View style={styles.toggle}>
        <Text style={styles.line}>Benchmark</Text>
        <Switch
          testID="benchmark-mode"
          value={benchmark}
          disabled={running}
          onValueChange={setBenchmark}
        />
      </View>
      {benchmark ? <Benchmark /> : null}
      <View style={[styles.toggle, benchmark && styles.hidden]}>
        <Text style={styles.line}>Strip location</Text>
        <Switch
          testID="strip-location"
          value={stripLocation}
          disabled={running}
          onValueChange={setStripLocation}
        />
      </View>
      <View style={[styles.buttons, benchmark && styles.hidden]}>
        {SAMPLES.map((sample) => (
          <Pressable
            key={sample.name}
            testID={`run-${sample.name}`}
            accessibilityRole="button"
            disabled={running}
            onPress={() => run(sample)}
            style={[
              styles.button,
              sample === selected && styles.buttonSelected,
              running && styles.buttonDisabled,
            ]}
          >
            <Text style={styles.buttonText}>{sample.name}</Text>
          </Pressable>
        ))}
      </View>

      {selected && input && (
        <Text style={styles.line} testID="input">
          Input {selected.name}:{' '}
          {input.size > 0 ? formatBytes(input.size) : 'size unknown'},{' '}
          {input.width}x{input.height}
        </Text>
      )}

      {rows.map((row) => (
        <View key={row.preset} style={styles.row}>
          <Text style={styles.preset}>{row.preset}</Text>
          {row.output ? (
            <Text style={styles.line}>
              {formatBytes(row.output.size)}, {row.output.width}x
              {row.output.height}, {row.ms?.toFixed(0)} ms,{' '}
              {row.output.encoded ? 're-encoded' : 'kept as-is'}
              {row.output.temporary ? '' : ', source file'}
            </Text>
          ) : (
            <Text style={styles.error}>{row.error}</Text>
          )}
        </View>
      ))}

      {running && <Text style={styles.line}>Running...</Text>}

      {preview && (
        <Image
          source={{ uri: preview.uri }}
          style={[
            styles.preview,
            { aspectRatio: preview.width / preview.height },
          ]}
          resizeMode="contain"
        />
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#fff' },
  content: { padding: 16, paddingTop: 64, gap: 12 },
  title: { fontSize: 22, fontWeight: '600' },
  hidden: { display: 'none' },
  toggle: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  buttons: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  button: {
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 8,
    backgroundColor: '#ddd',
  },
  buttonSelected: { backgroundColor: '#9cf' },
  buttonDisabled: { opacity: 0.5 },
  buttonText: { fontSize: 14 },
  row: { gap: 2 },
  preset: { fontSize: 14, fontWeight: '600' },
  line: { fontSize: 14 },
  error: { fontSize: 14, color: '#c00' },
  preview: { width: '100%' },
});
