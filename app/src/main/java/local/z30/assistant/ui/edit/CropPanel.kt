package local.z30.assistant.ui.edit

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import kotlin.math.*
import local.z30.assistant.edit.*

@Composable internal fun CropPanel(vm: EditModel,bmp: Bitmap,cancel: () -> Unit) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    val geo = (vm.draft ?: vm.recipe).geometry
    val source = vm.sample?.size ?: return
    val dims = source.swap(geo.turns)
    val image = remember(geo.turns,bmp) {
        Bitmap.createBitmap(bmp,0,0,bmp.width,bmp.height,Matrix().apply { postRotate(geo.turns*90f) },true).asImageBitmap()
    }
    fun ratio(i: Int,d: Dimensions): Double? = when (i) {
        1 -> 1.0
        2 -> d.h.toDouble()/d.w
        3 -> 4.0*d.h/(3*d.w)
        4 -> 16.0*d.h/(9*d.w)
        else -> null
    }
    fun update(g: Geometry) { vm.draft = vm.recipe.copy(geometry = g) }
    val c = geo.crop
    val center = remember(zoom,geo.turns) { Offset(((c.l+c.r)/2).toFloat(),((c.t+c.b)/2).toFloat()) }
    Column(Modifier.fillMaxSize().testTag("E04")) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween,verticalAlignment = Alignment.CenterVertically) {
            TextButton(cancel) { Text("取消") }
            Text("裁剪 · ${geo.bounds(source).size}")
            Button({ vm.commit(vm.recipe.copy(geometry = geo)); vm.tab = 0 }) { Text("应用") }
        }
        fun frame(w: Float,h: Float): Rect {
            val scale = min(w/image.width,h/image.height)*zoom
            val width = image.width*scale
            val height = image.height*scale
            return Rect(Offset(if (width <= w) (w-width)/2 else (w/2-center.x*width).coerceIn(w-width,0f),
                if (height <= h) (h-height)/2 else (h/2-center.y*height).coerceIn(h-height,0f)),Size(width,height))
        }
        Canvas(Modifier.weight(1f).fillMaxWidth().clipToBounds().pointerInput(mode,zoom,geo.turns) {
            val area = frame(size.width.toFloat(),size.height.toFloat())
            var x = 0
            var y = 0
            detectDragGestures(onDragStart = { pos ->
                val crop = (vm.draft ?: vm.recipe).geometry.crop
                val nx = (pos.x-area.left)/area.width
                val ny = (pos.y-area.top)/area.height
                val hit = 24.dp.toPx()
                fun edge(n: Float,a: Double,b: Double,span: Float) = when {
                    abs(n-a)*span <= hit && abs(n-a) <= abs(n-b) -> -1
                    abs(n-b)*span <= hit -> 1
                    else -> 0
                }
                x = edge(nx,crop.l,crop.r,area.width)
                y = edge(ny,crop.t,crop.b,area.height)
            }) { change,delta ->
                change.consume()
                val old = (vm.draft ?: vm.recipe).geometry.crop
                val dx = delta.x.toDouble()/area.width
                val dy = delta.y.toDouble()/area.height
                val next = if (x == 0 && y == 0) {
                    val a = dx.coerceIn(-old.l,1-old.r)
                    val b = dy.coerceIn(-old.t,1-old.b)
                    Crop(old.l+a,old.t+b,old.r+a,old.b+b)
                } else {
                    val u = if (x < 0) old.r else old.l
                    val v = if (y < 0) old.b else old.t
                    val mw = if (x < 0) u else 1-u
                    val mh = if (y < 0) v else 1-v
                    var w = (old.r-old.l+dx*x).coerceIn(min(mw,1.0/dims.w),mw)
                    var h = (old.b-old.t+dy*y).coerceIn(min(mh,1.0/dims.h),mh)
                    ratio(mode,dims)?.let { k ->
                        val maxW = min(mw,mh*k)
                        w = (if (x == 0) h*k else w).coerceIn(min(maxW,max(1.0/dims.w,k/dims.h)),maxW)
                        h = w/k
                    }
                    Crop(if (x < 0) max(0.0,u-w) else u,if (y < 0) max(0.0,v-h) else v,
                        if (x < 0) u else min(1.0,u+w),if (y < 0) v else min(1.0,v+h))
                }
                update(geo.copy(crop = next))
            }
        }) {
            val area = frame(size.width,size.height)
            drawImage(image,dstOffset = IntOffset(area.left.roundToInt(),area.top.roundToInt()),
                dstSize = IntSize(max(1,area.width.roundToInt()),max(1,area.height.roundToInt())))
            val box = Rect(area.left+c.l.toFloat()*area.width,area.top+c.t.toFloat()*area.height,
                area.left+c.r.toFloat()*area.width,area.top+c.b.toFloat()*area.height)
            fun shade(l: Float,t: Float,r: Float,b: Float) {
                drawRect(Color.Black.copy(alpha = .6f),Offset(l,t),Size(r-l,b-t))
            }
            shade(area.left,area.top,area.right,box.top)
            shade(area.left,box.bottom,area.right,area.bottom)
            shade(area.left,box.top,box.left,box.bottom)
            shade(box.right,box.top,area.right,box.bottom)
            drawRect(Color.White,box.topLeft,box.size,style = Stroke(2f))
            for (i in 1..2) {
                val a = box.left+i*box.width/3
                val b = box.top+i*box.height/3
                drawLine(Color.White,Offset(a,box.top),Offset(a,box.bottom))
                drawLine(Color.White,Offset(box.left,b),Offset(box.right,b))
            }
            for (i in 0..2) for (j in 0..2) if (i != 1 || j != 1)
                drawCircle(Color.White,4.dp.toPx(),Offset(box.left+i*box.width/2,box.top+j*box.height/2))
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("自由","原比例","1:1","4:3","16:9").forEachIndexed { i,name ->
                TextButton({ mode = i; ratio(i,dims)?.let { update(geo.copy(crop = c.fitted(it))) } }) {
                    Text(if (i == mode) "✓ $name" else name)
                }
            }
        }
        Row {
            TextButton({
                val g = geo.rotate()
                update(g.copy(crop = ratio(mode,source.swap(g.turns))?.let { g.crop.fitted(it) } ?: g.crop))
            }) { Text("顺时针 90°") }
            TextButton({ zoom = if (zoom == 1f) 3f else 1f }) { Text(if (zoom == 1f) "放大" else "适配") }
            TextButton({ mode = 0; zoom = 1f; update(Geometry()) }) { Text("复位") }
        }
    }
}
