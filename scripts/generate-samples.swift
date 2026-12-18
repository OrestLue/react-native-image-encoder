// Generates the sample images in example/src/assets. Synthetic gradients with noise, Display P3,
// GPS set, and EXIF orientation 6 on the large ones (a landscape image that displays portrait,
// with a white square in the stored top-left corner).
// Usage: swift scripts/generate-samples.swift example/src/assets
import Foundation
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

func makeImage(_ w: Int, _ h: Int, noise: UInt32 = 0x1F) -> CGImage {
  let cs = CGColorSpace(name: CGColorSpace.displayP3)!
  let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: cs,
                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
  let buf = ctx.data!.bindMemory(to: UInt8.self, capacity: ctx.bytesPerRow * h)
  var seed: UInt32 = 12345
  for y in 0..<h {
    let row = buf + y * ctx.bytesPerRow
    for x in 0..<w {
      seed = seed &* 1664525 &+ 1013904223
      let n = Int((seed >> 24) & noise) - Int(noise + 1) / 2
      let fx = Double(x) / Double(w), fy = Double(y) / Double(h)
      let r = 128 + 100 * sin(fx * 9 + fy * 3)
      let g = 128 + 100 * sin(fy * 7 - fx * 2)
      let b = 128 + 100 * cos((fx + fy) * 5)
      row[x * 4] = UInt8(max(0, min(255, Int(r) + n)))
      row[x * 4 + 1] = UInt8(max(0, min(255, Int(g) + n)))
      row[x * 4 + 2] = UInt8(max(0, min(255, Int(b) + n)))
      row[x * 4 + 3] = 255
    }
  }
  // Marker in the top-left corner to make orientation visible.
  ctx.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
  ctx.fill(CGRect(x: 0, y: h - h / 6, width: w / 6, height: h / 6))
  return ctx.makeImage()!
}

func write(_ image: CGImage, _ path: String, _ type: UTType, _ quality: Double, orientation: Int, gps: Bool) {
  let dest = CGImageDestinationCreateWithURL(URL(fileURLWithPath: path) as CFURL, type.identifier as CFString, 1, nil)!
  var props: [CFString: Any] = [
    kCGImageDestinationLossyCompressionQuality: quality,
    kCGImagePropertyOrientation: orientation,
  ]
  if gps {
    props[kCGImagePropertyGPSDictionary] = [
      kCGImagePropertyGPSLatitude: 48.8584, kCGImagePropertyGPSLatitudeRef: "N",
      kCGImagePropertyGPSLongitude: 2.2945, kCGImagePropertyGPSLongitudeRef: "E",
    ]
  }
  CGImageDestinationAddImage(dest, image, props as CFDictionary)
  precondition(CGImageDestinationFinalize(dest))
}

let out = CommandLine.arguments[1]
let big = makeImage(4032, 3024)
write(big, out + "/photo-12mp.jpg", .jpeg, 0.95, orientation: 6, gps: true)
write(big, out + "/photo-12mp.heic", .heic, 0.9, orientation: 6, gps: true)
let small = makeImage(1600, 1200)
write(small, out + "/photo-small.jpg", .jpeg, 0.8, orientation: 1, gps: true)
write(makeImage(8064, 6048, noise: 0x07), out + "/photo-48mp.jpg", .jpeg, 0.85, orientation: 6, gps: true)
// photo-xmp-location.jpg is photo-small.jpg with an XMP location added by exiftool:
// exiftool -o photo-xmp-location.jpg -XMP-photoshop:City=Paris -XMP-photoshop:Country=France \
//   -XMP-exif:GPSLatitude=48.8584 -XMP-exif:GPSLongitude=2.2945 photo-small.jpg
