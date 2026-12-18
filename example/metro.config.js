const path = require('path');
const { getDefaultConfig } = require('@react-native/metro-config');
const { withMetroConfig } = require('react-native-monorepo-config');

const root = path.resolve(__dirname, '..');

/**
 * Metro configuration
 * https://facebook.github.io/metro/docs/configuration
 *
 * @type {import('metro-config').MetroConfig}
 */
const defaultConfig = getDefaultConfig(__dirname);
defaultConfig.resolver.assetExts.push('heic');

const config = withMetroConfig(defaultConfig, {
  root,
  dirname: __dirname,
  conditions: ['react-native-image-encoder-source'],
});

module.exports = config;
