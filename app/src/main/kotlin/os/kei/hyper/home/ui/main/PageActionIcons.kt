package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.composables.icons.lucide.R as LucideR
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Item
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.icon.symbol.Edit

internal enum class PageActionIcon {
  UPDATE, APPLY, GENERATE, EXPORT, CLEAR, FETCH, OPEN_EXTERNAL, OPEN_INTERNAL,
  STATUS, APPS, PACKS, DESKTOP, SETTINGS, IMPORT, SEARCH, MATCH, HISTORY, CUSTOMIZE, MONET, TOOLS,
}

/** Keep operation glyphs semantic; rereading a list is separate from updating imported resources. */
@Composable
internal fun actionIcon(action: PageActionIcon): ImageVector = when (action) {
  PageActionIcon.UPDATE -> MiuixIcons.Symbol.Update.toCachedImageVector()
  PageActionIcon.APPLY -> MiuixIcons.Symbol.Ok.toCachedImageVector()
  PageActionIcon.CLEAR -> MiuixIcons.Symbol.Delete.toCachedImageVector()
  PageActionIcon.FETCH -> MiuixIcons.Symbol.Download.toCachedImageVector()
  PageActionIcon.OPEN_INTERNAL -> MiuixIcons.Symbol.ChevronForward.toCachedImageVector()
  PageActionIcon.APPS -> MiuixIcons.Symbol.GridView.toCachedImageVector()
  PageActionIcon.SETTINGS -> MiuixIcons.Symbol.Settings.toCachedImageVector()
  PageActionIcon.SEARCH -> MiuixIcons.Symbol.Search.toCachedImageVector()
  PageActionIcon.MATCH -> MiuixIcons.Symbol.Link.toCachedImageVector()
  PageActionIcon.CUSTOMIZE -> MiuixIcons.Symbol.Edit.toCachedImageVector()
  PageActionIcon.IMPORT -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_file_input)
  PageActionIcon.GENERATE -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_package_plus)
  PageActionIcon.EXPORT -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_file_output)
  PageActionIcon.OPEN_EXTERNAL -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_square_arrow_out_up_right)
  PageActionIcon.STATUS -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_activity)
  PageActionIcon.PACKS -> MiuixIcons.Symbol.Item.toCachedImageVector()
  PageActionIcon.DESKTOP -> MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
  PageActionIcon.HISTORY -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_history)
  PageActionIcon.MONET -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_palette)
  PageActionIcon.TOOLS -> ImageVector.vectorResource(LucideR.drawable.lucide_ic_wrench)
}
