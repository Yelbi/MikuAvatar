package com.yelbi.miku.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.yelbi.miku.core.Sprite

/** The avatar's frames, decoded once from `assets/sprites` and kept in memory. */
class SpriteCache private constructor(private val images: Map<Sprite, Bitmap>) {

    operator fun get(sprite: Sprite): Bitmap =
        images[sprite] ?: error("Sprite ${sprite.file} was not loaded")

    companion object {
        fun load(context: Context): SpriteCache {
            val images = Sprite.entries.associateWith { sprite ->
                context.assets.open("sprites/${sprite.file}").use { BitmapFactory.decodeStream(it) }
                    ?: error("Could not decode sprites/${sprite.file}")
            }
            return SpriteCache(images)
        }
    }
}
