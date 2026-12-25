package local.z30.assistant

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import local.z30.assistant.app.Z30Application
import local.z30.assistant.edit.*
import local.z30.assistant.transfer.sha
import local.z30.assistant.ui.edit.*
import local.z30.assistant.ui.theme.CameraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EditFlowTest {
    @get:Rule val rule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val source = Source("content://test/input","test.jpg","abc",Dimensions(480,320),1,false,false)

    @Test fun u07SingleUndoDiscardCropAndInterruptedCompare() {
        val vm = rule.runOnUiThread {
            EditModel((context as Z30Application).container,context).apply {
                sample = source
                base = Bitmap.createBitmap(480,320,Bitmap.Config.ARGB_8888)
            }
        }
        rule.setContent { CameraTheme { Editor(vm,{},{}) } }
        rule.onNodeWithText("亮度").performClick()
        rule.onNodeWithTag("E03.slider").performTouchInput { swipeRight() }
        rule.runOnIdle { assertTrue(vm.canUndo) }
        rule.onNodeWithText("撤销").performClick()
        rule.runOnIdle { assertEquals(EditRecipe(),vm.recipe); assertFalse(vm.canUndo) }
        rule.onNodeWithTag("E02.tools").performScrollToNode(hasText("裁剪"))
        rule.onNodeWithText("裁剪").performClick()
        rule.onNodeWithText("顺时针 90°").performClick()
        rule.onNodeWithText("取消").performClick()
        rule.runOnIdle { assertEquals(EditRecipe(),vm.recipe) }
        rule.onNodeWithTag("E02.original").performTouchInput { down(center); advanceEventTime(250); cancel() }
        rule.runOnIdle { assertFalse(vm.original) }
    }

    @Test fun u07InvalidLutKeepsTheActiveStyle() {
        val invalid = File.createTempFile("broken-",".cube",context.cacheDir)
        try {
            invalid.writeText("LUT_1D_SIZE 2")
            val before = EditRecipe(style = "暖色",strength = 60)
            val vm = rule.runOnUiThread {
                EditModel((context as Z30Application).container,context).apply {
                    sample = source
                    base = Bitmap.createBitmap(480,320,Bitmap.Config.ARGB_8888)
                    commit(before)
                    tab = 5
                }
            }
            rule.setContent { CameraTheme { Editor(vm,{},{}) } }
            rule.runOnIdle { vm.cube(android.net.Uri.fromFile(invalid)) }
            rule.waitUntil(5000) { !vm.importing }
            rule.onNodeWithText("1D LUT",substring = true).assertExists()
            rule.runOnIdle { assertEquals(before,vm.recipe) }
        } finally { invalid.delete() }
    }

    @Test fun u08ResultsKeepSuccessfulUris() {
        val items = List(3) { Item(source.copy(name = "$it.jpg",hash = "$it")) }
        val batch = Batch(items,EditRecipe(),"0",false,false,"Pictures/Z30",1)
        val partial = runBlocking {
            runBatch(batch,{}) {
                if (it == items[1]) error("broken")
                it.copy(status = Outcome.Done,uri = "content://output/${it.id}")
            }
        }
        rule.setContent { CameraTheme { ExportResults(partial,Modifier.fillMaxSize()) } }
        rule.onNodeWithText("成功 2").assertExists()
        rule.onNodeWithText("失败 1").assertExists()
        var count = 0
        val done = runBlocking {
            runBatch(partial.retry(Outcome.Failed),{}) {
                count++
                it.copy(status = Outcome.Done,uri = "content://output/new")
            }
        }
        assertEquals(1,count)
        assertEquals(partial.items[0],done.items[0])
        assertEquals(partial.items[2],done.items[2])
    }

    @Test fun importedLutSurvivesPickerRemovalButFailsClosedWhenMissing() {
        val token = UUID.randomUUID().toString()
        val file = File.createTempFile("test-",".cube",context.cacheDir)
        file.writeText("# $token\nLUT_3D_SIZE 2\n"+"0 0 0\n".repeat(8))
        val styles = Styles(context)
        val key = file.inputStream().use { styles.addCube(token,it) }
        val privateCopy = File(context.filesDir,"luts/$key")
        try {
            file.delete()
            val recipe = EditRecipe(style = key,geometry = Geometry(1))
            styles.save(token,recipe)
            assertEquals(recipe.preset(),Styles(context).preset(token))
            assertTrue(privateCopy.delete())
            assertTrue(runCatching { styles.preset(token) }.isFailure)
        } finally {
            file.delete()
            privateCopy.delete()
            context.getSharedPreferences("photo-styles",0).edit().remove("p:$token").remove("lut:$key").apply()
        }
    }

    @Test fun r10ExportBakesOrientationAndPreservesSource() {
        val input = File.createTempFile("source-",".jpg",context.cacheDir)
        val out = File.createTempFile("result-",".jpg",context.cacheDir)
        try {
            val bmp = Bitmap.createBitmap(480,320,Bitmap.Config.ARGB_8888)
            input.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG,95,it)) }
            bmp.recycle()
            val hash = input.inputStream().sha()
            for (code in 1..8) {
                val s = source.copy(direction = code,size = source.size.swap(if (code >= 5) 1 else 0))
                val r = EditRecipe(geometry = Geometry(1,Crop(.25,0.0,1.0,.5)))
                encode(input,s,r,null,1,out) {}
                val decoded = checkNotNull(android.graphics.BitmapFactory.decodeFile(out.path))
                assertEquals(r.geometry.bounds(s.size).size,Dimensions(decoded.width,decoded.height))
                decoded.recycle()
                assertEquals(hash,input.inputStream().sha())
            }
        } finally { input.delete(); out.delete() }
    }
}
