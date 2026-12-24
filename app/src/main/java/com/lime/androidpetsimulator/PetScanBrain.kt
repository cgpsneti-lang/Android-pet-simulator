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
                .put("scanner", "PetScanBrain/offline-silhouette-v1")
                .put("imageWidth", bounds.outWidth)
                .put("imageHeight", bounds.outHeight)
                .put("hasTransparency", bitmap.hasAlpha())
                .put("regions", regions)
                .put("message", "Silhouette scan complete. These are rough region suggestions, not verified hands or legs. Review and label the parts before animation.")
        } finally {
            bitmap.recycle()
        }
    }
}
