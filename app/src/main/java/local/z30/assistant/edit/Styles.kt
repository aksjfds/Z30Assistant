package local.z30.assistant.edit

import android.content.Context
import java.io.File
import java.io.InputStream
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import local.z30.assistant.transfer.sha

class Styles(context: Context) {
    private val dir = File(context.filesDir,"luts").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("photo-styles",Context.MODE_PRIVATE)
    fun names(prefix: String) = prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.sorted()
    fun label(hash: String) = prefs.getString("lut:$hash",hash) ?: hash
    private var cached: Pair<String,CubeReader>? = null
    @Synchronized fun resolve(key: String): CubeReader? {
        if (key in listOf("","黑白","暖色","复古")) return null
        require(key.matches(Regex("[a-fA-F0-9]{64}")))
        val f = File(dir,key)
        check(f.isFile && f.inputStream().sha() == key) { "缺少 LUT，请重新导入相同内容" }
        return cached?.takeIf { it.first == key }?.second ?: CubeReader.read(f.inputStream()).also { cached = key to it }
    }
    fun addCube(name: String,input: InputStream): String {
        val tmp = File.createTempFile("lut-",".tmp",dir)
        try {
            tmp.outputStream().use { out ->
                val b = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = input.read(b)
                    if (n < 0) break
                    total += n
                    CubeReader.checkLength(total)
                    out.write(b,0,n)
                }
            }
            val cube = CubeReader.read(tmp.inputStream())
            val key = tmp.inputStream().sha()
            check(tmp.renameTo(File(dir,key))) { "无法保存 LUT" }
            if (!prefs.contains("lut:$key")) {
                val used = names("lut:").map(::label)
                val label = generateSequence(1) { it+1 }.map {
                    name+(if (it == 1) "" else " ($it)")+" · ${cube.n} 阶"
                }.first { it !in used }
                check(prefs.edit().putString("lut:$key",label).commit())
            }
            return key
        } finally { tmp.delete() }
    }
    fun preset(name: String): EditRecipe {
        val recipe = Json.decodeFromString<EditRecipe>(checkNotNull(prefs.getString("p:$name",null)))
        resolve(recipe.style)
        return recipe.preset()
    }
    fun save(name: String,recipe: EditRecipe,rename: String? = null) {
        require(name.isNotBlank() && name.length <= 32 && name == name.trim()) { "名称限 1–32 个字符" }
        require(!prefs.contains("p:$name")) { "名称已存在，请更名" }
        val edit = prefs.edit().putString("p:$name",Json.encodeToString(recipe.preset()))
        if (rename != null) edit.remove("p:$rename")
        check(edit.commit()) { "无法保存预设" }
    }
}
