import NativeImageEncoder, {
  type PrepareJpegOptions as NativePrepareJpegOptions,
  type PreparedJpeg,
} from './NativeImageEncoder';

export type { PreparedJpeg } from './NativeImageEncoder';

export type PrepareJpegOptions = {
  /** `file://` URI, absolute path, `ph://` asset id (iOS) or `content://` URI (Android). */
  uri: string;
  /** JPEG quality, 0 to 100. */
  quality?: number;
  /** Longest side of the output in pixels. 0 keeps the original size. */
  maxSide?: number;
  /** Return a JPEG that needs no resize as-is (GPS stripped) instead of re-encoding it. */
  keepJpeg?: boolean;
  /** Directory for output files. Defaults to the app's temporary (iOS) or cache (Android) directory. */
  outputDirectory?: string;
  /** iOS `ph://` only: seconds without download progress before the fetch is abandoned. */
  fetchTimeout?: number;
  /**
   * Remove location data. When false, a kept JPEG is returned untouched and a re-encoded image
   * keeps the source's EXIF GPS tags.
   */
  stripLocation?: boolean;
};

export const DEFAULT_OPTIONS = {
  quality: 80,
  maxSide: 2560,
  keepJpeg: false,
  fetchTimeout: 60,
  stripLocation: true,
} as const;

export const ImageEncoderErrorCodes = {
  SOURCE_UNAVAILABLE: 'SOURCE_UNAVAILABLE',
  UNREADABLE: 'UNREADABLE',
  ENCODE_FAILED: 'ENCODE_FAILED',
  INVALID_OPTIONS: 'INVALID_OPTIONS',
} as const;

export type ImageEncoderErrorCode =
  (typeof ImageEncoderErrorCodes)[keyof typeof ImageEncoderErrorCodes];

export class ImageEncoderError extends Error {
  readonly code: ImageEncoderErrorCode;

  constructor(code: ImageEncoderErrorCode, message: string) {
    super(message);
    this.name = 'ImageEncoderError';
    this.code = code;
  }
}

const FILE_PREFIX = 'file://';

const invalid = (message: string): ImageEncoderError =>
  new ImageEncoderError(ImageEncoderErrorCodes.INVALID_OPTIONS, message);

const isFiniteNumber = (value: unknown): value is number =>
  typeof value === 'number' && Number.isFinite(value);

const toDirectoryPath = (value: string): string => {
  if (!value.startsWith(FILE_PREFIX)) {
    return value;
  }
  const path = value.slice(FILE_PREFIX.length);
  try {
    return decodeURIComponent(path);
  } catch {
    return path;
  }
};

export function resolveOptions(
  options: PrepareJpegOptions
): NativePrepareJpegOptions {
  if (options == null || typeof options !== 'object') {
    throw invalid('options must be an object');
  }
  const {
    uri,
    quality = DEFAULT_OPTIONS.quality,
    maxSide = DEFAULT_OPTIONS.maxSide,
    keepJpeg = DEFAULT_OPTIONS.keepJpeg,
    outputDirectory,
    fetchTimeout = DEFAULT_OPTIONS.fetchTimeout,
    stripLocation = DEFAULT_OPTIONS.stripLocation,
  } = options;

  if (typeof uri !== 'string' || uri.length === 0) {
    throw invalid('uri must be a non-empty string');
  }
  if (!isFiniteNumber(quality) || quality < 0 || quality > 100) {
    throw invalid('quality must be a number from 0 to 100');
  }
  if (!isFiniteNumber(maxSide) || maxSide < 0 || !Number.isInteger(maxSide)) {
    throw invalid('maxSide must be a whole number of 0 or more');
  }
  if (typeof keepJpeg !== 'boolean') {
    throw invalid('keepJpeg must be a boolean');
  }
  if (typeof stripLocation !== 'boolean') {
    throw invalid('stripLocation must be a boolean');
  }
  if (!isFiniteNumber(fetchTimeout) || fetchTimeout <= 0) {
    throw invalid('fetchTimeout must be a number above 0');
  }

  const resolved: NativePrepareJpegOptions = {
    uri,
    quality,
    maxSide,
    keepJpeg,
    fetchTimeout,
    stripLocation,
  };
  if (outputDirectory !== undefined) {
    if (typeof outputDirectory !== 'string' || outputDirectory.length === 0) {
      throw invalid('outputDirectory must be a non-empty string');
    }
    resolved.outputDirectory = toDirectoryPath(outputDirectory);
  }
  return resolved;
}

export function prepareJpeg(
  options: PrepareJpegOptions
): Promise<PreparedJpeg> {
  let resolved: NativePrepareJpegOptions;
  try {
    resolved = resolveOptions(options);
  } catch (error) {
    return Promise.reject(error);
  }
  return NativeImageEncoder.prepareJpeg(resolved);
}

export const ImageEncoder = { prepareJpeg };
