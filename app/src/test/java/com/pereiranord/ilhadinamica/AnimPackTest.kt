package com.pereiranord.ilhadinamica

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.pereiranord.ilhadinamica.anim.AnimPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class AnimPackTest {
    private fun lottie(nm: String) = """{"v":"5.7.0","fr":60,"ip":0,"op":30,"w":24,"h":24,"nm":"$nm","layers":[]}"""

    @Test
    fun importsZipAndChoosesByName() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        AnimPack.init(ctx)
        AnimPack.clear()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
            put("pack/inventory.csv", "asset_id,json_file,name\n1,1.json,anim_wifi\n2,2.json,anim_charging_3\n")
            put("pack/1.json", lottie("x"))
            put("pack/2.json", lottie("y"))
            put("pack/3.json", lottie("Flashlight on"))
            put("pack/notes.json", """{"hello":1}""")
        }
        val f = File(ctx.cacheDir, "p.zip").apply { writeBytes(out.toByteArray()) }
        assertEquals(3, AnimPack.import(ctx, Uri.fromFile(f)))
        assertEquals(3, AnimPack.library().size)
        assertNotNull(AnimPack.fileFor("WIFI_ON"))
        assertTrue(AnimPack.reversed("WIFI_OFF"))
        assertNotNull(AnimPack.fileFor(AnimPack.CHARGING))
        assertNotNull(AnimPack.fileFor(AnimPack.FLASHLIGHT))
        assertNull(AnimPack.fileFor("CAMERA_IN_USE"))
        AnimPack.clear()
        assertEquals(0, AnimPack.library().size)
    }
}
