import NativeImageEncoder from '../NativeImageEncoder';
import {
  DEFAULT_OPTIONS,
  ImageEncoder,
  ImageEncoderError,
  ImageEncoderErrorCodes,
  prepareJpeg,
  resolveOptions,
  type PrepareJpegOptions,
  type PreparedJpeg,
} from '../index';

jest.mock('../NativeImageEncoder', () => ({
  __esModule: true,
  default: { prepareJpeg: jest.fn() },
}));

const nativePrepare = NativeImageEncoder.prepareJpeg as jest.Mock;

const result: PreparedJpeg = {
  uri: 'file:///tmp/imageencoder_encoded_1.jpg',
  path: '/tmp/imageencoder_encoded_1.jpg',
  size: 512000,
  width: 2560,
  height: 1920,
  encoded: true,
  temporary: true,
};

const rejectionOf = async (
  options: PrepareJpegOptions
): Promise<ImageEncoderError> => {
  try {
    await prepareJpeg(options);
  } catch (error) {
    return error as ImageEncoderError;
  }
  throw new Error('prepareJpeg did not reject');
};

beforeEach(() => {
  nativePrepare.mockReset();
  nativePrepare.mockResolvedValue(result);
});

describe('resolveOptions', () => {
  it('fills in the defaults', () => {
    expect(resolveOptions({ uri: 'file:///a.heic' })).toEqual({
      uri: 'file:///a.heic',
      quality: 80,
      maxSide: 2560,
      keepJpeg: false,
      fetchTimeout: 60,
      stripLocation: true,
    });
  });

  it('exposes the defaults', () => {
    expect(DEFAULT_OPTIONS).toEqual({
      quality: 80,
      maxSide: 2560,
      keepJpeg: false,
      fetchTimeout: 60,
      stripLocation: true,
    });
  });

  it('keeps the values that are given', () => {
    expect(
      resolveOptions({
        uri: 'ph://ABC/L0/001',
        quality: 92,
        maxSide: 0,
        keepJpeg: true,
        fetchTimeout: 10,
        outputDirectory: '/data/out',
        stripLocation: false,
      })
    ).toEqual({
      uri: 'ph://ABC/L0/001',
      quality: 92,
      maxSide: 0,
      keepJpeg: true,
      fetchTimeout: 10,
      outputDirectory: '/data/out',
      stripLocation: false,
    });
  });

  it('strips location unless told not to', () => {
    expect(resolveOptions({ uri: 'a' }).stripLocation).toBe(true);
    expect(
      resolveOptions({ uri: 'a', stripLocation: false }).stripLocation
    ).toBe(false);
  });

  it('accepts quality at both ends of the range', () => {
    expect(resolveOptions({ uri: 'a', quality: 0 }).quality).toBe(0);
    expect(resolveOptions({ uri: 'a', quality: 100 }).quality).toBe(100);
  });

  it('turns a file:// output directory into a path', () => {
    expect(
      resolveOptions({ uri: 'a', outputDirectory: 'file:///var/My%20Dir' })
        .outputDirectory
    ).toBe('/var/My Dir');
  });

  it('leaves out outputDirectory when it is not given', () => {
    expect(resolveOptions({ uri: 'a' })).not.toHaveProperty('outputDirectory');
  });

  it.each<[string, PrepareJpegOptions]>([
    ['empty uri', { uri: '' }],
    ['non-string uri', { uri: 5 as unknown as string }],
    ['quality below 0', { uri: 'a', quality: -1 }],
    ['quality above 100', { uri: 'a', quality: 101 }],
    ['quality NaN', { uri: 'a', quality: NaN }],
    ['quality as string', { uri: 'a', quality: '80' as unknown as number }],
    ['negative maxSide', { uri: 'a', maxSide: -1 }],
    ['fractional maxSide', { uri: 'a', maxSide: 1.5 }],
    ['infinite maxSide', { uri: 'a', maxSide: Infinity }],
    ['non-boolean keepJpeg', { uri: 'a', keepJpeg: 1 as unknown as boolean }],
    ['zero fetchTimeout', { uri: 'a', fetchTimeout: 0 }],
    [
      'non-boolean stripLocation',
      { uri: 'a', stripLocation: 'no' as unknown as boolean },
    ],
    ['empty outputDirectory', { uri: 'a', outputDirectory: '' }],
  ])('rejects %s', (_name, options) => {
    expect(() => resolveOptions(options)).toThrow(ImageEncoderError);
  });

  it('rejects a missing options object', () => {
    expect(() =>
      resolveOptions(undefined as unknown as PrepareJpegOptions)
    ).toThrow('options must be an object');
  });
});

describe('prepareJpeg', () => {
  it('passes resolved options to the native module and returns its result', async () => {
    await expect(prepareJpeg({ uri: 'file:///a.jpg' })).resolves.toEqual(
      result
    );
    expect(nativePrepare).toHaveBeenCalledTimes(1);
    expect(nativePrepare).toHaveBeenCalledWith({
      uri: 'file:///a.jpg',
      quality: 80,
      maxSide: 2560,
      keepJpeg: false,
      fetchTimeout: 60,
      stripLocation: true,
    });
  });

  it('returns a result with the documented shape', async () => {
    const prepared = await prepareJpeg({ uri: 'file:///a.jpg' });
    expect(Object.keys(prepared).sort()).toEqual(
      ['encoded', 'height', 'path', 'size', 'temporary', 'uri', 'width'].sort()
    );
  });

  it('rejects invalid options with INVALID_OPTIONS and skips the native call', async () => {
    const error = await rejectionOf({ uri: 'a', quality: 200 });
    expect(error).toBeInstanceOf(ImageEncoderError);
    expect(error.code).toBe(ImageEncoderErrorCodes.INVALID_OPTIONS);
    expect(nativePrepare).not.toHaveBeenCalled();
  });

  it('passes native rejections through unchanged', async () => {
    const nativeError = Object.assign(
      new Error('Image has no readable dimensions'),
      {
        code: ImageEncoderErrorCodes.UNREADABLE,
      }
    );
    nativePrepare.mockRejectedValue(nativeError);
    await expect(prepareJpeg({ uri: 'file:///a.jpg' })).rejects.toBe(
      nativeError
    );
  });

  it('is also exposed as ImageEncoder.prepareJpeg', () => {
    expect(ImageEncoder.prepareJpeg).toBe(prepareJpeg);
  });
});

describe('ImageEncoderErrorCodes', () => {
  it('lists the native and JS error codes', () => {
    expect(ImageEncoderErrorCodes).toEqual({
      SOURCE_UNAVAILABLE: 'SOURCE_UNAVAILABLE',
      UNREADABLE: 'UNREADABLE',
      ENCODE_FAILED: 'ENCODE_FAILED',
      INVALID_OPTIONS: 'INVALID_OPTIONS',
    });
  });
});
