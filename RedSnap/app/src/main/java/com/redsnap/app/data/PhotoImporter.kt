package com.redsnap.app.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/**
 * Copie la photo choisie dans le cache privé. L'autorisation donnée par le sélecteur de photos
 * est temporaire ; la copie permet de continuer même si HyperOS ferme l'app en arrière-plan.
 */
class PhotoImporter(private val context: Context) {
    private val dir = File(context.cacheDir, "import")

    @Throws(IOException::class)
    fun import(uri: Uri): File = newFile { target ->
        val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
        input.use { stream -> target.outputStream().use(stream::copyTo) }
    }

    @Throws(IOException::class)
    fun import(source: File): File = newFile { target -> source.copyTo(target) }

    /** Retrouve une photo en cours de préparation après un redémarrage de l'app. */
    fun find(name: String): File? = File(dir, name).takeIf { it.parentFile == dir && it.isFile }

    /** Supprime toutes les copies temporaires, sauf celle en cours d'utilisation. */
    fun clean(keep: File?) {
        dir.listFiles()?.filter { it != keep }?.forEach(File::delete)
    }

    private fun newFile(fill: (File) -> Unit): File {
        dir.mkdirs()
        val target = File(dir, UUID.randomUUID().toString())
        try {
            fill(target)
        } catch (e: Exception) {
            target.delete()
            // Un fournisseur tiers (galerie, cloud) peut lever autre chose qu'une IOException.
            throw e as? IOException ?: IOException(e)
        }
        return target
    }
}
