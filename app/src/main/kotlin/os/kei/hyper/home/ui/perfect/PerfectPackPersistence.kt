package os.kei.hyper.home.ui.perfect

import android.content.Context
import java.io.File
import org.json.JSONObject
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions
import os.kei.hyper.home.iconpack.perfect.PerfectIconResult

internal data class PerfectGeneratedRecord(
  val recordId: String,
  val result: PerfectIconResult,
  val options: PerfectIconOptions,
)

internal class PerfectPackPersistence(
  context: Context,
  storageId: String,
) {
  private val storage by lazy { AppLocalStorage.open(context.applicationContext, storageId) }

  fun readLastGenerated(): PerfectGeneratedRecord? {
    val saved = storage.getString(KEY_LAST_GENERATED, null)?.let(::JSONObject) ?: return null
    val result = PerfectIconResult(
      file = File(saved.getString("file")),
      mapped = saved.getInt("mapped"),
      staticCount = saved.getInt("staticCount"),
      dynamicCount = saved.getInt("dynamicCount"),
      downloaded = saved.getInt("downloaded"),
      reused = saved.getInt("reused"),
      revision = saved.getString("revision"),
      rejectedDynamic = saved.optInt("rejectedDynamic", 0),
      contract = saved.optString("contract", ""),
      nightRevision = saved.optString("nightRevision", ""),
      derivedDynamicCount = saved.optInt("derivedDynamicCount", 0),
    )
    val options = PerfectIconOptions(
      style = saved.optString("style"),
      installedOnly = saved.optBoolean("installedOnly", true),
      dynamic = saved.optBoolean("dynamic", true),
      staticNight = saved.optBoolean("staticNight", false),
      fixedDark = saved.optBoolean("fixedDark", false),
    )
    return PerfectGeneratedRecord(saved.optString("recordId"), result, options)
  }

  fun writeLastGenerated(result: PerfectIconResult, options: PerfectIconOptions, recordId: String) {
    val saved = JSONObject().put("recordId", recordId).put("file", result.file.absolutePath)
      .put("mapped", result.mapped).put("staticCount", result.staticCount)
      .put("dynamicCount", result.dynamicCount).put("downloaded", result.downloaded)
      .put("reused", result.reused).put("revision", result.revision)
      .put("rejectedDynamic", result.rejectedDynamic).put("contract", result.contract)
      .put("nightRevision", result.nightRevision).put("derivedDynamicCount", result.derivedDynamicCount)
      .put("style", options.style).put("installedOnly", options.installedOnly).put("dynamic", options.dynamic)
      .put("staticNight", options.staticNight)
      .put("fixedDark", options.fixedDark)
    check(storage.encode(KEY_LAST_GENERATED, saved.toString()))
    storage.sync()
  }

  private companion object {
    const val KEY_LAST_GENERATED = "last_generated"
  }
}
