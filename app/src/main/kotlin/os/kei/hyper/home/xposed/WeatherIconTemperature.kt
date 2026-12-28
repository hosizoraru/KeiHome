package os.kei.hyper.home.xposed

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import os.kei.hyper.home.iconpack.NativeWeatherLayerProgram

/** Owned by one snapshot worker and scoped to its Android user. */
internal class WeatherIconTemperature {

  private val temperaturePattern = Regex("""([+-]?\d{1,3})\s*(?:°\s*[CF]?|℃|℉)?""")
  @Volatile private var readings = arrayOfNulls<WeatherState>(2)

  fun clear() { readings = arrayOfNulls(2) }

  fun read(context: Context, global: Boolean, forceRefresh: Boolean = false): Int? {
    val slot = if (global) 1 else 0
    val current = readings
    val now = SystemClock.elapsedRealtime()
    if (!forceRefresh) current[slot]?.takeIf { now < it.deadline }?.let { return it.temperature }
    val temperature = try {
      val owner = context.packageManager.resolveContentProvider("weather", 0)?.packageName
      if (owner != PACKAGE) null
      else if (global) query(context, NativeWeatherLayerProgram.GLOBAL_URI, true)
        ?: query(context, NativeWeatherLayerProgram.GLOBAL_FALLBACK_URI, true)
      else query(context, NativeWeatherLayerProgram.LOCAL_URI, false)
    } catch (_: RuntimeException) {
      null
    }
    val previous = current[slot]
    if (temperature == null && previous?.temperature != null) {
      previous.checkedAtElapsedMs = now
      return previous.temperature
    }
    if (previous != null && previous.temperature == temperature) previous.checkedAtElapsedMs = now
    else current[slot] = WeatherState(temperature, global, now)
    return temperature
  }

  private fun query(context: Context, uri: String, requirePublished: Boolean): Int? {
    val projection = if (requirePublished) arrayOf("temperature", "publish_time")
      else arrayOf("temperature")
    return context.contentResolver.query(Uri.parse(uri), projection, null, null, null)?.use { cursor ->
      if (!cursor.moveToFirst()) return@use null
      if (requirePublished && cursor.getString(cursor.getColumnIndexOrThrow("publish_time"))
          ?.toLongOrNull()?.takeIf { it != 0L } == null) return@use null
      val value = cursor.getString(cursor.getColumnIndexOrThrow("temperature"))?.trim()
        ?: return@use null
      temperaturePattern.matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()
    }
  }

  companion object {
    const val PACKAGE = "com.miui.weather2"
  }
}
