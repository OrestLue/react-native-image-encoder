#import "ImageEncoder.h"
#import <ImageIO/ImageIO.h>
#import <Photos/Photos.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <os/lock.h>

static NSString *const kErrorSourceUnavailable = @"SOURCE_UNAVAILABLE";
static NSString *const kErrorUnreadable = @"UNREADABLE";
static NSString *const kErrorEncodeFailed = @"ENCODE_FAILED";
static NSString *const kPhotoLibraryScheme = @"ph://";
static NSString *const kEncodedPrefix = @"imageencoder_encoded_";
static NSString *const kSourcePrefix = @"imageencoder_source_";
static const NSTimeInterval kDefaultStalledFetchTimeout = 60;
static const NSTimeInterval kStalledFetchCheckInterval = 5;
static const NSTimeInterval kLeftoverMaxAge = 24 * 60 * 60;
static const size_t kMaxRedrawPixels = 24 * 1000 * 1000;

static dispatch_queue_t IEEncodeQueue(void) {
  static dispatch_queue_t queue;
  static dispatch_once_t once;
  dispatch_once(&once, ^{
    dispatch_queue_attr_t attr =
        dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_USER_INITIATED, 0);
    queue = dispatch_queue_create("com.imageencoder.encode", attr);
  });
  return queue;
}

static NSURL *IEFileURL(NSString *uri) {
  if (![uri hasPrefix:@"file://"]) {
    return [NSURL fileURLWithPath:uri];
  }
  NSString *path = [uri substringFromIndex:7];
  return [NSURL fileURLWithPath:[path stringByRemovingPercentEncoding] ?: path];
}

static NSURL *IETemporaryURL(NSString *prefix, NSString *extension) {
  NSString *name = [NSString stringWithFormat:@"%@%@%@", prefix, NSUUID.UUID.UUIDString, extension];
  return [NSURL fileURLWithPath:[NSTemporaryDirectory() stringByAppendingPathComponent:name]];
}

static NSURL *IEOutputURL(NSURL *_Nullable directory) {
  if (directory == nil) {
    return IETemporaryURL(kEncodedPrefix, @".jpg");
  }
  NSString *name = [NSString stringWithFormat:@"%@%@.jpg", kEncodedPrefix, NSUUID.UUID.UUIDString];
  return [directory URLByAppendingPathComponent:name];
}

static long long IEFileSize(NSURL *url) {
  return [[[NSFileManager defaultManager] attributesOfItemAtPath:url.path error:nil][NSFileSize] longLongValue];
}

static void IERemove(NSURL *url) {
  [[NSFileManager defaultManager] removeItemAtURL:url error:nil];
}

// Leftovers from runs that were killed before JS could delete their files.
static void IERemoveLeftovers(void) {
  NSFileManager *manager = [NSFileManager defaultManager];
  NSURL *directory = [NSURL fileURLWithPath:NSTemporaryDirectory()];
  NSArray<NSURL *> *files = [manager contentsOfDirectoryAtURL:directory
                                   includingPropertiesForKeys:@[ NSURLContentModificationDateKey ]
                                                      options:NSDirectoryEnumerationSkipsHiddenFiles
                                                        error:nil];
  NSDate *cutoff = [NSDate dateWithTimeIntervalSinceNow:-kLeftoverMaxAge];
  for (NSURL *file in files) {
    NSString *name = file.lastPathComponent;
    if (![name hasPrefix:kEncodedPrefix] && ![name hasPrefix:kSourcePrefix]) {
      continue;
    }
    NSDate *modified = nil;
    [file getResourceValue:&modified forKey:NSURLContentModificationDateKey error:nil];
    if (modified != nil && [modified compare:cutoff] == NSOrderedAscending) {
      [manager removeItemAtURL:file error:nil];
    }
  }
}

static CGImageRef IECreateSRGBImage(CGImageRef image) {
  size_t width = CGImageGetWidth(image);
  size_t height = CGImageGetHeight(image);
  if (width * height > kMaxRedrawPixels) {
    return CGImageRetain(image);
  }
  CGColorSpaceRef srgb = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
  CGContextRef context = CGBitmapContextCreate(NULL, width, height, 8, 0, srgb,
                                               kCGImageAlphaNoneSkipLast | kCGBitmapByteOrder32Big);
  CGColorSpaceRelease(srgb);
  if (context == NULL) {
    return CGImageRetain(image);
  }
  CGRect bounds = CGRectMake(0, 0, width, height);
  CGContextSetRGBFillColor(context, 1, 1, 1, 1);
  CGContextFillRect(context, bounds);
  CGContextDrawImage(context, bounds, image);
  CGImageRef redrawn = CGBitmapContextCreateImage(context);
  CGContextRelease(context);
  return redrawn ?: CGImageRetain(image);
}

static NSDictionary *IEResult(NSURL *url, CGFloat width, CGFloat height, BOOL encoded, BOOL temporary) {
  return @{
    @"uri" : url.absoluteString,
    @"path" : url.path,
    @"size" : @(IEFileSize(url)),
    @"width" : @(width),
    @"height" : @(height),
    @"encoded" : @(encoded),
    @"temporary" : @(temporary),
  };
}

static void IEResolveSource(NSURL *sourceURL,
                            BOOL ownsSource,
                            NSURL *_Nullable outputDirectory,
                            CGFloat width,
                            CGFloat height,
                            RCTPromiseResolveBlock resolve,
                            RCTPromiseRejectBlock reject) {
  if (!ownsSource) {
    resolve(IEResult(sourceURL, width, height, NO, NO));
    return;
  }
  NSURL *output = IEOutputURL(outputDirectory);
  NSError *error = nil;
  if (![[NSFileManager defaultManager] moveItemAtURL:sourceURL toURL:output error:&error]) {
    IERemove(sourceURL);
    reject(kErrorEncodeFailed, @"Could not stage the photo", error);
    return;
  }
  resolve(IEResult(output, width, height, NO, YES));
}

static NSURL *_Nullable IECopyWithoutGPS(NSURL *sourceURL, NSURL *_Nullable outputDirectory) {
  CGImageSourceRef source = CGImageSourceCreateWithURL((__bridge CFURLRef)sourceURL, NULL);
  if (source == NULL) {
    return nil;
  }
  NSURL *output = IEOutputURL(outputDirectory);
  CGImageDestinationRef destination =
      CGImageDestinationCreateWithURL((__bridge CFURLRef)output, CGImageSourceGetType(source), 1, NULL);
  CGImageMetadataRef metadata = CGImageSourceCopyMetadataAtIndex(source, CGImageSourceGetPrimaryImageIndex(source), NULL);
  BOOL copied = NO;
  if (destination != NULL && metadata != NULL) {
    // Without the source metadata passed back in, ImageIO drops all of it, orientation included.
    NSDictionary *options = @{
      (id)kCGImageDestinationMetadata : (__bridge id)metadata,
      (id)kCGImageDestinationMergeMetadata : @NO,
      (id)kCGImageMetadataShouldExcludeGPS : @YES,
    };
    copied = CGImageDestinationCopyImageSource(destination, source, (__bridge CFDictionaryRef)options, NULL);
  }
  if (destination != NULL) {
    CFRelease(destination);
  }
  if (metadata != NULL) {
    CFRelease(metadata);
  }
  CFRelease(source);
  if (!copied) {
    IERemove(output);
    return nil;
  }
  return output;
}

// Returns NO when the GPS could not be stripped, so the caller re-encodes instead.
static BOOL IEResolveOriginal(NSURL *sourceURL,
                              BOOL ownsSource,
                              NSURL *_Nullable outputDirectory,
                              BOOL hasGPS,
                              CGFloat width,
                              CGFloat height,
                              RCTPromiseResolveBlock resolve,
                              RCTPromiseRejectBlock reject) {
  if (!hasGPS) {
    IEResolveSource(sourceURL, ownsSource, outputDirectory, width, height, resolve, reject);
    return YES;
  }
  NSURL *stripped = IECopyWithoutGPS(sourceURL, outputDirectory);
  if (stripped == nil) {
    return NO;
  }
  if (ownsSource) {
    IERemove(sourceURL);
  }
  resolve(IEResult(stripped, width, height, NO, YES));
  return YES;
}

static void IEPrepare(NSURL *sourceURL,
                      BOOL ownsSource,
                      NSURL *_Nullable outputDirectory,
                      double quality,
                      NSInteger maxSide,
                      BOOL keepJpeg,
                      RCTPromiseResolveBlock resolve,
                      RCTPromiseRejectBlock reject) {
  @autoreleasepool {
    NSDictionary *sourceOptions = @{(id)kCGImageSourceShouldCache : @NO};
    CGImageSourceRef source =
        CGImageSourceCreateWithURL((__bridge CFURLRef)sourceURL, (__bridge CFDictionaryRef)sourceOptions);
    if (source == NULL || CGImageSourceGetCount(source) == 0) {
      if (source) {
        CFRelease(source);
      }
      if (ownsSource) {
        IERemove(sourceURL);
      }
      reject(kErrorSourceUnavailable, @"Image source could not be opened", nil);
      return;
    }

    size_t index = CGImageSourceGetPrimaryImageIndex(source);
    NSDictionary *properties = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, index, NULL));
    CGFloat pixelWidth = [properties[(id)kCGImagePropertyPixelWidth] doubleValue];
    CGFloat pixelHeight = [properties[(id)kCGImagePropertyPixelHeight] doubleValue];
    if (pixelWidth <= 0 || pixelHeight <= 0) {
      CFRelease(source);
      if (ownsSource) {
        IERemove(sourceURL);
      }
      reject(kErrorUnreadable, @"Image has no readable dimensions", nil);
      return;
    }
    NSInteger orientation = [properties[(id)kCGImagePropertyOrientation] integerValue];
    BOOL swapsSides = orientation >= kCGImagePropertyOrientationLeftMirrored;
    CGFloat width = swapsSides ? pixelHeight : pixelWidth;
    CGFloat height = swapsSides ? pixelWidth : pixelHeight;
    CGFloat longSide = MAX(width, height);
    BOOL isJpeg = [(__bridge NSString *)CGImageSourceGetType(source) isEqualToString:UTTypeJPEG.identifier];
    BOOL needsResize = maxSide > 0 && longSide > maxSide;
    BOOL hasGPS = properties[(id)kCGImagePropertyGPSDictionary] != nil;

    if (isJpeg && keepJpeg && !needsResize &&
        IEResolveOriginal(sourceURL, ownsSource, outputDirectory, hasGPS, width, height, resolve, reject)) {
      CFRelease(source);
      return;
    }

    NSDictionary *thumbnailOptions = @{
      (id)kCGImageSourceCreateThumbnailFromImageAlways : @YES,
      (id)kCGImageSourceCreateThumbnailWithTransform : @YES,
      (id)kCGImageSourceShouldCacheImmediately : @YES,
      (id)kCGImageSourceThumbnailMaxPixelSize : @(needsResize ? maxSide : longSide),
    };
    CGImageRef decoded =
        CGImageSourceCreateThumbnailAtIndex(source, index, (__bridge CFDictionaryRef)thumbnailOptions);
    CFRelease(source);
    CGImageRef image = decoded ? IECreateSRGBImage(decoded) : NULL;
    if (decoded) {
      CGImageRelease(decoded);
    }
    if (image == NULL) {
      if (ownsSource) {
        IERemove(sourceURL);
      }
      reject(kErrorEncodeFailed, @"Image could not be decoded", nil);
      return;
    }

    NSURL *output = IEOutputURL(outputDirectory);
    CGImageDestinationRef destination =
        CGImageDestinationCreateWithURL((__bridge CFURLRef)output, (__bridge CFStringRef)UTTypeJPEG.identifier, 1, NULL);
    if (destination == NULL) {
      CGImageRelease(image);
      if (ownsSource) {
        IERemove(sourceURL);
      }
      reject(kErrorEncodeFailed, @"JPEG destination could not be created", nil);
      return;
    }
    NSDictionary *destinationOptions = @{
      (id)kCGImageDestinationLossyCompressionQuality : @(quality / 100.0),
      (id)kCGImageDestinationOptimizeColorForSharing : @YES,
    };
    CGImageDestinationAddImage(destination, image, (__bridge CFDictionaryRef)destinationOptions);
    BOOL written = CGImageDestinationFinalize(destination);
    CGFloat outputWidth = CGImageGetWidth(image);
    CGFloat outputHeight = CGImageGetHeight(image);
    CFRelease(destination);
    CGImageRelease(image);
    if (!written) {
      IERemove(output);
      if (ownsSource) {
        IERemove(sourceURL);
      }
      reject(kErrorEncodeFailed, @"JPEG could not be written", nil);
      return;
    }

    if (isJpeg && !needsResize && IEFileSize(output) >= IEFileSize(sourceURL) &&
        IEResolveOriginal(sourceURL, ownsSource, outputDirectory, hasGPS, width, height, resolve, reject)) {
      IERemove(output);
      return;
    }
    if (ownsSource) {
      IERemove(sourceURL);
    }
    resolve(IEResult(output, outputWidth, outputHeight, YES, YES));
  }
}

static PHAssetResource *_Nullable IECurrentPhotoResource(PHAsset *asset) {
  NSArray<PHAssetResource *> *resources = [PHAssetResource assetResourcesForAsset:asset];
  PHAssetResource *original = nil;
  PHAssetResource *proxy = nil;
  for (PHAssetResource *resource in resources) {
    if (resource.type == PHAssetResourceTypeFullSizePhoto) {
      return resource;
    }
    if (resource.type == PHAssetResourceTypePhoto && original == nil) {
      original = resource;
    }
    if (@available(iOS 17.0, *)) {
      if (resource.type == PHAssetResourceTypePhotoProxy && proxy == nil) {
        proxy = resource;
      }
    }
  }
  return original ?: proxy;
}

@implementation ImageEncoder

+ (NSString *)moduleName {
  return @"ImageEncoder";
}

+ (BOOL)requiresMainQueueSetup {
  return NO;
}

- (instancetype)init {
  if (self = [super init]) {
    dispatch_async(IEEncodeQueue(), ^{
      IERemoveLeftovers();
    });
  }
  return self;
}

- (std::shared_ptr<facebook::react::TurboModule>)getTurboModule:
    (const facebook::react::ObjCTurboModule::InitParams &)params {
  return std::make_shared<facebook::react::NativeImageEncoderSpecJSI>(params);
}

- (void)prepareJpeg:(JS::NativeImageEncoder::PrepareJpegOptions &)options
            resolve:(RCTPromiseResolveBlock)resolve
             reject:(RCTPromiseRejectBlock)reject {
  NSString *uri = options.uri();
  double quality = options.quality();
  NSInteger maxSide = (NSInteger)options.maxSide();
  BOOL keepJpeg = options.keepJpeg();
  NSTimeInterval fetchTimeout = options.fetchTimeout().value_or(kDefaultStalledFetchTimeout);
  NSString *outputPath = options.outputDirectory();
  NSURL *outputDirectory = nil;
  if (outputPath.length > 0) {
    outputDirectory = [NSURL fileURLWithPath:outputPath isDirectory:YES];
    NSError *error = nil;
    if (![[NSFileManager defaultManager] createDirectoryAtURL:outputDirectory
                                  withIntermediateDirectories:YES
                                                   attributes:nil
                                                        error:&error]) {
      reject(kErrorEncodeFailed, @"Output directory could not be created", error);
      return;
    }
  }

  if (![uri hasPrefix:kPhotoLibraryScheme]) {
    NSURL *fileURL = IEFileURL(uri);
    dispatch_async(IEEncodeQueue(), ^{
      IEPrepare(fileURL, NO, outputDirectory, quality, maxSide, keepJpeg, resolve, reject);
    });
    return;
  }

  NSString *identifier = [uri substringFromIndex:kPhotoLibraryScheme.length];
  PHAsset *asset = [PHAsset fetchAssetsWithLocalIdentifiers:@[ identifier ] options:nil].firstObject;
  PHAssetResource *resource = asset ? IECurrentPhotoResource(asset) : nil;
  if (resource == nil) {
    reject(kErrorSourceUnavailable, @"Photo library asset is unavailable", nil);
    return;
  }
  [self fetchResource:resource
              timeout:fetchTimeout
           completion:^(NSURL *_Nullable sourceURL, NSError *_Nullable error) {
             if (sourceURL == nil) {
               reject(kErrorSourceUnavailable, @"Photo library asset could not be loaded", error);
               return;
             }
             dispatch_async(IEEncodeQueue(), ^{
               IEPrepare(sourceURL, YES, outputDirectory, quality, maxSide, keepJpeg, resolve, reject);
             });
           }];
}

// writeData streams the asset (downloading it from iCloud if needed) to disk instead of RAM. It cannot be
// cancelled, so a fetch whose progress stalls is abandoned and its late completion is ignored.
- (void)fetchResource:(PHAssetResource *)resource
              timeout:(NSTimeInterval)timeout
           completion:(void (^)(NSURL *_Nullable sourceURL, NSError *_Nullable error))completion {
  NSURL *destination = IETemporaryURL(kSourcePrefix, @"");
  __block os_unfair_lock lock = OS_UNFAIR_LOCK_INIT;
  __block BOOL settled = NO;
  __block CFAbsoluteTime lastProgress = CFAbsoluteTimeGetCurrent();
  BOOL (^settle)(void) = ^BOOL {
    os_unfair_lock_lock(&lock);
    BOOL first = !settled;
    settled = YES;
    os_unfair_lock_unlock(&lock);
    return first;
  };

  PHAssetResourceRequestOptions *request = [PHAssetResourceRequestOptions new];
  request.networkAccessAllowed = YES;
  request.progressHandler = ^(double progress) {
    os_unfair_lock_lock(&lock);
    lastProgress = CFAbsoluteTimeGetCurrent();
    os_unfair_lock_unlock(&lock);
  };
  [[PHAssetResourceManager defaultManager] writeDataForAssetResource:resource
                                                              toFile:destination
                                                             options:request
                                                   completionHandler:^(NSError *_Nullable error) {
                                                     if (!settle()) {
                                                       IERemove(destination);
                                                       return;
                                                     }
                                                     if (error != nil) {
                                                       IERemove(destination);
                                                       completion(nil, error);
                                                       return;
                                                     }
                                                     completion(destination, nil);
                                                   }];

  __block void (^watch)(void);
  void (^check)(void) = ^{
    os_unfair_lock_lock(&lock);
    BOOL done = settled;
    BOOL stalled = CFAbsoluteTimeGetCurrent() - lastProgress > timeout;
    os_unfair_lock_unlock(&lock);
    if (done) {
      watch = nil;
      return;
    }
    if (stalled && settle()) {
      watch = nil;
      IERemove(destination);
      completion(nil, nil);
      return;
    }
    watch();
  };
  watch = ^{
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kStalledFetchCheckInterval * NSEC_PER_SEC)),
                   dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), check);
  };
  watch();
}

@end
