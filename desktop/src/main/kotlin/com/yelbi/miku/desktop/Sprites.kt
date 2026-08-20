package com.yelbi.miku.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.yelbi.miku.core.Sprite
import javax.imageio.ImageIO

/** The avatar's frames, decoded once at startup and kept in memory. */
class SpriteCache private constructor(private val images: Map<Sprite, ImageBitmap>) {

    operator fun get(sprite: Sprite): ImageBitmap =
        images[sprite] ?: error("Sprite ${sprite.file} was not loaded")

    companion object {
        /** Loads every sprite from `resources/sprites`, failing loudly if the set is incomplete. */
        fun load(): SpriteCache {
            val images = Sprite.entries.associateWith { sprite ->
                val path = "/sprites/${sprite.file}"
                val stream = SpriteCache::class.java.getResourceAsStream(path)
                    ?: error("Missing sprite $path — the image set is incomplete")
                stream.use { ImageIO.read(it).toComposeImageBitmap() }
            }
            return SpriteCache(images)
        }
    }
}
