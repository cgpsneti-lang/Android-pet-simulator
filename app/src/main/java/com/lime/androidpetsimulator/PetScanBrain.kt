package com.lime.androidpetsimulator

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline first-pass pet image scanner.
 *
 * It analyses transparent-pixel silhouette geometry and proposes regions for review.
 * It is deliberately conservative: geometry alone cannot reliably tell a paw from a hand,
 * or distinguish legs from other appendages in arbitrary cartoon/animal art.
 */
object PetScanBrain {
    fun scan(imageBytes: ByteArray): JSONObject {
        val out = JSONObject()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return out.put("status", "error").put("message", "The image could not be decoded.")
        }

        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > 320) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            imageBytes, 0, imageBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return out.put("status", "error").put("message", "The image could not be decoded.")

        try {
            val w = bitmap.width
            val h = bitmap.height
            val rowCounts = IntArray(h)
            val colCounts = IntArray(w)
            var minX = w
            var minY = h
            var maxX = -1
            var maxY = -1
            var opaque = 0

            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 32) {
                        rowCounts[y]++
                        colCounts[x]++
                        opaque++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }

            if (opaque == 0 || maxX <= minX || maxY <= minY) {
                return out.put("status", "error").put("message", "No visible pet silhouette found.")
            }

            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            val regions = JSONArray()
            val components = JSONArray()

            // Find disconnected opaque pieces (for example, a detached tail or paw).
            // This cannot split limbs that touch the torso, so results remain review-only.
            val visited = Array(h) { BooleanArray(w) }
            val queueX = IntArray(w * h)
            val queueY = IntArray(w * h)
            val found = mutableListOf<Triple<Int, Int, IntArray>>()
            for (sy in minY..maxY) {
                for (sx in minX..maxX) {
                    if (visited[sy][sx] || android.graphics.Color.alpha(bitmap.getPixel(sx, sy)) <= 32) continue
                    var head = 0
                    var tail = 0
                    queueX[tail] = sx
                    queueY[tail] = sy
                    tail++
                    visited[sy][sx] = true
                    var cMinX = sx
                    var cMaxX = sx
                    var cMinY = sy
                    var cMaxY = sy
                    var area = 0
                    while (head < tail) {
                        val px = queueX[head]
                        val py = queueY[head]
                        head++
                        area++
                        cMinX = minOf(cMinX, px)
                        cMaxX = maxOf(cMaxX, px)
                        cMinY = minOf(cMinY, py)
                        cMaxY = maxOf(cMaxY, py)
                        val nx = intArrayOf(px - 1, px + 1, px, px)
                        val ny = intArrayOf(py, py, py - 1, py + 1)
                        for (i in 0..3) {
                            val ax = nx[i]
                            val ay = ny[i]
                            if (ax !in minX..maxX || ay !in minY..maxY || visited[ay][ax]) continue
                            if (android.graphics.Color.alpha(bitmap.getPixel(ax, ay)) > 32) {
                                visited[ay][ax] = true
                                queueX[tail] = ax
                                queueY[tail] = ay
                                tail++
                            } else visited[ay][ax] = true
                        }
                    }
                    if (area >= maxOf(3, opaque / 500)) {
                        found.add(Triple(area, found.size, intArrayOf(cMinX, cMinY, cMaxX + 1, cMaxY + 1)))
                    }
                }
            }
            found.sortedByDescending { it.first }.take(12).forEachIndexed { index, item ->
                val rect = item.third
                components.put(JSONObject()
                    .put("id", index)
                    .put("areaPixels", item.first)
                    .put("x", rect[0].toDouble() / w)
                    .put("y", rect[1].toDouble() / h)
                    .put("width", (rect[2] - rect[0]).toDouble() / w)
                    .put("height", (rect[3] - rect[1]).toDouble() / h))
            }

            fun addRegion(label: String, left: Int, top: Int, right: Int, bottom: Int, confidence: Double) {
                val l = left.coerceIn(minX, maxX)
                val t = top.coerceIn(minY, maxY)
                val r = right.coerceIn(l + 1, maxX + 1)
                val b = bottom.coerceIn(t + 1, maxY + 1)
                regions.put(JSONObject()
                    .put("label", label)
                    .put("x", l.toDouble() / w)
                    .put("y", t.toDouble() / h)
                    .put("width", (r - l).toDouble() / w)
                    .put("height", (b - t).toDouble() / h)
                    .put("confidence", confidence))
            }

            // Coarse geometric proposals only; these are not confirmed anatomy labels.
            val topEnd = minY + (bh * 0.28).toInt()
            val torsoStart = minY + (bh * 0.25).toInt()
            val torsoEnd = minY + (bh * 0.76).toInt()
            val lowerStart = minY + (bh * 0.68).toInt()
            addRegion("head_candidate", minX, minY, maxX + 1, maxOf(minY + 1, topEnd), 0.25)
            addRegion("body_candidate", minX, torsoStart, maxX + 1, maxOf(torsoStart + 1, torsoEnd), 0.20)
            addRegion("lower_appendages_candidate", minX, lowerStart, maxX + 1, maxY + 1, 0.15)

            // Flag side extensions in the middle band as possible arms/paws for manual review.
            val midTop = minY + (bh * 0.25).toInt()
            val midBottom = minY + (bh * 0.78).toInt()
            val center = minX + bw / 2
            val leftExtent = (minX until center).firstOrNull { x ->
                (midTop until midBottom).any { y -> android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 32 }
            } ?: minX
            val rightExtent = (center until maxX + 1).lastOrNull { x ->
                (midTop until midBottom).any { y -> android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 32 }
            } ?: maxX
            addRegion("left_side_appendage_review", minX, midTop, minOf(center, leftExtent + 1), midBottom, 0.10)
            addRegion("right_side_appendage_review", maxOf(center, rightExtent), midTop, maxX + 1, midBottom, 0.10)

            return out.put("status", "needs_review")
                .put("scanner", "PetScanBrain/offline-silhouette-v2")
                .put("imageWidth", bounds.outWidth)
                .put("imageHeight", bounds.outHeight)
                .put("hasTransparency", bitmap.hasAlpha())
                .put("regions", regions)
                .put("disconnectedComponents", components)
                .put("componentCount", found.size)
                .put("message", "Silhouette scan complete. Disconnected pieces are listed separately; attached limbs cannot be reliably split by this offline scan. Review and label every part before animation.")
        } finally {
            bitmap.recycle()
        }
    }
}
