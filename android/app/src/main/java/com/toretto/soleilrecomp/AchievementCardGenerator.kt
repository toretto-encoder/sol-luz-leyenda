package com.toretto.soleilrecomp

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Genera una tarjeta PNG de alta resolución (1200×675) con estética «La Trinidad Dorada»,
 * mostrando el perfil @usuario de Telegram, el progreso por juego y hasta 4 capturas
 * automáticas recientes de logros desbloqueados.
 */
object AchievementCardGenerator {

    private const val CARD_W = 1200
    private const val CARD_H = 675

    fun renderCardBitmap(context: Context, manager: AchievementManager): Bitmap {
        val bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val profile = manager.getProfile()
        val overall = manager.getSummary(null)

        // 1. Fondo obsidiana con degradado y aura dorada superior
        paint.shader = LinearGradient(
            0f, 0f, 0f, CARD_H.toFloat(),
            intArrayOf(Color.parseColor("#0D1322"), Color.parseColor("#080B14"), Color.parseColor("#11172A")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), paint)

        paint.shader = RadialGradient(
            CARD_W * 0.5f, 70f, 520f,
            intArrayOf(Color.parseColor("#3AD4AF37"), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, CARD_W.toFloat(), 320f, paint)
        paint.shader = null

        // 2. Marco doble dorado estilo Grimorio
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = Color.parseColor("#D4AF37")
        c.drawRoundRect(RectF(18f, 18f, CARD_W - 18f, CARD_H - 18f), 22f, 22f, paint)

        paint.strokeWidth = 1.5f
        paint.color = Color.parseColor("#66F5D06B")
        c.drawRoundRect(RectF(28f, 28f, CARD_W - 28f, CARD_H - 28f), 16f, 16f, paint)
        paint.style = Paint.Style.FILL

        // 3. Cabecera: Título + Perfil @usuario de Telegram
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        paint.textSize = 36f
        paint.color = Color.parseColor("#F5D06B")
        c.drawText("SOL, LUZ Y LEYENDA", 52f, 80f, paint)

        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 15f
        paint.color = Color.parseColor("#C8A96A")
        c.drawText("LA TRINIDAD DORADA  ·  TARJETA DE LOGROS", 54f, 106f, paint)

        // Pastilla de perfil @usuario a la derecha (avatar y nombre protagonistas)
        val handleText = profile.displayHandle()
        val avatarBmp = manager.loadAvatarBitmap()
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 30f
        val handleW = paint.measureText(handleText)
        val avatarSize = 58f
        val avatarReserve = if (avatarBmp != null) (avatarSize + 14f) else 0f
        val pillW = (handleW + 64f + avatarReserve).coerceAtLeast(280f).coerceAtMost(540f)
        val pillRect = RectF(CARD_W - 52f - pillW, 38f, CARD_W - 52f, 106f)

        paint.shader = LinearGradient(
            pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
            Color.parseColor("#1D2D48"), Color.parseColor("#131C30"),
            Shader.TileMode.CLAMP
        )
        c.drawRoundRect(pillRect, 34f, 34f, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        paint.color = Color.parseColor("#38BDF8")
        c.drawRoundRect(pillRect, 34f, 34f, paint)
        paint.style = Paint.Style.FILL

        if (avatarBmp != null) {
            val avTop = pillRect.centerY() - avatarSize * 0.5f
            val avRect = RectF(pillRect.left + 6f, avTop, pillRect.left + 6f + avatarSize, avTop + avatarSize)
            c.save()
            val avPath = android.graphics.Path().apply {
                addOval(avRect, android.graphics.Path.Direction.CW)
            }
            c.clipPath(avPath)
            drawBitmapCenterCrop(c, avatarBmp, avRect, paint)
            c.restore()
            avatarBmp.recycle()

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            paint.color = Color.parseColor("#F5D06B")
            c.drawOval(avRect, paint)
            paint.style = Paint.Style.FILL

            paint.color = Color.parseColor("#E0F2FE")
            paint.textAlign = Paint.Align.CENTER
            c.drawText(handleText, (avRect.right + pillRect.right) * 0.5f, pillRect.centerY() + 10f, paint)
        } else {
            paint.color = Color.parseColor("#E0F2FE")
            paint.textAlign = Paint.Align.CENTER
            c.drawText(handleText, pillRect.centerX(), pillRect.centerY() + 10f, paint)
        }

        // Rango debajo de la pastilla
        paint.textSize = 17f
        paint.color = Color.parseColor("#F5D06B")
        c.drawText("★ ${overall.rankTitle}", pillRect.centerX(), pillRect.bottom + 24f, paint)
        paint.textAlign = Paint.Align.LEFT

        // Divisor dorado
        paint.shader = LinearGradient(
            52f, 0f, CARD_W - 52f, 0f,
            intArrayOf(Color.TRANSPARENT, Color.parseColor("#D4AF37"), Color.parseColor("#F5D06B"), Color.parseColor("#D4AF37"), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        c.drawRect(52f, 138f, CARD_W - 52f, 141f, paint)
        paint.shader = null

        // 4. Barra resumen global
        val summaryRect = RectF(52f, 154f, CARD_W - 52f, 216f)
        paint.color = Color.parseColor("#141B2D")
        c.drawRoundRect(summaryRect, 14f, 14f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.color = Color.parseColor("#55D4AF37")
        c.drawRoundRect(summaryRect, 14f, 14f, paint)
        paint.style = Paint.Style.FILL

        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 22f
        paint.color = Color.parseColor("#FAF3E0")
        c.drawText("🏆 ${overall.unlockedCount} / ${overall.totalCount} Logros (${overall.percent}%)", 76f, 193f, paint)

        paint.textAlign = Paint.Align.RIGHT
        paint.color = Color.parseColor("#F5D06B")
        c.drawText("${overall.earnedPoints} / ${overall.totalPoints} PTS", summaryRect.right - 24f, 193f, paint)
        paint.textAlign = Paint.Align.LEFT

        // Barra de progreso global en medio
        val barRect = RectF(445f, 178f, summaryRect.right - 230f, 194f)
        drawProgressBar(c, paint, barRect, overall.unlockedCount, overall.totalCount, "#F5D06B", "#C48A1E")

        // 5. Tres tarjetas de juego (Soleil, Story of Thor, Light Crusader)
        val games = listOf(
            AchievementGame.SOLEIL to R.drawable.medallion_soleil,
            AchievementGame.STORY_OF_THOR to R.drawable.medallion_thor,
            AchievementGame.LIGHT_CRUSADER to R.drawable.medallion_crusader
        )
        val cardGap = 22f
        val gameCardW = (CARD_W - 104f - cardGap * 2f) / 3f
        val gameCardTop = 230f
        val gameCardBottom = 382f

        for (i in games.indices) {
            val (game, iconRes) = games[i]
            val summary = manager.getSummary(game)
            val left = 52f + i * (gameCardW + cardGap)
            val rect = RectF(left, gameCardTop, left + gameCardW, gameCardBottom)

            paint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                Color.parseColor("#192136"), Color.parseColor("#101624"),
                Shader.TileMode.CLAMP
            )
            c.drawRoundRect(rect, 16f, 16f, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.parseColor(game.accentHex)
            c.drawRoundRect(rect, 16f, 16f, paint)
            paint.style = Paint.Style.FILL

            // Medallón del juego (decodificado con inSampleSize=4 para el tamaño 68x68 px)
            val medBmp = try {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeResource(context.resources, iconRes, opts)
            } catch (_: Throwable) {
                null
            }
            if (medBmp != null) {
                val dst = RectF(rect.left + 16f, rect.top + 18f, rect.left + 84f, rect.top + 86f)
                c.drawBitmap(medBmp, null, dst, paint)
                medBmp.recycle()
            }

            paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            paint.textSize = 21f
            paint.color = Color.parseColor("#FAF3E0")
            c.drawText(game.label, rect.left + 98f, rect.top + 48f, paint)

            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            paint.textSize = 16f
            paint.color = Color.parseColor(game.accentHex)
            c.drawText("${summary.unlockedCount} / ${summary.totalCount} logros  ·  ${summary.earnedPoints} pts", rect.left + 98f, rect.top + 76f, paint)

            val gBar = RectF(rect.left + 18f, rect.bottom - 36f, rect.right - 18f, rect.bottom - 20f)
            drawProgressBar(c, paint, gBar, summary.unlockedCount, summary.totalCount, game.accentHex, game.accentHex)
        }

        // 6. Tira de últimos trofeos (hasta 4)
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 15f
        paint.color = Color.parseColor("#C8A96A")
        c.drawText("ÚLTIMOS TROFEOS", 54f, 412f, paint)

        val recent = manager.getRecentUnlocks(4)
        val shotGap = 18f
        val shotW = (CARD_W - 104f - shotGap * 3f) / 4f
        val shotTop = 424f
        val shotH = 148f

        for (i in 0 until 4) {
            val left = 52f + i * (shotW + shotGap)
            val shotRect = RectF(left, shotTop, left + shotW, shotTop + shotH)
            val pair = recent.getOrNull(i)

            paint.color = Color.parseColor("#0E1422")
            c.drawRoundRect(shotRect, 12f, 12f, paint)

            if (pair != null) {
                val (def, unlock) = pair
                val shotBmp = if (unlock.screenshotFile.exists()) {
                    try {
                        BitmapFactory.decodeFile(unlock.screenshotFile.absolutePath)
                    } catch (_: Throwable) {
                        null
                    }
                } else null

                if (shotBmp != null) {
                    c.save()
                    val clipPath = android.graphics.Path().apply {
                        addRoundRect(shotRect, 12f, 12f, android.graphics.Path.Direction.CW)
                    }
                    c.clipPath(clipPath)
                    drawBitmapCenterCrop(c, shotBmp, shotRect, paint)
                    c.restore()
                    shotBmp.recycle()
                } else {
                    paint.textAlign = Paint.Align.CENTER
                    paint.textSize = 32f
                    paint.color = Color.parseColor(def.tier.colorHex)
                    c.drawText(def.tier.icon, shotRect.centerX(), shotRect.centerY() + 10f, paint)
                    paint.textAlign = Paint.Align.LEFT
                }

                // Borde con color del tier
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                paint.color = Color.parseColor(def.tier.borderHex)
                c.drawRoundRect(shotRect, 12f, 12f, paint)
                paint.style = Paint.Style.FILL

                // Título del logro debajo
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                paint.textSize = 14f
                paint.color = Color.parseColor("#FAF3E0")
                val trimmed = if (def.title.length > 26) def.title.take(25) + "…" else def.title
                c.drawText("${def.tier.icon} $trimmed", left + 4f, shotRect.bottom + 22f, paint)

                paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                paint.textSize = 12f
                paint.color = Color.parseColor("#B8B0A0")
                c.drawText("${def.game.label} · +${def.points} pts", left + 4f, shotRect.bottom + 40f, paint)
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.2f
                paint.color = Color.parseColor("#33B8924A")
                c.drawRoundRect(shotRect, 12f, 12f, paint)
                paint.style = Paint.Style.FILL

                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                paint.textSize = 14f
                paint.color = Color.parseColor("#55B8B0A0")
                c.drawText("Próximo logro", shotRect.centerX(), shotRect.centerY() + 5f, paint)
                paint.textAlign = Paint.Align.LEFT
            }
        }

        // 7. Pie de tarjeta
        val dateStr = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault()).format(Date())
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        paint.textSize = 13f
        paint.color = Color.parseColor("#8C8578")
        c.drawText("Trilogía RPG Mega Drive · Android Offline", 52f, CARD_H - 36f, paint)
        paint.textAlign = Paint.Align.RIGHT
        c.drawText(dateStr, CARD_W - 52f, CARD_H - 36f, paint)
        paint.textAlign = Paint.Align.LEFT

        return bmp
    }

    fun generateShareUri(context: Context, manager: AchievementManager, preRendered: Bitmap? = null): Uri? {
        return try {
            val bmp = preRendered ?: renderCardBitmap(context, manager)
            val dir = File(context.filesDir, "cards").apply { if (!exists()) mkdirs() }
            val fileName = "tarjeta_trinidad.png"
            val target = File(dir, fileName)
            FileOutputStream(target).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            if (preRendered == null) bmp.recycle()
            ShareCardProvider.uriForCardFile(fileName)
        } catch (_: Throwable) {
            null
        }
    }

    fun buildShareIntent(context: Context, manager: AchievementManager, preRendered: Bitmap? = null): Intent? {
        val uri = generateShareUri(context, manager, preRendered) ?: return null
        val summary = manager.getSummary(null)
        val handle = manager.getProfile().displayHandle()
        val caption = "🏆 $handle en Sol, Luz y Leyenda (La Trinidad Dorada): " +
            "${summary.unlockedCount}/${summary.totalCount} logros · ${summary.earnedPoints}/${summary.totalPoints} pts (${summary.rankTitle})"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Compartir tarjeta PNG de logros")
    }

    fun saveCardToGallery(context: Context, manager: AchievementManager, preRendered: Bitmap? = null): String? {
        return try {
            val bmp = preRendered ?: renderCardBitmap(context, manager)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "SolLuzYLeyenda_$stamp.png"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SolLuzYLeyenda")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { os ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, os)
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    if (preRendered == null) bmp.recycle()
                    return "Pictures/SolLuzYLeyenda/$displayName"
                }
            }

            // Respaldo para Android 8–9 o dispositivos sin MediaStore externo
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "SolLuzYLeyenda")
                .apply { if (!exists()) mkdirs() }
            val out = File(dir, displayName)
            FileOutputStream(out).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            if (preRendered == null) bmp.recycle()
            out.absolutePath
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawProgressBar(
        c: Canvas,
        paint: Paint,
        rect: RectF,
        value: Int,
        max: Int,
        startHex: String,
        endHex: String
    ) {
        val radius = rect.height() * 0.5f
        paint.color = Color.parseColor("#0B0F1A")
        c.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = Color.parseColor("#44D4AF37")
        c.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL

        val ratio = if (max <= 0) 0f else (value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        if (ratio > 0f) {
            val fillW = (rect.width() * ratio).coerceAtLeast(rect.height())
            val fillRect = RectF(rect.left, rect.top, (rect.left + fillW).coerceAtMost(rect.right), rect.bottom)
            paint.shader = LinearGradient(
                fillRect.left, fillRect.top, fillRect.right, fillRect.top,
                Color.parseColor(startHex), Color.parseColor(endHex),
                Shader.TileMode.CLAMP
            )
            c.drawRoundRect(fillRect, radius, radius, paint)
            paint.shader = null
        }
    }

    private fun drawBitmapCenterCrop(c: Canvas, bmp: Bitmap, dst: RectF, paint: Paint) {
        val srcRatio = bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f)
        val dstRatio = dst.width() / dst.height().coerceAtLeast(1f)
        val srcRect = if (srcRatio > dstRatio) {
            val newW = (bmp.height * dstRatio).toInt().coerceIn(1, bmp.width)
            val x = (bmp.width - newW) / 2
            Rect(x, 0, x + newW, bmp.height)
        } else {
            val newH = (bmp.width / dstRatio).toInt().coerceIn(1, bmp.height)
            val y = (bmp.height - newH) / 2
            Rect(0, y, bmp.width, y + newH)
        }
        c.drawBitmap(bmp, srcRect, dst, paint)
    }
}
