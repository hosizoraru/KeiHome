package os.kei.hyper.home.xposed

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.iconpack.pngBytes
import os.kei.hyper.home.iconpack.zipEntries

class LocalLayerKeyframeValidatorTest {
  @get:Rule val temporary = TemporaryFolder()
  private val root = "layer_animating_icons/io.github.perfecticons/"
  private val base = root + "0/fancy/"
  private val png = pngBytes(2, 2, 40, 80, 120)
  private val positionItems = "<Item x='0' y='20' time='0'/><Item x='0' y='0' time='250'/>"
  private val alphaItems = "<Item value='0' time='0'/><Item value='255' time='250'/>"
  private val position = position(positionItems)
  private val alpha = alpha(alphaItems)

  @Test fun admitsTheSourceThreeImageStaggerWithoutModifyingArchiveBytes() {
    // Source data equivalent to io.github.perfecticons/1/fancy/manifest.xml in generated.zip.
    val images = (1..3).joinToString("") { index ->
      val delay = (index - 1) * 150
      val firstPosition = "<Item x='0' y='20' time='0'/>"
      val firstAlpha = "<Item value='0' time='0'/>"
      val waitPosition = if (delay == 0) "" else "<Item x='0' y='20' time='$delay'/>"
      val waitAlpha = if (delay == 0) "" else "<Item value='0' time='$delay'/>"
      image("p$index",
        position(firstPosition + waitPosition + "<Item x='0' y='0' time='${250 + delay}'/>") +
          alpha(firstAlpha + waitAlpha + "<Item value='255' time='${250 + delay}'/>"),
        "p$index.png")
    }
    fun commands(play: String) = (1..3).joinToString("") { animation("p$it", play) }
    val body = trigger(commands("play(1600,1600)"), "init,present,back_home_cancel") +
      trigger(commands("play(0,0)"), "back_home_start") +
      trigger(commands("play(0,1600)"), "back_home_finish") +
      "<Group name='fg'>$images</Group>"
    val file = archive(body)
    val before = file.readBytes()
    LocalNativeIconValidator.validate(file)
    assertArrayEquals(before, file.readBytes())
  }

  @Test fun admitsBothTrackKindsIndividuallyAndInEitherOrder() {
    for (tracks in listOf(position, alpha, position + alpha, alpha + position)) {
      admit(image("p1", tracks) + trigger(animation()))
    }
    admit(image("p1", position) + image("p2", alpha) +
      trigger(animation("p1") + animation("p2")))
  }

  @Test fun admitsLiteralEndpointsSingleFramesAndEqualAdjacentTimes() {
    val positions = "<Item x='-4096' y='4096' time='0'/>" +
      "<Item x='0' y='-4096' time='0'/><Item x='4096' y='0' time='60000'/>"
    val alphas = "<Item value='0' time='0'/><Item value='255' time='0'/>" +
      "<Item value='0' time='60000'/>"
    admit(image("p1", position(positions) + alpha(alphas)) +
      trigger(animation(command = "play(0,60000)")))
    admit(image("p1", position("<Item x='0' y='0' time='60000'/>") +
      alpha("<Item value='255' time='60000'/>")) +
      trigger(animation(command = "play(60000,60000)")))
  }

  @Test fun animationCommandsResolveForwardFromLifecycleTriggersAndFunctions() {
    val start = "<Function name='start'>" + animation() + "</Function>"
    admit(trigger("<FunctionCommand target='start'/>") + start + image("p1", position + alpha))
    for (action in listOf("init", "present", "resume", "back_home_start", "back_home_finish", "back_home_cancel")) {
      admit(trigger(animation(), action) + image("p1", position))
    }
    for (command in listOf("play(0,0)", "play(0,1600)", "play(1600,1600)", "play(0,60000)")) {
      admit(image("p1", alpha) + trigger(animation(command = command)))
    }
  }

  @Test fun rejectsDescendingNegativeUnboundedAndComputedFrameTimes() {
    for (track in listOf(position, alpha)) {
      val valid = image("p1", track)
      for (time in listOf("-1", "60001", "999999999999999999999999999999", "#second",
        "@time", "1+1", "NaN", "Infinity", "1e999", "")) {
        rejectMutation(valid, valid.replace("time='250'", "time='$time'"))
      }
      rejectMutation(valid, valid.replace("time='0'", "time='251'"))
      rejectMutation(valid, valid.replace(" time='250'", ""))
    }
  }

  @Test fun rejectsOutOfRangeNonliteralAndMissingPositionCoordinates() {
    val valid = image("p1", position)
    for (attribute in listOf("x", "y")) {
      val original = if (attribute == "x") "x='0'" else "y='20'"
      for (value in listOf("-4097", "4097", "999999999999999999999999", "#second",
        "@position", "1+1", "NaN", "Infinity", "-Infinity", "1e999", "")) {
        rejectMutation(valid, valid.replace(original, "$attribute='$value'"))
      }
      rejectMutation(valid, valid.replace(" $original", ""))
    }
  }

  @Test fun rejectsOutOfRangeComputedAndMissingAlphaValues() {
    val valid = image("p1", alpha)
    for (value in listOf("-1", "256", "999999999999999999999999", "#second", "@alpha",
      "255-1", "NaN", "Infinity", "1e999", "")) {
      rejectMutation(valid, valid.replace("value='255'", "value='$value'"))
    }
    rejectMutation(valid, valid.replace(" value='255'", ""))
  }

  @Test fun rejectsDuplicateTracksAndEmptyTracksOfEitherKind() {
    for (track in listOf(position, alpha)) {
      reject(image("p1", track + track))
      reject(image("p1", track + (if (track == position) alpha else position) + track))
    }
    reject(image("p1", "<PositionAnimation/>"))
    reject(image("p1", "<AlphaAnimation/>"))
    reject(image("p1", "<PositionAnimation><!-- no frames --></PositionAnimation>"))
    reject(image("p1", "<AlphaAnimation> \n\t </AlphaAnimation>"))
  }

  @Test fun enforcesExactTrackAndFrameAttributesAndLeafItems() {
    val valid = image("p1", position + alpha)
    for (changed in listOf(
      valid.replace("<PositionAnimation>", "<PositionAnimation loop='true'>"),
      valid.replace("<AlphaAnimation>", "<AlphaAnimation delay='1'>"),
      valid.replace("<PositionAnimation>", "<PositionAnimation name='track'>"),
      valid.replace("<Item x=", "<Item ease='1' x="),
      valid.replace("<Item x=", "<Item value='0' x="),
      valid.replace("<Item value=", "<Item x='0' value="),
      valid.replace("<Item value=", "<Item expression='#second' value="),
      valid.replace("x='0' y='20'", "x='0' y='20' z='0'"),
      valid.replace("x='0' y='20'", "x='0' y='20' timeExp='#second'"),
      valid.replace("<Item x='0' y='20' time='0'/>",
        "<Item x='0' y='20' time='0'><Item x='0' y='0' time='0'/></Item>"),
      valid.replace("</PositionAnimation>", "<Image src='p1.png'/></PositionAnimation>"),
      valid.replace("</AlphaAnimation>", "<VariableCommand name='a' type='number' expression='0'/></AlphaAnimation>"),
      valid.replace("</AlphaAnimation>", "<AnimationCommand target='p1' command='play(0,0)'/></AlphaAnimation>"),
      valid.replace("</PositionAnimation>", "<Unknown/></PositionAnimation>"),
      valid.replace("</PositionAnimation>", "unexpected</PositionAnimation>"),
      valid.replace("<Item value='255' time='250'/>", "<Item value='255' time='250'>extra</Item>"),
    )) rejectMutation(valid, changed)
  }

  @Test fun keyframesMustBeImmediateChildrenOfImages() {
    for (track in listOf(position, alpha)) {
      reject(track)
      reject("<Group name='p1'>$track</Group>")
      reject("<Function name='start'>$track</Function>")
      reject(trigger(track))
      reject(image("p1", "<Group>$track</Group>"))
      reject(image("p1", position(track)))
    }
    reject(image("p1", "<Item x='0' y='0' time='0'/>"))
  }

  @Test fun animationCommandsRejectExpressionsOtherOperationsAndLoopArguments() {
    for (command in listOf(
      "play", "play()", "play(0)", "play(0,1,0)", "play(0,1,true)", "play(0,1,false)",
      "play(1600,0)", "play(-1,1)", "play(0,-1)", "play(0,60001)", "play(60001,60001)",
      "play(999999999999999999999999,999999999999999999999999)",
      "play(#second,1600)", "play(0,@end)", "play(0,100+100)", "play(0.0,1)",
      "play(0,1.5)", "play(0,NaN)", "play(0,Infinity)", "play(0,1e3)",
      "play(0, 1)", "play( 0,1)", "play(0,1 )", " play(0,1)", "play(0,1) ",
      "play(0,1);play(0,1)", "prefixplay(0,1)", "play(0,1)suffix",
      "pause", "resume", "stop", "setTo(0)", "eval(@command)", "content://weather/data",
    )) reject(image("p1", position) + trigger(animation(command = command)))
  }

  @Test fun animationCommandsRequireExactAttributesLeafShapeAndLifecycleContext() {
    val valid = animation()
    for (command in listOf(
      "<AnimationCommand target='p1'/>",
      "<AnimationCommand command='play(0,1600)'/>",
      valid.replace("target='p1'", "targetExp=\"'p1'\""),
      valid.replace("command='play(0,1600)'", "commandExp=\"'play(0,1600)'\""),
      valid.replace("/>", " loop='0'/>"),
      valid.replace("/>", " params='0,1600'/>"),
      valid.replace("/>", " delay='1'/>"),
      valid.replace("/>", " uri='content://weather/data'/>"),
      valid.replace("/>", "><FrameRateCommand rate='0'/></AnimationCommand>"),
      valid.replace("/>", ">extra</AnimationCommand>"),
    )) reject(image("p1", position) + trigger(command))
    reject(image("p1", position) + animation())
    reject(image("p1", position + animation()))
    reject(image("p1", position) + "<Group>${animation()}</Group>")
    reject(image("p1", position) + trigger(animation(), "arbitrary"))
    reject(image("p1", position) + trigger("<IntentCommand action='android.intent.action.VIEW'/>"))
    reject(image("p1", position) + trigger("<ContentProviderBinder uri='content://weather/data'/>"))
  }

  @Test fun animationTargetsMustResolveToNamedImagesWithTheirOwnKeyframes() {
    reject(image("p1", position) + trigger(animation("missing")))
    reject(image("p1", position) + trigger(animation("@target")))
    reject(image("p1", position) + trigger(animation("p1.alpha")))
    reject(image("p1", "") + trigger(animation()))
    reject(image("p1", position).replace(" name='p1'", "") + trigger(animation()))
    reject("<Group name='group'>${image("p1", position)}</Group>" + trigger(animation("group")))
    reject("<Group name='group'/>" + image("p1", position) + trigger(animation("group")))
    reject("<Function name='start'/>" + image("p1", position) + trigger(animation("start")))
    reject(image("p1", "") + image("p2", position) + trigger(animation("p1")))
    reject(image("p1", position) + image("p1", alpha) + trigger(animation()))
  }

  @Test fun eachTrackPermitsExactlyOneThroughSixtyFourItems() {
    for (kind in listOf("position", "alpha")) {
      for (count in listOf(1, 64)) admit(image("p1", track(kind, count)))
      reject(image("p1", track(kind, 65)))
    }
  }

  @Test fun trackBudgetIsPerProgramAcrossImagesAndGroups() {
    val thirtyTwo = (0 until 16).joinToString("") {
      "<Group>${image("i$it", track("position", 1) + track("alpha", 1))}</Group>"
    }
    admit(thirtyTwo)
    reject(thirtyTwo + image("extra", track("position", 1)))
  }

  @Test fun itemBudgetIsPerProgramAcrossImagesAndTrackKinds() {
    val twoHundredFiftySix = (0 until 2).joinToString("") {
      "<Group>${image("i$it", track("position", 64) + track("alpha", 64))}</Group>"
    }
    admit(twoHundredFiftySix)
    reject(twoHundredFiftySix + image("extra", track("position", 1)))
  }

  private fun position(items: String) = "<PositionAnimation>$items</PositionAnimation>"
  private fun alpha(items: String) = "<AlphaAnimation>$items</AlphaAnimation>"

  private fun image(name: String, tracks: String, source: String = "p1.png") =
    "<Image name='$name' src='$source' x='0' y='0'>$tracks</Image>"

  private fun animation(target: String = "p1", command: String = "play(0,1600)") =
    "<AnimationCommand target='$target' command='$command'/>"

  private fun trigger(body: String, action: String = "init") =
    "<ExternalCommands><Trigger action='$action'>$body</Trigger></ExternalCommands>"

  private fun track(kind: String, count: Int): String {
    val items = (0 until count).joinToString("") {
      if (kind == "position") "<Item x='0' y='0' time='$it'/>"
      else "<Item value='255' time='$it'/>"
    }
    return if (kind == "position") position(items) else alpha(items)
  }

  private fun admit(body: String) {
    LocalNativeIconValidator.validate(archive(body))
  }

  private fun reject(body: String) {
    assertThrows("Must reject $body", Exception::class.java) { admit(body) }
  }

  private fun rejectMutation(original: String, changed: String) {
    assertNotEquals("Mutation must change the fixture", original, changed)
    reject(changed)
  }

  private fun archive(body: String): File = temporary.newFile().apply {
    val resources = mapOf(
      root + "config.xml" to
        "<Config><Variables><Variable name='layer0' value='0'/></Variables></Config>".toByteArray(),
      root + "0/quiet/quietImage.png" to png,
      base + "manifest.xml" to
        "<Icon version='1' width='512' height='512' frameRate='60'>$body</Icon>".toByteArray(),
      base + "p1.png" to png,
      base + "p2.png" to png,
      base + "p3.png" to png,
    )
    writeBytes(zipEntries(*resources.toList().toTypedArray()))
  }

  @Test fun calendarLayerProgramValidatesFramesControllersAndBinders() {
    val calBase = "layer_animating_icons/com.example/1/fancy/"
    val frames = ((0..9).map { "${calBase}digit_$it.png" } +
      (1..7).map { "${calBase}weekday_$it.png" }).toSet()
    val program = """
      <Icon version="1" width="300" height="300" frameRate="0" useVariableUpdater="DateTime.Day">
        <VariableBinders><BroadcastBinder action="android.intent.action.DATE_CHANGED"/></VariableBinders>
        <ExternalCommands><Trigger action="init,present"><AnimationCommand target="refresh" command="play"/></Trigger></ExternalCommands>
        <FramerateController name="refresh" initPause="true" loop="false">
          <ControlPoint frameRate="0" time="0"/><ControlPoint frameRate="20" time="1"/><ControlPoint frameRate="0" time="100"/>
        </FramerateController>
        <Group><Image src="weekday.png" srcid="#day_of_week"/><Time src="digit.png" format="dd"/></Group>
      </Icon>
    """.trimIndent()
    fun read(xml: String = program, paths: Set<String> = frames) =
      LocalCalendarLayerProgram.resources(xml.toByteArray(), calBase, paths)

    assertEquals(frames, read())
    assertNull(read("<Icon><Image src='icon.png'/></Icon>"))
    assertThrows(IllegalArgumentException::class.java) { read(paths = frames - "${calBase}digit_0.png") }
    assertThrows(IllegalArgumentException::class.java) { read(paths = frames - "${calBase}weekday_7.png") }

    for (bad in listOf(
      program.replace("loop=\"false\"", "loop=\"true\""),
      program.replace("initPause=\"true\"", "initPause=\"false\""),
      program.replace("frameRate=\"0\" time=\"100\"", "frameRate=\"20\" time=\"100\""),
      program.replace("time=\"100\"", "time=\"1\""),
      program.replace("time=\"100\"", "time=\"60001\""),
      program.replace("frameRate=\"20\"", "frameRate=\"121\""),
      program.replace("target=\"refresh\"", "target=\"missing\""),
      program.replace("refresh", "__root"),
      program.replace("refresh", "root"),
      program.replace("command=\"play\"", "command=\"play(0,100)\""),
      program.replace("android.intent.action.DATE_CHANGED", "android.intent.action.BATTERY_CHANGED"),
      program.replace("<BroadcastBinder action=\"android.intent.action.DATE_CHANGED\"/>", "<ContentProviderBinder uri=\"content://weather\"/>"),
      program.replace("<BroadcastBinder action=\"android.intent.action.DATE_CHANGED\"/>", "<SettingsBinder/>"),
      program.replace("digit.png", "../digit.png"),
      program.replace("format=\"dd\"", "format=\"MM\""),
      program.replace("#day_of_week", "#month"),
      program.replace("width=\"300\"", "width=\"99999\""),
    )) assertThrows(IllegalArgumentException::class.java) { read(bad) }
  }

  @Test fun nativeTextNightColorValidationRequiresCanonicalUnshadowedDarkMode() {
    fun admitText(body: String, updater: String = "DateTime.Day,DarkMode") {
      val textBase = "layer_animating_icons/com.example/"
      val visuals = body.replace("<Text ",
        "<Text name='weekday' size='44' fontFamily='mipro-semibold' textExp=\"formatDate('E',#time_sys)\" ")
      val files = mapOf(
        textBase + "config.xml" to
          "<Config><Variables><Variable name='layer0' value='0'/></Variables></Config>".toByteArray(),
        textBase + "0/quiet/quietImage.png" to png,
        textBase + "0/fancy/manifest.xml" to
          "<Icon width='351' height='351' useVariableUpdater='$updater'>$visuals</Icon>".toByteArray(),
      )
      val consumed = LocalLayerIconValidator.validate(files.keys, { path, _ -> files.getValue(path) }, {})
      assertEquals(files.keys, consumed)
    }
    fun rejectsText(body: String, updater: String = "DateTime.Day,DarkMode") {
      assertThrows(os.kei.hyper.home.iconpack.IconPackException::class.java) { admitText(body, updater) }
    }

    val color = requireNotNull(os.kei.hyper.home.iconpack.perfect.PerfectDynamicIconValidator.nightTextColor("#80181818"))
    admitText("<Text color='$color'/>")
    val black = requireNotNull(os.kei.hyper.home.iconpack.perfect.PerfectDynamicIconValidator.nightTextColor("#000000"))
    rejectsText("<Text color='$black'/>", "DateTime.Day")
    rejectsText("<Var name='__darkmode' expression='1'/><Text color='$black'/>")
    admitText("<Text color='${black.replace(",238,", ",216,")}'/>")
    rejectsText("<Text color='${black.replaceFirst(",238,", ",216,")}'/>")
    rejectsText("<Text color='${black.replace(",238,", ",217,")}'/>")
    rejectsText("<Text color='${black.replace("#__darkmode", "#date")}'/>")
    rejectsText("<Text color='#000000' colorExp='1'/>")
    rejectsText("<FolmeState name='state' color='$black'/>")
    admitText("<Text color='#3482FF'/>", "DateTime.Day")
    admitText("<Text color='#80000000'/>", "DateTime.Day")
  }
}
