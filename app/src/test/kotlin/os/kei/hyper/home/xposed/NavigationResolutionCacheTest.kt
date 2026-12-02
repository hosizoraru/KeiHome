package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationResolutionCacheTest {
  @Test fun resultsAreScopedByUserAndPackageAndExpireAfterThirtySeconds() {
    var now = 100L
    val cache = NavigationResolutionCache { now }
    assertEquals("home", cache.resolve(0, null) { "home" })
    assertEquals("work-home", cache.resolve(10, null) { "work-home" })
    assertNull(cache.resolve(0, "app") { null })
    assertEquals("work-app", cache.resolve(10, "app") { "work-app" })
    now += 29_999
    assertEquals("home", cache.resolve(0, null) { error("early expiry") })
    assertNull(cache.resolve(0, "app") { error("uncached absence") })
    now++
    assertEquals("new-home", cache.resolve(0, null) { "new-home" })
    assertEquals("new-app", cache.resolve(0, "app") { "new-app" })
  }

  @Test fun evictsLeastRecentlyUsedAndClearDropsInFlightLookups() {
    val cache = NavigationResolutionCache { 0L }
    repeat(64) { cache.resolve(0, "app$it") { "old" } }
    cache.resolve(0, "app0") { error("early eviction") }
    cache.resolve(0, null) { "home" }
    assertEquals("old", cache.resolve(0, "app0") { error("evicted recent entry") })
    assertEquals("new", cache.resolve(0, "app1") { "new" })
    cache.resolve(10, null) { cache.clear(); "retired" }
    assertEquals("fresh", cache.resolve(10, null) { "fresh" })
    assertEquals("fresh", cache.resolve(0, null) { "fresh" })
  }
}
