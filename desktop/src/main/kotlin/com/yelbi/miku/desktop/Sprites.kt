package com.yelbi.miku.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.yelbi.miku.core.Sprite
import java.awt.Rectangle
import java.awt.geom.Area
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** The avatar's frames, decoded once at startup and kept in memory. */
class SpriteCache private constructor(
    private val images: Map<Sprite, ImageBitmap>,
    private val silhouette: Area,
) {

    operator fun get(sprite: Sprite): ImageBitmap =
        images[sprite] ?: error("Sprite ${sprite.file} was not loaded")

    /**
     * One outline covering everything she ever draws, scaled up, for the window's shape.
     *
     * Her window is a rectangle but she is not, and a rectangle swallows every click that
     * lands in the empty corners — including ones meant for whatever is behind her.
     *
     * Deliberately a single shape set once, not one per pose. Changing the shape of a
     * transparent window exposes area that Compose does not consider damaged, so the previous
     * frame stays visible there and she ghosts — which is exactly what a wide walk cycle did
     * over a narrow sitting pose. It was also expensive: per-frame reshaping measured 9-20%
     * CPU against a 3% baseline, per-family about 4.6%.
     *
     * The cost is precision. This covers 77% of the tile where a single frame covers 52%, so
     * the corners pass clicks through and the gaps between her hair do not.
     */
    val outline: Area get() = silhouette

    companion object {
        /** Loads every sprite from `resources/sprites`, failing loudly if the set is incomplete. */
        /**
         * Traces everything [frames] ever covers as a single shape, in window pixels.
         *
         * Built by adding one rectangle per run of opaque pixels rather than per pixel: a
         * 32x36 sprite is a thousand pixels but only a few dozen runs, and Area is expensive
         * enough that the difference is worth the loop.
         */
        private fun outline(frames: List<BufferedImage>, scale: Float): Area {
            val area = Area()
            val step = scale.toInt().coerceAtLeast(1)
            val width = frames.first().width
            val height = frames.first().height

            for (y in 0 until height) {
                var runStart = -1
                var gap = 0

                for (x in 0..width) {
                    val opaque = x < width &&
                        frames.any { (it.getRGB(x, y) ushr 24) > ALPHA_FLOOR }

                    if (opaque) {
                        if (runStart < 0) runStart = x
                        gap = 0
                    } else if (runStart >= 0) {
                        gap++
                        // Small holes are bridged rather than split into more rectangles.
                        // Applying a shape costs per rectangle, and a two-pixel gap between
                        // strands of hair is not somewhere anyone is trying to click.
                        if (gap > MAX_BRIDGED_GAP || x == width) {
                            val end = x - gap
                            area.add(
                                Area(
                                    Rectangle(
                                        runStart * step,
                                        y * step,
                                        (end - runStart) * step,
                                        step,
                                    ),
                                ),
                            )
                            runStart = -1
                            gap = 0
                        }
                    }
                }
            }
            return area
        }

        /** Anything fainter than this is an anti-aliased edge, not something to click on. */
        private const val ALPHA_FLOOR = 40

        /** Holes narrower than this are filled in, to keep the shape cheap to apply. */
        private const val MAX_BRIDGED_GAP = 3

        fun load(scale: Float = 1f): SpriteCache {
            val decoded = Sprite.entries.associateWith { sprite ->
                val path = "/sprites/${sprite.file}"
                val stream = SpriteCache::class.java.getResourceAsStream(path)
                    ?: error("Missing sprite $path — the image set is incomplete")
                stream.use { ImageIO.read(it) }
            }

            return SpriteCache(
                images = decoded.mapValues { (_, image) -> image.toComposeImageBitmap() },
                silhouette = outline(decoded.values.toList(), scale),
            )
        }
    }
}
