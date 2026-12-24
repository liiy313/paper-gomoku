package com.papergomoku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class V3IconPreviewTest {
    @Test
    fun renderAdaptiveIconPreviews() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val outDir = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }
        val size = 640
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(247, 243, 234))
        // 圆形启动器遮罩
        val clip = Path().apply { addCircle(size / 2f, size / 2f, size * 0.40f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        icon.setBounds(48, 48, size - 48, size - 48)
        icon.draw(canvas)
        canvas.restore()
        FileOutputStream(File(outDir, "redesign-icon-circle.png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()

        // 纯前景层（查看安全区与细节）
        val fg = context.getDrawable(R.drawable.ic_launcher_foreground)!!
        val fgBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val fgCanvas = Canvas(fgBmp)
        fgCanvas.drawColor(Color.rgb(247, 243, 234))
        fg.setBounds(0, 0, size, size)
        fg.draw(fgCanvas)
        FileOutputStream(File(outDir, "redesign-icon-foreground.png")).use {
            fgBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        fgBmp.recycle()
        println("ICON_PREVIEW=" + File(outDir, "redesign-icon-circle.png").absolutePath)
    }
}