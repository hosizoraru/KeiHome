package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.xposed.PadDetailForwardDecision.*

class PadThemeDetailBridgeTest {
  private val manual = PadDetailIncoming(
    callerPackage = "os.kei.hyper.home", launchedFromUid = 10123, expectedAppUid = 10123,
    savedInstanceStatePresent = false, action = "android.intent.action.VIEW", type = null,
    hasClipData = false, hasSelector = false, categories = null,
    scheme = "ViewLocalResource", authority = "view.local.resource", path = "", query = null,
    userInfo = null, port = -1, fragment = "pack.1", encodedFragment = "pack.1", extrasReadable = true,
    extraKeys = setOf("REQUEST_RESOURCE_CODE", "REQUEST_RES_GROUP", "REQUEST_RES_INDEX"),
    resourceCode = "icons", resGroup = -1, resIndex = -1, hasBuyEventExtra = false,
    hasAutoApplyTokenExtra = false, autoApplyToken = null,
  )
  private val token = "12345678-abcd-4321-9876-0123456789ab"
  private val auto = manual.copy(fragment = "pack_1", encodedFragment = "pack_1",
    hasAutoApplyTokenExtra = true, autoApplyToken = token,
    extraKeys = manual.extraKeys + IconPackImportProtocol.AUTO_APPLY_TOKEN_EXTRA)

  @Test fun forwardsManualAndAuthorizedRequestShapes() {
    assertEquals(Forward(PadDetailForwardRequest("pack.1", null)), evaluatePadDetailForward(manual))
    assertEquals(Forward(PadDetailForwardRequest("pack_1", token)),
      evaluatePadDetailForward(auto.copy(categories = setOf("android.intent.category.DEFAULT"))))
  }

  @Test fun ignoresOtherCallersAndNativeRequestsEvenOnRecreation() {
    listOf(manual.copy(callerPackage = "other"), manual.copy(launchedFromUid = 10124),
      manual.copy(expectedAppUid = null), manual.copy(hasBuyEventExtra = true),
      manual.copy(resourceCode = "fonts"), manual.copy(resourceCode = "theme"),
      manual.copy(resourceCode = null, extraKeys = setOf("REQUEST_CTA")),
      manual.copy(scheme = "theme", authority = "zhuti.xiaomi.com", extrasReadable = false, resourceCode = null))
      .forEach {
        assertEquals(Ignore, evaluatePadDetailForward(it.copy(savedInstanceStatePresent = true)))
      }
  }

  @Test fun cancelsRecognizedRequestsThatCannotBeForwarded() {
    assertEquals(Cancel("recreated"), evaluatePadDetailForward(manual.copy(savedInstanceStatePresent = true)))
    assertEquals(Cancel("unreadable extras"),
      evaluatePadDetailForward(manual.copy(extrasReadable = false, resourceCode = null, extraKeys = emptySet())))
    assertEquals(Cancel("unexpected extras"),
      evaluatePadDetailForward(manual.copy(extraKeys = manual.extraKeys + "other")))
    assertEquals(Cancel("invalid index sentinel"), evaluatePadDetailForward(manual.copy(resGroup = 0)))
    assertEquals(Cancel("invalid index sentinel"), evaluatePadDetailForward(manual.copy(resIndex = null)))
    assertEquals(Cancel("null auto-apply token"), evaluatePadDetailForward(auto.copy(autoApplyToken = null)))
    val invalid = Cancel("invalid auto-apply token or localId")
    assertEquals(invalid, evaluatePadDetailForward(auto.copy(autoApplyToken = "bad")))
    assertEquals(invalid, evaluatePadDetailForward(auto.copy(fragment = "pack.1", encodedFragment = "pack.1")))
  }

  @Test fun rejectsIntentPayloadsAndNonCanonicalUris() {
    listOf(manual.copy(action = null), manual.copy(type = "text/plain"), manual.copy(hasClipData = true),
      manual.copy(hasSelector = true), manual.copy(categories = setOf("other")),
      manual.copy(scheme = "https"), manual.copy(authority = "other"), manual.copy(path = "/"),
      manual.copy(query = ""), manual.copy(port = 80), manual.copy(userInfo = "user"),
      manual.copy(fragment = "#", encodedFragment = "%23"), manual.copy(fragment = null)).forEach {
      assertTrue(it.toString(), evaluatePadDetailForward(it) is Cancel)
    }
    listOf("", "a b", "a\u0000b", "x".repeat(129)).forEach {
      assertTrue(evaluatePadDetailForward(manual.copy(fragment = it, encodedFragment = it)) is Cancel)
    }
  }

  @Test fun globalLocalDetailAcceptsRotationButNeverBroadensCallerOrUriChecks() {
    assertEquals(PadDetailForwardRequest("pack.1", null), globalDetailRequest(manual.copy(savedInstanceStatePresent = true)))
    assertEquals(PadDetailForwardRequest("pack_1", token), globalDetailRequest(auto))
    for (invalid in listOf(auto.copy(callerPackage = "other"), auto.copy(launchedFromUid = 42),
      auto.copy(resourceCode = "theme"), auto.copy(query = "x"), auto.copy(encodedFragment = "%61"),
      auto.copy(extraKeys = auto.extraKeys + "REQUEST_BUY_EVENT"), auto.copy(autoApplyToken = "bad"))) {
      assertEquals(null, globalDetailRequest(invalid))
    }
  }
}
