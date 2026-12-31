package com.redsnap.app

import android.graphics.ImageDecoder
import com.redsnap.app.data.ImageProcessor
import java.nio.ByteBuffer

/** Robolectric décode les images depuis la mémoire, mais pas depuis un descripteur de fichier. */
fun testProcessor() = ImageProcessor { file -> ImageDecoder.createSource(ByteBuffer.wrap(file.readBytes())) }
