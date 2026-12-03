package com.viniciusnpaula.ultron_vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

data class ImportedVaultMedia(
    val id: String,
    val title: String,
    val mimeType: String,
    val encryptedFileName: String,
    val sizeBytes: Long,
    val pageCount: Int,
)

/**
 * Private offline media store inside `Context.filesDir/vault_media`.
 * Encrypts photos & PDFs at rest with the Keystore-backed AES-256-GCM key,
 * never exports to public storage or MediaStore, and wipes ephemeral buffers on lock.
 */
class VaultMediaStore(
    private val context: Context,
    private val keystoreManager: VaultKeystoreManager = VaultKeystoreManager(context.filesDir),
) {
    private val mediaDir: File = File(context.filesDir, "vault_media")
    private val scratchDir: File = File(context.filesDir, "vault_tmp")

    fun importFromUri(uri: Uri): ImportedVaultMedia {
        mediaDir.mkdirs()
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri)?.lowercase() ?: "application/octet-stream"
        val displayName = queryDisplayName(uri) ?: "arquivo_${System.currentTimeMillis()}"
        val plainBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Não foi possível ler o arquivo selecionado.")

        return try {
            val id = UUID.randomUUID().toString()
            val encryptedFileName = "$id.enc"
            val encrypted = keystoreManager.encryptBlob(plainBytes)
            File(mediaDir, encryptedFileName).writeBytes(encrypted)
            val pageCount = if (rawMime == "application/pdf") {
                countPdfPages(plainBytes)
            } else {
                1
            }
            ImportedVaultMedia(
                id = id,
                title = displayName,
                mimeType = rawMime,
                encryptedFileName = encryptedFileName,
                sizeBytes = plainBytes.size.toLong(),
                pageCount = pageCount,
            )
        } finally {
            VaultRamWiper.zeroize(plainBytes)
        }
    }

    fun readImageBytes(encryptedFileName: String): ByteArray {
        val file = safeMediaFile(encryptedFileName)
        require(file.exists()) { "Mídia cifrada não encontrada." }
        return keystoreManager.decryptBlob(file.readBytes())
    }

    fun renderPdfPagePng(encryptedFileName: String, pageIndex: Int): ByteArray {
        val file = safeMediaFile(encryptedFileName)
        require(file.exists()) { "PDF cifrado não encontrado." }
        val plainPdf = keystoreManager.decryptBlob(file.readBytes())
        scratchDir.mkdirs()
        val scratchFile = File(scratchDir, "pdf_${UUID.randomUUID()}.tmp")
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            scratchFile.writeBytes(plainPdf)
            pfd = ParcelFileDescriptor.open(scratchFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            val clamped = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
            renderer.openPage(clamped).use { page ->
                val scale = 2
                val width = (page.width * scale).coerceAtLeast(1)
                val height = (page.height * scale).coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val out = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                    VaultRamWiper.track(out.toByteArray())
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            try {
                renderer?.close()
            } catch (_: Throwable) {
            }
            try {
                pfd?.close()
            } catch (_: Throwable) {
            }
            secureDeleteFile(scratchFile)
            VaultRamWiper.zeroize(plainPdf)
        }
    }

    fun deleteMediaFile(encryptedFileName: String) {
        val file = safeMediaFile(encryptedFileName)
        secureDeleteFile(file)
    }

    private fun countPdfPages(pdfBytes: ByteArray): Int {
        scratchDir.mkdirs()
        val scratchFile = File(scratchDir, "cnt_${UUID.randomUUID()}.tmp")
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            scratchFile.writeBytes(pdfBytes)
            pfd = ParcelFileDescriptor.open(scratchFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            renderer.pageCount.coerceAtLeast(1)
        } catch (_: Throwable) {
            1
        } finally {
            try {
                renderer?.close()
            } catch (_: Throwable) {
            }
            try {
                pfd?.close()
            } catch (_: Throwable) {
            }
            secureDeleteFile(scratchFile)
        }
    }

    private fun safeMediaFile(fileName: String): File {
        val sanitized = File(fileName).name
        require(sanitized == fileName && !sanitized.contains("..")) { "Nome de arquivo inválido." }
        return File(mediaDir, sanitized)
    }

    private fun secureDeleteFile(file: File) {
        if (!file.exists()) return
        try {
            val len = file.length()
            if (len > 0) {
                RandomAccessFile(file, "rw").use { raf ->
                    val zeros = ByteArray(4096)
                    var remaining = len
                    raf.seek(0L)
                    while (remaining > 0) {
                        val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, chunk)
                        remaining -= chunk
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            file.delete()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Throwable) {
            null
        }
    }
}
