package com.imageencoder

import com.facebook.react.bridge.ReactApplicationContext

class ImageEncoderModule(reactContext: ReactApplicationContext) :
  NativeImageEncoderSpec(reactContext) {

  override fun multiply(a: Double, b: Double): Double {
    return a * b
  }

  companion object {
    const val NAME = NativeImageEncoderSpec.NAME
  }
}
