package local.z30.assistant.shoot

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlin.math.*

enum class Tool(val title: String, val hint: String, val action: String) {
    Timer("倒计时","延迟后拍摄一张","开始倒计时"),
    Interval("间隔拍摄","从现在开始按固定间隔拍摄","开始间隔拍摄"),
    Date("定时拍摄","按本地日期与时间拍摄一次","开始等待"),
    Sound("声控快门","用声音触发快门，不保存录音","启用声控"),
    Movie("延时合成","按拍摄时间合成无声视频","合成视频"),
    Trail("星轨合成","叠加固定机位照片的亮部","合成星轨")
}

data class Schedule(val tool: Tool, val seconds: Long = 5, val count: Int = 1,
                    val date: LocalDateTime? = null, val zone: ZoneId = ZoneId.systemDefault()) {
    val step = Math.multiplyExact(seconds,1000L)
    val span = Math.multiplyExact(step,(count.toLong()-1))
    init { require(seconds > 0 && count > 0) }
    fun target(now: Long): Long {
        val local = requireNotNull(date)
        val offset = zone.rules.getValidOffsets(local).singleOrNull()
        require(offset != null) { "该时间不存在或重复，请重新选择" }
        return local.toInstant(offset).toEpochMilli().also { require(it > now) { "请选择未来时间" } }
    }
}

data class SoundRequest(val epoch: UUID, val plan: Schedule) {
    fun matches(current: UUID?, configured: Schedule?, tool: Tool?) =
        tool == Tool.Sound && plan.tool == tool && configured == plan && current == epoch
}

data class Progress(val status: String = "正在检查相机", val ok: Int = 0,
                    val skipped: Int = 0, val failed: Int = 0,
                    val db: Double = -96.0, val threshold: Double = -45.0)

class SoundGate {
    private val levels = mutableListOf<Double>()
    private var high = 0
    private var quiet = 0
    private var armed = true
    private var until = Long.MIN_VALUE
    var level = -96.0
    var threshold = -45.0
    var state = "请保持安静，校准 1 秒"
    fun feed(samples: ShortArray, now: Long): Boolean {
        require(samples.size == 320)
        level = 10 * log10(max(1e-10, samples.sumOf { (it / 32768.0).pow(2) } / samples.size))
        if (levels.size < 50) {
            levels.add(level)
            if (levels.size == 50) {
                levels.sort()
                threshold = max(-45.0,(levels[24]+levels[25])/2+12)
                check(threshold < 0) { "环境过响，请重新校准" }
            }
            return false
        }
        high = if (level > threshold) high+1 else 0
        quiet = if (level < threshold-6) quiet+1 else 0
        check(high < 250) { "声音持续过强，请重新校准" }
        if (!armed && now >= until && quiet >= 15) armed = true
        state = when {
            now < until -> "冷却中"
            !armed -> "等待安静"
            high < 2 -> "等待声音"
            else -> {
                armed = false
                until = now+3000
                "已触发"
            }
        }
        return state == "已触发"
    }
}

class Program(private val clock: Clock, private val audio: AudioInput,
              private val zone: () -> ZoneId = { ZoneId.systemDefault() },
              private val sleep: suspend (Long) -> Unit = { delay(it) }) {
    private val lock = Mutex()
    suspend fun run(plan: Schedule, update: (Progress) -> Unit, shot: suspend () -> Unit) {
        val id = UUID.randomUUID()
        check(lock.tryLock(id)) { "另一个拍摄任务正在运行" }
        try {
            var p = Progress()
            fun show(next: Progress) { p = next; update(p) }
            suspend fun fire() {
                currentCoroutineContext().ensureActive()
                show(p.copy(status = "拍摄中"))
                try { shot() }
                catch (e: Exception) {
                    if (e !is CancellationException) show(p.copy(failed = p.failed+1))
                    throw e
                }
                show(p.copy(ok = p.ok+1))
            }
            if (plan.tool == Tool.Sound) {
                coroutineScope {
                    val gate = SoundGate()
                    var active: Job? = null
                    audio.frames().collect {
                        val trigger = gate.feed(it,clock.monotonicMillis())
                        show(p.copy(status = gate.state, db = gate.level, threshold = gate.threshold))
                        if (trigger && active?.isActive != true) active = launch { fire() }
                    }
                }
                return
            }
            val start = clock.monotonicMillis()
            val wall = clock.wallMillis()
            val span = when (plan.tool) {
                Tool.Date -> plan.target(wall)-wall
                Tool.Timer -> plan.step
                Tool.Interval -> plan.span
                else -> error("无效拍摄模式")
            }
            Math.addExact(start,span)
            var i = 0
            val total = if (plan.tool == Tool.Interval) plan.count else 1
            while (i < total) {
                currentCoroutineContext().ensureActive()
                val due = start + if (plan.tool == Tool.Interval) i*plan.step else span
                val late = clock.monotonicMillis()-due
                if (i > 0 && late > 0) {
                    val missed = minOf((late-1)/plan.step+1,(total-i).toLong()).toInt()
                    show(p.copy(skipped = p.skipped+missed))
                    i += missed
                    continue
                }
                while (true) {
                    val now = clock.monotonicMillis()
                    if (plan.tool == Tool.Date) check(zone() == plan.zone &&
                        abs(clock.wallMillis()-wall-(now-start)) < 1000) { "时间或时区已改变，请重新确认" }
                    val left = due-now
                    if (left <= 0) {
                        if (plan.tool == Tool.Date) check(left > -1000) { "定时时间已过，请重新确认" }
                        break
                    }
                    show(p.copy(status = "剩余 ${(left-1)/1000+1} 秒"))
                    sleep(minOf(left, if (plan.tool == Tool.Date) 250L else 1000L))
                }
                currentCoroutineContext().ensureActive()
                if (plan.tool == Tool.Interval) {
                    // A suspended timer can wake in a later slot. Never replay a backlog.
                    val elapsed = (clock.monotonicMillis()-due).coerceAtLeast(0L)
                    val missed = minOf(elapsed/plan.step,(total-i).toLong()).toInt()
                    if (missed > 0) {
                        i += missed
                        show(p.copy(skipped = p.skipped+missed))
                        if (i == total) break
                    }
                }
                fire()
                i++
            }
        } finally { lock.unlock(id) }
    }
}
