package com.asrient.superman

import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import expo.modules.kotlin.types.Enumerable
import android.os.Environment
import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.util.concurrent.ConcurrentHashMap
import android.os.StatFs

enum class StandardDirectory(val value: String) : Enumerable {
  DOCUMENTS("Documents"),
  DOWNLOADS("Downloads"),
  PICTURES("Pictures"),
  VIDEOS("Videos"),
  MUSIC("Music"),
  MOVIES("Movies"),
  PHONE_STORAGE("Phone Storage"),
  SD_CARD("SD Card");
}

class SupermanModule : Module() {
  // UDP socket management
  private val udpSockets = ConcurrentHashMap<String, UdpSocket>()
  private val socketIdCounter = java.util.concurrent.atomic.AtomicInteger(0)

  // Cached resolved addresses for UDP send fast-path (avoids InetSocketAddress allocation per packet)
  private val udpAddressCache = ConcurrentHashMap<String, java.net.InetSocketAddress>()

  data class UdpSocket(
    val socket: java.net.DatagramSocket,
    val thread: Thread,
    val socketId: String
  )

  // Helper function to get MIME type
  private fun getMimeType(filePath: String): String? {
    val extension = filePath.substringAfterLast('.', "")
    return if (extension.isNotEmpty()) {
      MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
    } else {
      null
    }
  }

  // Helper function to get context
  private fun getContext(): Context {
    return appContext.reactContext ?: throw IllegalStateException("React context not available")
  }

  // Helper functions for public directories (unchanged)
  private fun getPublicDirectory(environmentConstant: String): String? {
    return try {
      val publicDir = Environment.getExternalStoragePublicDirectory(environmentConstant)
        ?: return null

      if (!publicDir.exists()) {
        publicDir.mkdirs()
      }

      Uri.fromFile(publicDir).toString()
    } catch (e: Exception) {
      null
    }
  }

  private fun getPhoneStorageRoot(): String? {
    return try {
      val context = getContext()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        storageManager.storageVolumes.find { it.isPrimary }?.directory?.let {
          Uri.fromFile(it).toString()
        }
      } else {
        @Suppress("DEPRECATION")
        Environment.getExternalStorageDirectory()?.let { Uri.fromFile(it).toString() }
      }
    } catch (e: Exception) {
      null
    }
  }

  private fun getSDCardPath(): String? {
    return try {
      val context = getContext()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        storageManager.storageVolumes.find { volume ->
          volume.isRemovable && !volume.isPrimary
        }?.directory?.let { sdPath ->
          Uri.fromFile(sdPath).toString()
        }
      } else {
        val externalDirs = ContextCompat.getExternalFilesDirs(context, null)
        externalDirs.find { dir ->
          dir != null && Environment.isExternalStorageRemovable(dir)
        }?.let { sdCardDir ->
          val sdCardRoot = sdCardDir.parentFile?.parentFile?.parentFile?.parentFile
          sdCardRoot?.let { Uri.fromFile(it).toString() }
        }
      }
    } catch (e: Exception) {
      null
    }
  }

  override fun definition() = ModuleDefinition {
    Name("Superman")

    Function("hello") { "Hello world! 👋" }

    Function("getStandardDirectoryUri") { standardDirectory: StandardDirectory ->
      val directoryUri = when (standardDirectory) {
        StandardDirectory.DOCUMENTS -> getPublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        StandardDirectory.DOWNLOADS -> getPublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        StandardDirectory.PICTURES -> getPublicDirectory(Environment.DIRECTORY_PICTURES)
        StandardDirectory.VIDEOS -> getPublicDirectory(Environment.DIRECTORY_MOVIES)
        StandardDirectory.MUSIC -> getPublicDirectory(Environment.DIRECTORY_MUSIC)
        StandardDirectory.MOVIES -> getPublicDirectory(Environment.DIRECTORY_MOVIES)
        StandardDirectory.PHONE_STORAGE -> getPhoneStorageRoot()
        StandardDirectory.SD_CARD -> getSDCardPath()
      }
      directoryUri
    }

    AsyncFunction("generateThumbnailJpeg") { fileUri: String ->
      try {
        val uri = Uri.parse(fileUri)
        val file = File(uri.path ?: throw IllegalArgumentException("Invalid file path"))
        if (!file.exists()) throw IllegalArgumentException("File does not exist: ${file.absolutePath}")
        val mimeType = getMimeType(file.absolutePath)
        val thumbnail: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          val thumbnailSize = Size(256, 256)
          when {
            mimeType?.startsWith("image/") == true -> ThumbnailUtils.createImageThumbnail(file, thumbnailSize, null)
            mimeType?.startsWith("video/") == true -> ThumbnailUtils.createVideoThumbnail(file, thumbnailSize, null)
            else -> throw IllegalArgumentException("Unsupported file type: $mimeType")
          }
        } else {
          @Suppress("DEPRECATION")
          when {
            mimeType?.startsWith("image/") == true -> {
              val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
              BitmapFactory.decodeFile(file.absolutePath, opts)
              val scale = maxOf(1, minOf(opts.outWidth / 256, opts.outHeight / 256))
              val decodeOpts = BitmapFactory.Options().apply { inSampleSize = scale }
              val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                  ?: throw IllegalArgumentException("Could not decode image")
              ThumbnailUtils.extractThumbnail(decoded, 256, 256, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
            }
            mimeType?.startsWith("video/") == true -> ThumbnailUtils.createVideoThumbnail(file.absolutePath, MediaStore.Video.Thumbnails.MINI_KIND)
                ?: throw IllegalArgumentException("Could not generate video thumbnail")
            else -> throw IllegalArgumentException("Unsupported file type: $mimeType")
          }
        }
        val outputStream = ByteArrayOutputStream()
        thumbnail.compress(Bitmap.CompressFormat.JPEG, 80, outputStream)
        val jpegData = outputStream.toByteArray()
        outputStream.close()
        thumbnail.recycle()
        return@AsyncFunction jpegData
      } catch (e: Exception) {
        throw Exception("Failed to generate thumbnail: ${e.message}", e)
      }
    }

    // UDP functions using raw DatagramSocket (no Ktor overhead)
    AsyncFunction("udpCreateSocket") {
      val socketId = "udp_${socketIdCounter.incrementAndGet()}"
      socketId
    }

    AsyncFunction("udpBind") { socketId: String, port: Int?, address: String?, promise: expo.modules.kotlin.Promise ->
      try {
        val bindPort = port ?: 0
        val bindAddress = address ?: "0.0.0.0"

        val socket = java.net.DatagramSocket(null)
        socket.reuseAddress = true
        socket.bind(java.net.InetSocketAddress(bindAddress, bindPort))
        socket.receiveBufferSize = 2 * 1024 * 1024
        socket.sendBufferSize = 2 * 1024 * 1024

        val actualPort = socket.localPort
        val actualAddress = socket.localAddress?.hostAddress ?: bindAddress

        // Dedicated receive thread: reads directly into reusable buffers.
        // No Ktor, no coroutines — one receive() → one memcpy into batch buffer.
        val recvThread = Thread({
          val recvBuf = ByteArray(1500)
          val recvPacket = java.net.DatagramPacket(recvBuf, recvBuf.size)

          // Reusable batch buffers — raw concatenated data + separate lengths array.
          var batchData = ByteArray(64 * 1300)
          val batchLengths = IntArray(64)
          var batchOffset = 0
          var batchCount = 0
          var batchAddr = ""
          var batchPort = 0

          // soTimeout = 0: block indefinitely until a packet arrives (no CPU when idle).
          // After receiving the first packet of a batch, switch to 1ms timeout to
          // flush partial batches quickly. Two setsockopt calls per batch cycle.

          try {
            while (!Thread.currentThread().isInterrupted) {
              try {
                socket.receive(recvPacket)
              } catch (_: java.net.SocketTimeoutException) {
                // 1ms elapsed with no more data — flush the partial batch
                if (batchCount > 0) {
                  sendEvent("udpMessageBatch", mapOf(
                    "socketId" to socketId,
                    "address" to batchAddr,
                    "port" to batchPort,
                    "data" to batchData.copyOf(batchOffset),
                    "lengths" to batchLengths.copyOf(batchCount)
                  ))
                  batchOffset = 0
                  batchCount = 0
                }
                socket.soTimeout = 0 // back to blocking — zero CPU while idle
                continue
              }

              val len = recvPacket.length
              val addr = recvPacket.address?.hostAddress ?: ""
              val pktPort = recvPacket.port

              if (batchCount == 0) {
                batchAddr = addr
                batchPort = pktPort
                // First packet of a new batch — enable short timeout for flushing
                socket.soTimeout = 1
              }

              // Grow data buffer if needed (rare)
              val needed = batchOffset + len
              if (batchData.size < needed) {
                val newBuf = ByteArray(needed * 2)
                System.arraycopy(batchData, 0, newBuf, 0, batchOffset)
                batchData = newBuf
              }

              System.arraycopy(recvBuf, 0, batchData, batchOffset, len)
              batchLengths[batchCount] = len
              batchOffset += len
              batchCount++

              // Flush when full or sender changed.
              if (batchCount >= 64 || batchAddr != addr || batchPort != pktPort) {
                sendEvent("udpMessageBatch", mapOf(
                  "socketId" to socketId,
                  "address" to batchAddr,
                  "port" to batchPort,
                  "data" to batchData.copyOf(batchOffset),
                  "lengths" to batchLengths.copyOf(batchCount)
                ))
                batchOffset = 0
                batchCount = 0
                socket.soTimeout = 0 // back to blocking
              }
            }
          } catch (_: java.net.SocketException) {
            // Socket closed — normal shutdown
          } catch (e: Exception) {
            sendEvent("udpError", mapOf("socketId" to socketId, "error" to (e.message ?: "Unknown error")))
          } finally {
            sendEvent("udpClose", mapOf("socketId" to socketId))
            udpSockets.remove(socketId)
            try { socket.close() } catch (_: Exception) {}
          }
        }, "udp-recv-$socketId").apply {
          isDaemon = true
          priority = Thread.MAX_PRIORITY
          start()
        }

        val udpSocket = UdpSocket(socket, recvThread, socketId)
        udpSockets[socketId] = udpSocket
        sendEvent("udpListening", mapOf("socketId" to socketId, "address" to actualAddress, "port" to actualPort))
        promise.resolve(mapOf("address" to actualAddress, "port" to actualPort))
      } catch (e: Exception) {
        promise.reject("UDP_BIND", e.message ?: "Unknown error", e)
      }
    }

    AsyncFunction("udpSend") { socketId: String, data: ByteArray, port: Int, address: String, promise: expo.modules.kotlin.Promise ->
      try {
        val s = udpSockets[socketId]?.socket ?: throw IllegalArgumentException("Socket not found: $socketId")
        val cacheKey = "$address:$port"
        val target = udpAddressCache.getOrPut(cacheKey) {
          java.net.InetSocketAddress(address, port)
        }
        val packet = java.net.DatagramPacket(data, data.size, target)
        s.send(packet)
        promise.resolve(true)
      } catch (e: Exception) {
        promise.reject("UDP_SEND", e.message ?: "Unknown error", e)
      }
    }

    AsyncFunction("udpClose") { socketId: String, promise: expo.modules.kotlin.Promise ->
      try {
        val udpSocket = udpSockets.remove(socketId)
        if (udpSocket != null) {
          try { udpSocket.socket.close() } catch (_: Exception) {}
          udpSocket.thread.interrupt()
        }
        promise.resolve(true)
      } catch (e: Exception) {
        promise.reject("UDP_CLOSE", e.message ?: "Unknown error", e)
      }
    }

    AsyncFunction("getDisks") {
      val disks = mutableListOf<Map<String, Any>>()
      val context = getContext()

      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
          for (volume in storageManager.storageVolumes) {
            val dir = volume.directory ?: continue
            if (!dir.exists()) continue
            try {
              val stat = StatFs(dir.path)
              val type = if (volume.isPrimary) "internal" else "external"
              val name = if (volume.isPrimary) "Internal Storage" else (volume.getDescription(context) ?: "SD Card")
              disks.add(mapOf(
                "type" to type,
                "name" to name,
                "path" to Uri.fromFile(dir).toString(),
                "size" to (stat.blockCountLong * stat.blockSizeLong),
                "free" to (stat.availableBlocksLong * stat.blockSizeLong)
              ))
            } catch (e: Exception) {
              android.util.Log.e("SupermanModule", "Failed to read stats for ${dir.path}: ${e.message}")
            }
          }
        } else {
          @Suppress("DEPRECATION")
          val dir = Environment.getExternalStorageDirectory()
          if (dir != null && dir.exists()) {
            try {
              val stat = StatFs(dir.path)
              disks.add(mapOf(
                "type" to "internal",
                "name" to "Internal Storage",
                "path" to Uri.fromFile(dir).toString(),
                "size" to (stat.blockCountLong * stat.blockSizeLong),
                "free" to (stat.availableBlocksLong * stat.blockSizeLong)
              ))
            } catch (e: Exception) {
              android.util.Log.e("SupermanModule", "Failed to read stats for ${dir.path}: ${e.message}")
            }
          }
        }
      } catch (e: Exception) {
        android.util.Log.e("SupermanModule", "Error getting disks: ${e.message}", e)
      }

      return@AsyncFunction disks
    }

    Function("hasAllFilesAccess") {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
      } else {
        true
      }
    }

    Function("requestAllFilesAccess") {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
        try {
          val context = getContext()
          val intent = android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}")
          )
          intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
          context.startActivity(intent)
          true
        } catch (e: Exception) {
          try {
            val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            getContext().startActivity(intent)
            true
          } catch (_: Exception) {
            false
          }
        }
      } else {
        true
      }
    }

    AsyncFunction("openFile") { filePath: String ->
      val context = getContext()
      val uri = Uri.parse(filePath)
      val file = File(uri.path ?: throw IllegalArgumentException("Invalid file path"))
      if (!file.exists()) throw IllegalArgumentException("File not found: ${file.absolutePath}")

      val contentUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.superman.provider",
        file
      )
      val mimeType = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(file.extension)
        ?: "application/octet-stream"

      val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(contentUri, mimeType)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(intent)
    }

    Events("udpMessageBatch", "udpError", "udpListening", "udpClose")
  }
}
