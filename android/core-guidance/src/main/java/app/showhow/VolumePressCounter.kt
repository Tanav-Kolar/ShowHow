package app.showhow

/** True when the [count]th press lands within [windowMs] of the first of the last [count] presses. */
class VolumePressCounter(private val count: Int = 3, private val windowMs: Long = 1200) {
    private val times = ArrayDeque<Long>()

    fun onPress(nowMs: Long): Boolean {
        times.addLast(nowMs)
        while (times.size > count) times.removeFirst()
        if (times.size == count && nowMs - times.first() <= windowMs) {
            times.clear()
            return true
        }
        return false
    }
}
