package local.z30.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import local.z30.assistant.edit.*
import local.z30.assistant.ui.edit.ExportResults
import local.z30.assistant.ui.theme.CameraTheme

@Preview(widthDp = 320,heightDp = 640,fontScale = 1.5f)
@Composable private fun PartialBatchPreview() {
    val rows = List(3) { i ->
        Item(Source("sample$i","DSC_000$i.JPG","$i",Dimensions(4000,3000),1,false,false),
            status = if (i == 1) Outcome.Failed else Outcome.Done,
            actual = if (i == 1) null else "DSC_000${i}_edit.jpg",reason = "文件不可用")
    }
    CameraTheme {
        Surface {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text("批量导出 3 张")
                Button({}) { Text("仅重试失败项") }
                ExportResults(Batch(rows,EditRecipe(),"0",false,false,"Pictures/Z30",1))
            }
        }
    }
}

@Preview(widthDp = 390,heightDp = 844)
@Composable private fun EditorPreview() {
    val bitmap = remember {
        android.graphics.Bitmap.createBitmap(320,240,android.graphics.Bitmap.Config.ARGB_8888).apply {
            val canvas = android.graphics.Canvas(this)
            canvas.drawColor(0xff8296aa.toInt())
            val paint = android.graphics.Paint().apply { color = 0xffffd451.toInt() }
            canvas.drawCircle(222f,80f,36f,paint)
            paint.color = 0xff283831.toInt()
            canvas.drawRect(0f,158f,320f,240f,paint)
        }
    }
    CameraTheme {
        Surface {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                local.z30.assistant.ui.edit.EditorHeader("DSC_0023.JPG",true,true,{},{},{},{})
                Box(Modifier.weight(1f)) { local.z30.assistant.ui.edit.ZoomPhoto(bitmap,true) }
                Text("基本    色彩    HSL    曲线    裁剪    风格")
                Text("亮度    +15")
                Slider(15f,{},valueRange = -100f..100f)
                Text("重置此项")
            }
        }
    }
}
