package os.kei.hyper.home.data

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PadRecentsPreferencesTest {
  @Test fun defaultsAndWireValidation() {
    val defaultChoice = PadRecentsPreferences.readChoice(null)
    assertFalse(defaultChoice.enabled)
    assertEquals(0, defaultChoice.options)
    assertEquals(1, PadRecentsChoice(enabled = true).options)
    assertTrue(PadRecentsOptions.isValid(0))
    assertTrue(PadRecentsOptions.isValid(1))
    assertFalse(PadRecentsOptions.isValid(2))
    assertFalse(PadRecentsOptions.isValid(-1))
    assertTrue(PadRecentsPreferences.isPreferenceKey(null))
    assertTrue(PadRecentsPreferences.isPreferenceKey(PadRecentsPreferences.KEY))
    assertFalse(PadRecentsPreferences.isPreferenceKey(PadDockPreferences.KEY))
  }

  @Test fun saveAndReadConfirmedRoundTrip() = runBlocking {
    val prefs = InMemoryPrefs()
    assertEquals(PadRecentsChoice(enabled = false), PadRecentsPreferences.readConfirmed(prefs))
    PadRecentsPreferences.save(prefs, PadRecentsChoice(enabled = true))
    assertEquals(PadRecentsChoice(enabled = true), PadRecentsPreferences.readConfirmed(prefs))
    PadRecentsPreferences.save(prefs, PadRecentsChoice(enabled = false))
    assertEquals(PadRecentsChoice(enabled = false), PadRecentsPreferences.readConfirmed(prefs))
  }

  private class InMemoryPrefs : SharedPreferences {
    private val map = linkedMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String?, defValue: String?) = map[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
    override fun getInt(key: String?, defValue: Int) = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long) = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float) = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean) = map[key] as? Boolean ?: defValue
    override fun contains(key: String?) = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
      private val pending = linkedMapOf<String, Any?>()
      override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
      override fun putStringSet(key: String?, values: MutableSet<String>?) = this
      override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
      override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
      override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
      override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
      override fun remove(key: String?) = apply { if (key != null) pending.remove(key) }
      override fun clear() = apply { pending.clear() }
      override fun commit(): Boolean { map.putAll(pending); return true }
      override fun apply() { commit() }
    }
  }
}
