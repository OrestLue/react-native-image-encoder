import { TurboModuleRegistry, type TurboModule } from 'react-native';

export type PrepareJpegOptions = {
  uri: string;
  quality: number;
  maxSide: number;
  keepJpeg: boolean;
  outputDirectory?: string;
  fetchTimeout?: number;
  stripLocation?: boolean;
};

export type PreparedJpeg = {
  uri: string;
  path: string;
  size: number;
  width: number;
  height: number;
  encoded: boolean;
  temporary: boolean;
};

export interface Spec extends TurboModule {
  prepareJpeg(options: PrepareJpegOptions): Promise<PreparedJpeg>;
}

export default TurboModuleRegistry.getEnforcing<Spec>('ImageEncoder');
